"""Fabrique les images du globe et la table des pays, embarquées dans l'application.

Sources, libres de droits : NASA (Blue Marble et Black Marble, par le service GIBS) et Natural Earth (frontières).
Depuis la racine du projet : uv run --with pillow --with numpy outils/images-terre.py DOSSIER_DE_TRAVAIL
"""
import io
import json
import struct
import sys
import time
import urllib.request
from concurrent.futures import ProcessPoolExecutor, ThreadPoolExecutor
from functools import cache
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

GIBS = "https://gibs.earthdata.nasa.gov/wms/epsg4326/best/wms.cgi?SERVICE=WMS&REQUEST=GetMap&VERSION=1.1.1&SRS=EPSG:4326&FORMAT=image/jpeg&STYLES="
FRONTIERES = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/v5.1.2/geojson/ne_{}_admin_0_countries.geojson"
COUCHES = {"jour": "BlueMarble_ShadedRelief_Bathymetry", "nuit": "VIIRS_Black_Marble"}
TRAITS = {"jour": ((255, 255, 255), 0.45), "nuit": ((150, 175, 215), 0.4)}  # couleur et force des frontières
MONDE = (-180, -90, 180, 90)
BLOC, COTE_BLOC = 45, 4096  # degrés et pixels d'une image demandée à la NASA
TUILE = 512  # pixels, plus un de chaque côté pour que les tuiles se raccordent
NIVEAUX = (2, 4, 8)  # tuiles par côté de bloc : 22,5°, 11,25° et 5,6° par tuile
# Les mêmes bornes sont dans CADRE (Globe.kt).
FRANCE = (-9, 36, 13, 57)
TAILLE_FRANCE = (1300, 1804)
RES = Path("android/app/src/main")


def telecharger(url: str, fichier: Path) -> None:
    for essai in range(4):
        if fichier.exists():
            return
        try:
            with urllib.request.urlopen(url, timeout=120) as reponse:
                contenu = reponse.read()
            if fichier.suffix == ".jpg" and contenu[-2:] != b"\xff\xd9":
                raise OSError("image incomplète")
            fichier.write_bytes(contenu)
        except OSError as e:
            print(fichier.name, e)
            time.sleep(3 * (essai + 1))
    if not fichier.exists():
        raise SystemExit(f"Impossible de télécharger {fichier.name}.")


def anneaux(geometrie: dict) -> list:
    polygones = [geometrie["coordinates"]] if geometrie["type"] == "Polygon" else geometrie["coordinates"]
    return [np.array([xy[:2] for xy in anneau]) for polygone in polygones for anneau in polygone]


@cache
def pays(fichier: Path) -> list:
    """(code ADM0, contours) de chaque pays."""
    return [(p["properties"]["ADM0_A3"], anneaux(p["geometry"])) for p in json.loads(fichier.read_text("utf-8"))["features"]]


def code(p: dict) -> str:
    return next((c for c in (p["ISO_A2"], p["ISO_A2_EH"]) if len(c) == 2 and c.isalpha()), "")


def calque(taille: tuple, bornes: tuple, contours: list, epaisseur: float, plein: bool = False) -> Image.Image:
    """Les contours (ou les surfaces) en blanc sur noir, dessinés deux fois plus grand pour des bords lisses."""
    l, h = taille[0] * 2, taille[1] * 2
    ouest, sud, est, nord = bornes
    image = Image.new("L", (l, h))
    dessin = ImageDraw.Draw(image)
    for a in contours:
        (x0, y0), (x1, y1) = a.min(0), a.max(0)
        if x1 < ouest or x0 > est or y1 < sud or y0 > nord:
            continue
        points = list(map(tuple, (a - (ouest, nord)) * (l / (est - ouest), -h / (nord - sud))))
        if plein:
            dessin.polygon(points, fill=255)
        else:
            dessin.line(points, fill=255, width=round(epaisseur * 2), joint="curve")
    return image.resize(taille, Image.LANCZOS)


def embellir(image: Image.Image, moment: str, traits: Image.Image) -> Image.Image:
    image = image.point(lambda v: round(255 * (v / 255) ** (0.85 if moment == "jour" else 0.7)))
    couleur, force = TRAITS[moment]
    return Image.composite(Image.new("RGB", image.size, couleur), image, traits.point(lambda v: round(v * force)))


def webp(image: Image.Image, qualite: int) -> bytes:
    sortie = io.BytesIO()
    image.save(sortie, "WEBP", quality=qualite, method=4)
    return sortie.getvalue()


