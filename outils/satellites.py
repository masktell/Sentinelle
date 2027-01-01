"""Fabrique assets/satellites.bin : l'ISS, Starlink V2 mini, GPS III, Syracuse 4 et CSO en trois dimensions.

    blender -b --factory-startup -P outils/satellites.py -- DOSSIER_DE_TRAVAIL

L'ISS vient du modèle libre de la NASA (github.com/nasa/NASA-3D-Resources), téléchargé dans le dossier de travail.
Les autres sont construits ici, d'après des images. Chaque modèle a la même position : x vers l'avant, y vers le ciel, z sur le côté.

Le fichier, petit-boutiste : pour chaque satellite, dans cet ordre, le nombre de sommets (uint32), puis 16 octets par sommet :
position (3 int16, 32767 = le rayon du modèle, et 2 octets vides), normale (3 int8 et un vide), couleur (3 uint8 et un vide).
Trois sommets forment un triangle.
"""
import json
import math
import re
import struct
import sys
import urllib.parse
import urllib.request
from pathlib import Path

import bpy
import numpy as np

SOURCE = "https://raw.githubusercontent.com/nasa/NASA-3D-Resources/HEAD/3D Models/"
ISS = "International Space Station (ISS) (D) (IGOAL)/International Space Station (ISS).glb"
SORTIE = Path(__file__).resolve().parent.parent / "android/app/src/main/assets/satellites.bin"
# Poignées, petites expériences et inscriptions : invisibles à cette taille.
PETITES_PIECES = re.compile(r"Detail|Handrail|Lettering|Fram|FRAM|Payload|GITAI|STP|COWVR|BARTOLOMEO|GEDI|EFU|Arms")
PIXELS = 256  # côté des images où les couleurs sont lues


def telecharger(chemin, dossier):
    fichier = dossier / Path(chemin).name
    if not fichier.exists():
        urllib.request.urlretrieve(urllib.parse.quote(SOURCE + chemin, safe=":/()"), fichier)
    return fichier


def alleger(fichier):
    """Retire les petites pièces avant l'ouverture : le modèle entier compte 2,7 millions de triangles."""
    octets = fichier.read_bytes()
    n = struct.unpack("<I", octets[12:16])[0]
    scene, reste = json.loads(octets[20:20 + n]), octets[20 + n:]
    for noeud in scene["nodes"]:
        if PETITES_PIECES.search(noeud.get("name", "")):
            noeud.pop("mesh", None)
    texte = json.dumps(scene).encode()
    texte += b" " * (-len(texte) % 4)
    sortie = fichier.with_name("iss-allegee.glb")
    sortie.write_bytes(struct.pack("<4sII", b"glTF", 2, 20 + len(texte) + len(reste)) + struct.pack("<I4s", len(texte), b"JSON") + texte + reste)
    return sortie


def couleur_de(matiere, images):
    """L'image réduite d'une matière, ou sa couleur unie."""
    if matiere is None or not matiere.node_tree:
        return np.full((1, 1, 3), 0.75)
    if matiere.name not in images:
        fond = next((n for n in matiere.node_tree.nodes if n.type == "BSDF_PRINCIPLED"), None)
        prise = fond.inputs["Base Color"] if fond else None
        a_voir, image = [prise] if prise else [], None
        while a_voir and image is None:
            p = a_voir.pop(0)
            for lien in p.links:
                if lien.from_node.type == "TEX_IMAGE":
                    image = lien.from_node.image
                else:
                    a_voir += list(lien.from_node.inputs)
        if image and image.size[0]:
            image.scale(min(PIXELS, image.size[0]), min(PIXELS, image.size[1]))
            l, h = image.size
            images[matiere.name] = np.array(image.pixels[:]).reshape(h, l, -1)[:, :, :3]
        else:
            images[matiere.name] = np.full((1, 1, 3), 0.0) + (np.array(prise.default_value[:3]) ** (1 / 2.2) if prise else 0.75)
    return images[matiere.name]


