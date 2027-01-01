"""Fabrique `assets/traces.json` : le contour de tous les territoires français et les câbles sous-marins.

Sources : Natural Earth (libre de droits) pour les contours ; © les contributeurs d'OpenStreetMap (licence ODbL) pour les câbles
dont le tracé y est relevé. Les autres grandes liaisons (`LIAISONS`) relient leurs vraies villes d'atterrissage, par un chemin en mer
calculé ici : il est vraisemblable, pas exact.
Depuis la racine du projet : uv run --with shapely --with numpy --with pillow outils/traces.py DOSSIER_DE_TRAVAIL
"""
import heapq
import json
import math
import sys
import urllib.parse
import urllib.request
from concurrent.futures import ProcessPoolExecutor
from functools import cache
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter
from shapely.geometry import LineString, box, shape

FRONTIERES = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/v5.1.2/geojson/ne_10m_admin_0_countries.geojson"
OSM = "https://overpass-api.de/api/interpreter?data=" + urllib.parse.quote('[out:json][timeout:50];way["communication"="line"]["submarine"="yes"];out tags geom;')
SORTIE = Path("android/app/src/main/assets/traces.json")
ADELIE = box(136, -90, 142, -60)
FINESSE = 0.01  # degrés perdus au plus sur un contour
VOISINS = 1.0  # degrés : des îles plus proches que cela grossissent ensemble quand la vue s'éloigne
PAS = 2.0  # degrés entre deux points au plus, pour suivre la courbure de la Terre
LONGUEUR_MIN = 1.0  # degrés ; un câble plus court ne se voit pas
CASES = 3  # par degré, pour chercher un chemin en mer

