"""Tests sans réseau ni clé."""
import io
import base64
import json
import re
import time
import urllib.error
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime, timezone
from types import SimpleNamespace
from urllib.parse import parse_qs, quote, urlsplit

import anthropic
import pytest

from sentinelle import absents, actualites, articles, cli, edition, ia, lieux, population, redaction, tendances
from sentinelle.articles import Article, Presse, Photo
from sentinelle.attente import Attente
from sentinelle.etat import Etat, charger, enregistrer
from sentinelle.tendances import Refus, Sujet, Tendance
from sentinelle.youtube import Video, YouTube

JOUR = date(2026, 12, 23)
MAINTENANT = datetime(2026, 12, 24, 2, tzinfo=timezone.utc)


@pytest.fixture(autouse=True)
def sans_presse(monkeypatch):
    """Aucun test ne lit la vraie presse : `cli` reçoit une liste de titres vide."""
    monkeypatch.setattr(cli, "actualites", SimpleNamespace(collecter=lambda jour: {}))


def page_trends(*lignes, debut=datetime(2026, 12, 23, 12, tzinfo=timezone.utc)):
    donnees = [None, [[nom, None, "FR", [int(debut.timestamp())], None, None, volume, None, 100, liees] for nom, volume, liees in lignes]]
    return f"<script>AF_initDataCallback({{key: 'ds:0', hash: '2', data:{json.dumps(donnees)}, sideChannel: {{}}}});</script>"


def page_baidu():
    sujets = [("épinglé", 99, True), ("b", 5, False), ("a", 7, False)]
    contenu = [{"word": nom, "hotScore": str(score), "isTop": epingle} for nom, score, epingle in sujets]
    return f"<html><!--s-data:{json.dumps({'data': {'cards': [{'component': 'rankList', 'content': contenu}]}})}--></html>"


def tete(nom, volumes):
    """Une recherche qui est dans les 10 premières de tous ses pays."""
    return Sujet(nom, volumes, dict(volumes))


# --- Tendances ---


def test_extraire_lit_nom_volume_et_recherches_liees():
    assert tendances.extraire(page_trends(("pantin", 2000, ["jumelles"])), "FR", JOUR) == [Tendance("FR", "pantin", 2000, ("jumelles",))]


@pytest.mark.parametrize(("heure_utc", "garde"), [
    (datetime(2026, 12, 22, 22, 59, tzinfo=timezone.utc), False), (datetime(2026, 12, 22, 23, tzinfo=timezone.utc), True),
    (datetime(2026, 12, 23, 22, 59, tzinfo=timezone.utc), True), (datetime(2026, 12, 23, 23, tzinfo=timezone.utc), False),
])
def test_seules_les_tendances_nees_ce_jour_la_sont_gardees(heure_utc, garde):
    assert bool(tendances.extraire(page_trends(("a", 1, None), debut=heure_utc), "FR", JOUR)) is garde


def test_page_changee_est_signalee():
    with pytest.raises(tendances.ErreurTendances):
        tendances.extraire("<html></html>", "FR", JOUR)


def test_collecte_ralentit_apres_un_refus_puis_reprend():
    refus, attentes = iter([Refus("302")]), []

    def lire(pays):
        if pays == "US" and (e := next(refus, None)):
            raise e
        return page_trends((pays, 100, None))

    resultat = tendances.collecter(JOUR, attentes.append, lire, page_baidu)
    assert len(resultat) == len(tendances.PAYS) + 1
    assert tendances.REPOS in attentes


def test_collecte_garde_ce_qui_est_lu_quand_google_bloque():
    lus = []

    def lire(pays):
        if len(lus) == 40:
            raise Refus("302")
        lus.append(pays)
        return page_trends((pays, 100, None))

    assert len(tendances.collecter(JOUR, lambda _: None, lire, page_baidu)) == 41


def test_plusieurs_jours_sont_lus_en_une_fois_et_la_chine_va_au_dernier():
    veille, lus = date(2026, 12, 22), []

    def lire(pays):
        lus.append(pays)
        ligne = lambda nom, jour: [nom, None, "", [int(datetime(2026, 12, jour, 12, tzinfo=timezone.utc).timestamp())], None, None, 100, None, 100, []]
        return f"AF_initDataCallback({{key: 'ds:0', data:{json.dumps([None, [ligne('a', 22), ligne('b', 23)]])}, sideChannel"

    lu = tendances.collecter_jours([veille, JOUR], JOUR, lambda _: None, lire, page_baidu)
    assert len(lus) == len(tendances.PAYS)
    assert [t.nom for t in lu[veille]["FR"]] == ["a"] and [t.nom for t in lu[JOUR]["FR"]] == ["b"]
    assert "CN" in lu[JOUR] and "CN" not in lu[veille]


def test_collecte_sans_la_france_echoue():
    def lire(pays):
        if pays == "FR":
            raise OSError("panne")
        return page_trends((pays, 100, None))

    with pytest.raises(tendances.ErreurTendances):
        tendances.collecter(JOUR, lambda _: None, lire, page_baidu)


def test_reunir_ignore_accents_et_majuscules():
    [s] = tendances.reunir({"FR": [Tendance("FR", "Météo", 100)], "BE": [Tendance("BE", "meteo", 50)]})
    assert s.volumes == {"FR": 100, "BE": 50}


def test_les_recherches_sont_ramenees_au_nombre_d_internautes():
    # Pour un même volume, la Finlande (5,3 millions d'internautes) pèse plus que l'Inde (1 025 millions) ; les pays s'additionnent.
    inde, finlande, partout = tete("a", {"IN": 1000}), tete("b", {"FI": 1000}), tete("c", {"FI": 1000, "SE": 10})
    hors_tete, francais = Sujet("d", {"FI": 99_999}), tete("pantin", {"FR": 99_999})
    tous = [francais, inde, hors_tete, finlande, partout]
    assert tendances.a_classer_monde(tous) == [partout, finlande, inde]
    assert tendances.a_classer_monde(tous, 2) == [partout, finlande]
    assert inde.par_internaute == pytest.approx(1000 / (1463.866 * 0.70 * 0.975), rel=0.01)


def test_a_population_egale_un_pays_peu_connecte_pese_davantage():
    # Madagascar et le Ghana ont presque autant d'habitants, mais 19 % et 72 % d'internautes.
    ghana, madagascar = tete("a", {"GH": 1000}), tete("b", {"MG": 1000})
    assert tendances.a_classer_monde([ghana, madagascar]) == [madagascar, ghana]


def test_seules_les_10_premieres_recherches_d_un_pays_comptent_pour_le_monde():
    sujets = tendances.reunir({"US": [Tendance("US", f"s{i}", i) for i in range(1, 13)]})
    assert {s.nom for s in sujets if s.tete} == {f"s{i}" for i in range(3, 13)}


def test_un_pays_ou_google_est_peu_utilise_n_est_pas_desavantage():
    # Coréens et Espagnols en ligne sont presque aussi nombreux, mais 48 % des premiers et 93 % des seconds utilisent Google.
    coree, espagne = tete("a", {"KR": 1000}), tete("b", {"ES": 1000})
    assert tendances.a_classer_monde([espagne, coree]) == [coree, espagne]
    # En Chine, c'est la part de Baidu qui compte.
    assert tete("c", {"CN": 1000}).par_internaute == pytest.approx(1000 / (1406.585 * 0.918 * 0.512), rel=0.01)


def test_tous_les_pays_ont_un_nombre_d_internautes():
    assert {*tendances.PAYS, "CN"} <= population.COMPTES.keys()
    assert population.HABITANTS.keys() == population.INTERNET.keys() == population.MOTEUR.keys()
    assert all(0 < part <= 100 for part in [*population.INTERNET.values(), *population.MOTEUR.values()])


def test_la_chine_vient_de_baidu_et_son_score_n_est_pas_un_nombre_de_recherches():
    lu = tendances.collecter(JOUR, lambda _: None, lambda pays: page_trends(("a", 100, None)), page_baidu)
    assert lu["CN"] == [Tendance("CN", "a", 7), Tendance("CN", "b", 5)]
    a = next(s for s in tendances.reunir(lu) if s.nom == "a")
    assert "CN" in a.tete and a.total == 100 * len(tendances.PAYS)


@pytest.mark.parametrize("page", ["<html></html>", '<!--s-data:{"data": {"cards": []}}-->'])
def test_une_panne_de_baidu_laisse_les_autres_pays(page):
    lu = tendances.collecter(JOUR, lambda _: None, lambda pays: page_trends((pays, 100, None)), lambda: page)
    assert "CN" not in lu and len(lu) == len(tendances.PAYS)


