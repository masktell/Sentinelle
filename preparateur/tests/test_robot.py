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
import numpy as np
import pytest

from sentinelle import articles, cli, edition, ia, lieux, monde, presse_france, presse_mondiale, redaction, sens, tri
from sentinelle.articles import Article, Lien, Presse, Photo
from sentinelle.attente import Attente
from sentinelle.etat import Etat, charger, enregistrer
from sentinelle.presse_mondiale import Titre
from sentinelle.redaction import Evenement
from sentinelle.youtube import Video, YouTube

JOUR = date(2026, 12, 23)
MAINTENANT = datetime(2026, 12, 24, 2, tzinfo=timezone.utc)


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

    def __init__(self, fiches=None, doublons=(), suites=(), logos=(), tri=()):
        self.fiches, self.doublons, self.ecrites = fiches or {}, list(doublons), []
        self.suites, self.logos, self.tri = suites, logos, tri

    def demander(self, systeme, message, schema, images=()):
        if schema is redaction.SCHEMA_PHOTO:
            if self.logos is None:
                raise ia.ErreurIA("images refusées")
            bonnes = [i for i, (_, contenu) in enumerate(images, 1) if contenu not in self.logos]
            avis = [{"numero": i, "montre": "x", "convient": i in bonnes} for i in range(1, len(images) + 1)]
            return {"images": avis, "choix": bonnes[0] if bonnes else 0}
        if schema is tri.SCHEMA_TRI:
            return {"evenements": list(self.tri)}
        if schema is redaction.SCHEMA_SUITES:
            if self.suites is None:
                raise ia.ErreurIA("panne")
            return {"suites": [{"hier": h, "aujourdhui": a} for h, a in self.suites]}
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

    def lire(self, recherches, maintenant, connus=(), pays=""):
        return [] if recherches[0][0] in self.sans else [Article("https://a.fr", "T", "a.fr", "texte")]


def sujets_france(nombre):
    return [Evenement(f"s{i}", [(f"s{i}", "fr")], journaux=1000 - i) for i in range(nombre)]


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
    assert e.france()[0].journaux == 1000


# --- Presse mondiale ---


def ligne_gdelt(site, titre, *lieux_, url="https://x.org/a"):
    c = [""] * 27
    c[3], c[4], c[26] = site, url, f"<PAGE_TITLE>{titre}</PAGE_TITLE>"
    c[10] = ";".join(f"4#Ville#{code}#A#B#1#2#3#4" for code in lieux_)
    return "\t".join(c)


def releve(*lignes):
    tampon = io.BytesIO()
    with zipfile.ZipFile(tampon, "w") as archive:
        archive.writestr("a.csv", "\n".join(lignes))
    return tampon.getvalue()


def absent(url):
    raise urllib.error.HTTPError(url, 404, "absent", None, io.BytesIO())


def test_un_titre_connait_le_pays_du_journal_et_celui_du_fait():
    lus = list(presse_mondiale.lire_releve(releve(
        ligne_gdelt("lefigaro.fr", "Frappes sur l&#x27;&icirc;le de Cuba - Le Figaro", "CU", "CU", "US"),
        ligne_gdelt("lefigaro.fr", "Un sommet entre trois pays voisins", "CU", "US", "FR"),
        ligne_gdelt("site-inconnu.zz", "Un titre assez long pour compter", "CU"), ligne_gdelt("lefigaro.fr", "Trop court", "CU"),
    )))
    assert [(t.texte, t.lecteur, t.lieu) for t in lus] == [("Frappes sur l'île de Cuba", "FR", "CU"), ("Un sommet entre trois pays voisins", "FR", "")]


def test_une_depeche_reprise_mot_pour_mot_ne_compte_qu_une_fois():
    urls = []

    def lire(url):
        urls.append(url)
        return releve(ligne_gdelt("lefigaro.fr", "La crue menace la capitale", "UY"), ligne_gdelt("elpais.com", "LA CRUE menace la capitale !", "UY"))

    [t] = presse_mondiale.collecter(JOUR, lire, lambda _: None)
    assert (t.site, t.lieu) == ("lefigaro.fr", "UY") and len(set(urls)) == 192
    assert min(urls).endswith("/20261223000000.gkg.csv.zip") and max(urls).endswith("/20261223234500.translation.gkg.csv.zip")
    with pytest.raises(presse_mondiale.ErreurPresse):
        presse_mondiale.collecter(JOUR, absent, lambda _: None)