def decouper(points, normales, uv, longueur):
    """Coupe les grands triangles, pour que chaque sommet prenne la couleur de son endroit."""
    finis = []
    for _ in range(14):
        cotes = np.stack([np.linalg.norm(points[:, (i + 1) % 3] - points[:, i], axis=1) for i in range(3)], 1)
        grand = cotes.max(1) > longueur
        finis.append((points[~grand], normales[~grand], uv[~grand]))
        if not grand.any():
            break
        i = cotes[grand].argmax(1)
        lignes = np.arange(len(i))
        nouveaux = []
        for t in (points[grand], normales[grand], uv[grand]):
            a, b, c = t[lignes, i], t[lignes, (i + 1) % 3], t[lignes, (i + 2) % 3]
            m = (a + b) / 2
            nouveaux.append(np.concatenate([np.stack([a, m, c], 1), np.stack([m, b, c], 1)]))
        points, normales, uv = nouveaux
    return [np.concatenate(x) for x in zip(*finis)]


def lire_modele(fichier, garder, finesse):
    """Les triangles d'un modèle de la NASA. `garder` : part des triangles conservés ; `finesse` : plus long côté, en part du modèle."""
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=str(fichier))
    objets = [o for o in bpy.data.objects if o.type == "MESH"]
    for o in objets:
        n = len(o.data.polygons)
        if garder < 1 and n > 120:
            reduire = o.modifiers.new("reduire", "DECIMATE")
            reduire.ratio = max(garder, 120 / n)
            reduire.use_collapse_triangulate = True
    vue = bpy.context.evaluated_depsgraph_get()
    images, morceaux = {}, []
    for o in objets:
        forme = bpy.data.meshes.new_from_object(o.evaluated_get(vue))
        if not forme.polygons:
            continue
        forme.transform(o.matrix_world)
        if "custom_normal" in forme.attributes:
            forme.attributes.remove(forme.attributes["custom_normal"])
        forme.shade_smooth()
        forme.set_sharp_from_angle(angle=math.radians(35))
        forme.calc_loop_triangles()
        coins = np.array([t.loops[:] for t in forme.loop_triangles])
        sommets = np.array([t.vertices[:] for t in forme.loop_triangles])
        matieres = np.array([t.material_index for t in forme.loop_triangles])
        positions = np.array([v.co[:] for v in forme.vertices])
        normales = np.array([n.vector[:] for n in forme.corner_normals])
        couche = forme.uv_layers.active
        uv = np.array([u.uv[:] for u in couche.data]) if couche else np.zeros((len(forme.loops), 2))
        for m in np.unique(matieres):
            ici = matieres == m
            morceaux.append((positions[sommets[ici]], normales[coins[ici]], uv[coins[ici]], forme.materials[m] if len(forme.materials) else None))
    tout = np.concatenate([m[0].reshape(-1, 3) for m in morceaux])
    longueur = np.ptp(tout, 0).max() * finesse
    sortie = []
    for points, normales, uv, matiere in morceaux:
        image = couleur_de(matiere, images)
        points, normales, uv = decouper(points, normales, uv, longueur)
        h, l = image.shape[:2]
        # Un peu à l'intérieur du triangle : au bord exact, la couleur serait celle de la pièce voisine dans l'image.
        dedans = uv * 0.9 + uv.mean(1, keepdims=True) * 0.1
        couleurs = image[(dedans[..., 1] % 1 * h).astype(int) % h, (dedans[..., 0] % 1 * l).astype(int) % l]
        sortie.append((points, normales, couleurs))
    return [np.concatenate(x) for x in zip(*sortie)]