# --- Articles ---


def flux(*urls, date_="Wed, 23 Dec 2026 20:00:00 GMT"):
    items = "".join(
        f"<item><title>T</title><link>http://www.bing.com/news/apiclick.aspx?url={quote(u, safe='')}</link><pubDate>{date_}</pubDate></item>"
        for u in urls
    )
    return f"<rss><channel>{items}</channel></rss>"


def texte_long(marque):
    return f"<article><p>{marque} " + "mot " * 300 + "</p></article>"


class FauxWeb:
    def __init__(self, resultats, pages):
        self.resultats, self.pages, self.demandes = resultats, pages, []

    def __call__(self, url):
        self.demandes.append(url)
        if "bing.com" in url:
            q = parse_qs(urlsplit(url).query)
            return self.resultats.get((q["q"][0], q["setlang"][0]), flux())
        if url.endswith("/robots.txt"):
            return self.pages.get(url, "")
        if url not in self.pages:
            raise OSError("403")
        return self.pages[url]


def test_on_continue_jusqu_a_un_article_lisible():
    bloques = [f"https://bloque{i}.fr/a" for i in range(12)]
    web = FauxWeb(
        {("pantin", "fr"): flux(*bloques), ("pantin", "en"): flux("https://libre.com/a")}, {"https://libre.com/a": texte_long("un")}
    )
    lus = Presse(web).lire([("pantin", "fr"), ("pantin", "en")], MAINTENANT)
    assert [a.url for a in lus] == ["https://libre.com/a"]


def test_cinq_articles_au_plus_et_de_sites_differents():
    urls = ["https://s0.fr/bis"] + [f"https://s{i}.fr/a" for i in range(9)]
    web = FauxWeb({("x", "fr"): flux(*urls)}, {u: texte_long(u) for u in urls})
    lus = Presse(web).lire([("x", "fr"), ("y", "fr")], MAINTENANT)
    assert len(lus) == 5 == len({a.site for a in lus})
    assert not any("q=y" in u for u in web.demandes)


def test_robots_txt_est_respecte():
    web = FauxWeb({("x", "fr"): flux("https://non.fr/a")}, {"https://non.fr/a": texte_long("a"), "https://non.fr/robots.txt": "User-agent: *\nDisallow: /"})
    assert Presse(web).lire([("x", "fr")], MAINTENANT) == []
    assert "https://non.fr/a" not in web.demandes


def test_un_journal_rattrape_ne_lit_pas_les_articles_parus_apres():
    web = FauxWeb({("x", "fr"): flux("https://a.fr/a", date_="Mon, 28 Dec 2026 20:00:00 GMT")}, {"https://a.fr/a": texte_long("a")})
    assert Presse(web).lire([("x", "fr")], MAINTENANT) == []


def test_vieux_articles_et_adresses_locales_ignores():
    web = FauxWeb({("x", "fr"): flux("https://a.fr/a", date_="Tue, 01 Dec 2026 20:00:00 GMT"), ("y", "fr"): flux("http://127.0.0.1/a", "http://localhost/a", "file:///etc/passwd")}, {})
    assert Presse(web).lire([("x", "fr"), ("y", "fr")], MAINTENANT) == []


def test_extraire_texte_laisse_menus_et_scripts():
    page = "<nav><p>" + "menu " * 40 + "</p></nav><article><p>" + "Le fait &eacute;tabli. " * 40 + "</p><script><p>" + "x " * 60 + "</p></script></article>"
    texte = articles.extraire_texte(page)
    assert texte.startswith("Le fait établi.") and "menu" not in texte and "x x" not in texte


def test_photo_de_partage_en_https_sans_logo():
    def image(*balises):
        return articles.extraire_image("".join(balises), "https://j.fr/une/a")

    assert image('<meta property="og:image" content="http://j.fr/p.jpg?a=1&amp;b=2">') == "https://j.fr/p.jpg?a=1&b=2"
    assert image("<meta content='/p.jpg' name=twitter:image>") == "https://j.fr/p.jpg"
    assert image('<meta property="og:image:width" content="1200">', '<meta property="og:image" content="https://j.fr/logo-j.png">') == ""
    assert image('<meta property="og:image" content="">', '<meta property="og:image" content="http://127.0.0.1/p.jpg">') == ""


JPEG = b"\xff\xd8\xff photo"


def test_seules_les_photos_qui_s_affichent_sont_proposees():
    def telecharger(url):
        if "panne" in url:
            raise OSError("403")
        return b"" if "petite" in url else JPEG

    lus = [Article("u", "t", s, "x", i) for s, i in (("a", ""), ("b", "https://b.fr/panne"), ("c", "https://c.fr/petite"), ("d", "https://d.fr/p"))]
    presse = Presse(FauxWeb({}, {}), telecharger)
    assert presse.photos(lus) == [Photo("https://d.fr/p", "d", JPEG)]
    assert presse.photos(lus[:3]) == []


@pytest.mark.parametrize("contenu, genre", [
    (JPEG, "image/jpeg"), (b"\x89PNG\r\n\x1a\n", "image/png"), (b"GIF89a", "image/gif"), (b"RIFF1234WEBPVP8", "image/webp"),
    (b"<svg>", ""), (b"\x00\x00\x00 ftypavif", ""), (b"", ""),
])
def test_format_d_une_image_lu_dans_son_contenu(contenu, genre):
    assert articles.genre_image(contenu) == genre


def test_une_adresse_accentuee_reste_utilisable():
    adresse = "https://d.fr/séisme%20à.jpg?a=1&b=é"
    assert articles.en_ascii(adresse) == "https://d.fr/s%C3%A9isme%20%C3%A0.jpg?a=1&b=%C3%A9"
    presse = Presse(FauxWeb({}, {}), lambda _: JPEG)
    assert presse.photos([Article("u", "t", "d", "x", adresse)])[0].url == articles.en_ascii(adresse)


def test_une_illustration_libre_porte_son_auteur_et_sa_licence():
    def page(index, nom, **autres):
        return {"index": index, "imageinfo": [{
            "url": f"https://u.org/{nom}", "thumburl": f"https://u.org/{nom}?utm=1", "mime": "image/jpeg", "width": 2000, "height": 1000,
            "extmetadata": {"Artist": {"value": '<a href="x">Ana  &amp; Bo</a>'}, "LicenseShortName": {"value": "CC BY 4.0"}},
        } | autres]}

    pages = [page(4, "bonne"), page(1, "haute", height=3000), page(2, "petite", width=600, height=300), page(3, "panne"), page(5, "suite")]
    reponses = [json.dumps({"error": {"code": "cirrussearch-too-busy-error"}}), json.dumps({"query": {"pages": dict(enumerate(pages))}})]
    attentes = []
    presse = Presse(lambda _: reponses.pop(0), lambda url: b"" if "panne" in url else JPEG, attentes.append)
    assert [(p.url, p.site) for p in presse.illustrations("stadium")] == [
        (f"https://u.org/{nom}", "Ana & Bo, Wikimedia Commons, CC BY 4.0") for nom in ("bonne", "suite")]
    assert attentes == [5]


def test_une_illustration_introuvable_n_arrete_pas_le_journal():
    def panne(_):
        raise OSError("503")

    attentes = []
    assert Presse(panne, attendre=attentes.append).illustrations("x") == [] and attentes == [5, 10, 20]
    assert Presse(lambda _: '{"batchcomplete": ""}', attendre=attentes.append).illustrations("x") == [] and len(attentes) == 3


def test_videos_de_l_article_d_abord_et_sans_repetition():
    page = r'''<script>"https:\/\/www.youtube.com\/embed\/menu_menu_1"</script><article><iframe src="https://www.youtube-nocookie.com/embed/abcdefghijk?rel=0">
    </iframe><a href="https://youtu.be/abcdefghijk">v</a><a href="https://youtube.com/shorts/short-short">s</a></article>'''
    assert articles.extraire_videos(page) == ("abcdefghijk", "short-short", "menu_menu_1")


# --- YouTube ---


def detail(numero, duree="PT1M", direct="none", integrable=True, hauteur=1280):
    return {
        "id": numero, "contentDetails": {"duration": duree}, "status": {"embeddable": integrable},
        "player": {"embedHeight": str(hauteur), "embedWidth": "720"},
        "snippet": {"title": "L'AEK gagne", "channelTitle": "Ligue", "publishedAt": "2026-12-23T20:00:00Z", "liveBroadcastContent": direct,
                    "thumbnails": {"high": {"url": "https://i.ytimg.com/v.jpg"}}},
    }