def test_un_grand_pays_n_a_pas_plus_de_voix_qu_un_petit():
    titres = [Titre(f"t{i}", f"s{j}.com", "u", "US", "CU") for j in range(50) for i in range(100 - j)] + [Titre("t", "td.com", "u", "TD", "CU"), Titre("t", "td.com", "u", "TD")]
    gardes = presse_mondiale.equilibrer(titres)
    assert len(gardes) == presse_mondiale.JOURNAUX_PAYS * presse_mondiale.TITRES_JOURNAL + 1
    assert [t.texte for t in gardes if t.site == "s0.com"][-1] == "t97"  # répartis sur toute la journée


def test_chaque_pays_a_un_nom():
    assert len(presse_mondiale.PAYS) == 195 and presse_mondiale.nom("GE", "fr") == "Géorgie"
    assert set(presse_mondiale.JOURNAUX.values()) <= presse_mondiale.PAYS.keys()


# --- Regroupement et classement ---


def faux_sens(textes):
    """Le premier mot du titre fait son sens."""
    mots = sorted({t.split()[0] for t in textes})
    return np.eye(max(len(mots), 1), dtype="float32")[[mots.index(t.split()[0]) for t in textes]]


def test_les_titres_de_meme_sens_sont_reunis():
    a, b, c = np.eye(3, dtype="float32")
    proche = (a + 0.5 * b) / np.linalg.norm(a + 0.5 * b)
    assert sorted(map(sorted, sens.grouper(np.array([a, c, proche, b, a])))) == [[0, 2, 4], [1], [3]]
    assert sens.grouper(np.zeros((0, 3), "float32")) == []


def test_la_formule_donne_sa_chance_a_un_petit_pays():
    tchad, etats_unis = monde.score(4, 5, 24, 190, 4), monde.score(200, 1000, 160, 190, 150)
    assert (round(tchad, 2), round(etats_unis, 2)) == (0.72, 0.37)
    assert monde.score(0, 0, 0, 190, 50) == 0 and monde.score(5, 5, 190, 190, 0) < 1


def test_un_evenement_se_mesure_a_l_habitude_du_pays():
    def titres(mot, lieu, lecteurs):
        return [Titre(f"{mot} {p}", f"{p}.com", "u", p, lieu) for p in lecteurs]

    lecteurs = ["TD", "US", "DE", "ES", "IT", "JP", "BR"]
    lus = titres("crue", "TD", lecteurs) + titres("procès", "US", lecteurs) + titres("loi", "US", ["US", "DE"]) + titres("seul", "TD", ["TD"])
    faits, echos = monde.classer(lus, faux_sens, {"TD": 0, "US": 20})
    assert [(f.pays, f.journaux, f.etranger) for f in faits] == [("TD", 1, 6), ("US", 1, 6), ("US", 1, 1)]
    assert (echos["TD"], echos["US"], echos["FR"], len(echos)) == (6, 6, 0, 195)


def test_l_habitude_est_la_mediane_des_jours_precedents(tmp_path):
    echos = monde.Echos(tmp_path)
    for i, n in ((0, 99), (1, 2), (3, 4)):
        echos.garder(JOUR - timedelta(i), {"TD": n})
    with pytest.raises(presse_mondiale.ErreurPresse):
        echos.habitudes(JOUR)
    echos.garder(JOUR - timedelta(5), {"TD": 30})
    assert (echos.habitudes(JOUR)["TD"], echos.habitudes(JOUR)["FR"]) == (4, 0)


# --- Presse française ---


def francais(texte, site):
    return Titre(texte, site, f"https://www.{site}/{len(texte)}", "FR")


def test_les_flux_rss_et_atom_sont_lus_au_jour_de_paris():
    rss = """<rss><channel><item><title><![CDATA[Un titre assez long | Le Monde]]></title><link>https://www.lemonde.fr/a</link>
      <pubDate>Tue, 22 Dec 2026 23:30:00 +0000</pubDate></item><item><title>Un autre titre sans date</title><link>https://a.fr/b</link></item></channel></rss>"""
    atom = """<feed xmlns="http://www.w3.org/2005/Atom"><entry><title>Un titre venu d'Atom</title><link href="https://b.fr/c"/><updated>2026-12-23T10:00:00Z</updated></entry></feed>"""
    assert [(t.texte, t.site, j) for t, j in presse_france.lire_flux(rss)] == [("Un titre assez long", "lemonde.fr", JOUR)]
    assert [(t.url, j) for t, j in presse_france.lire_flux(atom)] == [("https://b.fr/c", JOUR)]


