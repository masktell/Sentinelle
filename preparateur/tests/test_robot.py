"""Tests sans réseau ni clé."""
import base64
import gzip
import io
import json
import re
import time
import urllib.error
import zipfile
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime, timedelta, timezone
from types import SimpleNamespace
from urllib.parse import parse_qs, quote, urlsplit

import anthropic
import pytest

from sentinelle import actualites, articles, cli, edition, ia, lieux, pays, redaction, tendances
from sentinelle.articles import Article, Presse, Photo
from sentinelle.attente import Attente
from sentinelle.etat import Etat, charger, enregistrer
from sentinelle.tendances import Refus, Sujet, Tendance
from sentinelle.youtube import Video, YouTube

JOUR = date(2026, 12, 23)
MAINTENANT = datetime(2026, 12, 24, 2, tzinfo=timezone.utc)


@pytest.fixture(autouse=True)
def sans_presse(monkeypatch):
    """Aucun test ne lit la vraie presse : `cli` ne reçoit aucune actualité du monde."""
    monkeypatch.setattr(cli, "mesurer", lambda jour, historique: ([], {}))
    monkeypatch.setattr(cli, "actualites", SimpleNamespace(collecter=lambda *_: {}, reperer=lambda *_: []))


def page_trends(*lignes, debut=datetime(2026, 12, 23, 12, tzinfo=timezone.utc)):
    donnees = [None, [[nom, None, "FR", [int(debut.timestamp())], None, None, volume, None, 100, liees] for nom, volume, liees in lignes]]
    return f"<script>AF_initDataCallback({{key: 'ds:0', hash: '2', data:{json.dumps(donnees)}, sideChannel: {{}}}});</script>"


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


def test_google_qui_refuse_est_relance_puis_abandonne():
    reponses, attentes = iter([Refus("302"), OSError("panne")]), []

    def lire(_):
        if e := next(reponses, None):
            raise e
        return page_trends(("pantin", 100, None))

    assert [t.nom for t in tendances.collecter(JOUR, attentes.append, lire)["FR"]] == ["pantin"]
    assert attentes == [tendances.REPOS, 2 * tendances.REPOS]
    reponses = iter([Refus("302")] * 3)
    with pytest.raises(tendances.ErreurTendances):
        tendances.collecter(JOUR, attentes.append, lire)


def test_plusieurs_jours_sont_lus_en_une_fois():
    veille, lus = date(2026, 12, 22), []

    def lire(lieu):
        lus.append(lieu)
        ligne = lambda nom, jour: [nom, None, "", [int(datetime(2026, 12, jour, 12, tzinfo=timezone.utc).timestamp())], None, None, 100, None, 100, []]
        return f"AF_initDataCallback({{key: 'ds:0', data:{json.dumps([None, [ligne('a', 22), ligne('b', 23)]])}, sideChannel"

    lu = tendances.collecter_jours([veille, JOUR], lambda _: None, lire)
    assert lus == ["FR"] and [[t.nom for t in lu[j]["FR"]] for j in (veille, JOUR)] == [["a"], ["b"]]
    with pytest.raises(tendances.ErreurTendances):
        tendances.collecter_jours([JOUR, date(2026, 12, 21)], lambda _: None, lire)


def test_reunir_ignore_accents_et_majuscules():
    [s] = tendances.reunir({"FR": [Tendance("FR", "Météo", 100)], "BE": [Tendance("BE", "meteo", 50)]})
    assert s.volumes == {"FR": 100, "BE": 50}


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

    def __init__(self, groupes=None, fiches=None, doublons=(), suites=(), sans_preuve=(), enquete=(), logos=(), faits=()):
        self.groupes, self.fiches, self.doublons, self.ecrites = groupes, fiches or {}, list(doublons), []
        self.suites, self.sans_preuve, self.enquete, self.logos = suites, sans_preuve, enquete, logos
        self.faits = faits

    def demander(self, systeme, message, schema, images=()):
        if schema is redaction.SCHEMA_PHOTO:
            if self.logos is None:
                raise ia.ErreurIA("images refusées")
            bonnes = [i for i, (_, contenu) in enumerate(images, 1) if contenu not in self.logos]
            avis = [{"numero": i, "montre": "x", "convient": i in bonnes} for i in range(1, len(images) + 1)]
            return {"images": avis, "choix": bonnes[0] if bonnes else 0}
        if schema is actualites.SCHEMA_FAITS:
            if self.faits is None:
                raise ia.ErreurIA("panne")
            return {"faits": list(self.faits)}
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