class FauxYouTube:
    def __init__(self, trouves, *details):
        self.trouves, self.details, self.demandes = trouves, details, []

    def __call__(self, url, cle):
        self.demandes.append((url, cle))
        return json.dumps({"items": [{"id": {"videoId": n}} for n in self.trouves] if "/search?" in url else list(self.details)})


def test_seules_les_videos_d_une_minute_au_plus_sont_proposees():
    service = FauxYouTube(
        ["b", "c", "d", "e", "a", "f"], detail("a"), detail("b", "PT1M1S"), detail("c", "PT2M10S"), detail("d", "PT20S", "live"),
        detail("e", "PT20S", integrable=False), detail("f", "PT1H"), detail("article", "PT45S", hauteur=405),
    )
    videos = YouTube("SECRET", service).proposer("aek", ["article"], MAINTENANT)
    assert videos[1:] == [VIDEO]
    assert (videos[0].url[-7:], videos[0].duree, videos[0].verticale) == ("article", 45, False)
    assert all(cle == "SECRET" and "SECRET" not in url for url, cle in service.demandes)
    assert parse_qs(urlsplit(service.demandes[0][0]).query)["publishedAfter"] == ["2026-11-24T02:00:00Z"]


def test_les_videos_des_articles_restent_proposees_quand_la_limite_de_recherches_est_atteinte():
    recherches = []

    def interroger(url, cle):
        if "/search?" in url:
            recherches.append(url)
            raise urllib.error.HTTPError(url, 429, "quota", None, None)
        return json.dumps({"items": [detail("a")]})

    attentes = []
    youtube = YouTube("c", interroger, attentes.append)
    assert [youtube.proposer("x", ["a"], MAINTENANT) for _ in range(3)] == [[VIDEO]] * 3
    assert len(recherches) == 4 and attentes == [20, 40, 60]


def test_les_recherches_youtube_passent_une_par_une_et_l_attente_totale_est_bornee():
    en_cours, ensemble, attentes, refuser = [], [], [], [False]

    def interroger(url, cle):
        en_cours.append(1)
        ensemble.append(len(en_cours))
        time.sleep(0.005)
        en_cours.pop()
        refuser[0] = not refuser[0]
        if refuser[0]:
            raise urllib.error.HTTPError(url, 429, "", None, None)
        return '{"items": []}'

    youtube = YouTube("c", interroger, attentes.append)
    with ThreadPoolExecutor(4) as equipe:
        list(equipe.map(lambda i: youtube.proposer(f"s{i}", [], MAINTENANT), range(50)))
    assert set(ensemble) == {1} and sum(attentes) == 600


def test_un_refus_passager_de_youtube_est_suivi_d_un_nouvel_essai():
    service, refus, attentes = FauxYouTube(["a"], detail("a")), iter([1]), []

    def interroger(url, cle):
        if next(refus, None):
            raise urllib.error.HTTPError(url, 429, "", None, io.BytesIO(b'{"error": {"errors": [{"reason": "rateLimitExceeded"}]}}'))
        return service(url, cle)

    youtube = YouTube("c", interroger, attentes.append)
    assert [youtube.proposer("x", [], MAINTENANT) for _ in range(2)] == [[VIDEO]] * 2
    assert attentes == [20]


def test_youtube_s_arrete_au_premier_refus_mais_pas_apres_une_panne():
    demandes = []

    def interroger(url, cle):
        demandes.append(url)
        if len(demandes) == 1:
            raise OSError("panne")
        raise urllib.error.HTTPError(url, 403, "quota", None, None)

    youtube = YouTube("c", interroger)
    assert [youtube.proposer("x", [], MAINTENANT) for _ in range(4)] == [[]] * 4
    assert len(demandes) == 2
    assert YouTube("", interroger).proposer("x", ["a"], MAINTENANT) == [] and len(demandes) == 2


# --- Regroupement, fiches, édition ---


class FausseIa:
    """Répond selon la demande ; `fiches` : nom de l'événement -> fiche ou liste de fiches successives."""

    def __init__(self, groupes=None, fiches=None, doublons=(), suites=(), sans_preuve=(), enquete=(), logos=(), actualites=(), liens=()):
        self.groupes, self.fiches, self.doublons, self.ecrites = groupes, fiches or {}, list(doublons), []
        self.suites, self.sans_preuve, self.enquete, self.logos = suites, sans_preuve, enquete, logos
        self.actualites, self.liens = actualites, liens

    def demander(self, systeme, message, schema, images=()):
        if schema is redaction.SCHEMA_PHOTO:
            if self.logos is None:
                raise ia.ErreurIA("images refusées")
            bonnes = [i for i, (_, contenu) in enumerate(images, 1) if contenu not in self.logos]
            avis = [{"numero": i, "montre": "x", "convient": i in bonnes} for i in range(1, len(images) + 1)]
            return {"images": avis, "choix": bonnes[0] if bonnes else 0}
        if schema is actualites.SCHEMA_ACTUALITES:
            return {"actualites": list(self.actualites)}
        if schema is actualites.SCHEMA_LIENS:
            noms = {nom: int(n) for n, nom in re.findall(r"^(\d+) \| (.*?) \| \d+ \| [A-Z]{2}", message, re.MULTILINE)}
            return {"liens": [{"actualite": a, "recherches": [noms.get(nom, 999) for nom in mots]} for a, mots in self.liens]}
        if schema is redaction.SCHEMA_SUITES:
            if self.suites is None:
                raise ia.ErreurIA("panne")
            return {"suites": [{"hier": h, "aujourdhui": a} for h, a in self.suites]}
        if schema is redaction.SCHEMA_ENQUETE:
            return {"recherches": [{"requete": r, "langue": l} for r, l in self.enquete]}
        if schema is redaction.SCHEMA_PREUVES:
            if self.sans_preuve is None:
                raise ia.ErreurIA("panne")
            articles_ = re.findall(r"^(\d+)\. Tapé .*\n.*\n.*\n   Article : (.*?) — ", message, re.MULTILINE)
            return {"sujets": [{"numero": int(n), "preuve": "rien", "prouve": titre not in self.sans_preuve} for n, titre in articles_]}
        if schema is redaction.SCHEMA_GROUPES:
            return self.groupes or {"evenements": [], "pratiques": []}
        if schema is redaction.SCHEMA_DOUBLONS:
            return {"groupes": self.doublons.pop(0) if self.doublons else []}
        nom = message.splitlines()[0].removeprefix("SUJET : ")
        self.ecrites.append(nom)
        reponse = self.fiches.get(nom) or fiche(nom)
        return reponse.pop(0) if isinstance(reponse, list) else reponse


def fiche(titre, **autres):
    return {
        "actualite": True, "raison": "", "categorie": "sport", "titre": titre, "en_bref": "b", "pourquoi": "p",
        "article": ["a", "b", "c"], "sources_utilisees": [1], "video": 0, "lieux": [], "illustration": "stadium",
        "endroit": {"nom": "", "latitude": 0, "longitude": 0},
    } | autres


VIDEO = Video("https://www.youtube.com/watch?v=a", "L'AEK gagne", "Ligue", "https://i.ytimg.com/v.jpg", "2026-12-23", 60, True)


LIBRE = Photo("https://upload.wikimedia.org/s.jpg", "Ana, Wikimedia Commons, CC0", JPEG)


class FaussePresse:
    def __init__(self, sans=(), photos=(), libre=LIBRE):
        self.sans, self._photos, self._libre = sans, photos, libre

    def photos(self, articles):
        return self._photos

    def illustrations(self, theme):
        return [self._libre] if theme == "stadium" else []

    def lire(self, recherches, maintenant):
        return [] if recherches[0][0] in self.sans else [Article("https://a.fr", "T", "a.fr", "texte")]


def groupe(numeros, nom, mots_cles=(), pays=""):
    return {"numeros": numeros, "nom": nom, "recherche_fr": nom, "recherche_origine": nom, "langue_origine": "ar", "mots_cles": list(mots_cles), "pays": pays}


def test_un_match_sous_plusieurs_noms_fait_un_seul_evenement():
    sujets = [Sujet("al-ahli vs al-nassr", {"IN": 500, "FR": 20}), Sujet("الأهلي ضد النصر", {"SA": 300}), Sujet("programme tv", {"FR": 90}), Sujet("oublié", {"FR": 5})]
    reponse = {"evenements": [groupe([1, 2, 2, 99], "Finale")], "pratiques": [{"numeros": [3, 1], "raison": "programme télé"}]}
    evenements, ecartes = redaction.regrouper(FausseIa(reponse), sujets, JOUR)
    assert [e.nom for e in evenements] == ["Finale", "oublié"]
    assert evenements[0].volumes == {"IN": 500, "FR": 20, "SA": 300}
    assert evenements[0].requetes[:2] == [("Finale", "fr"), ("Finale", "ar")]
    assert ecartes == [{"nom": "programme tv", "volume": 90, "raison": "programme télé"}]