def decouper(travail: Path, moment: str, i: int, j: int) -> dict:
    """Les tuiles d'un bloc : {(niveau, ligne, colonne): image}."""
    source = Image.open(travail / f"bloc-{moment}-{i}-{j}.jpg").convert("RGB")
    ouest, nord = -180 + BLOC * i, 90 - BLOC * j
    contours = [a for _, c in pays(travail / "pays10m.geojson") for a in c]
    tuiles = {}
    for niveau, n in enumerate(NIVEAUX):
        cote = n * TUILE
        traits = calque((cote, cote), (ouest, nord - BLOC, ouest + BLOC, nord), contours, 1 + niveau * 0.3)
        image = embellir(source.resize((cote, cote), Image.LANCZOS), moment, traits)
        large = Image.fromarray(np.pad(np.asarray(image), ((1, 1), (1, 1), (0, 0)), "edge"))
        for y in range(n):
            for x in range(n):
                coin = (x * TUILE, y * TUILE)
                tuiles[niveau, j * n + y, i * n + x] = webp(large.crop((*coin, coin[0] + TUILE + 2, coin[1] + TUILE + 2)), 74)
    return tuiles


def main() -> None:
    travail = Path(sys.argv[1])
    travail.mkdir(parents=True, exist_ok=True)
    blocs = [(m, i, j) for m in COUCHES for j in range(180 // BLOC) for i in range(360 // BLOC)]

    def demande(moment: str, bornes: tuple, l: int, h: int) -> str:
        return GIBS + f"&LAYERS={COUCHES[moment]}&BBOX={','.join(map(str, bornes))}&WIDTH={l}&HEIGHT={h}"

    demandes = [(demande(m, MONDE, 4096, 2048), travail / f"terre-{m}.jpg") for m in COUCHES]
    for m, i, j in blocs:
        ouest, nord = -180 + BLOC * i, 90 - BLOC * j
        demandes.append((demande(m, (ouest, nord - BLOC, ouest + BLOC, nord), COTE_BLOC, COTE_BLOC), travail / f"bloc-{m}-{i}-{j}.jpg"))
    demandes += [(FRONTIERES.format(e), travail / f"pays{e}.geojson") for e in ("50m", "10m")]
    with ThreadPoolExecutor(6) as equipe:
        list(equipe.map(lambda d: telecharger(*d), demandes))
    images, assets = RES / "res/drawable-nodpi", RES / "assets"
    images.mkdir(exist_ok=True)

    # Le globe vu de loin : une seule image.
    traits = calque((4096, 2048), MONDE, [a for _, c in pays(travail / "pays50m.geojson") for a in c], 1.2)
    for m in COUCHES:
        embellir(Image.open(travail / f"terre-{m}.jpg").convert("RGB"), m, traits).save(images / f"terre_{m}.webp", quality=84, method=6)

    # De près : des tuiles. Un fichier par moment : la place de chaque tuile (entiers de 4 octets), puis les tuiles.
    with ProcessPoolExecutor(6) as equipe:
        resultats = list(equipe.map(decouper, [travail] * len(blocs), *zip(*blocs)))
    for m in COUCHES:
        tuiles = {}
        for (moment, _, _), r in zip(blocs, resultats):
            if moment == m:
                tuiles |= r
        suite = [tuiles[cle] for cle in sorted(tuiles)]  # par niveau, ligne, colonne
        places = np.cumsum([4 * (len(suite) + 1), *map(len, suite)])
        (assets / f"terre_{m}.tuiles").write_bytes(struct.pack(f">{len(places)}i", *places) + b"".join(suite))
        print(m, len(suite), "tuiles,", round(places[-1] / 1e6, 1), "Mo")

    # La France, mise en valeur : rouge = son territoire, vert = son contour.
    france = [a for c, contours in pays(travail / "pays10m.geojson") if c == "FRA" for a in contours]
    contour = calque(TAILLE_FRANCE, FRANCE, france, 2.2)
    lueur = contour.filter(ImageFilter.GaussianBlur(4)).point(lambda v: round(v * 0.7))
    trait = Image.fromarray(np.maximum(np.asarray(contour), np.asarray(lueur)))
    Image.merge("RGB", (calque(TAILLE_FRANCE, FRANCE, france, 0, plein=True), trait, Image.new("L", TAILLE_FRANCE))).save(images / "france.webp", quality=90, method=6)

    # code -> [longitude, latitude du nom sur une carte, puis ouest, sud, est, nord]
    table = {}
    for p in sorted(json.loads((travail / "pays10m.geojson").read_text("utf-8"))["features"], key=lambda p: p["properties"]["POP_EST"]):
        if c := code(p["properties"]):
            points = np.concatenate(anneaux(p["geometry"]))
            # Un pays à cheval sur le méridien 180 (États-Unis, Russie, Fidji) va au-delà de 180, sans faire le tour de la Terre.
            est = np.where(points[:, 0] < 0, points[:, 0] + 360, points[:, 0])
            if np.ptp(points[:, 0]) > 180 > np.ptp(est):
                points[:, 0] = est
            table[c] = [round(float(v), 2) for v in (p["properties"]["LABEL_X"], p["properties"]["LABEL_Y"], *points.min(0), *points.max(0))]
    (assets / "pays.json").write_text(json.dumps(dict(sorted(table.items())), separators=(",", ":")) + "\n", "utf-8", newline="\n")
    print(len(table), "pays")


if __name__ == "__main__":
    main()