# --- Pays les plus anormaux ---


def releve(url, *lignes):
    if "wikimedia" in url:
        return gzip.compress("".join(f"{ligne}\n" for ligne in lignes).encode())
    tampon = io.BytesIO()
    with zipfile.ZipFile(tampon, "w") as archive:
        colonnes = [["x"] * 61 for _ in lignes]
        for c, (code, articles_, adresse) in zip(colonnes, lignes):
            c[53], c[33], c[60] = code, str(articles_), adresse
        archive.writestr("a.csv", "\n".join("\t".join(c) for c in colonnes))
    return tampon.getvalue()


def absent(url):
    raise urllib.error.HTTPError(url, 404, "absent", None, io.BytesIO())


def test_les_lectures_de_chaque_heure_s_additionnent_ordinateur_et_mobile():
    def lire(url):
        if url.endswith(("-220000.gz", "-230000.gz")):  # pas encore parues à 3 h
            absent(url)
        return releve(url, "commons.m Cuba 9 0", "en Cuba 5 0", "en Cubana 7 0", "en.m Cuba 2 0", "fr Géorgie_(pays) 3 0")

    lu = pays.lire_lectures(JOUR, lire, lambda _: None)
    assert (lu["en"]["CU"], lu["fr"]["GE"], lu["en"]["FR"]) == (7 * 22, 3 * 22, 0)
    with pytest.raises(pays.ErreurMesures):
        pays.lire_lectures(JOUR, absent, lambda _: None)


def test_un_article_compte_une_fois_par_pays():
    urls = []

    def lire(url):
        urls.append(url)
        return releve(url, ("CU", 1, "https://a.com/x"), ("CU", 3, "https://a.com/y"), ("CU", 1, "https://a.com/x"), ("UP", 1, "https://a.com/x"), ("", 1, "https://b.com"))

    assert pays.lire_presse(JOUR, lire) == ({"CU": 2, "UA": 1}, 3, {"CU": ["https://a.com/y", "https://a.com/x"], "UA": ["https://a.com/x"]})
    assert len(urls) == 96 and min(urls).endswith("/20261223001500.export.CSV.zip") and max(urls).endswith("/20261224000000.export.CSV.zip")


def mesures(facteurs=None, heures=1.0, articles_=None):
    """Une journée ordinaire : 1 000 lectures et 10 articles par pays, sauf exceptions."""
    lectures = {langue: {p: round(1000 * heures * (facteurs or {}).get(p, 1)) for p in pays.PAYS} for langue in pays.LANGUES}
    parus = dict.fromkeys(pays.PAYS, 10) | (articles_ or {})
    return pays.Mesures(lectures, parus, sum(parus.values()))


def test_un_pays_n_est_compare_qu_a_lui_meme():
    avant = [mesures({"US": 100}, articles_={"US": 5000}) for _ in range(42)]
    # Les États-Unis sont toujours lus cent fois plus : rien d'anormal. Une journée incomplète touche tous les pays.
    rangs = pays.classer(mesures({"US": 100, "UY": 2, "TD": 1.5}, 0.9, {"US": 5000, "UY": 30, "TD": 10}), avant)
    assert [r.pays for r in rangs[:2]] == ["UY", "TD"] and len(rangs) == 195
    assert rangs[0].lectures == pytest.approx(2, rel=0.01) and (rangs[0].articles, rangs[0].articles_habitude) == (30, 10)
    assert abs(next(r.indice for r in rangs if r.pays == "US")) < 0.2
    with pytest.raises(pays.ErreurMesures):
        pays.classer(mesures(), avant[:5])