def test_les_petites_formulations_rejoignent_leur_evenement():
    reponse = {"evenements": [groupe([1], "Mort de Clint Eastwood", ["Clint Eastwood", "mule"])], "pratiques": []}
    petits = [Sujet("clint eastwood dödsorsak", {"SE": 50}), Sujet("la mule", {"FR": 9}), Sujet("scott eastwood", {"AR": 9})]
    [e], _ = redaction.regrouper(FausseIa(reponse), [Sujet("josey wales", {"FR": 100})], JOUR, petits)
    assert e.volumes == {"FR": 100, "SE": 50}


def test_une_expression_commune_a_beaucoup_de_pays_est_soumise():
    formes = [Sujet(f"clint eastwood x{i}", {f"P{i}": 1 + i}) for i in range(8)]
    choisis = tendances.a_classer_monde([Sujet("gros", {"US": 999}), *formes], 1)
    assert [s for s in choisis if s in formes] == [formes[-1]]


def sujets_france(nombre):
    return [Sujet(f"s{i}", {"FR": 1000 - i}) for i in range(nombre)]


def test_un_sujet_ecarte_laisse_sa_place_au_suivant():
    client = FausseIa(fiches={"s2": fiche("", actualite=False, raison="rien de neuf")})
    e = edition.preparer(client, FaussePresse(sans=("s0",)), sujets_france(14), JOUR, MAINTENANT)
    assert [x.nom for x in e.france()] == ["s1", *(f"s{i}" for i in range(3, 12))]
    assert {(x["nom"], x["raison"]) for x in e.ecartes} == {("s0", "aucun article lisible"), ("s2", "rien de neuf")}
    assert len(client.ecrites) == len(set(client.ecrites))


def test_un_journal_sans_assez_de_tours_ne_contient_que_des_fiches_ecrites(monkeypatch):
    monkeypatch.setattr(edition, "TOURS", 1)
    e = edition.preparer(FausseIa(), FaussePresse(sans=("s0", "s4")), sujets_france(20), JOUR, MAINTENANT)
    lu = json.loads(edition.fichier_jour(e, JOUR, 70, MAINTENANT)[1])
    assert [lu["fiches"][i]["titre"] for i in lu["france"]] == ["s1", "s2", "s3", "s5", "s6", "s7", "s8", "s9"]


def test_deux_fiches_sur_la_meme_histoire_n_en_font_qu_une():
    e = edition.preparer(FausseIa(doublons=[[[1, 3]]]), FaussePresse(), sujets_france(12), JOUR, MAINTENANT)
    assert [x.nom for x in e.france()] == ["s0", "s1", *(f"s{i}" for i in range(3, 11))]
    assert e.france()[0].france == 1998


def monde(client, *sujets):
    e = edition.preparer(client, FaussePresse(), list(sujets), JOUR, MAINTENANT)
    return [x.nom for x in e.monde()], [x.nom for x in e.france()]


def test_le_monde_est_classe_par_les_recherches_faites_a_l_etranger_sans_la_liste_france():
    # « d » se passe aux États-Unis : ses 9 000 recherches américaines ne comptent pas.
    sujets = tete("d", {"US": 9000, "CA": 10}), tete("c", {"FI": 900, "US": 40}), tete("b", {"FI": 20, "SE": 5000}), tete("trêve", {"FR": 50, "UA": 5000})
    assert monde(FausseIa(), *sujets) == (["c", "b", "d"], ["trêve"])


def test_le_pays_de_l_evenement_ne_compte_pas():
    e = redaction.Evenement("a", {"FR": 7, "US": 500, "CA": 30, "CN": 900}, ["a"])
    assert e.etranger == 30  # pays inconnu : celui qui a le plus cherché ; ni la France ni le score de Baidu
    e.pays = "CA"
    assert e.etranger == 500
    e.pays = "CN"
    assert e.etranger == 530


def test_30_sujets_concourent_et_les_recherches_a_l_etranger_les_departagent():
    # Les 30 plus cherchés par internaute sont finlandais ; le plus cherché à l'étranger est le 30e, et le 31e n'est pas retenu.
    sujets = [tete(f"s{i}", {"FI": 5000 - i, "IS": 1}) for i in range(29)]
    dernier, exclu = tete("s29", {"FI": 4000, "US": 900}), tete("s30", {"US": 200_000, "IN": 100_000})
    e = edition.Edition(redaction.regrouper(FausseIa(), [*sujets, dernier, exclu], JOUR)[0], [])
    assert e.monde()[0].nom == "s29" and "s30" not in [x.nom for x in e.monde()]


def test_la_fiche_precise_ou_l_evenement_se_passe():
    client = FausseIa(fiches={"a": fiche("a", lieux=["CA"])})
    e = edition.preparer(client, FaussePresse(), [tete("a", {"US": 500, "CA": 30})], JOUR, MAINTENANT)
    assert json.loads(edition.fichier_jour(e, JOUR, 70, MAINTENANT)[1])["fiches"][0]["recherches_etranger"] == 500


# --- Pays sans statistiques ---


def flux_bing(*titres):
    articles_ = "".join(f"<item><title>{t}</title><pubDate>{d}</pubDate></item>" for t, d in titres)
    return f"<rss><channel>{articles_}</channel></rss>"


def test_la_presse_du_jour_est_lue_page_apres_page(monkeypatch):
    monkeypatch.setattr(absents, "ABSENTS", None)
    monkeypatch.setattr(actualites, "ABSENTS", {"NE": (("Niger", "fr"),), "VU": (("Vanuatu", "fr"),)})
    pages = {
        "1": flux_bing(("trop tard", "Wed, 23 Dec 2026 23:30:00 GMT"), ("Coup d’État", "Wed, 23 Dec 2026 20:00:00 GMT")),
        "11": flux_bing(("COUP D’ÉTAT", "Wed, 23 Dec 2026 01:00:00 GMT"), ("minuit", "Tue, 22 Dec 2026 23:00:00 GMT"), ("sans date", "?")),
        "21": flux_bing(("avant", "Tue, 22 Dec 2026 22:00:00 GMT")),
    }
    lues = []

    def lire(url):
        q = parse_qs(urlsplit(url).query)
        if q["q"] == ["Vanuatu"]:
            raise OSError("panne")
        [filtre], [premier] = q["qft"], q["first"]
        lues.append((filtre, premier))
        return pages[premier] if filtre == actualites.PAR_DATE else flux_bing(("Pluies", "Wed, 23 Dec 2026 10:00:00 GMT"))

    assert actualites.collecter(JOUR, lire, MAINTENANT) == {"NE": ["Pluies", "Coup d’État", "minuit"]}
    # Le premier filtre s'arrête quand une page n'apporte rien, le tri par date quand il passe la veille.
    assert lues == [(actualites.DERNIER_JOUR, "1"), (actualites.DERNIER_JOUR, "11"), *((actualites.PAR_DATE, n) for n in ("1", "11", "21"))]
    lues.clear()
    actualites.collecter(date(2026, 12, 20), lire, MAINTENANT)
    assert lues[0] == (actualites.DERNIERE_SEMAINE, "1")


def test_les_pays_sans_statistiques_ne_sont_pas_deja_lus():
    assert not absents.ABSENTS.keys() & {*tendances.PAYS, "CN"} and len(absents.ABSENTS) == 72
    assert len(tendances.PAYS) == len(set(tendances.PAYS)) == 125


def actu(nom, pays, *mots):
    return {"pays": pays, "nom": nom, "recherche_fr": nom, "recherche_origine": "", "langue_origine": "", "mots": list(mots)}


def test_une_actualite_d_un_pays_absent_entre_avec_les_recherches_des_autres_pays():
    attentat = Sujet("sonatrach", {"DZ": 700, "MA": 50})  # hors du top 10 de chaque pays
    film = tete("film", {"US": 9000, "CA": 100})
    client = FausseIa(actualites=[actu("Attentat déjoué", "NE", "Sonatrach"), actu("Récolte", "NE", "mil")], liens=[(1, ["sonatrach"])])
    e = edition.preparer(client, FaussePresse(), [film, attentat], JOUR, MAINTENANT, titres={"NE": ["x"]})
    assert [(x.nom, x.etranger) for x in e.evenements if x.actualite] == [("Attentat déjoué", 750)]
    assert [x.nom for x in e.monde()] == ["Attentat déjoué", "film"]