def test_un_flux_en_panne_n_arrete_pas_les_autres(monkeypatch):
    monkeypatch.setattr(presse_france, "FLUX", ["https://a.fr/rss", "https://b.fr/rss", "https://c.fr/rss"])
    item = "<rss><item><title>Un titre assez long</title><link>https://c.fr/x</link><pubDate>Wed, 23 Dec 2026 10:00:00 GMT</pubDate></item></rss>"
    pages = {"https://a.fr/robots.txt": "User-agent: *\nDisallow: /", "https://a.fr/rss": item, "https://b.fr/robots.txt": "", "https://b.fr/rss": "<html>", "https://c.fr/robots.txt": "", "https://c.fr/rss": item}
    lus = presse_france.collecter_flux([JOUR], lire=pages.__getitem__)
    assert [t.site for t in lus[JOUR]] == ["c.fr"]


def test_media_cloud_est_lu_page_par_page_et_garde_ce_qu_il_a_lu():
    pages = [{"stories": [{"title": f"Un titre assez long {i}", "url": f"https://a.fr/{i}"}], "pagination_token": f"p{i}"} for i in range(2)]
    demandes, pauses = [], []

    def ouvrir(requete, timeout):
        demandes.append(requete)
        if len(demandes) > 2:
            raise OSError("panne")
        return io.BytesIO(json.dumps(pages[len(demandes) - 1]).encode())

    lus = presse_france.collecter_media_cloud(JOUR, "secret", pauses.append, ouvrir)
    assert [t.url for t in lus] == ["https://a.fr/0", "https://a.fr/1"] and len(demandes) == 4
    assert "pagination_token=p0" in demandes[1].full_url and "secret" not in demandes[1].full_url
    assert demandes[0].get_header("Authorization") == "Token secret" and set(pauses) == {presse_france.PAUSE}
    assert presse_france.collecter_media_cloud(JOUR, "", pauses.append, ouvrir) == [] and len(demandes) == 4


def test_les_journaux_d_un_meme_groupe_comptent_une_fois():
    titres = [francais("Budget voté", s) for s in ("dna.fr", "lalsace.fr", "leprogres.fr")] + [francais("Tempête en vue", s) for s in ("lemonde.fr", "liberation.fr")]
    titres.append(francais("Tempête en vue", "lemonde.fr"))
    sujets = presse_france.classer(titres, faux_sens)
    assert [(s.journaux, len(s.titres)) for s in sujets] == [(2, 2), (1, 3)]
    assert presse_france.classer([], faux_sens) == []


# --- Tri par l'IA ---


def trie(numeros, nom, pays="", **autres):
    return {
        "numeros": numeros, "nom": nom, "evenement": True, "pays_du_fait": pays, "reaction": False, "importance": 3,
        "recherche_fr": nom, "recherche_origine": "x", "langue_origine": "EN", "mots_tapes": [nom, " ", "b", "c"],
    } | autres


def test_les_groupes_reunis_par_l_ia_additionnent_leurs_journaux():
    sujets = [presse_france.Sujet(len(sites), tuple(francais(t, s) for s in sites)) for t, sites in (
        ("budget", ["a.fr", "b.fr", "c.fr"]), ("horoscope", ["a.fr", "b.fr"]), ("loi", ["c.fr", "d.fr"]), ("tempête", ["a.fr"]),
    )]
    client = FausseIa(tri=[trie([2], "Horoscope", evenement=False), trie([4, 4, 9], "Tempête"), trie([1, 3], "Budget", "fr")])
    evenements = tri.trier_france(client, sujets, JOUR)
    assert [(e.nom, e.journaux, e.monde) for e in evenements] == [("Budget", 4, False), ("Tempête", 1, False)]
    assert evenements[0].requetes == [("Budget", "fr"), ("x", "en")] and evenements[0].mots == ["Budget", "b"]
    assert [l.site for l in evenements[0].liens] == ["a.fr", "b.fr", "c.fr", "d.fr"]
    assert tri.trier_france(client, [], JOUR) == []