class Atelier:
    """De quoi construire un satellite, pièce par pièce, en mètres. La Terre est du côté des y négatifs."""

    def __init__(self):
        self.points, self.normales, self.couleurs = [], [], []
        self.hasard = np.random.default_rng(1)

    def nuance(self, couleur, ecart):
        """La même couleur, un peu plus claire ou plus foncée : une feuille froissée n'est jamais unie."""
        return np.clip(np.array(couleur) * self.hasard.uniform(1 - ecart, 1 + ecart), 0, 1)

    def face(self, coins, couleur, normales=None):
        coins = np.array(coins, float)
        n = np.cross(coins[1] - coins[0], coins[2] - coins[0])
        n = np.tile(n / np.linalg.norm(n), (len(coins), 1)) if normales is None else np.array(normales, float)
        for i in range(1, len(coins) - 1):
            self.points.append(coins[[0, i, i + 1]])
            self.normales.append(n[[0, i, i + 1]])
            self.couleurs.append(np.tile(couleur, (3, 1)))

    def grille(self, coin, u, v, dehors, colonnes, lignes, teinte):
        """Un rectangle découpé en cases. `teinte(colonne, ligne)` donne la couleur de chacune."""
        coin, u, v = (np.array(x, float) for x in (coin, u, v))
        for i in range(colonnes):
            for j in range(lignes):
                coins = [coin + u * (i + k) / colonnes + v * (j + l) / lignes for k, l in ((0, 0), (1, 0), (1, 1), (0, 1))]
                self.face(coins, teinte(i, j), [dehors] * 4)

    def boite(self, centre, taille, teintes, cases=3):
        """`teintes` : la couleur des côtés x, y et z, chacune avec la part de froissé."""
        centre, demi = np.array(centre, float), np.array(taille, float) / 2
        for axe in range(3):
            u, v = np.eye(3)[(axe + 1) % 3] * demi, np.eye(3)[(axe + 2) % 3] * demi
            for signe in (-1, 1):
                dehors = np.eye(3)[axe] * signe
                self.grille(centre + dehors * demi - u - v, 2 * u, 2 * v, dehors, cases, cases, lambda i, j: self.nuance(*teintes[axe]))

    def barre(self, debut, fin, gros, pointe, couleur, cotes=6):
        debut, fin = np.array(debut, float), np.array(fin, float)
        axe = (fin - debut) / np.linalg.norm(fin - debut)
        u = np.cross(axe, (0.31, 0.90, 0.13))
        u /= np.linalg.norm(u)
        v = np.cross(axe, u)
        for i in range(cotes):
            n = [math.cos(k) * u + math.sin(k) * v for k in (2 * math.pi * i / cotes, 2 * math.pi * (i + 1) / cotes)]
            self.face([debut + n[0] * gros, fin + n[0] * pointe, fin + n[1] * pointe, debut + n[1] * gros], couleur, [n[0], n[0], n[1], n[1]])
            for bout, r, sens in ((fin, pointe, axe), (debut, gros, -axe)):
                if r:
                    self.face([bout, bout + n[0] * r, bout + n[1] * r], couleur, [sens] * 3)

    def parabole(self, centre, vers, rayon, devant, derriere, cotes=20):
        """Un réflecteur creux, tourné dans la direction `vers`."""
        centre, vers = np.array(centre, float), np.array(vers, float)
        vers /= np.linalg.norm(vers)
        u = np.cross(vers, (0.31, 0.40, 0.86))
        u /= np.linalg.norm(u)
        v = np.cross(vers, u)
        def sur(r, k):
            t = 2 * math.pi * k / cotes
            cote = math.cos(t) * u + math.sin(t) * v
            n = vers - cote * r * 0.6
            return centre + cote * r * rayon + vers * 0.3 * rayon * r * r, n / np.linalg.norm(n)
        for r0, r1 in ((0, 0.5), (0.5, 1)):
            for k in range(cotes):
                coins = [sur(r0, k), sur(r1, k), sur(r1, k + 1), sur(r0, k + 1)][0 if r0 else 1:]
                coins = coins if r0 else [sur(0, k)] + coins[:2]
                for couleur, signe in ((devant, 1), (derriere, -1)):
                    self.face([c - vers * (0 if signe > 0 else 0.02) for c, _ in coins], couleur, [n * signe for _, n in coins])

    def panneau(self, coin, u, v, dessus, cellule, trait, dos, colonnes, lignes, tous=(1, 1), bord=None):
        """Un panneau solaire : des cellules, un trait fin toutes les `tous` cases, un bord et un dos."""
        coin, u, v, dessus = (np.array(x, float) for x in (coin, u, v, dessus))
        lu, lv = np.linalg.norm(u), np.linalg.norm(v)
        fin = 0.035 * min(lu, lv)
        self.grille(coin, u, v, dessus, colonnes, lignes, lambda i, j: self.nuance(cellule, 0.10))
        self.grille(coin - dessus * 0.05, u, v, -dessus, 1, 1, lambda i, j: dos)
        for n, sens, travers, longueur, pas in ((colonnes, u, v, lu, tous[0]), (lignes, v, u, lv, tous[1])):
            for i in range(0, n + 1, pas):
                aux_bords = i in (0, n)
                large = sens / longueur * fin * (1.5 if aux_bords and bord is not None else 0.7)
                place = coin + sens * i / n - large / 2 + dessus * 0.012
                self.grille(place, large, travers, dessus, 1, 1, lambda a, b: bord if aux_bords and bord is not None else trait)

    def fini(self):
        return [np.array(x) for x in (self.points, self.normales, self.couleurs)]