def test_une_actualite_deja_dans_la_liste_france_n_est_pas_dans_le_monde():
    client = FausseIa(actualites=[actu("Attentat déjoué", "NE", "Sonatrach")], liens=[(1, ["sonatrach"])])
    e = edition.preparer(client, FaussePresse(), [Sujet("sonatrach", {"DZ": 700, "FR": 9})], JOUR, MAINTENANT, titres={"NE": ["x"]})
    assert [x.nom for x in e.france()] == ["sonatrach"] and e.monde() == []
    assert e.france()[0].pays == "NE" and ("Attentat déjoué", "fr") in e.france()[0].requetes


def test_une_recherche_ne_sert_qu_a_une_actualite_et_doit_lui_ressembler():
    sujets = [Sujet("football", {"DZ": 500}, requetes=["togo mali"]), Sujet("pluie", {"US": 900}), Sujet("mali", {"FR": 5})]
    liste = [actualites.Actualite("TG", "Match", (), ("football",)), actualites.Actualite("GA", "Autre match", (), ("football", "mali"))]
    client = FausseIa(liens=[(1, ["football", "pluie"]), (2, ["football"]), (7, ["football"])])
    assert actualites.relier(client, liste, sujets, JOUR) == [(liste[0], [sujets[0]])]


@pytest.mark.parametrize(("mot", "recherche", "trouve"), [("foot", "football", False), ("Séisme", "seisme laos", True), ("老挝", "去老挝旅游", True), ("a", "a", False)])
def test_les_mots_d_une_actualite_sont_cherches_en_entier(mot, recherche, trouve):
    a = actualites.Actualite("NR", "x", (), (mot,))
    assert bool(actualites.candidates(a, [(1, actualites._forme(recherche))])) is trouve


def test_une_actualite_deja_dans_les_tendances_rejoint_son_evenement():
    guerre = Sujet("soudan éthiopie", {"EG": 500, "ET": 80}, {"EG": 500})
    [e], _ = redaction.regrouper(FausseIa({"evenements": [groupe([1], "Guerre", pays="sd")], "pratiques": []}), [guerre], JOUR)
    evenements, petit = [e], Sujet("gedaref", {"SA": 20})
    actualites.integrer(evenements, [(actualites.Actualite("SD", "Combats", (), ()), [guerre, petit])])
    assert evenements == [e] and e.actualite and e.pays == "SD"
    assert e.volumes == {"EG": 500, "ET": 80, "SA": 20} and e.etranger == 600


def test_une_ia_en_panne_laisse_le_journal_sans_ces_actualites():
    class EnPanne(FausseIa):
        def demander(self, systeme, message, schema, images=()):
            if schema is actualites.SCHEMA_ACTUALITES:
                raise ia.ErreurIA("panne")
            return super().demander(systeme, message, schema, images)

    e = edition.preparer(EnPanne(), FaussePresse(), [tete("film", {"US": 9})], JOUR, MAINTENANT, titres={"NE": ["x"]})
    assert [x.nom for x in e.monde()] == ["film"]


def test_les_recherches_faites_en_france_ne_comptent_pas_dans_le_monde():
    # « b » serait premier avec ses recherches françaises ; « présidentielle » parle de la France et reste, cherchée ailleurs.
    b, presidentielle = tete("b", {"FR": 60_000, "FI": 10}), tete("présidentielle", {"BE": 5000, "CH": 40})
    assert tendances.a_classer_monde([b, presidentielle]) == [presidentielle, b]
    en_tete = [Sujet(f"s{i}", {"FR": 100_000 + i}) for i in range(10)]
    e = edition.preparer(FausseIa(), FaussePresse(), [*en_tete, b, presidentielle], JOUR, MAINTENANT)
    assert [x.nom for x in e.monde()] == ["présidentielle", "b"]
    contenu = json.loads(edition.fichier_jour(e, JOUR, 70, MAINTENANT)[1])
    dernier = contenu["fiches"][contenu["monde"][1]]
    assert (dernier["volume_monde"], dernier["pays"]) == (10, ["FI"])
    assert contenu["fiches"][contenu["france"][0]]["pays"] == ["FR"]
    # Le journal donne le chiffre du classement.
    assert [contenu["fiches"][i]["recherches_etranger"] for i in contenu["monde"]] == [40, 0]


def test_un_sujet_hors_du_top_10_francais_reste_dans_le_monde():
    dans_les_deux = Sujet("noël", {"FR": 1, "US": 5, "GB": 5}, {"US": 5, "GB": 5})
    liste_monde, liste_france = monde(FausseIa(), *sujets_france(10), dans_les_deux)
    assert liste_monde == ["noël"] and "noël" not in liste_france


# --- Comparaison avec la veille ---


def test_chaque_sujet_connait_sa_place_de_la_veille():
    e = edition.preparer(FausseIa(), FaussePresse(), sujets_france(3), JOUR, MAINTENANT)
    assert "veille" not in json.loads(edition.fichier_jour(e, JOUR, 70, MAINTENANT)[1])
    # Les numéros inconnus ou répétés sont ignorés.
    edition.comparer(FausseIa(suites=[(4, 1), (1, 3), (1, 2), (9, 2), (2, 0)]), e, {"france": ["w", "x", "y", "z"], "monde": []})
    assert json.loads(edition.fichier_jour(e, JOUR, 70, MAINTENANT)[1])["veille"] == {"france": [4, None, 1], "monde": []}


def test_chaque_liste_n_est_comparee_qu_a_elle_meme(monkeypatch):
    demandes = []
    monkeypatch.setattr(edition, "suites", lambda _, hier, jour: demandes.append((hier, len(jour))) or {})
    e = edition.preparer(FausseIa(), FaussePresse(), [*sujets_france(1), tete("film", {"US": 5})], JOUR, MAINTENANT)
    edition.comparer(FausseIa(), e, {"france": ["w", "film"], "monde": ["z"]})
    assert demandes == [(["w", "film"], 1), (["z"], 1)]
    assert e.veille == {"france": [None], "monde": [None]}


def test_une_comparaison_en_panne_laisse_le_journal_paraitre():
    e = edition.preparer(FausseIa(), FaussePresse(), sujets_france(3), JOUR, MAINTENANT)
    edition.comparer(FausseIa(suites=None), e, {"france": ["w"], "monde": []})
    assert e.veille is None and len(e.france()) == 3


def test_fiche_incomplete_refaite_une_fois_puis_abandonnee():
    e = redaction.Evenement("X", {"FR": 1}, ["x"])
    client = FausseIa(fiches={"X": fiche("X", sources_utilisees=[7])})
    with pytest.raises(ia.ErreurIA):
        redaction.ecrire(client, e, FaussePresse().lire([("x", "fr")], MAINTENANT), JOUR)
    assert client.ecrites == ["X", "X"]


SUEDOIS = "Under Bingolottos uppesittarkväll den 23 december gick det inte att rätta digitala lotter i appen, och många sökte efter hur de gör det."
FRANCAIS = "Pendant la soirée du 23 décembre, les joueurs n'ont pas pu vérifier leurs tickets dans l'application, et des milliers de personnes ont cherché une solution."


@pytest.mark.parametrize("champ", ["en_bref", "article"])
def test_une_fiche_ecrite_dans_une_autre_langue_est_refaite_en_francais(champ):
    def version(texte):
        return fiche("X", **{champ: [texte] * 3 if champ == "article" else texte})

    e, lus = redaction.Evenement("X", {"SE": 1}, ["x"]), FaussePresse().lire([("x", "fr")], MAINTENANT)
    client = FausseIa(fiches={"X": [version(SUEDOIS), version(FRANCAIS)]})
    assert redaction.ecrire(client, e, lus, JOUR) == version(FRANCAIS)
    assert client.ecrites == ["X", "X"]
    with pytest.raises(ia.ErreurIA):
        redaction.ecrire(FausseIa(fiches={"X": version(SUEDOIS)}), e, lus, JOUR)


@pytest.mark.parametrize("texte", [
    SUEDOIS, "El presidente del gobierno ha dicho que la situación en las provincias del norte es muy grave y que no hay una solución para los vecinos.",
    "The government said on Friday that the situation in the northern provinces is serious and that there is no quick solution for the residents.",
])
def test_les_autres_langues_sont_reconnues(texte):
    assert not redaction.en_francais(texte) and redaction.en_francais(FRANCAIS)


