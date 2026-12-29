"""Fabrique les images du globe et de la carte de France, et la table des pays, embarquées dans l'application.

Sources, libres de droits : NASA (Blue Marble et Black Marble, par le service GIBS) et Natural Earth (frontières).
Depuis la racine du projet : uv run --with pillow --with numpy outils/images-terre.py DOSSIER_DE_TRAVAIL
"""
import json
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

GIBS = "https://gibs.earthdata.nasa.gov/wms/epsg4326/best/wms.cgi?SERVICE=WMS&REQUEST=GetMap&VERSION=1.1.1&SRS=EPSG:4326&FORMAT=image/jpeg&STYLES="
FRONTIERES = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/v5.1.2/geojson/ne_{}_admin_0_countries.geojson"
COUCHES = {"jour": "BlueMarble_ShadedRelief_Bathymetry", "nuit": "VIIRS_Black_Marble"}
MONDE = (-180, -90, 180, 90)
# Les mêmes bornes sont dans CadreFrance (Carte.kt).
FRANCE = (-9, 36, 13, 57)
TAILLE_FRANCE = (2600, 3607)  # largeur d'un degré à 46,5° N : 0,688 fois sa hauteur
RES = Path("android/app/src/main")


def telecharger(url: str, fichier: Path) -> Path:
    if not fichier.exists():
        with urllib.request.urlopen(url, timeout=120) as reponse:
            fichier.write_bytes(reponse.read())
    return fichier


def anneaux(geometrie: dict) -> list:
    polygones = [geometrie["coordinates"]] if geometrie["type"] == "Polygon" else geometrie["coordinates"]
    return [anneau for polygone in polygones for anneau in polygone]


def code(p: dict) -> str:
    return next((c for c in (p["ISO_A2"], p["ISO_A2_EH"]) if len(c) == 2 and c.isalpha()), "")


def calque(taille: tuple, bornes: tuple, pays: list, epaisseur: float, plein: bool = False) -> Image.Image:
    """Les contours (ou les surfaces) en blanc sur noir, dessinés deux fois plus grand pour des bords lisses."""
    l, h = taille[0] * 2, taille[1] * 2
    ouest, sud, est, nord = bornes
    image = Image.new("L", (l, h))
    dessin = ImageDraw.Draw(image)
    for p in pays:
        for anneau in anneaux(p["geometry"]):
            points = [((x - ouest) / (est - ouest) * l, (nord - y) / (nord - sud) * h) for x, y, *_ in anneau]
            if plein:
                dessin.polygon(points, fill=255)
            else:
                dessin.line(points, fill=255, width=round(epaisseur * 2), joint="curve")
    return image.resize(taille, Image.LANCZOS)


def poser(image: Image.Image, trait: Image.Image, couleur: tuple, force: float) -> Image.Image:
    return Image.composite(Image.new("RGB", image.size, couleur), image, trait.point(lambda v: round(v * force)))


def main() -> None:
    travail = Path(sys.argv[1])
    travail.mkdir(parents=True, exist_ok=True)
    demandes = [(GIBS + f"&LAYERS={c}&BBOX={','.join(map(str, b))}&WIDTH={l}&HEIGHT={h}", travail / f"{nom}-{moment}.jpg")
                for moment, c in COUCHES.items() for nom, b, l, h in (("terre", MONDE, 4096, 2048), ("france", FRANCE, 3600, 3436))]
    demandes += [(FRONTIERES.format(e), travail / f"pays{e}.geojson") for e in ("50m", "10m")]
    with ThreadPoolExecutor() as equipe:
        list(equipe.map(lambda d: telecharger(*d), demandes))
    images = RES / "res/drawable-nodpi"
    images.mkdir(exist_ok=True)

    monde = json.loads((travail / "pays50m.geojson").read_text("utf-8"))["features"]
    fins = json.loads((travail / "pays10m.geojson").read_text("utf-8"))["features"]
    traits = calque((4096, 2048), MONDE, monde, 1.2)
    traits_france = calque(TAILLE_FRANCE, FRANCE, fins, 2)
    france = [p for p in fins if p["properties"]["ADM0_A3"] == "FRA"]
    surface, contour = calque(TAILLE_FRANCE, FRANCE, france, 0, plein=True), calque(TAILLE_FRANCE, FRANCE, france, 5)
    lueur = contour.filter(ImageFilter.GaussianBlur(9))
    for moment in COUCHES:
        jour = moment == "jour"
        terre = Image.open(travail / f"terre-{moment}.jpg").convert("RGB")
        terre = terre.point(lambda v: round(255 * (v / 255) ** (0.85 if jour else 0.7)))
        poser(terre, traits, (255, 255, 255) if jour else (150, 175, 215), 0.45 if jour else 0.4).save(images / f"terre_{moment}.webp", quality=84, method=6)
        carte = Image.open(travail / f"france-{moment}.jpg").convert("RGB").resize(TAILLE_FRANCE, Image.LANCZOS)
        if jour:
            carte = carte.point(lambda v: round(255 * (v / 255) ** 0.75))
        voisins = carte.point(lambda v: round(v * 0.62))
        voisins = poser(voisins, traits_france, (200, 210, 225), 0.3)
        carte = Image.composite(carte, voisins, surface)
        clair = (255, 255, 255) if jour else (140, 185, 255)
        carte = poser(poser(carte, lueur, clair, 0.6), contour, clair, 0.9)
        carte.save(images / f"france_{moment}.webp", quality=82, method=6)

    # code -> [longitude, latitude du nom sur une carte, puis ouest, sud, est, nord]
    table = {}
    for p in sorted(fins, key=lambda p: p["properties"]["POP_EST"]):
        if c := code(p["properties"]):
            points = np.array([xy[:2] for a in anneaux(p["geometry"]) for xy in a])
            # Un pays à cheval sur le méridien 180 (États-Unis, Russie, Fidji) va au-delà de 180, sans faire le tour de la Terre.
            est = np.where(points[:, 0] < 0, points[:, 0] + 360, points[:, 0])
            if np.ptp(points[:, 0]) > 180 > np.ptp(est):
                points[:, 0] = est
            table[c] = [round(float(v), 2) for v in (p["properties"]["LABEL_X"], p["properties"]["LABEL_Y"], *points.min(0), *points.max(0))]
    (RES / "assets/pays.json").write_text(json.dumps(dict(sorted(table.items())), separators=(",", ":")) + "\n", "utf-8", newline="\n")
    print(len(table), "pays ;", {c: table.get(c) for c in ("FR", "US", "NO", "TW", "XK", "RU", "HK", "GF", "RE", "PS")})


main()