ARGENT, BLANC, OR, NOIR = (0.74, 0.76, 0.80), (0.92, 0.92, 0.91), (0.86, 0.62, 0.22), (0.10, 0.11, 0.13)


def starlink():
    """Starlink V2 mini : un corps plat de 4,1 m sur 2,7 m, ses antennes vers la Terre et deux ailes, 30 m d'un bout à l'autre."""
    a = Atelier()
    a.boite((0, 0, 0), (4.1, 0.28, 2.7), [(ARGENT, 0.1), ((0.22, 0.23, 0.26), 0.25), (ARGENT, 0.1)], 6)
    # Les antennes plates, côté Terre, et leurs joints clairs.
    for x in (-1.35, 0, 1.35):
        for z in (-0.66, 0.66):
            a.boite((x, -0.17, z), (1.22, 0.08, 1.18), [(ARGENT, 0.05), ((0.13, 0.14, 0.17), 0.1), (ARGENT, 0.05)], 1)
    a.boite((0, 0.17, 0), (0.35, 0.08, 2.5), [(ARGENT, 0.1)] * 3, 2)
    for x in (-1.9, 1.9):
        for z in (-1.25, 1.25):  # les antennes paraboliques des coins
            a.barre((x, 0, z), (x * 1.12, -0.35, z * 1.1), 0.06, 0.06, ARGENT)
            a.parabole((x * 1.14, -0.42, z * 1.12), (0.2 * x, -1, 0.1 * z), 0.42, BLANC, ARGENT, 14)
    for cote in (-1, 1):
        for x in (-0.5, 0.5):
            a.barre((x, 0, cote * 1.3), (x * 2.6, 0.05, cote * 2.5), 0.05, 0.05, ARGENT)
        a.barre((-2.05, 0.05, cote * 2.5), (2.05, 0.05, cote * 2.5), 0.11, 0.11, BLANC)
        a.panneau((-2.05, 0.05, cote * 2.5), (4.1, 0, 0), (0, 0, cote * 12.6), (0, 1, 0), (0.13, 0.24, 0.36), (0.72, 0.80, 0.86), (0.42, 0.45, 0.50), 4, 14, (4, 1))
    return a.fini()


def gps():
    """GPS III : un corps de 3,4 m gris et argenté, ses antennes et son mât vers la Terre, deux ailes de deux panneaux bleus."""
    a = Atelier()
    gris, froisse = (0.27, 0.29, 0.33), (0.72, 0.74, 0.78)
    a.boite((0, 0, 0), (2.4, 3.4, 1.8), [(froisse, 0.3), (ARGENT, 0.15), (gris, 0.08)], 7)
    for x in (-1, 1):  # les montants sombres autour de la feuille froissée
        for z in (-0.72, 0.72):
            a.boite((x * 1.22, 0, z), (0.06, 3.4, 0.36), [(gris, 0.05)] * 3, 1)
    a.boite((0, 1.78, 0), (1.5, 0.2, 1.1), [(BLANC, 0.1)] * 3, 3)
    a.boite((0, -1.80, 0), (2.5, 0.18, 1.9), [(BLANC, 0.08)] * 3, 4)
    for nombre, rayon in ((4, 0.28), (12, 0.72)):
        for i in range(nombre):
            t = 2 * math.pi * (i + 0.5) / nombre
            x, z = rayon * math.cos(t) * 1.25, rayon * math.sin(t)
            a.barre((x, -1.88, z), (x, -2.5, z), 0.075, 0.065, OR if i % 2 else BLANC, 8)
    a.barre((0, -1.9, 0), (0, -3.0, 0), 0.06, 0.02, (0.70, 0.36, 0.16), 8)
    # Le mât de la liaison entre satellites, et sa croix.
    a.barre((1.1, -1.8, 0.8), (2.5, -3.6, 1.3), 0.035, 0.035, ARGENT)
    for sens in ((0.9, 0.5, 0), (-0.45, 0.8, 0.3), (0.1, -0.2, 1.0)):
        s = np.array(sens)
        a.barre(np.array((2.5, -3.6, 1.3)) - s, np.array((2.5, -3.6, 1.3)) + s, 0.03, 0.03, BLANC)
    for cote in (-1, 1):
        for x in (-1.5, 1.5):
            a.barre((0, 0.3, cote * 0.9), (x, 0.3, cote * 2.5), 0.06, 0.06, BLANC)
        for z in (2.5, 4.55):
            a.panneau((-1.9, 0.3, cote * z), (3.8, 0, 0), (0, 0, cote * 1.95), (0, 1, 0), (0.24, 0.38, 0.78), (0.55, 0.66, 0.92), (0.30, 0.31, 0.36), 10, 5, (2, 1), bord=(0.66, 0.72, 0.84))
    return a.fini()