def test_photo_et_video_accompagnent_la_fiche():
    def seule(numero, *photos, logos=(b"logo",)):
        ia_ = FausseIa({"evenements": [groupe([1], "Match")], "pratiques": []}, {"Match": fiche("m", video=numero)}, logos=logos)
        youtube = YouTube("c", FauxYouTube(["a"], detail("a")))
        e = edition.preparer(ia_, FaussePresse(photos=photos), sujets_france(1), JOUR, MAINTENANT, youtube)
        return next(iter(e.fiches.values()))

    logo, photo = Photo("https://b.fr/l.png", "b.fr", b"logo"), Photo("https://a.fr/p.jpg", "a.fr", JPEG)
    avec = seule(1, logo, photo)
    assert avec["image"] == {"url": photo.url, "site": photo.site}
    assert seule(0, logo, photo, logos=None)["image"] == {"url": logo.url, "site": logo.site}
    assert avec["video"] == {"url": VIDEO.url, "titre": VIDEO.titre, "site": "YouTube", "vignette": VIDEO.vignette, "duree": 60, "verticale": True}
    assert seule(1, logo)["image"] == seule(1)["image"] == {"url": VIDEO.vignette, "site": "YouTube"}
    libre = {"url": LIBRE.url, "site": LIBRE.site}
    assert seule(9)["video"] is None and seule(0)["image"] == seule(0, logo)["image"] == libre


def test_un_sujet_sans_lien_prouve_est_explique_par_la_presse_du_bon_pays():
    lus = []

    class Presse_(FaussePresse):
        def lire(self, recherches, maintenant):
            lus.append(list(recherches))
            return super().lire(recherches, maintenant)

    client = FausseIa(fiches={"terremoto": [fiche("Séisme à Tokyo"), fiche("Séismes en Colombie")]}, sans_preuve=("Séisme à Tokyo",),
                      enquete=[("terremoto Colombia hoy", "ES"), (" ", "es"), ("sismo", "es ")])
    sujet = tete("terremoto", {"MX": 900, "CO": 800, "FR": 9})
    e = edition.preparer(client, Presse_(), [*sujets_france(10), sujet], JOUR, MAINTENANT)
    [seisme] = e.monde()
    assert seisme.foyers == ["CO", "MX"] and e.fiches[id(seisme)]["titre"] == "Séismes en Colombie" and not e.ecartes
    assert lus[-1] == [("terremoto Colombia hoy", "es", "CO"), ("terremoto", "es", "CO"), ("sismo", "es", "CO")]


def test_une_fiche_qui_commente_ses_articles_est_reecrite_sans_etre_perdue():
    bavarde = fiche("X", pourquoi="Les articles ne disent pas pourquoi ce mot a été tapé.")
    e, lus = redaction.Evenement("X", {"SE": 1}, ["x"]), FaussePresse().lire([("x", "fr")], MAINTENANT)
    assert redaction.ecrire(FausseIa(fiches={"X": [bavarde, fiche("X")]}), e, lus, JOUR) == fiche("X")
    assert redaction.ecrire(FausseIa(fiches={"X": bavarde}), e, lus, JOUR) == bavarde


def test_un_sujet_reste_meme_si_la_seconde_enquete_echoue():
    e = edition.preparer(FausseIa(sans_preuve=("s1",)), FaussePresse(), sujets_france(12), JOUR, MAINTENANT)
    assert [x.nom for x in e.france()] == [f"s{i}" for i in range(10)] and not e.ecartes


def test_la_presse_d_un_pays_est_demandee_a_bing():
    web = FauxWeb({}, {})
    Presse(web).chercher("terremoto", "es", MAINTENANT, "CO")
    q = parse_qs(urlsplit(web.demandes[0]).query)
    assert (q["mkt"], q["cc"], q["setlang"]) == (["es-CO"], ["CO"], ["es"])


def test_une_verification_en_panne_garde_les_sujets():
    e = edition.preparer(FausseIa(sans_preuve=None), FaussePresse(), sujets_france(3), JOUR, MAINTENANT)
    assert len(e.france()) == 3


def test_l_ia_juge_le_lien_avec_les_recherches_liees():
    messages = []

    class Juge:
        def demander(self, systeme, message, schema):
            messages.append(message)
            return {"sujets": [{"numero": 1, "preuve": "une année", "prouve": False}, {"numero": 2, "preuve": "", "prouve": True}, {"numero": 9, "preuve": "", "prouve": False}]}

    sujets = [Sujet("2027", {"BG": 5, "CO": 9}, requetes=["calendar 2027"]), Sujet("police", {"SG": 5}, requetes=["bus driver shot"])]
    evenements, _ = redaction.regrouper(FausseIa(), sujets, JOUR)
    assert redaction.sans_preuve(Juge(), [(e, "Titre — bref") for e in evenements], JOUR) == {0: "une année"}
    assert "1. Tapé : 2027\n   Lié : calendar 2027\n   Pays : CO BG\n   Article : Titre — bref" in messages[0]
    assert redaction.sans_preuve(Juge(), [], JOUR) == {} and len(messages) == 1


def test_un_sujet_sans_aucune_photo_laisse_sa_place():
    client = FausseIa(fiches={"s0": fiche("s0", illustration="introuvable")})
    e = edition.preparer(client, FaussePresse(), sujets_france(11), JOUR, MAINTENANT)
    assert [x.nom for x in e.france()] == [f"s{i}" for i in range(1, 11)]
    assert all(f["image"] for f in e.fiches.values())
    assert {"nom": "s0", "volume": 1000, "raison": "aucune photo"} in e.ecartes


def test_une_illustration_refusee_est_remplacee_par_un_theme_plus_large():
    class Banque(FaussePresse):
        def illustrations(self, theme):
            return {"barbed wire": [Photo("https://u.org/sauterelle", "Bo", b"logo")], "stadium": [LIBRE]}.get(theme, [])

    for themes, attendue in (("barbed wire; stadium", LIBRE.url), ("stadium", LIBRE.url), ("barbed wire;", None)):
        client = FausseIa(fiches={"s0": fiche("s0", illustration=themes)}, logos=(b"logo",))
        e = edition.preparer(client, Banque(), sujets_france(1), JOUR, MAINTENANT)
        assert [f["image"]["url"] for f in e.fiches.values()] == ([attendue] if attendue else [])


def test_la_fiche_dit_ou_le_fait_se_passe_et_non_ou_il_est_cherche():
    client = FausseIa(fiches={"tempête": fiche("t", lieux=["us", "UK", "US", "États-Unis", "", "CA", "MX"])})
    e = edition.preparer(client, FaussePresse(), [tete("tempête", {"CL": 90, "PE": 9})], JOUR, MAINTENANT)
    [f] = json.loads(edition.fichier_jour(e, JOUR, 70, MAINTENANT)[1])["fiches"]
    assert f["lieux"] == ["US", "GB", "CA"]
    assert f["pays"] == ["CL", "PE"]


def test_les_coordonnees_passent_le_controle_des_reponses():
    for latitude in (48.9, 48, 0):  # l'IA écrit un nombre rond sans virgule
        reponse = fiche("a", endroit={"nom": "Pantin", "latitude": latitude, "longitude": 2.4})
        assert ia.lire_json(json.dumps(reponse), redaction.SCHEMA_FICHE) == reponse
    for fausse in ("48.9", True, None):
        with pytest.raises(ia.ErreurIA):
            ia.lire_json(json.dumps(fiche("a", endroit={"nom": "Pantin", "latitude": fausse, "longitude": 2.4})), redaction.SCHEMA_FICHE)


def test_une_ville_francaise_prend_sa_position_officielle(monkeypatch):
    communes = [("Saint-Denis", 55.45, -20.88), ("Saint-Denis", 2.36, 48.93), ("Saint-Denis-en-Val", 1.96, 47.87)]
    reponse = json.dumps([{"nom": n, "centre": {"coordinates": [x, y]}} for n, x, y in communes])
    demandes = []
    monkeypatch.setattr(lieux, "telecharger", lambda url: demandes.append(url) or reponse)
    assert lieux.situer({"nom": "saint denis", "latitude": 48.9, "longitude": 2.4}, ["FR"]) == {"nom": "Saint-Denis", "latitude": 48.93, "longitude": 2.36}
    assert "nom=saint%20denis" in demandes[0]
    assert lieux.situer({"nom": "Bretagne", "latitude": 48.2, "longitude": -2.9}, ["FR"]) == {"nom": "Bretagne", "latitude": 48.2, "longitude": -2.9}
    assert lieux.situer({"nom": "Londres", "latitude": 51.5, "longitude": -0.1}, ["GB"]) == {"nom": "Londres", "latitude": 51.5, "longitude": -0.1}
    assert len(demandes) == 2  # rien n'est demandé pour l'étranger


