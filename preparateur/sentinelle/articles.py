"""Articles de presse sur un sujet : liens donnés par Bing Actualités, texte lu sur le site du journal.

Aucune recherche payante. Un site qui refuse les robots, par son robots.txt ou par sa réponse, est laissé de côté.
"""
from __future__ import annotations

import html
import http.client
import json
import logging
import re
import urllib.error
import urllib.request
import urllib.robotparser
import xml.etree.ElementTree as ET
from collections.abc import Iterable, Iterator
from dataclasses import dataclass
from datetime import datetime, timedelta
from email.utils import parsedate_to_datetime
from threading import Lock
from urllib.parse import parse_qs, urlencode, urljoin, urlsplit

AGENT = "Mozilla/5.0 (compatible; SentinellePreparateur/1.0)"
ARTICLES_MAX = 5
LIENS_MAX = 40  # liens essayés au plus pour un sujet
LONGUEUR_MIN = 700  # caractères ; en dessous, c'est un chapeau ou un article réservé aux abonnés
LONGUEUR_MAX = 6000  # caractères gardés par article
AGE_MAX = timedelta(days=3)
DELAI = 12  # secondes
TAILLE_MAX = 3_000_000  # octets
IMAGE_MIN = 10_000  # octets ; en dessous, c'est une vignette ou un logo
VIDEOS_PAR_ARTICLE = 4
VIDEOS_MAX = 8  # vidéos proposées à l'IA pour un sujet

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
    videos: tuple[str, ...] = ()


@dataclass(frozen=True)
class Video:
    url: str
    titre: str
    auteur: str
    site: str
    vignette: str


def telecharger(url: str) -> str:
    requete = urllib.request.Request(url, headers={"User-Agent": AGENT, "Accept-Language": "fr,en;q=0.7"})
    with urllib.request.urlopen(requete, timeout=DELAI) as reponse:
        contenu = reponse.read(TAILLE_MAX)
        codage = reponse.headers.get_content_charset() or "utf-8"
    try:
        return contenu.decode(codage, "replace")
    except LookupError:
        return contenu.decode("utf-8", "replace")


def est_une_photo(url: str) -> bool:
    """Vrai si l'adresse donne bien une image, ni minuscule ni trop lourde pour un téléphone."""
    requete = urllib.request.Request(url, headers={"User-Agent": AGENT, "Accept": "image/*"})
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

    def __init__(self, lire=telecharger, est_une_photo=est_une_photo) -> None:
        self._lire = lire
        self._est_une_photo = est_une_photo
        self._regles: dict[str, urllib.robotparser.RobotFileParser] = {}
        self._verrou = Lock()

    def chercher(self, requete: str, langue: str, maintenant: datetime) -> list[Lien]:
        """Liens récents pour cette recherche, dans l'ordre de Bing."""
        parametres = {"q": requete, "format": "rss", "setlang": langue, "mkt": _MARCHES.get(langue, "en-US")}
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

    def lire(self, recherches: Iterable[tuple[str, str]], maintenant: datetime) -> list[Article]:
        """Articles lisibles, de sites différents : on continue de recherche en recherche tant qu'il en manque."""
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
                    return {"url": a.image, "site": a.site}
            except (OSError, http.client.HTTPException, ValueError):
                continue
        return None

    def videos(self, articles: Iterable[Article]) -> list[Video]:
        """Les vidéos trouvées dans les articles et toujours en ligne, avec leur titre."""
        adresses = list(dict.fromkeys(v for a in articles for v in a.videos))[:VIDEOS_MAX]
        return [v for v in map(self._video, adresses) if v is not None]

    def _video(self, url: str) -> Video | None:
        site, service = _SERVICES[_hote(url)]
        try:
            infos = json.loads(self._lire(f"{service}?{urlencode({'format': 'json', 'url': url})}"))
            titre, vignette = infos["title"].strip(), infos["thumbnail_url"]
        except (OSError, http.client.HTTPException, ValueError, KeyError, TypeError, AttributeError):
            return None
        if not titre or not _hote(vignette):
            return None
        return Video(url, titre, str(infos.get("author_name") or ""), site, vignette.replace("http://", "https://", 1))

    def _liens(self, recherches, maintenant) -> Iterator[Lien]:
        vus: set[str] = set()
        for requete, langue in dict.fromkeys(recherches):
            for lien in self.chercher(requete, langue, maintenant):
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
        return maintenant - parsedate_to_datetime(date or "") <= AGE_MAX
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


_SERVICES = {
    "www.youtube.com": ("YouTube", "https://www.youtube.com/oembed"),
    "www.dailymotion.com": ("Dailymotion", "https://www.dailymotion.com/services/oembed"),
}
_VIDEO = re.compile(
    r"(?:youtube(?:-nocookie)?\.com/(?:embed/|shorts/|watch\?v=)|youtu\.be/|i\.ytimg\.com/vi/)(?P<youtube>[\w-]{11})(?![\w-])"
    r"|dailymotion\.com/(?:embed/)?video/(?P<dailymotion>x[a-z0-9]+)"
)


def extraire_videos(page: str) -> tuple[str, ...]:
    """Adresses des vidéos YouTube et Dailymotion, d'abord celles placées dans l'article."""
    page = page.replace("\\/", "/")
    corps = max(_CORPS.findall(page), key=len, default="")
    adresses = (
        f"https://www.youtube.com/watch?v={m['youtube']}" if m["youtube"] else f"https://www.dailymotion.com/video/{m['dailymotion']}"
        for m in _VIDEO.finditer(corps + "\n" + page)
    )
    return tuple(dict.fromkeys(adresses))[:VIDEOS_PAR_ARTICLE]


def _paragraphes(source: str) -> str:
    lignes = (" ".join(html.unescape(_BALISE.sub("", p)).split()) for p in _PARAGRAPHE.findall(source))
    return "\n".join(dict.fromkeys(ligne for ligne in lignes if len(ligne) > 60))