def test_les_mesures_du_jour_servent_d_habitude_aux_suivants(tmp_path, monkeypatch):
    historique, lues = pays.Historique(tmp_path), []
    for i in range(1, 31):
        historique.garder(JOUR - timedelta(i), mesures())
    m = mesures({"KI": 3})
    monkeypatch.setattr(pays, "lire_presse", lambda jour: (m.articles, m.total, {"KI": ["u"]}))
    monkeypatch.setattr(pays, "lire_lectures", lambda jour: lues.append(jour) or m.lectures)
    for _ in range(2):  # un journal refait ne relit pas Wikipédia
        rangs, adresses = pays.mesurer(JOUR, historique)
        assert rangs[0].pays == "KI" and adresses == {"KI": ["u"]}
    assert lues == [JOUR] and historique.lire(JOUR) == m


def test_chaque_pays_a_un_nom_et_une_page_dans_chaque_langue():
    assert len(pays.PAYS) == 195 and all(fiche_[langue] for fiche_ in pays.PAYS.values() for langue in pays.LANGUES)
    assert (pays.nom("GE", "fr"), pays.nom("GE", "en")) == ("Géorgie", "Georgia")


# --- Actualité de ces pays ---


def rang(code, indice):
    return pays.Rang(code, indice, 2.0, 9, 3.0)


def flux_bing(*titres):
    articles_ = "".join(f"<item><title>{t}</title><pubDate>{d}</pubDate></item>" for t, d in titres)
    return f"<rss><channel>{articles_}</channel></rss>"


def test_la_presse_du_jour_est_lue_page_apres_page():
    pages = {
        "1": flux_bing(("trop tard", "Wed, 23 Dec 2026 23:30:00 GMT"), ("Coup d’État", "Wed, 23 Dec 2026 20:00:00 GMT")),
        "11": flux_bing(("COUP D’ÉTAT", "Wed, 23 Dec 2026 01:00:00 GMT"), ("minuit", "Tue, 22 Dec 2026 23:00:00 GMT"), ("sans date", "?")),
        "21": flux_bing(("avant", "Tue, 22 Dec 2026 22:00:00 GMT")),
    }
    lues = []

    def lire(url):
        q = parse_qs(urlsplit(url).query)
        [filtre], [premier] = q["qft"], q["first"]
        if q["q"] == ["Vanuatu"] or q["setlang"] == ["en"]:
            raise OSError("panne")
        lues.append((filtre, premier))
        return pages.get(premier, flux_bing()) if filtre == actualites.PAR_DATE else flux_bing(("Pluies", "Wed, 23 Dec 2026 10:00:00 GMT"))

    rangs = [rang("FR", 9), rang("NE", 5), rang("VU", 4)]
    assert actualites.collecter(JOUR, rangs, {}, lire, MAINTENANT, lambda _: None) == {"NE": ["Pluies | ", "Coup d’État | ", "minuit | "]}
    # Le premier filtre s'arrête quand une page n'apporte rien, le tri par date quand il passe la veille.
    assert lues == [(actualites.DERNIER_JOUR, "1"), (actualites.DERNIER_JOUR, "11"), *((actualites.PAR_DATE, n) for n in ("1", "11", "21"))]
    lues.clear()
    actualites.collecter(date(2026, 12, 20), rangs, {}, lire, MAINTENANT, lambda _: None)
    assert lues[0] == (actualites.DERNIERE_SEMAINE, "1")


def test_bing_qui_refuse_est_relance_plus_tard():
    reponses, attentes = iter(["<html><br>refus", "<html><br>refus"]), []
    lire = lambda url: next(reponses, flux_bing(("Marée", "Wed, 23 Dec 2026 10:00:00 GMT")))
    titres = actualites._titres("Kiribati", "fr", JOUR, (actualites.PAR_DATE,), lambda url: actualites._flux(url, lire, attentes.append))
    assert titres == ["Marée | "] and attentes == [*actualites.ATTENTES]