def test_une_position_impossible_est_ignoree(monkeypatch):
    def panne(url):
        raise TimeoutError
    monkeypatch.setattr(lieux, "telecharger", panne)
    assert lieux.situer({"nom": "Pantin", "latitude": 48.9, "longitude": 2.4}, ["FR"]) == {"nom": "Pantin", "latitude": 48.9, "longitude": 2.4}
    for nom, latitude, longitude in ((" ", 48, 2), ("Pantin", 0, 0), ("Lima", 120, 10), ("Lima", 10, 200)):
        assert lieux.situer({"nom": nom, "latitude": latitude, "longitude": longitude}, ["FR"]) is None


def test_la_fiche_porte_sa_position():
    londres = {"nom": "Londres", "latitude": 51.5, "longitude": -0.1}
    client = FausseIa(fiches={"a": fiche("a", lieux=["GB"], endroit=londres)})
    e = edition.preparer(client, FaussePresse(), [tete("a", {"CL": 90}), tete("b", {"CL": 9})], JOUR, MAINTENANT)
    assert [f["position"] for f in json.loads(edition.fichier_jour(e, JOUR, 70, MAINTENANT)[1])["fiches"]] == [londres, None]


def test_fichiers_pour_l_application():
    sujets = [tete("commun", {"FR": 50, "US": 10, "BR": 10}), tete("français", {"FR": 80}), tete("étranger", {"BR": 9})]
    e = edition.preparer(FausseIa(), FaussePresse(), sujets, JOUR, MAINTENANT)
    nom, contenu = edition.fichier_jour(e, JOUR, 70, MAINTENANT)
    lu = json.loads(contenu)
    assert nom.startswith("2026-12-23_journal-")
    assert [lu["fiches"][i]["titre"] for i in lu["france"]] == ["français", "commun"]
    assert [lu["fiches"][i]["titre"] for i in lu["monde"]] == ["étranger"]
    assert len(lu["fiches"]) == 3
    nom, contenu = edition.fichier_index({"2026-12-22": "a", "2026-12-23": "b"}, MAINTENANT)
    assert nom == "index-20261224T020000Z.json"
    assert [j["jour"] for j in json.loads(contenu)["jours"]] == ["2026-12-23", "2026-12-22"]


# --- IA : coût et plafond ---


class FauxClient:
    def __init__(self, texte, arret="end_turn"):
        usage = SimpleNamespace(input_tokens=1000, output_tokens=100, cache_creation_input_tokens=0, cache_read_input_tokens=None)
        self.reponse = SimpleNamespace(usage=usage, stop_reason=arret, content=[SimpleNamespace(type="text", text=texte)])
        self.messages, self.appels = self, 0

    def stream(self, **_):
        self.appels += 1
        return self

    def __enter__(self):
        return self

    def __exit__(self, *_):
        return False

    def get_final_message(self):
        return self.reponse


SCHEMA = redaction.SCHEMA_DOUBLONS


def test_cout_reel_compte_meme_pour_une_reponse_rejetee():
    totaux = []
    client = FauxClient('{"groupes": "non"}')
    with pytest.raises(ia.ErreurIA):
        ia.IaClaude(client, ia.Compteur(1.0, lambda mois, jour: totaux.append((mois, jour)), 0.1), "claude-sonnet-5-6").demander("s", "m", SCHEMA)
    assert client.appels == 2
    assert totaux == [pytest.approx((1.003, 0.103)), pytest.approx((1.006, 0.106))]


@pytest.mark.parametrize("mois, jour, duree", [(4.99, 0.0, "mois"), (1.5, 0.99, "jour")])
def test_plafond_atteint_avant_tout_envoi(mois, jour, duree):
    client = FauxClient('{"groupes": []}')
    with pytest.raises(ia.PlafondAtteint, match=f"par {duree}"):
        ia.IaClaude(client, ia.Compteur(mois, lambda *_: None, jour), "claude-haiku-5-5").demander("s", "m", SCHEMA)
    assert client.appels == 0


def test_reponse_conforme():
    assert ia.IaClaude(FauxClient('{"groupes": [[1, 2]]}'), ia.Compteur(0, lambda *_: None)).demander("s", "m", SCHEMA) == {"groupes": [[1, 2]]}


def test_images_envoyees_avant_le_message_et_refus_sans_gravite(monkeypatch):
    recu = {}
    client = FauxClient('{"groupes": []}')
    monkeypatch.setattr(client, "stream", lambda **demande: recu.update(demande) or client)
    ia.IaClaude(client, ia.Compteur(0, lambda *_: None)).demander("s", "m", SCHEMA, [("image/jpeg", JPEG)])
    texte, image, message = recu["messages"][0]["content"]
    assert (texte["text"], message["text"]) == ("Image 1 :", "m")
    assert image["source"] == {"type": "base64", "media_type": "image/jpeg", "data": base64.b64encode(JPEG).decode()}
    for erreur, attendue in ((refus_ia(400, "image too large"), ia.ErreurIA), (SANS_CREDIT, anthropic.APIStatusError)):
        def refuser(erreur=erreur, **_):
            raise erreur

        monkeypatch.setattr(client, "stream", refuser)
        with pytest.raises(attendue):
            ia.IaClaude(client, ia.Compteur(0, lambda *_: None)).demander("s", "m", SCHEMA, [("image/jpeg", JPEG)])


def test_un_sujet_de_baidu_garde_son_score():
    sujet = tete("外滩", {"CN": 7_800_000})
    e = edition.preparer(FausseIa(), FaussePresse(), [*sujets_france(1), sujet], JOUR, MAINTENANT)
    fiches = json.loads(edition.fichier_jour(e, JOUR, 70, MAINTENANT)[1])["fiches"]
    assert [(f["volume_monde"], f["score_baidu"]) for f in fiches if f["pays"] == ["CN"]] == [(0, 7_800_000)]


def test_la_courbe_montre_les_mots_tapes_dans_le_pays_ou_le_sujet_pese_le_plus():
    groupes = {"evenements": [groupe([1, 2, 3], "Hull - Liverpool"), groupe([4], "外滩")], "pratiques": []}
    sujets = [tete("hull vs liverpool", {"GB": 200, "US": 100}), tete("hull city – liverpool", {"FR": 50}), tete("hull", {"GB": 300}), tete("外滩", {"CN": 9})]
    e = edition.preparer(FausseIa(groupes), FaussePresse(), sujets, JOUR, MAINTENANT)
    fiches = json.loads(edition.fichier_jour(e, JOUR, 70, MAINTENANT)[1])["fiches"]
    match, chine = sorted(fiches, key=lambda f: f["pays"] == ["CN"])
    assert match["courbe_france"] == {"pays": "FR", "mots": ["hull city – liverpool"]}
    assert match["courbe_monde"] == {"pays": "GB", "mots": ["hull", "hull vs liverpool"]}
    assert chine["courbe_france"] is None and chine["courbe_monde"] is None


# --- État et exécution ---


def test_etat_relu_a_l_identique_et_fichier_abime_refuse(tmp_path):
    chemin = tmp_path / "donnees" / "etat.json"
    assert charger(chemin) == Etat()
    etat = Etat({"2026-12": 0.5}, {"2026-12-23": "f.json"})
    enregistrer(etat, chemin)
    assert charger(chemin) == etat
    chemin.write_text("{}", encoding="utf-8")
    with pytest.raises(ValueError):
        charger(chemin)


def test_jour_couvert():
    assert cli.jour_couvert(datetime(2026, 12, 24, 2, tzinfo=timezone.utc)) == JOUR
    assert cli.jour_couvert(datetime(2026, 12, 24, 15, tzinfo=timezone.utc)) == JOUR
    assert cli.jour_couvert(datetime(2026, 12, 23, 23, 30, tzinfo=timezone.utc)) == JOUR


def test_secret_absent_arrete_tout(monkeypatch, tmp_path):
    monkeypatch.delenv("PCLOUD_LIEN_DEPOT", raising=False)
    with pytest.raises(cli.ErreurConfiguration):
        cli.executer("normal", ia.MODELE, False, tmp_path)


# --- Jours ratés ---


def refus_ia(statut, message):
    reponse = SimpleNamespace(status_code=statut, request=None, headers={})
    return anthropic.APIStatusError(message, response=reponse, body=None)


