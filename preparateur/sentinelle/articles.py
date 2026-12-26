"""Articles de presse sur un sujet : liens donnés par Bing Actualités, texte lu sur le site du journal.

Aucune recherche payante. Un site qui refuse les robots, par son robots.txt ou par sa réponse, est laissé de côté.
"""
from __future__ import annotations

import html
import http.client
import json
import logging
import re
import time
import urllib.error
import urllib.request
import urllib.robotparser
import xml.etree.ElementTree as ET
from collections.abc import Iterable, Iterator
from dataclasses import dataclass
from datetime import datetime, timedelta
from email.utils import parsedate_to_datetime
from threading import Lock
from urllib.parse import parse_qs, quote, urlencode, urljoin, urlsplit

AGENT = "Mozilla/5.0 (compatible; SentinellePreparateur/1.0)"
ARTICLES_MAX = 5
LIENS_MAX = 40  # liens essayés au plus pour un sujet
LONGUEUR_MIN = 700  # caractères ; en dessous, c'est un chapeau ou un article réservé aux abonnés
LONGUEUR_MAX = 6000  # caractères gardés par article
AGE_MAX = timedelta(days=3)
AVANCE_MAX = timedelta(hours=1)  # un journal rattrapé ne lit pas les articles parus bien après
DELAI = 12  # secondes
TAILLE_MAX = 3_000_000  # octets
IMAGE_MIN = 10_000  # octets ; en dessous, c'est une vignette ou un logo
VIDEOS_PAR_ARTICLE = 4
ATTENTES_COMMONS = (5, 10, 20)  # secondes ; Wikimedia Commons refuse souvent une recherche, puis l'accepte
LARGEUR_MIN = 1000  # pixels, pour une illustration

journal = logging.getLogger(__name__)


@dataclass(frozen=True)
class Lien:
    url: str
    titre: str
    site: str


@dataclass(frozen=True)
class Article:
    url: str
    titre: str
    site: str
    texte: str
    image: str = ""  # la photo que le journal destine aux partages
    videos: tuple[str, ...] = ()  # numéros YouTube


def en_ascii(url: str) -> str:
    """L'adresse avec ses lettres accentuées codées, comme le demande le réseau ; ce qui est déjà codé reste tel quel."""
    return quote(url, safe="%/:=&?~#+!$,;'@()*[]|")


def telecharger(url: str) -> str:
    requete = urllib.request.Request(en_ascii(url), headers={"User-Agent": AGENT, "Accept-Language": "fr,en;q=0.7"})
    with urllib.request.urlopen(requete, timeout=DELAI) as reponse:
        contenu = reponse.read(TAILLE_MAX)
        codage = reponse.headers.get_content_charset() or "utf-8"
    try:
        return contenu.decode(codage, "replace")
    except LookupError:
        return contenu.decode("utf-8", "replace")


def est_une_photo(url: str) -> bool:
    """Vrai si l'adresse donne bien une image, ni minuscule ni trop lourde pour un téléphone."""
    requete = urllib.request.Request(en_ascii(url), headers={"User-Agent": AGENT, "Accept": "image/*"})
    with urllib.request.urlopen(requete, timeout=DELAI) as reponse:
        genre = reponse.headers.get_content_type()
        return genre.startswith("image/") and "svg" not in genre and IMAGE_MIN <= len(reponse.read(TAILLE_MAX + 1)) <= TAILLE_MAX


def _hote(url: str) -> str:
    try:
        parties = urlsplit(url)
        hote = (parties.hostname or "").lower()
    except ValueError:
        return ""
    # Un vrai nom de domaine : ni adresse IP, ni machine locale.
    return hote if parties.scheme in ("http", "https") and re.search(r"\.[a-z]{2,}$", hote) else ""