def syracuse():
    """Syracuse 4 : un corps blanc et doré entouré de réflecteurs, et deux ailes de quatre panneaux."""
    a = Atelier()
    a.boite((0, 0, 0), (2.5, 3.4, 2.3), [(OR, 0.25), (OR, 0.25), (BLANC, 0.04)], 5)
    for z in (-1.19, 1.19):  # les radiateurs blancs, un peu plus larges que le corps
        a.boite((0, 0.1, z), (3.1, 3.5, 0.08), [(BLANC, 0.03)] * 3, 3)
    a.boite((0.3, -2.0, 0), (1.5, 0.6, 1.5), [(OR, 0.25), (ARGENT, 0.2), (OR, 0.25)], 3)
    for x, z in ((-0.6, 0.5), (0.9, -0.5), (0.9, 0.6)):
        a.barre((x, -1.7, z), (x, -2.7, z), 0.16, 0.24, BLANC, 12)
    clair, dos = (0.84, 0.84, 0.83), (0.48, 0.49, 0.53)
    for centre, vers, rayon in (((3.0, -1.5, 0.9), (-0.45, -1, 0), 1.25), ((-3.0, -1.5, 0.7), (0.45, -1, 0), 1.25), ((2.6, 0.9, -0.9), (0.2, -1, 0), 0.85),
                                ((-2.6, 0.9, -0.9), (-0.2, -1, 0), 0.85), ((0.2, -2.9, -1.1), (0.1, -1, -0.3), 0.7)):
        a.barre((0.45 * centre[0], 0.7 * centre[1], 0.8 * centre[2]), centre, 0.06, 0.06, ARGENT)
        a.parabole(centre, vers, rayon, clair, dos)
    a.barre((0, 1.7, 0), (0, 2.3, 0), 0.5, 0.34, (0.36, 0.37, 0.41), 16)
    for cote in (-1, 1):
        for x in (-1.1, 1.1):
            a.barre((0, 0.2, cote * 1.2), (x, 0.2, cote * 3.6), 0.07, 0.07, ARGENT)
        for n in range(4):
            a.panneau((-1.25, 0.2, cote * (3.6 + 3.45 * n)), (2.5, 0, 0), (0, 0, cote * 3.3), (0, 1, 0), (0.10, 0.14, 0.38), (0.34, 0.42, 0.70), (0.22, 0.23, 0.28), 4, 6, (2, 2), bord=(0.62, 0.60, 0.52))
    return a.fini()