VILLES = {
    "Marseille": (5.3, 43.2), "Lannion": (-3.6, 48.9), "Bude": (-4.7, 50.8), "Lisbonne": (-9.5, 38.6), "Bilbao": (-3.1, 43.5), "Gênes": (8.9, 44.2), "Palerme": (13.4, 38.3),
    "Bizerte": (9.9, 37.5), "Alger": (3.1, 37.0), "Athènes": (23.6, 37.6), "Chania": (24.0, 35.7), "Limassol": (33.0, 34.5), "Tel-Aviv": (34.6, 32.1), "Istanbul": (28.9, 40.8),
    "Alexandrie": (29.8, 31.4), "Port-Saïd": (32.4, 31.5), "Suez": (32.6, 29.7), "Djeddah": (38.9, 21.5), "Port-Soudan": (37.5, 19.6), "Djibouti": (43.4, 11.7),
    "Mascate": (58.8, 23.7), "Fujaïrah": (56.6, 25.2), "Doha": (51.8, 25.4), "Koweït": (48.3, 29.3), "Karachi": (66.9, 24.6), "Mumbai": (72.6, 18.9), "Chennai": (80.5, 13.0),
    "Colombo": (79.7, 6.9), "Cox's Bazar": (91.8, 21.3), "Rangoun": (95.8, 15.8), "Penang": (100.1, 5.5), "Singapour": (104.1, 1.2), "Jakarta": (106.8, -5.9), "Songkhla": (100.8, 7.3),
    "Vung Tau": (107.2, 10.1), "Da Nang": (108.4, 16.2), "Hong Kong": (114.3, 22.1), "Manille": (119.9, 14.5), "Batangas": (120.5, 13.6), "Taïwan": (121.9, 25.0), "Shanghai": (122.1, 30.9),
    "Busan": (129.2, 35.1), "Tokyo": (140.1, 34.8), "Shima": (137.0, 34.1), "Guam": (144.6, 13.4), "Hawaii": (-158.3, 21.3), "Los Angeles": (-118.7, 33.8), "San Luis Obispo": (-121.0, 35.1),
    "Hillsboro": (-124.1, 45.4), "Vancouver": (-125.3, 48.5), "Sydney": (151.5, -33.9), "Perth": (115.5, -32.0), "Darwin": (130.6, -12.2), "Auckland": (174.6, -36.9), "Whangarei": (174.7, -35.9),
    "Suva": (178.4, -18.3), "Nouméa": (166.3, -22.5), "Port-Vila": (168.1, -17.8), "Honiara": (159.9, -9.3), "Port Moresby": (147.1, -9.7), "Tahiti": (-149.7, -17.4), "Samoa": (-171.8, -13.7),
    "Wallis": (-176.3, -13.4), "Rangiroa": (-147.7, -14.8), "Nuku Hiva": (-140.2, -9.0), "Kiritimati": (-157.6, 1.8),
    "Miami": (-79.9, 26.0), "Virginia Beach": (-75.7, 36.8), "New York": (-73.5, 40.4), "Boston": (-70.3, 42.5), "Halifax": (-63.4, 44.5), "Bermudes": (-64.6, 32.2), "Porto Rico": (-66.1, 18.6),
    "Sainte-Croix": (-64.9, 17.6), "Guadeloupe": (-61.8, 16.1), "Martinique": (-61.2, 14.5), "Trinité": (-61.7, 10.8), "Cayenne": (-52.1, 5.1), "Fortaleza": (-38.4, -3.6), "Recife": (-34.7, -8.1),
    "Salvador": (-38.3, -13.1), "Rio": (-43.1, -23.1), "Santos": (-46.3, -24.2), "Las Toninas": (-56.5, -36.5), "Maldonado": (-54.9, -35.1), "Cancún": (-86.6, 21.1), "Carthagène": (-75.7, 10.5),
    "Colón": (-79.9, 9.5), "Panama": (-79.5, 8.7), "Buenaventura": (-77.5, 3.9), "Salinas": (-81.1, -2.2), "Lurín": (-77.1, -12.3), "Arica": (-70.5, -18.5), "Valparaíso": (-71.8, -33.0),
    "Puerto Montt": (-74.3, -41.8), "Punta Arenas": (-75.5, -52.6), "Mazatlán": (-106.7, 23.1), "Curaçao": (-69.1, 12.0), "La Guaira": (-67.0, 10.8),
    "Casablanca": (-7.8, 33.7), "Tenerife": (-16.2, 28.3), "Nouakchott": (-16.3, 18.1), "Dakar": (-17.7, 14.7), "Praia": (-23.5, 14.8), "Conakry": (-14.0, 9.4), "Abidjan": (-4.0, 5.1), "Accra": (-0.2, 5.4),
    "Lagos": (3.4, 6.2), "Douala": (9.3, 3.5), "Libreville": (9.1, 0.4), "Pointe-Noire": (11.6, -4.9), "Luanda": (13.0, -8.9), "Swakopmund": (14.3, -22.8), "Le Cap": (18.1, -33.8),
    "Sainte-Hélène": (-5.8, -15.9), "Port Elizabeth": (25.9, -34.1), "Durban": (31.2, -30.0), "Maputo": (33.0, -26.0), "Nacala": (41.0, -14.6), "Dar es Salaam": (39.6, -6.8), "Mombasa": (39.9, -4.2),
    "Mogadiscio": (45.6, 1.9), "Toliara": (43.4, -23.5), "Toamasina": (49.7, -18.1), "Mayotte": (45.4, -12.8), "Moroni": (43.1, -11.7), "La Réunion": (55.1, -20.9), "Maurice": (57.4, -20.4), "Seychelles": (55.6, -4.6),
    "Islande": (-20.4, 63.3), "Féroé": (-6.6, 61.8), "Nuuk": (-52.2, 64.1), "Terre-Neuve": (-53.2, 47.0), "Blaabjerg": (7.9, 55.7), "Kristiansand": (8.1, 57.9), "Svalbard": (14.3, 78.0), "Bodø": (13.5, 67.4),
    "Saint-Pierre": (-56.2, 46.6), "Nakhodka": (133.0, 42.5), "Alaska": (-149.0, 59.3), "Bali": (115.1, -8.9), "Makassar": (119.2, -5.2), "Manado": (124.7, 1.7), "Palaos": (134.3, 7.5), "Yap": (138.0, 9.4),
    "Christmas": (105.5, -10.5), "Diego Garcia": (72.3, -7.4), "Maldives": (73.6, 4.1), "Cocos": (96.7, -12.3),
}
# Grandes liaisons et leurs villes d'atterrissage, dans l'ordre.
LIAISONS = {
    "SEA-ME-WE 3": "Blaabjerg Lannion Lisbonne Palerme Alexandrie Suez Djeddah Djibouti Mascate Karachi Mumbai Colombo Penang Singapour Hong_Kong Shanghai Busan",
    "SEA-ME-WE 4": "Marseille Bizerte Alexandrie Suez Djeddah Karachi Mumbai Colombo Chennai Cox's_Bazar Singapour",
    "SEA-ME-WE 5": "Marseille Port-Saïd Suez Djibouti Mascate Karachi Colombo Rangoun Singapour",
    "AAE-1": "Marseille Chania Port-Saïd Suez Djeddah Djibouti Fujaïrah Mumbai Rangoun Songkhla Vung_Tau Hong_Kong",
    "PEACE": "Marseille Limassol Port-Saïd Suez Djibouti Karachi", "PEACE Est": "Djibouti Mombasa Seychelles",
    "MedNautilus": "Palerme Athènes Istanbul", "MedNautilus Sud": "Chania Limassol Tel-Aviv", "FALCON": "Mascate Fujaïrah Doha Koweït", "Alger": "Marseille Alger",
    "2Africa Ouest": "Bude Lisbonne Casablanca Tenerife Dakar Abidjan Accra Lagos Libreville Pointe-Noire Luanda Le_Cap", "2Africa Est": "Le_Cap Port_Elizabeth Durban Maputo Nacala Dar_es_Salaam Mombasa Mogadiscio Djibouti",
    "ACE": "Lannion Lisbonne Tenerife Nouakchott Dakar Conakry Abidjan Lagos Douala", "Equiano": "Lisbonne Lagos Sainte-Hélène Swakopmund Le_Cap", "EASSy": "Port-Soudan Djibouti Mogadiscio Mombasa Dar_es_Salaam Maputo Durban",
    "SAFE": "Le_Cap Durban La_Réunion Maurice Penang", "METISS": "Maurice La_Réunion Durban", "LION": "Maurice La_Réunion Toamasina", "LION 2": "Toamasina Mayotte Mombasa", "FLY-LION3": "Mayotte Moroni", "Toliara": "Toliara Durban",
    "SACS": "Luanda Fortaleza", "SAIL": "Douala Fortaleza", "Atlantis-2": "Lisbonne Tenerife Praia Fortaleza", "MAREA": "Virginia_Beach Bilbao", "Dunant": "Virginia_Beach Lannion", "Amitié": "Boston Lannion",
    "Hibernia": "Halifax Bude", "Greenland Connect": "Terre-Neuve Nuuk Islande", "FARICE": "Islande Féroé", "Saint-Pierre": "Saint-Pierre Terre-Neuve", "Svalbard": "Svalbard Bodø",
    "Monet": "Miami Fortaleza Santos", "GlobeNet": "New_York Bermudes La_Guaira Fortaleza Rio", "SAm-1": "Miami Porto_Rico Fortaleza Salvador Rio Santos Las_Toninas", "Malbec": "Rio Maldonado Las_Toninas",
    "SAm-1 Pacifique": "Panama Salinas Lurín Arica Valparaíso", "Curie": "Los_Angeles Panama Valparaíso", "FOA": "Puerto_Montt Punta_Arenas", "Buenaventura": "Panama Buenaventura",
    "AMX-1": "Miami Cancún Carthagène", "ARCOS": "Miami Cancún Colón Carthagène Curaçao Porto_Rico", "PAC": "San_Luis_Obispo Mazatlán Panama",
    "Southern Caribbean": "Porto_Rico Sainte-Croix Guadeloupe Martinique Trinité", "Kanawa": "Cayenne Martinique",
    "FASTER": "Hillsboro Tokyo", "Unity": "Los_Angeles Tokyo", "Jupiter": "Los_Angeles Shima Batangas", "NCP": "Hillsboro Busan Shanghai", "PLCN": "Los_Angeles Taïwan", "AAG": "San_Luis_Obispo Hawaii Guam Manille Hong_Kong",
    "TPE": "Hillsboro Tokyo Taïwan", "Alaska": "Alaska Hillsboro", "Topaz": "Vancouver Shima", "Echo": "Los_Angeles Guam Jakarta Singapour", "SEA-US": "Los_Angeles Hawaii Guam Palaos Manado",
    "Southern Cross": "Sydney Auckland Hawaii Hillsboro", "Southern Cross Sud": "Sydney Suva Hawaii", "Southern Cross NEXT": "Sydney Suva Samoa Kiritimati Los_Angeles", "Hawaiki": "Sydney Whangarei Samoa Hawaii Hillsboro", "TGA": "Sydney Auckland",
    "Gondwana-1": "Nouméa Sydney", "Gondwana-2": "Nouméa Suva", "ICN1": "Port-Vila Suva", "Coral Sea": "Sydney Port_Moresby Honiara", "Honotua": "Tahiti Hawaii", "Natitua": "Tahiti Rangiroa Nuku_Hiva", "Manatua": "Tahiti Samoa", "Tui-Samoa": "Samoa Wallis Suva",
    "Australia-Japan": "Sydney Guam Tokyo", "JGA": "Sydney Guam Shima", "PPC-1": "Sydney Port_Moresby Guam", "Yap": "Guam Yap Palaos", "Australia-Singapore": "Perth Christmas Jakarta Singapour", "Indigo": "Perth Jakarta", "Oman-Australia": "Mascate Diego_Garcia Perth",
    "Perth-Sydney": "Perth Sydney", "Darwin": "Darwin Bali", "Cocos": "Perth Cocos", "SJC": "Singapour Batangas Hong_Kong Tokyo", "APG": "Singapour Songkhla Da_Nang Hong_Kong Taïwan Shanghai Busan Tokyo", "RJCN": "Nakhodka Tokyo",
    "Indonésie": "Jakarta Bali Makassar Manado", "MIST": "Singapour Rangoun Chennai Mumbai", "Maldives": "Colombo Maldives Mascate", "Kristiansand": "Kristiansand Blaabjerg",
}