class Presse:
    """Recherche et lecture. `lire` donne le contenu d'une adresse ; `OSError` en cas d'échec."""

    def __init__(self, lire=telecharger, est_une_photo=est_une_photo, attendre=time.sleep) -> None:
        self._attendre = attendre
        self._lire = lire
        self._est_une_photo = est_une_photo
        self._regles: dict[str, urllib.robotparser.RobotFileParser] = {}
        self._verrou = Lock()

    def chercher(self, requete: str, langue: str, maintenant: datetime, pays: str = "") -> list[Lien]:
        """Liens récents pour cette recherche, dans l'ordre de Bing ; dans la presse de `pays` s'il est donné."""
        parametres = {"q": requete, "format": "rss", "setlang": langue, "mkt": f"{langue}-{pays}" if pays else _MARCHES.get(langue, "en-US")}
        if pays:
            parametres["cc"] = pays
        try:
            racine = ET.fromstring(self._lire(f"https://www.bing.com/news/search?{urlencode(parametres)}"))
        except (OSError, http.client.HTTPException, ET.ParseError) as e:
            journal.warning("Recherche « %s » impossible (%s).", requete, type(e).__name__)
            return []
        liens = []
        for item in racine.iter("item"):
            url = _adresse_directe(item.findtext("link") or "")
            if _hote(url) and _recent(item.findtext("pubDate"), maintenant):
                site = item.findtext("{*}Source") or _hote(url).removeprefix("www.")
                liens.append(Lien(url, html.unescape(item.findtext("title") or "").strip(), site.strip()))
        return liens

    def lire(self, recherches: Iterable[tuple[str, ...]], maintenant: datetime) -> list[Article]:
        """Articles lisibles, de sites différents. Une recherche : (mots, langue) ou (mots, langue, pays). On continue de recherche en recherche tant qu'il en manque."""
        articles: list[Article] = []
        for lien in self._liens(recherches, maintenant):
            article = self._article(lien)
            if article is not None and all(a.site != article.site and a.texte[:300] != article.texte[:300] for a in articles):
                articles.append(article)
                if len(articles) == ARTICLES_MAX:
                    break
        return articles

    def photo(self, articles: Iterable[Article]) -> dict | None:
        """La première photo qui s'affiche vraiment, avec le journal d'où elle vient."""
        for a in articles:
            try:
                if a.image and self._permis(a.image) and self._est_une_photo(a.image):
                    return {"url": en_ascii(a.image), "site": a.site}
            except (OSError, http.client.HTTPException, ValueError):
                continue
        return None

    def illustration(self, theme: str) -> dict | None:
        """Une photo libre de Wikimedia Commons sur ce thème, avec son auteur et sa licence."""
        parametres = {
            "action": "query", "format": "json", "generator": "search", "gsrsearch": f"{theme} filetype:bitmap", "gsrnamespace": 6, "gsrlimit": 20,
            "prop": "imageinfo", "iiprop": "url|size|mime|extmetadata", "iiurlwidth": 1280, "iiextmetadatafilter": "Artist|LicenseShortName",
        }
        for attente in (*ATTENTES_COMMONS, None):
            try:
                reponse = json.loads(self._lire(f"https://commons.wikimedia.org/w/api.php?{urlencode(parametres)}"))
                if "error" not in reponse:
                    pages = sorted(reponse.get("query", {}).get("pages", {}).values(), key=lambda p: p["index"])
                    return next(filter(None, map(self._libre, pages)), None)
            except (OSError, http.client.HTTPException, ValueError, LookupError, TypeError, AttributeError) as e:
                journal.warning("Illustration « %s » : %s.", theme, type(e).__name__)
            if attente is not None:
                self._attendre(attente)
        return None

    def _libre(self, page: dict) -> dict | None:
        info = page["imageinfo"][0]
        if info["mime"] not in ("image/jpeg", "image/png", "image/webp") or info["width"] < max(LARGEUR_MIN, info["height"]):
            return None
        url = (info.get("thumburl") or info["url"]).split("?")[0]
        try:
            if not self._est_une_photo(url):
                return None
        except (OSError, http.client.HTTPException, ValueError):
            return None
        auteur, licence = (
            " ".join(html.unescape(_BALISE.sub("", info["extmetadata"].get(champ, {}).get("value", ""))).split())[:60] for champ in ("Artist", "LicenseShortName")
        )
        return {"url": en_ascii(url), "site": ", ".join(filter(None, (auteur, "Wikimedia Commons", licence)))}

    def _liens(self, recherches, maintenant) -> Iterator[Lien]:
        vus: set[str] = set()
        for requete, langue, *pays in dict.fromkeys(recherches):
            for lien in self.chercher(requete, langue, maintenant, *pays):
                if lien.url in vus:
                    continue
                if len(vus) == LIENS_MAX:
                    return
                vus.add(lien.url)
                yield lien

    def _article(self, lien: Lien) -> Article | None:
        try:
            if not self._permis(lien.url):
                return None
            page = self._lire(lien.url)
            texte = extraire_texte(page)
        except (OSError, http.client.HTTPException, ValueError):
            return None
        if len(texte) < LONGUEUR_MIN:
            return None
        return Article(lien.url, lien.titre, lien.site, texte[:LONGUEUR_MAX], extraire_image(page, lien.url), extraire_videos(page))

    def _permis(self, url: str) -> bool:
        hote = _hote(url)
        with self._verrou:
            regles = self._regles.get(hote)
        if regles is None:
            regles = urllib.robotparser.RobotFileParser()
            try:
                regles.parse(self._lire(f"https://{hote}/robots.txt").splitlines())
            except urllib.error.HTTPError as e:
                regles.disallow_all = e.code in (401, 403)
                regles.allow_all = not regles.disallow_all
            except (OSError, http.client.HTTPException, ValueError):
                regles.disallow_all = True
            with self._verrou:
                self._regles[hote] = regles
        return regles.can_fetch(AGENT, url)