SANS_CREDIT = refus_ia(400, "Your credit balance is too low to access the Anthropic API.")


@pytest.fixture
def robot(monkeypatch, tmp_path):
    """Lance le mode normal un jour donné ; `panne` est l'erreur levée par l'IA pour les jours de `rates`."""
    deposes, collectes = [], []

    class FauxDepot:
        def __init__(self, _):
            pass

        def deposer(self, nom, contenu):
            deposes.append((nom, json.loads(contenu)))

    def collecter(jour, _):
        collectes.append(jour)
        return {"FR": [Tendance("FR", f"sujet du {jour}", 10, ("lié",))]}

    def lancer(jour_du_mois, panne=None, rates=None, choisis=()):
        def preparer(ia_, presse, sujets, jour, maintenant, youtube, titres):
            if panne and (rates is None or jour.day in rates):
                raise panne
            assert [s.nom for s in sujets] == [f"sujet du {jour}"]
            return edition.preparer(FausseIa(), FaussePresse(), sujets, jour, maintenant)

        class FauxClaude(FausseIa):
            def __init__(self, *_):
                super().__init__(suites=[(1, 1)])

        deposes.clear()
        monkeypatch.setattr(cli, "IaClaude", FauxClaude)
        monkeypatch.setattr(cli, "preparer", preparer)
        cli.preparer_journaux(FauxDepot(""), ia.MODELE, False, tmp_path, datetime(2026, 12, jour_du_mois, 3, tzinfo=timezone.utc), choisis)
        return [nom[:10] for nom, _ in deposes if not nom.startswith("index")]

    monkeypatch.setenv("ANTHROPIC_API_KEY", "x")
    monkeypatch.setattr(cli, "collecter", collecter)
    monkeypatch.setattr(cli, "collecter_jours", lambda jours, chine, _: {j: collecter(j, _) for j in jours})
    return SimpleNamespace(lancer=lancer, deposes=deposes, collectes=collectes, attente=Attente(tmp_path / "attente"))


def test_les_jours_sans_credit_sont_tous_faits_apres_la_recharge(robot):
    for jour in (25, 26, 27):
        with pytest.raises(anthropic.APIStatusError):
            robot.lancer(jour, SANS_CREDIT)
    assert [j.day for j in robot.attente.jours()] == [26, 25, 24]
    assert robot.lancer(28) == ["2026-12-27", "2026-12-26", "2026-12-25", "2026-12-24"]
    assert [j["jour"][-2:] for j in robot.deposes[-1][1]["jours"]] == ["27", "26", "25", "24"]
    assert robot.attente.jours() == [] and len(robot.collectes) == 4
    assert robot.lancer(28) == []


DEJA_PREMIER = {"france": [1], "monde": []}


def test_un_journal_est_compare_a_celui_de_la_veille(robot):
    def veille(jour):
        robot.lancer(jour)
        return robot.deposes[0][1].get("veille")

    assert [veille(j) for j in (25, 26, 28)] == [None, DEJA_PREMIER, None]


def test_les_jours_choisis_sont_refaits_du_plus_ancien_au_plus_recent(robot):
    robot.lancer(26)
    choisis = cli.lire_jours("2026-12-25; 2026-12-23;2026-12-24", date(2026, 12, 25))
    assert robot.lancer(26, choisis=choisis) == ["2026-12-23", "2026-12-24", "2026-12-25"]
    journaux = [contenu for nom, contenu in robot.deposes if not nom.startswith("index")]
    assert [j.get("veille") for j in journaux] == [None, DEJA_PREMIER, DEJA_PREMIER]
    assert robot.attente.jours() == []


@pytest.mark.parametrize("texte", ["hier", "2026-12-26", "2026-12-10"])
def test_un_jour_illisible_ou_hors_de_portee_est_refuse(texte):
    with pytest.raises(cli.ErreurConfiguration):
        cli.lire_jours(texte, date(2026, 12, 25))


def test_un_echec_est_signale_a_l_application_jusqu_au_prochain_journal(robot):
    for panne, raison in ((SANS_CREDIT, "credit"), (ia.PlafondAtteint("5 $"), "plafond"), (refus_ia(500, "panne"), "panne")):
        with pytest.raises(type(panne)):
            robot.lancer(25, panne)
        [(nom, index)] = robot.deposes
        assert nom.startswith("index-") and index["jours"] == []
        assert index["alerte"] == {"raison": raison, "jours": ["2026-12-24"]}
    robot.lancer(26)
    assert "alerte" not in robot.deposes[-1][1]


@pytest.mark.parametrize("depenses, raison", [({"2026-12": 4.99}, "plafond"), ({"2026-12": 1.0, "2026-12-25": 0.99}, "plafond_jour")])
def test_chaque_plafond_a_son_alerte(robot, monkeypatch, tmp_path, depenses, raison):
    enregistrer(Etat(depenses, {}), tmp_path / "etat.json")
    client = FauxClient("{}")
    monkeypatch.setattr(cli, "preparer", edition.preparer)
    monkeypatch.setattr(cli.anthropic, "Anthropic", lambda **_: client)
    monkeypatch.setattr(cli, "collecter", lambda jour, _: {"FR": [Tendance("FR", "sujet", 10, ())]})
    deposes = []
    depot = SimpleNamespace(deposer=lambda nom, contenu: deposes.append(json.loads(contenu)))
    with pytest.raises(ia.PlafondAtteint):
        cli.preparer_journaux(depot, ia.MODELE, False, tmp_path, datetime(2026, 12, 25, 3, tzinfo=timezone.utc))
    assert [d["alerte"] for d in deposes] == [{"raison": raison, "jours": ["2026-12-24"]}]
    assert client.appels == 0


def test_un_jour_impossible_n_empeche_pas_les_autres(robot):
    with pytest.raises(anthropic.APIStatusError):
        robot.lancer(25, SANS_CREDIT)
    with pytest.raises(ia.ErreurIA):
        robot.lancer(26, ia.ErreurIA("illisible"), rates={25})
    assert [n[:10] for n, _ in robot.deposes][:1] == ["2026-12-24"]
    assert [j.day for j in robot.attente.jours()] == [25]
    with pytest.raises(KeyError):
        robot.lancer(27, KeyError("imprévu"), rates={26})
    assert [n[:10] for n, _ in robot.deposes][:1] == ["2026-12-25"]
    assert robot.deposes[-1][1]["alerte"] == {"raison": "panne", "jours": ["2026-12-26"]}


def test_les_passages_d_un_meme_jour_partagent_le_plafond(robot, monkeypatch, tmp_path):
    chemin, recus = tmp_path / "etat.json", []

    def compteur(depense, noter, depense_jour):
        recus.append((depense, depense_jour))
        noter(depense + 0.4, depense_jour + 0.4)

    monkeypatch.setattr(cli, "Compteur", compteur)
    enregistrer(Etat({"2026-11": 2.0, "2026-12": 1.0, "2026-12-24": 0.3}, {}), chemin)
    for jour in (25, 25, 26):
        with pytest.raises(ia.ErreurIA):
            robot.lancer(jour, ia.ErreurIA("illisible"))
    assert recus == [pytest.approx((1.0, 0.0)), pytest.approx((1.4, 0.4)), pytest.approx((1.8, 0.0))]
    assert charger(chemin).depenses == {"2026-11": 2.0, "2026-12": 2.2, "2026-12-26": 0.4}


def test_les_jours_rates_sont_faits_meme_si_google_ne_repond_plus(robot, monkeypatch):
    with pytest.raises(anthropic.APIStatusError):
        robot.lancer(25, SANS_CREDIT)

    def bloque(*_):
        raise tendances.ErreurTendances("bloqué")

    monkeypatch.setattr(cli, "collecter", bloque)
    with pytest.raises(tendances.ErreurTendances):
        robot.lancer(26)
    assert [n[:10] for n, _ in robot.deposes][:1] == ["2026-12-24"]


def test_sans_temps_les_jours_restants_attendent(robot, monkeypatch):
    with pytest.raises(anthropic.APIStatusError):
        robot.lancer(25, SANS_CREDIT)
    monkeypatch.setattr(cli, "TEMPS_MAX", -1)
    assert robot.lancer(26) == []
    assert [j.day for j in robot.attente.jours()] == [25, 24]


def test_le_credit_epuise_est_reconnu():
    assert cli.credit_epuise(SANS_CREDIT) and not cli.credit_epuise(refus_ia(500, "panne")) and not cli.credit_epuise(ValueError())