def telecharger(url: str, fichier: Path) -> None:
    if not fichier.exists():
        with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "sentinelle-outils/1.0"}), timeout=55) as reponse:
            fichier.write_bytes(reponse.read())


def vecteur(lon: float, lat: float) -> np.ndarray:
    a, b = math.radians(lon), math.radians(lat)
    return np.array([math.cos(b) * math.sin(a), math.sin(b), math.cos(b) * math.cos(a)])


def angle(a, b) -> float:
    """En degrés."""
    return math.degrees(math.acos(max(-1.0, min(1.0, float(vecteur(*a) @ vecteur(*b))))))


def densifier(points: list) -> list:
    """Ajoute des points le long du plus court chemin, pour qu'aucun trait ne coupe à travers la Terre."""
    sortie = [points[0]]
    for a, b in zip(points, points[1:]):
        n = max(1, math.ceil(angle(a, b) / PAS))
        va, vb = vecteur(*a), vecteur(*b)
        for i in range(1, n + 1):
            v = va + (vb - va) * i / n
            v /= np.linalg.norm(v)
            sortie.append((math.degrees(math.atan2(v[0], v[2])), math.degrees(math.asin(v[1]))) if i < n else b)
    return sortie


def plat(points: list, decimales: int) -> list:
    return [round(float(v), decimales) for p in points for v in p]