_MARCHES = {
    "fr": "fr-FR", "en": "en-US", "es": "es-ES", "pt": "pt-BR", "de": "de-DE", "it": "it-IT", "ja": "ja-JP", "ar": "ar-SA",
    "tr": "tr-TR", "ru": "ru-RU", "pl": "pl-PL", "nl": "nl-NL", "ko": "ko-KR", "id": "id-ID", "hi": "hi-IN", "sv": "sv-SE",
}


def _adresse_directe(lien: str) -> str:
    """Bing passe par une adresse intermédiaire qui contient celle du journal."""
    try:
        parties = urlsplit(lien)
        if (parties.hostname or "").endswith("bing.com"):
            return parse_qs(parties.query).get("url", [""])[0]
    except ValueError:
        return ""
    return lien


def _recent(date: str | None, maintenant: datetime) -> bool:
    try:
        return -AVANCE_MAX <= maintenant - parsedate_to_datetime(date or "") <= AGE_MAX
    except (ValueError, TypeError):
        return False


_INUTILE = re.compile(r"<(script|style|aside|footer|nav|form|figure|noscript)\b.*?</\1\s*>|<!--.*?-->", re.DOTALL | re.IGNORECASE)
_CORPS = re.compile(r"<article\b.*?</article\s*>", re.DOTALL | re.IGNORECASE)
_PARAGRAPHE = re.compile(r"<p\b[^>]*>(.*?)</p\s*>", re.DOTALL | re.IGNORECASE)
_BALISE = re.compile(r"<[^>]+>")


def extraire_texte(page: str) -> str:
    """Paragraphes de l'article ; ceux de toute la page si le journal ne délimite pas l'article."""
    propre = _INUTILE.sub(" ", page)
    corps = max(_CORPS.findall(propre), key=len, default="")
    texte = _paragraphes(corps)
    return texte if len(texte) >= LONGUEUR_MIN else _paragraphes(propre)


_META = re.compile(r"<meta\b[^>]*>", re.IGNORECASE)
_META_IMAGE = re.compile(r"""\b(?:property|name)\s*=\s*["']?(?:og:image(?::secure_url)?|twitter:image(?::src)?)(?=["'\s/>])""", re.IGNORECASE)
_CONTENU = re.compile(r"""\bcontent\s*=\s*(?:"([^"]*)"|'([^']*)')""", re.IGNORECASE)
_SANS_PHOTO = re.compile(r"logo|placeholder|default|no-?image|\.svg$", re.IGNORECASE)


def extraire_image(page: str, url: str) -> str:
    """La photo de partage de l'article, en https ; vide si le journal n'en donne pas ou montre son logo."""
    for balise in _META.findall(page):
        contenu = _CONTENU.search(balise) if _META_IMAGE.search(balise) else None
        if contenu is None:
            continue
        try:
            adresse = urljoin(url, html.unescape(contenu[1] or contenu[2] or "").strip()).replace("http://", "https://", 1)
            fichier = urlsplit(adresse).path.rsplit("/", 1)[-1]
        except ValueError:
            continue
        if adresse != url and _hote(adresse) and not _SANS_PHOTO.search(fichier):
            return adresse.replace(" ", "%20")
    return ""


_VIDEO = re.compile(r"(?:youtube(?:-nocookie)?\.com/(?:embed/|shorts/|watch\?v=)|youtu\.be/|i\.ytimg\.com/vi/)([\w-]{11})(?![\w-])")


def extraire_videos(page: str) -> tuple[str, ...]:
    """Numéros des vidéos YouTube, d'abord celles placées dans l'article."""
    page = page.replace("\\/", "/")
    corps = max(_CORPS.findall(page), key=len, default="")
    return tuple(dict.fromkeys(_VIDEO.findall(corps + "\n" + page)))[:VIDEOS_PAR_ARTICLE]


def _paragraphes(source: str) -> str:
    lignes = (" ".join(html.unescape(_BALISE.sub("", p)).split()) for p in _PARAGRAPHE.findall(source))
    return "\n".join(dict.fromkeys(ligne for ligne in lignes if len(ligne) > 60))