def test_le_titre_se_lit_dans_l_adresse():
    assert actualites.titres_des_adresses([
        "https://www.mercopress.com/2026/12/28/uruguay-floods-600-displaced", "https://a.com/news/4f591f6128804fdc9eb30c97fb2782ad", "https://b.com/world",
        "https://c.co.uk/news/26848993.student-movement-declares-winner/",
    ]) == ["uruguay floods 600 displaced | mercopress.com", "student movement declares winner | c.co.uk"]


def fait(code, nom, importance=3, ou=None, reaction=False):
    return {"pays": code, "nom": nom, "pays_du_fait": ou or code, "reaction": reaction, "importance": importance, "recherche_fr": nom, "recherche_origine": "x", "langue_origine": "EN"}


RANGS = [rang("CU", 6.0), rang("PA", 3.0), rang("UY", 2.0)]
FAITS = [
    fait("PA", "évacuation", 5, "CU"), fait("PA", "médiation", 3, reaction=True), fait("UY", "boissons", 2), fait("UY", "crue"), fait("CU", "exil"),
    fait("CU", "frappes", 5), fait("ZZ", "inconnu", 5),
]


def test_seuls_les_faits_marquants_du_pays_lui_meme_sont_gardes():
    evenements = actualites.reperer(FausseIa(faits=FAITS), {r.pays: ["t"] for r in RANGS}, RANGS, JOUR)
    assert [(e.pays, e.nom, e.indice) for e in evenements] == [("CU", "frappes", 6.0), ("CU", "exil", 6.0), ("UY", "crue", 2.0)]
    assert evenements[2].requetes == [("crue", "fr"), ("x", "en")] and all(e.monde for e in evenements)


def test_le_gras_ne_sort_pas_de_l_article():
    ecrite = fiche("La **crue**", en_bref="Le **fleuve** monte.", article=["**a**", "b", "c"])
    lue = redaction.ecrire(
        FausseIa(fiches={"crue": ecrite}), redaction.Evenement("crue", {}, [], pays="UY", monde=True),
        FaussePresse().lire([("x", "fr")], MAINTENANT), JOUR,
    )
    assert (lue["titre"], lue["en_bref"], lue["article"][0]) == ("La crue", "Le fleuve monte.", "**a**")


def test_un_fait_grave_sur_place_n_est_pas_une_simple_reaction():
    [e] = actualites.reperer(FausseIa(faits=[fait("UY", "violences", 4, reaction=True)]), {"UY": ["t"]}, RANGS, JOUR)
    assert e.nom == "violences"


def test_une_ia_en_panne_laisse_le_journal_sans_ces_actualites():
    assert actualites.reperer(FausseIa(faits=None), {"CU": ["t"]}, RANGS, JOUR) == []


def journal_du_monde(client, sans=(), france=1):
    actus = actualites.reperer(client, {r.pays: ["t"] for r in RANGS}, RANGS, JOUR)
    return edition.preparer(client, FaussePresse(sans=sans), sujets_france(france), JOUR, MAINTENANT, actualites=actus)


def test_le_monde_suit_le_classement_des_pays_avec_un_sujet_chacun():
    e = journal_du_monde(FausseIa(faits=FAITS, sans_preuve=("frappes",)))
    assert [x.nom for x in e.monde()] == ["frappes", "crue"] and [x.nom for x in e.france()] == ["s0"]
    lu = json.loads(edition.fichier_jour(e, JOUR, 1, MAINTENANT)[1])
    premiere = lu["fiches"][lu["monde"][0]]
    assert (premiere["titre"], premiere["recherches"], premiere["pays"], premiere["courbe_france"]) == ("frappes", [], [], None)


def test_un_fait_illisible_ou_situe_ailleurs_laisse_sa_place_au_suivant_du_pays():
    e = journal_du_monde(FausseIa(faits=FAITS, fiches={"crue": fiche("crue", lieux=["AR"])}), sans=("frappes",))
    assert [x.nom for x in e.monde()] == ["exil"]
    assert {"nom": "crue", "volume": 0, "raison": "le fait se passe ailleurs"} in e.ecartes