# --- France -----------------------------------------------------------------


def france(pays: dict) -> list:
    """Des groupes d'îles ou de terres : centre, rayon en degrés, contours."""
    polygones = []
    for p in pays["features"]:
        g = shape(p["geometry"])
        if p["properties"]["SOVEREIGNT"] == "France":
            polygones += list(getattr(g, "geoms", [g]))
        elif p["properties"]["ADM0_A3"] == "ATA":
            # Les îlots de la côte encombreraient le dessin.
            polygones.append(max(getattr(g.buffer(0).intersection(ADELIE), "geoms", [g.buffer(0).intersection(ADELIE)]), key=lambda x: x.area))
    groupes = [[p] for p in polygones]
    fini = False
    while not fini:
        fini = True
        for i in range(len(groupes)):
            for j in range(len(groupes) - 1, i, -1):
                if any(a.distance(b) < VOISINS for a in groupes[i] for b in groupes[j]):
                    groupes[i] += groupes.pop(j)
                    fini = False
    sortie = []
    for groupe in groupes:
        contours = [list(p.exterior.simplify(FINESSE).coords) for p in groupe]
        somme = sum(vecteur(*xy) for c in contours for xy in c)
        v = somme / np.linalg.norm(somme)
        centre = (math.degrees(math.atan2(v[0], v[2])), math.degrees(math.asin(v[1])))
        rayon = max(angle(centre, xy) for c in contours for xy in c)
        sortie.append({"centre": plat([centre], 3), "rayon": round(rayon, 3), "contours": [plat(densifier(c), 3) for c in contours]})
    return sortie


# --- Câbles -----------------------------------------------------------------


@cache
def mer(fichier: Path) -> np.ndarray:
    """Le coût de chaque case : infini à terre, plus cher près des côtes."""
    l, h = 360 * CASES, 180 * CASES
    image = Image.new("L", (l, h))
    dessin = ImageDraw.Draw(image)
    for p in json.loads(fichier.read_text("utf-8"))["features"]:
        g = p["geometry"]
        for polygone in [g["coordinates"]] if g["type"] == "Polygon" else g["coordinates"]:
            dessin.polygon([((x + 180) * CASES, (90 - y) * CASES) for x, y, *_ in polygone[0]], fill=255)
    terre = np.asarray(image) > 0
    cote = np.asarray(image.filter(ImageFilter.GaussianBlur(1.5 * CASES))) / 255
    cout = 1 + 4 * cote
    cout[terre] = 60.0  # un port mal dessiné reste accessible, mais aucun détour par la terre
    return cout