def test_france_un_groupe_reuni_a_tort_est_separe_et_une_anecdote_ecartee():
    def sujet(texte, centre, *sites):
        return presse_france.Sujet(len(sites), tuple(francais(texte, s) for s in sites), np.array(centre, "float32"))

    sujets = [sujet("maire libéré", [1, 0], "a.fr"), sujet("maire relâché", [.8, .6], "b.fr"), sujet("procès", [0, 1], "c.fr", "d.fr"), sujet("chat", [0, 1], "e.fr")]
    reponses = [[trie([1, 2, 3], "Maire"), {**trie([4], "Chat"), "importance": 1}], [trie([1], "Procès")]]
    client = SimpleNamespace(demander=lambda *_: {"evenements": reponses.pop(0)})
    assert [(e.nom, e.journaux) for e in tri.trier_france(client, sujets, JOUR)] == [("Maire", 2), ("Procès", 2)]
    assert not reponses


def fait(pays_, note, *sites):
    return monde.Fait(pays_, note, 1, 9, tuple(Titre(f"titre {pays_}", s, f"https://{s}", "US") for s in sites))


def evenements_du_monde(*reponses):
    faits = [fait("US", 0.9, "a.com"), fait("CU", 0.8, "b.com"), fait("PA", 0.7, "c.com"), fait("UY", 0.6, "d.com"), fait("FR", 0.5, "e.com")]
    return tri.trier_monde(FausseIa(tri=reponses), faits, JOUR)


def test_seuls_les_faits_marquants_sont_gardes_au_score_de_leur_pays():
    evenements = evenements_du_monde(
        trie([1, 2], "frappes", "CU", importance=5), trie([3], "évacuation", "PA", reaction=True), trie([4], "boissons", "UY", importance=2), trie([5], "grève", "FR"),
    )
    assert [(e.nom, e.pays, e.score, e.pays_echo) for e in evenements] == [("frappes", "CU", 0.8, 9), ("grève", "FR", 0.5, 9)]
    assert {l.site for l in evenements[0].liens} == {"a.com", "b.com"} and all(e.monde for e in evenements)


def test_un_fait_grave_sur_place_n_est_pas_une_simple_reaction():
    [e] = evenements_du_monde(trie([4], "violences", "UY", importance=4, reaction=True))
    assert e.nom == "violences"


def test_un_pays_ne_prend_pas_toutes_les_places_soumises_a_l_ia():
    vus = []

    class Note(FausseIa):
        def demander(self, systeme, message, schema, images=()):
            vus.append(message)
            return {"evenements": []}

    tri.trier_monde(Note(), [fait("US", 0.9, "a.com")] * 9 + [fait("TD", 0.1, "b.com")], JOUR)
    assert vus[0].count("US États-Unis") == tri.PAR_PAYS and "TD Tchad" in vus[0]


def test_les_articles_connus_sont_lus_avant_toute_recherche():
    web = FauxWeb({}, {"https://a.fr/1": texte_long("a")})
    [article] = Presse(web).lire([], MAINTENANT, [Lien("https://a.fr/1", "T", "a.fr")])
    assert (article.site, article.titre) == ("a.fr", "T")


def test_la_presse_du_pays_passe_avant_les_autres():
    lien = lambda site: Lien(f"https://{site}/1", "T", site)
    web = FauxWeb(
        {("motín", "es"): flux("https://ailleurs.fr/1", "https://eltelegrafo.com.uy/1")},
        {f"https://{s}/1": texte_long(s) for s in ("lemonde.fr", "elpais.com.uy", "ailleurs.fr", "eltelegrafo.com.uy")},
    )
    lus = Presse(web).lire([("motín", "es", "UY"), ("mutinerie", "fr")], MAINTENANT, [lien("lemonde.fr"), lien("elpais.com.uy")], "UY")
    assert [a.url.split("/")[2] for a in lus] == ["elpais.com.uy", "eltelegrafo.com.uy", "lemonde.fr", "ailleurs.fr"]


def test_un_journal_est_reconnu_a_sa_liste_ou_a_son_adresse():
    assert articles.du_pays("https://www.khaama.com/a", "AF") and not articles.du_pays("https://www.khaama.com/a", "FR")
    assert articles.du_pays("https://petit-journal.co.uk/a", "GB") and not articles.du_pays("https://petit-journal.co.uk/a", "UA")


def test_un_fait_du_monde_cherche_d_abord_la_presse_et_les_mots_du_pays():
    titres = (Titre("émeute", "lemonde.fr", "https://lemonde.fr/1", "FR"), Titre("riot", "bbc.com", "https://bbc.com/1", "GB"), Titre("motín", "elpais.com.uy", "https://elpais.com.uy/1", "UY"))
    [e] = tri.trier_monde(FausseIa(tri=[trie([1], "mutinerie", "UY", mots_tapes=["motín"])]), [monde.Fait("UY", 0.5, 1, 9, titres)], JOUR)
    assert [l.site for l in e.liens] == ["elpais.com.uy", "lemonde.fr", "bbc.com"]
    assert e.requetes[0] == ("x", "en", "UY") and e.mots == ["motín"]