def cso():
    """CSO : un télescope de 4 m tourné vers la Terre, habillé de feuilles argentées, et quatre panneaux en pétales."""
    a = Atelier()
    argent, vert, sombre = (0.70, 0.71, 0.74), (0.27, 0.31, 0.29), (0.14, 0.15, 0.17)
    anneaux = ((1.9, 1.05), (1.2, 1.15), (0.3, 1.15), (-0.6, 1.15), (-1.3, 1.05), (-2.1, 0.72))  # hauteur, rayon
    coin = lambda k, r, y: np.array((r * math.cos(math.pi * (k + 0.5) / 3), y, r * math.sin(math.pi * (k + 0.5) / 3)))
    for (haut, r0), (bas, r1) in zip(anneaux, anneaux[1:]):
        for k in range(6):
            p = [coin(k, r0, haut), coin(k + 1, r0, haut), coin(k + 1, r1, bas), coin(k, r1, bas)]
            milieu = sum(p) / 4
            tuile = bas > -1 and (k + int(haut * 2)) % 2 == 0
            for i in range(4):  # quatre facettes inégales, comme une feuille tendue
                n = np.cross(p[i] - milieu, p[(i + 1) % 4] - milieu)
                n *= np.sign(n @ (milieu * (1, 0, 1))) / np.linalg.norm(n)
                n += a.hasard.normal(0, 0.03 if tuile else 0.16, 3)
                a.face([milieu, p[i], p[(i + 1) % 4]], a.nuance(vert if tuile else argent, 0.05 if tuile else 0.14), [n / np.linalg.norm(n)] * 3)
    for y, r, signe, couleur in ((1.9, 1.05, 1, sombre), (-2.1, 0.72, -1, (0.04, 0.05, 0.08))):
        a.face([coin(k, r, y) for k in range(6)], couleur, [(0, signe, 0)] * 6)
    a.barre((0, -2.1, 0), (0, -2.3, 0), 0.60, 0.62, ARGENT, 20)  # l'ouverture du télescope
    a.barre((0, -2.302, 0), (0, -2.31, 0), 0.52, 0.52, (0.05, 0.07, 0.14), 20)
    a.barre((0, 1.9, 0), (0, 2.15, 0), 0.62, 0.55, (0.34, 0.35, 0.39), 16)
    for k in range(6):  # le treillis du sommet
        a.barre(coin(k, 1.0, 1.9), coin(k + 1, 0.55, 2.2), 0.04, 0.04, ARGENT)
    for k in range(4):
        t = math.pi / 4 + k * math.pi / 2
        loin, cote = np.array((math.cos(t), 0.12, math.sin(t))), np.array((-math.sin(t), 0, math.cos(t)))
        dessus = np.cross(cote, loin)
        dessus *= np.sign(dessus[1]) / np.linalg.norm(dessus)
        pied = np.array((0, 1.75, 0)) + loin * 1.25
        a.panneau(pied - cote * 0.85, loin * 2.9, cote * 1.7, dessus, (0.09, 0.11, 0.21), (0.22, 0.26, 0.40), (0.20, 0.20, 0.23), 8, 4, (2, 2), bord=OR)
        a.barre(pied + loin * 1.3 - dessus * 0.06, np.array((0, 0.4, 0)) + loin * (1, 0, 1) * 1.05, 0.025, 0.025, BLANC)
        a.barre(np.array((0, 1.75, 0)) + loin * 0.8, pied, 0.07, 0.07, ARGENT)
    return a.fini()


def ecrire(modeles):
    octets = b""
    for nom, (points, normales, couleurs), axes, eclat in modeles:
        axes = np.array(axes, float)
        points = points.reshape(-1, 3) @ axes.T
        normales = normales.reshape(-1, 3) @ axes.T
        points -= (points.min(0) + points.max(0)) / 2
        points /= np.linalg.norm(points, axis=1).max()
        normales /= np.maximum(np.linalg.norm(normales, axis=1, keepdims=True), 1e-9)
        couleurs = np.clip(couleurs.reshape(-1, 3) * eclat, 0, 1)
        sommets = np.zeros(len(points), dtype=[("p", "<i2", 4), ("n", "i1", 4), ("c", "u1", 4)])
        sommets["p"][:, :3] = np.round(points * 32767)
        sommets["n"][:, :3] = np.round(normales * 127)
        sommets["c"][:, :3] = np.round(couleurs * 255)
        octets += struct.pack("<I", len(points)) + sommets.tobytes()
        print("MODELE", nom, len(points) // 3, "triangles, taille", np.ptp(points, 0).round(2))
    SORTIE.write_bytes(octets)
    print("FICHIER", len(octets) // 1024, "ko")


def principal():
    dossier = Path(sys.argv[sys.argv.index("--") + 1]).resolve()
    dossier.mkdir(parents=True, exist_ok=True)
    iss = lire_modele(alleger(telecharger(ISS, dossier)), 0.05, 1 / 22)
    # Dans le fichier de la NASA lu par Blender, z va vers le ciel.
    ecrire([
        ("ISS", iss, [(1, 0, 0), (0, 0, 1), (0, -1, 0)], 1.45),
        ("Starlink V2 mini", starlink(), np.eye(3), 1.0),
        ("GPS III", gps(), np.eye(3), 1.0),
        ("Syracuse 4", syracuse(), np.eye(3), 1.0),
        ("CSO", cso(), np.eye(3), 1.0),
    ])


principal()