def chemin(fichier: Path, depart: tuple, but: tuple) -> list:
    """Le chemin en mer le moins cher, arrondi."""
    cout = mer(fichier)
    h, l = cout.shape
    case = lambda p: (min(h - 1, int((90 - p[1]) * CASES)), int((p[0] + 180) * CASES) % l)
    lieu = lambda c: ((c[1] + 0.5) / CASES - 180, 90 - (c[0] + 0.5) / CASES)
    vb = vecteur(*but)

    def reste(c):
        return math.degrees(math.acos(max(-1.0, min(1.0, float(vecteur(*lieu(c)) @ vb)))))

    a, b = case(depart), case(but)
    avant, distances, file = {a: None}, {a: 0.0}, [(reste(a), a)]
    pas = [(y, x) for y in (-2, -1, 0, 1, 2) for x in (-2, -1, 0, 1, 2) if math.gcd(y, x) == 1]
    faits = set()
    while file:
        _, c = heapq.heappop(file)
        if c == b:
            break
        if c in faits:
            continue
        faits.add(c)
        largeur = max(0.05, math.cos(math.radians(lieu(c)[1])))
        for y, x in pas:
            n = (c[0] + y, (c[1] + x) % l)
            if not 0 <= n[0] < h or n in faits:
                continue
            d = distances[c] + math.hypot(y, x * largeur) / CASES * (cout[n] + cout[c]) / 2
            if d < distances.get(n, 1e9):
                distances[n], avant[n] = d, c
                heapq.heappush(file, (d + reste(n), n))
    trace = []
    while c is not None:
        trace.append(lieu(c))
        c = avant[c]
    trace = [depart, *trace[::-1][1:-1], but]
    # Dérouler le méridien 180, simplifier, arrondir les angles.
    for i in range(1, len(trace)):
        x = trace[i][0]
        while x - trace[i - 1][0] > 180:
            x -= 360
        while x - trace[i - 1][0] < -180:
            x += 360
        trace[i] = (x, trace[i][1])
    points = list(LineString(trace).simplify(0.35).coords)
    for _ in range(3):
        doux = [points[0]]
        for p, q in zip(points, points[1:]):
            doux += [(0.75 * p[0] + 0.25 * q[0], 0.75 * p[1] + 0.25 * q[1]), (0.25 * p[0] + 0.75 * q[0], 0.25 * p[1] + 0.75 * q[1])]
        points = [*doux, points[-1]]
    return list(LineString(points).simplify(0.03).coords)


def cables(osm: dict, frontieres: Path) -> list:
    sortie = []
    for voie in osm["elements"]:
        points = [(p["lon"], p["lat"]) for p in voie["geometry"] if p]
        if len(points) > 1 and sum(angle(a, b) for a, b in zip(points, points[1:])) >= LONGUEUR_MIN:
            if max(abs(a[0] - b[0]) for a, b in zip(points, points[1:])) < 180:
                points = list(LineString(points).simplify(0.03).coords)
            sortie.append(points)
    troncons = []
    for nom, villes in LIAISONS.items():
        lieux = [VILLES[v.replace("_", " ")] for v in villes.split()]
        troncons += [(nom, a, b) for a, b in zip(lieux, lieux[1:])]
    uniques = {tuple(sorted((a, b))): (nom, a, b) for nom, a, b in troncons}.values()
    with ProcessPoolExecutor(6) as equipe:
        calcules = list(equipe.map(chemin, [frontieres] * len(uniques), [a for _, a, _ in uniques], [b for *_, b in uniques], chunksize=4))
    print(len(sortie), "câbles relevés,", len(calcules), "tronçons calculés")
    return [plat(densifier([((x + 180) % 360 - 180, y) for x, y in c]), 2) for c in sortie + calcules]


def main() -> None:
    travail = Path(sys.argv[1])
    travail.mkdir(parents=True, exist_ok=True)
    frontieres, releves = travail / "pays10m.geojson", travail / "osm.json"
    telecharger(FRONTIERES, frontieres)
    telecharger(OSM, releves)
    terres = france(json.loads(frontieres.read_text("utf-8")))
    resultat = {"france": terres, "cables": cables(json.loads(releves.read_text("utf-8")), frontieres)}
    SORTIE.write_text(json.dumps(resultat, separators=(",", ":")) + "\n", "utf-8", newline="\n")
    print(len(terres), "territoires,", round(SORTIE.stat().st_size / 1000), "ko")
    for t in terres:
        print(t["centre"], t["rayon"], len(t["contours"]))


if __name__ == "__main__":
    main()