def test_le_gras_ne_sort_pas_de_l_article():
    ecrite = fiche("La **crue**", en_bref="Le **fleuve** monte.", article=["**a**", "b", "c"])
    lue = redaction.ecrire(
        FausseIa(fiches={"crue": ecrite}), Evenement("crue", pays="UY", monde=True),
        FaussePresse().lire([("x", "fr")], MAINTENANT), JOUR,
    )
    assert (lue["titre"], lue["en_bref"], lue["article"][0]) == ("La crue", "Le fleuve monte.", "**a**")


def journal_du_monde(client, sans=()):
    actus = [Evenement(n, [(n, "fr")], pays=p, monde=True, score=s) for n, p, s in (("crue", "UY", 0.3), ("frappes", "CU", 0.9), ("grève", "FR", 0.5), ("exil", "CU", 0.4))]
    return edition.preparer(client, FaussePresse(sans=sans), [*sujets_france(1), *actus], JOUR, MAINTENANT)


def test_le_monde_suit_le_score_avec_un_sujet_par_pays_france_comprise():
    e = journal_du_monde(FausseIa())
    assert [x.nom for x in e.monde()] == ["frappes", "grève", "crue"] and [x.nom for x in e.france()] == ["s0"]


def test_un_fait_illisible_ou_situe_ailleurs_laisse_sa_place_au_suivant_du_pays():
    e = journal_du_monde(FausseIa(fiches={"crue": fiche("crue", lieux=["AR"])}), sans=("frappes",))
    assert [x.nom for x in e.monde()] == ["grève", "exil"]
    assert {"nom": "crue", "volume": 0, "raison": "le fait se passe ailleurs"} in e.ecartes


def test_un_sujet_deja_dans_la_liste_france_n_est_pas_dans_le_monde():
    e = journal_du_monde(FausseIa(doublons=[[[1, 2]]]))
    assert [x.nom for x in e.france()] == ["s0"] and [x.nom for x in e.monde()] == ["grève", "exil", "crue"]


def test_la_consigne_dit_d_ou_vient_le_sujet():
    consignes = []

    class Note(FausseIa):
        def demander(self, systeme, message, schema, images=()):
            consignes.append(systeme + message)
            return super().demander(systeme, message, schema, images)

    lus = FaussePresse().lire([("x", "fr")], MAINTENANT)
    redaction.ecrire(Note(), Evenement("crue", pays="UY", monde=True), lus, JOUR)
    redaction.ecrire(Note(), Evenement("crue"), lus, JOUR)
    assert "Pays : UY" in consignes[0] and "mercredi 23 décembre 2026" in consignes[0] and "presse française" in consignes[1]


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
    film = Evenement("film", [("film", "fr")], pays="US", monde=True)
    e = edition.preparer(FausseIa(), FaussePresse(), [*sujets_france(1), film], JOUR, MAINTENANT)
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

    e, lus = Evenement("X"), FaussePresse().lire([("x", "fr")], MAINTENANT)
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
        ia_ = FausseIa({"s0": fiche("m", video=numero)}, logos=logos)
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


def test_une_fiche_qui_commente_ses_articles_est_reecrite_sans_etre_perdue():
    bavarde = fiche("X", pourquoi="Les articles ne disent pas pourquoi ce mot a été tapé.")
    e, lus = Evenement("X"), FaussePresse().lire([("x", "fr")], MAINTENANT)
    assert redaction.ecrire(FausseIa(fiches={"X": [bavarde, fiche("X")]}), e, lus, JOUR) == fiche("X")
    assert redaction.ecrire(FausseIa(fiches={"X": bavarde}), e, lus, JOUR) == bavarde


def test_la_presse_d_un_pays_est_demandee_a_bing():
    web = FauxWeb({}, {})
    Presse(web).chercher("terremoto", "es", MAINTENANT, "CO")
    q = parse_qs(urlsplit(web.demandes[0]).query)
    assert (q["mkt"], q["cc"], q["setlang"]) == (["es-CO"], ["CO"], ["es"])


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