def test_un_fait_deja_dans_la_liste_france_n_est_pas_dans_le_monde():
    e = journal_du_monde(FausseIa(faits=FAITS, doublons=[[[1, 2]]]))
    assert [x.nom for x in e.france()] == ["s0"] and [x.nom for x in e.monde()] == ["exil", "crue"]


def test_la_consigne_du_monde_ne_parle_pas_de_recherches():
    consignes = []

    class Note(FausseIa):
        def demander(self, systeme, message, schema, images=()):
            consignes.append(systeme + message)
            return super().demander(systeme, message, schema, images)

    lus = FaussePresse().lire([("x", "fr")], MAINTENANT)
    redaction.ecrire(Note(), redaction.Evenement("crue", {}, [], pays="UY", monde=True), lus, JOUR)
    redaction.ecrire(Note(), redaction.Evenement("crue", {"FR": 5}, ["crue"]), lus, JOUR)
    assert "Google" not in consignes[0] and "mercredi 23 décembre 2026" in consignes[0] and "cherché ce sujet sur Google" in consignes[1]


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
    e = edition.preparer(FausseIa(), FaussePresse(), sujets_france(1), JOUR, MAINTENANT, actualites=[redaction.Evenement("film", {}, [], [("film", "fr")], pays="US", monde=True)])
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


def test_un_sujet_sans_lien_prouve_est_explique_par_la_presse_francaise():
    lus = []

    class Presse_(FaussePresse):
        def lire(self, recherches, maintenant):
            lus.append(list(recherches))
            return super().lire(recherches, maintenant)

    client = FausseIa(fiches={"séisme": [fiche("Séisme à Tokyo"), fiche("Séisme à Nice")]}, sans_preuve=("Séisme à Tokyo",),
                      enquete=[("séisme Nice", "FR"), (" ", "fr"), ("secousse", "fr ")])
    e = edition.preparer(client, Presse_(), [Sujet("séisme", {"FR": 9})], JOUR, MAINTENANT)
    [seisme] = e.france()
    assert e.fiches[id(seisme)]["titre"] == "Séisme à Nice" and not e.ecartes
    assert lus[-1] == [("séisme Nice", "fr", "FR"), ("séisme", "fr", "FR"), ("secousse", "fr", "FR")]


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
    e = edition.preparer(client, FaussePresse(), [Sujet("tempête", {"FR": 90})], JOUR, MAINTENANT)
    [f] = json.loads(edition.fichier_jour(e, JOUR, 70, MAINTENANT)[1])["fiches"]
    assert f["lieux"] == ["US", "GB", "CA"]
    assert f["pays"] == ["FR"]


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
    e = edition.preparer(client, FaussePresse(), [Sujet("a", {"FR": 90}), Sujet("b", {"FR": 9})], JOUR, MAINTENANT)
    assert [f["position"] for f in json.loads(edition.fichier_jour(e, JOUR, 70, MAINTENANT)[1])["fiches"]] == [londres, None]


def test_fichiers_pour_l_application():
    e = edition.preparer(FausseIa(), FaussePresse(), [Sujet("commun", {"FR": 50}), Sujet("français", {"FR": 80})], JOUR, MAINTENANT)
    nom, contenu = edition.fichier_jour(e, JOUR, 1, MAINTENANT)
    lu = json.loads(contenu)
    assert nom.startswith("2026-12-23_journal-")
    assert [lu["fiches"][i]["titre"] for i in lu["france"]] == ["français", "commun"] and lu["monde"] == []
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


def test_la_courbe_montre_les_mots_les_plus_tapes_en_france():
    mots = [Sujet(f"m{i}", {"FR": i}) for i in range(1, 6)]
    [e], _ = redaction.regrouper(FausseIa({"evenements": [groupe([1, 2, 3, 4, 5], "X")], "pratiques": []}), mots, JOUR)
    assert edition._courbe(e) == {"pays": "FR", "mots": ["m5", "m4", "m3"]}
    assert edition._courbe(redaction.Evenement("Y", {}, [])) is None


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
    monkeypatch.setattr(cli, "collecter_jours", lambda jours, _: {j: collecter(j, _) for j in jours})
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