def test_la_fiche_dit_ou_le_fait_se_passe():
    client = FausseIa(fiches={"tempête": fiche("t", lieux=["us", "UK", "US", "États-Unis", "", "CA", "MX"])})
    e = edition.preparer(client, FaussePresse(), [Evenement("tempête", [("tempête", "fr")], journaux=9)], JOUR, MAINTENANT)
    [f] = json.loads(edition.fichier_jour(e, JOUR, 70, MAINTENANT)[1])["fiches"]
    assert f["lieux"] == ["US", "GB", "CA"]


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
    e = edition.preparer(client, FaussePresse(), [Evenement("a", [("a", "fr")], journaux=90), Evenement("b", [("b", "fr")], journaux=9)], JOUR, MAINTENANT)
    assert [f["position"] for f in json.loads(edition.fichier_jour(e, JOUR, 70, MAINTENANT)[1])["fiches"]] == [londres, None]


def test_fichiers_pour_l_application():
    evenements = [Evenement("commun", journaux=5), Evenement("français", journaux=8, mots=["x"]), Evenement("crue", pays="UY", monde=True, score=0.5, pays_echo=7, mots=["inundación"])]
    e = edition.preparer(FausseIa(), FaussePresse(), [Evenement(**vars(x) | {"requetes": [(x.nom, "fr")]}) for x in evenements], JOUR, MAINTENANT)
    nom, contenu = edition.fichier_jour(e, JOUR, 150, MAINTENANT)
    lu = json.loads(contenu)
    assert nom.startswith("2026-12-23_journal-") and lu["pays_lus"] == 150
    francais_, commun = (lu["fiches"][i] for i in lu["france"])
    assert (francais_["titre"], francais_["journaux"], francais_["courbe_france"]) == ("français", 8, {"pays": "FR", "mots": ["x"]})
    assert (commun["titre"], commun["courbe_france"]) == ("commun", None)
    assert [(lu["fiches"][i]["titre"], lu["fiches"][i]["pays_echo"]) for i in lu["monde"]] == [("crue", 7)]
    [crue] = (lu["fiches"][i] for i in lu["monde"])
    assert (crue["courbe_france"], crue["courbe_monde"], commun["courbe_monde"]) == (None, {"pays": "UY", "mots": ["inundación"]}, None)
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

    def collecter_flux(jours):
        collectes.extend(jours)
        return {j: [Titre(f"sujet du {j}", "a.fr", "https://a.fr", "FR")] for j in jours}

    def lancer(jour_du_mois, panne=None, rates=None, choisis=()):
        def preparer(ia_, presse, sujets, jour, maintenant, youtube):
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
    monkeypatch.setattr(cli, "collecter_flux", collecter_flux)
    monkeypatch.setattr(cli, "classer", lambda jour, flux, echos: (flux, []))
    monkeypatch.setattr(cli, "trier_france", lambda _, flux, jour: [Evenement(t.texte, [(t.texte, "fr")], journaux=9) for t in flux])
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
    monkeypatch.setattr(cli, "classer", lambda jour, flux, echos: ([presse_france.Sujet(1, tuple(flux))], []))
    monkeypatch.setattr(cli, "trier_france", tri.trier_france)
    monkeypatch.setattr(cli.anthropic, "Anthropic", lambda **_: client)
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


def test_sans_temps_les_jours_restants_attendent(robot, monkeypatch):
    with pytest.raises(anthropic.APIStatusError):
        robot.lancer(25, SANS_CREDIT)
    monkeypatch.setattr(cli, "TEMPS_MAX", -1)
    assert robot.lancer(26) == []
    assert [j.day for j in robot.attente.jours()] == [25, 24]


def test_le_credit_epuise_est_reconnu():
    assert cli.credit_epuise(SANS_CREDIT) and not cli.credit_epuise(refus_ia(500, "panne")) and not cli.credit_epuise(ValueError())


def test_l_habitude_s_apprend_sans_ia_ni_depot(monkeypatch, tmp_path):
    monkeypatch.setattr(presse_mondiale, "collecter", lambda jour: [Titre("crue ici", f"{p}.com", "u", p, "TD") for p in ("TD", "US", "DE")])
    monkeypatch.setattr(cli, "Modele", lambda: faux_sens)
    veille = cli.jour_couvert(datetime.now(timezone.utc))
    jours = ";".join((veille - timedelta(i)).isoformat() for i in (7, 8, 9))
    cli.executer("habitude", ia.MODELE, False, tmp_path, jours=jours)
    assert monde.Echos(tmp_path / "donnees" / "echos").habitudes(veille)["TD"] == 2
