"""Fabrique la pièce de la station : Columbus, le laboratoire européen de l'ISS, avec deux hublots où passent les directs.

    blender -b --factory-startup -P outils/station.py -- DOSSIER_DE_TRAVAIL [vue ...]

La pièce est modélisée d'après des photos de la NASA (iss041e000169, iss040e008058, iss040e007560) ; les deux hublots, qui n'existent pas, s'inspirent de la Cupola.
Elle est photographiée depuis l'endroit où l'on se tient, tout autour, et depuis l'entrée. Le téléphone reçoit ces images et la forme de la pièce
(assets/station.bin), sur laquelle il les projette : on peut ainsi tourner la tête et traverser le module.

Vues : face (l'image fine des hublots), cube (six images autour de l'œil), entree, forme ; toutes si aucune n'est nommée. « essai » : de petites images, dans le dossier de travail.
"""
import math
import random
import struct
import sys
from pathlib import Path

import bpy
import numpy as np
from mathutils import Vector
from mathutils.bvhtree import BVHTree

RACINE = Path(__file__).resolve().parent.parent / "android/app/src/main"
ARGUMENTS = sys.argv[sys.argv.index("--") + 1:]
DOSSIER = Path(ARGUMENTS[0]).resolve()
VUES = [a for a in ARGUMENTS[1:] if a != "essai"] or ["face", "cube", "entree", "forme"]
ESSAI = "essai" in ARGUMENTS
# x vers la droite, y vers le haut, z vers l'entrée ; les hublots sont sur la paroi z = 0. L'unité vaut à peu près un mètre.
OEIL, ENTREE = (0, 0.05, 1.75), (0, 0.05, 5.35)
COTE, SOL, PLAFOND, FOND = 1.05, -1.02, 1.12, 3.95  # demi-largeur, hauteurs, longueur du module
COIN = 0.30  # les angles coupés, où sont les lampes et les câbles

random.seed(7)
bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene
monde = bpy.context.collection


# ---- Matières
def matiere(nom, couleur, metal=0.0, rugosite=0.5, grain=0.0, lumiere=0.0, relief=0.0, echelle=60, coutures=0.0):
    m = bpy.data.materials.new(nom)
    m.use_nodes = True
    arbre = m.node_tree
    n = arbre.nodes["Principled BSDF"]
    n.inputs["Base Color"].default_value = (*couleur, 1)
    n.inputs["Metallic"].default_value = metal
    n.inputs["Roughness"].default_value = rugosite
    if lumiere:
        n.inputs["Emission Color"].default_value = (*couleur, 1)
        n.inputs["Emission Strength"].default_value = lumiere
    if grain or relief:
        ou = arbre.nodes.new("ShaderNodeTexCoord")
        bruit = arbre.nodes.new("ShaderNodeTexNoise")
        bruit.inputs["Scale"].default_value = echelle
        bruit.inputs["Detail"].default_value = 6
        arbre.links.new(ou.outputs["Object"], bruit.inputs["Vector"])
        if grain:
            plage = arbre.nodes.new("ShaderNodeMapRange")
            plage.inputs["From Min"].default_value, plage.inputs["From Max"].default_value = 0.3, 0.7
            plage.inputs["To Min"].default_value, plage.inputs["To Max"].default_value = rugosite - grain, rugosite + grain
            arbre.links.new(bruit.outputs["Fac"], plage.inputs["Value"])
            arbre.links.new(plage.outputs["Result"], n.inputs["Roughness"])
        if relief:
            bosse = arbre.nodes.new("ShaderNodeBump")
            bosse.inputs["Strength"].default_value, bosse.inputs["Distance"].default_value = relief, 0.002
            arbre.links.new(bruit.outputs["Fac"], bosse.inputs["Height"])
            if coutures:  # un quadrillage de coutures creuses, plus sombres
                briques = arbre.nodes.new("ShaderNodeTexBrick")
                for nom, valeur in (("Scale", 1), ("Brick Width", coutures), ("Row Height", coutures), ("Mortar Size", 0.0022), ("Mortar Smooth", 0.6)):
                    briques.inputs[nom].default_value = valeur
                briques.offset = 0
                briques.inputs["Color1"].default_value = briques.inputs["Color2"].default_value = (*couleur, 1)
                briques.inputs["Mortar"].default_value = (*(c * 0.55 for c in couleur), 1)
                arbre.links.new(ou.outputs["Object"], briques.inputs["Vector"])
                arbre.links.new(briques.outputs["Color"], n.inputs["Base Color"])
                creux = arbre.nodes.new("ShaderNodeBump")
                creux.invert, creux.inputs["Strength"].default_value, creux.inputs["Distance"].default_value = True, 0.9, 0.006
                arbre.links.new(briques.outputs["Fac"], creux.inputs["Height"])
                arbre.links.new(creux.outputs["Normal"], bosse.inputs["Normal"])
            arbre.links.new(bosse.outputs["Normal"], n.inputs["Normal"])
    return m


BLANC = matiere("panneau blanc", (0.60, 0.60, 0.57), 0.0, 0.42, grain=0.08, relief=0.03)
CREME = matiere("panneau creme", (0.56, 0.54, 0.48), 0.0, 0.5, grain=0.08)
METAL = matiere("facade metal", (0.36, 0.345, 0.32), 0.9, 0.42, grain=0.08, echelle=18)
SAC = matiere("toile blanche", (0.62, 0.62, 0.59), 0.0, 0.85, relief=0.5, echelle=35, coutures=0.11)
MATELAS = matiere("matelas", (0.52, 0.515, 0.48), 0.0, 0.75, relief=0.35, echelle=22, coutures=0.075)
BEIGE = matiere("toile beige", (0.44, 0.38, 0.27), 0.0, 0.9, relief=0.5, echelle=30, coutures=0.13)
PAPIER = matiere("papier", (0.74, 0.74, 0.70), 0.0, 0.7)
GRIS_TEXTE = matiere("encre grise", (0.10, 0.10, 0.11), 0.0, 0.8)
VERT_MAT = matiere("vert", (0.03, 0.28, 0.13), 0.0, 0.5)
CUIVRE = matiere("cable cuivre", (0.55, 0.22, 0.08), 0.0, 0.5)
ROUGE_CABLE = matiere("cable rouge", (0.50, 0.04, 0.02), 0.0, 0.45)
DRAPEAU = matiere("drap bleu", (0.015, 0.05, 0.22), 0.0, 0.8, relief=0.3, echelle=50)
ECRAN = matiere("ecran", (0.10, 0.22, 0.42), lumiere=0.9)
TEXTE_ECRAN = matiere("texte ecran", (0.75, 0.88, 1.0), lumiere=1.6)
LAITON = matiere("laiton", (0.50, 0.34, 0.10), 0.9, 0.35)
OLIVE = matiere("cadre olive", (0.075, 0.08, 0.055), 0.5, 0.45, grain=0.08)
NOIR = matiere("anodise noir", (0.012, 0.013, 0.015), 0.3, 0.46, grain=0.04, relief=0.08)
MARCHE = matiere("marche noire", (0.018, 0.018, 0.021), 0.5, 0.33, grain=0.08)
MANCHON = matiere("manchon", (0.13, 0.135, 0.145), 0.85, 0.42, grain=0.1, relief=0.15, echelle=30)
GRIS = matiere("alu gris", (0.30, 0.31, 0.33), 1.0, 0.36, grain=0.1, echelle=25)
ARGENT = matiere("acier", (0.62, 0.62, 0.64), 1.0, 0.25)
JOINT = matiere("joint brun", (0.15, 0.045, 0.03), 0.0, 0.5)
ECRU = matiere("toile ecrue", (0.42, 0.36, 0.26), 0.0, 0.9, relief=0.6, echelle=140)
TOILE = matiere("toile brune", (0.11, 0.08, 0.05), 0.0, 0.95, relief=0.8, echelle=90)
BLEU = matiere("rampe bleue", (0.012, 0.10, 0.34), 0.75, 0.28)
CABLE_BLEU = matiere("cable bleu", (0.05, 0.22, 0.45), 0.0, 0.45)
CABLE_BLANC = matiere("cable blanc", (0.55, 0.55, 0.53), 0.0, 0.5)
ETIQUETTE = matiere("etiquette", (0.72, 0.72, 0.70), 0.0, 0.55)
VELCRO = matiere("velcro", (0.30, 0.30, 0.33), 0.0, 1.0, relief=1.0, echelle=300)
ORANGE = matiere("languette", (0.85, 0.20, 0.02), 0.0, 0.5)
JAUNE = matiere("jaune", (0.75, 0.48, 0.03), 0.0, 0.5)
ROUGE = matiere("rouge", (0.55, 0.03, 0.02), 0.0, 0.45)
ENCRE = matiere("encre", (0.01, 0.01, 0.01), 0.0, 0.7)
BOITIER = matiere("boitier", (0.40, 0.40, 0.38), 0.0, 0.55, grain=0.08)
TUBE = matiere("lampe", (1.0, 0.90, 0.76), lumiere=1.5)
VERT = matiere("voyant vert", (0.10, 1.0, 0.30), lumiere=4)
AMBRE = matiere("voyant ambre", (1.0, 0.45, 0.05), lumiere=4)


# ---- Formes, dans le repère d'un panneau : x vers la droite, y vers le haut, z vers nous
def repere(nom, place, angle):
    o = bpy.data.objects.new(nom, None)
    o.location, o.rotation_euler = place, (math.radians(angle), 0, 0)
    monde.objects.link(o)
    return o


def maille(nom, sommets, faces, m, parent, lisse=False, peint=False):
    d = bpy.data.meshes.new(nom)
    d.from_pydata(sommets, [], faces)
    d.materials.append(m)
    if lisse:
        d.shade_smooth()
    o = bpy.data.objects.new(nom, d)
    o.parent = parent
    o["peint"] = peint
    monde.objects.link(o)
    return o


def boite(x, y, z, l, h, p, m, parent, angle=0.0, arrondi=0.003):
    """`z` : le dessous de la boîte, posée sur le panneau."""
    a, b = l / 2, h / 2
    s = [(i, j, k) for k in (0, p) for i, j in ((-a, -b), (a, -b), (a, b), (-a, b))]
    o = maille("boite", s, [(3, 2, 1, 0), (4, 5, 6, 7), (0, 1, 5, 4), (1, 2, 6, 5), (2, 3, 7, 6), (3, 0, 4, 7)], m, parent, peint=p < 0.006 or max(l, h) < 0.012)
    o.location, o.rotation_euler = (x, y, z), (0, 0, math.radians(angle))
    if arrondi:
        c = o.modifiers.new("aretes", "BEVEL")
        c.width, c.segments = min(arrondi, p * 0.45, l * 0.3, h * 0.3), 3
    return o


def tige(a, b, rayon, m, parent, cotes=24):
    a, b = Vector(a), Vector(b)
    axe = (b - a).normalized()
    u = axe.orthogonal().normalized()
    v = axe.cross(u)
    s = [tuple(p + (u * math.cos(t) + v * math.sin(t)) * rayon) for p in (a, b) for t in (2 * math.pi * k / cotes for k in range(cotes))]
    f = [(k, (k + 1) % cotes, cotes + (k + 1) % cotes, cotes + k) for k in range(cotes)]
    maille("tige", s, f, m, parent, lisse=True, peint=rayon < 0.006)
    maille("bouts", s, [tuple(reversed(range(cotes))), tuple(range(cotes, 2 * cotes))], m, parent, peint=rayon < 0.006)


def cable(points, rayon, m, parent):
    c = bpy.data.curves.new("cable", "CURVE")
    c.dimensions, c.bevel_depth, c.bevel_resolution, c.resolution_u = "3D", rayon, 4, 16
    s = c.splines.new("BEZIER")
    s.bezier_points.add(len(points) - 1)
    for p, ou in zip(s.bezier_points, points):
        p.co, p.handle_left_type, p.handle_right_type = ou, "AUTO", "AUTO"
    c.materials.append(m)
    o = bpy.data.objects.new("cable", c)
    o["peint"] = rayon < 0.004
    o.parent = parent
    monde.objects.link(o)


def texte(mots, x, y, z, taille, m, parent, angle=0.0):
    c = bpy.data.curves.new("texte", "FONT")
    c.body, c.size, c.align_x, c.align_y, c.extrude = mots, taille, "CENTER", "CENTER", 0.0001
    c.materials.append(m)
    o = bpy.data.objects.new("texte", c)
    o.parent, o.location, o.rotation_euler = parent, (x, y, z), (0, 0, math.radians(angle))
    o["peint"] = True
    monde.objects.link(o)


def vis(x, y, z, r, parent):
    tige((x, y, z), (x, y, z + r * 0.35), r * 1.5, GRIS, parent, 16)
    tige((x, y, z + r * 0.35), (x, y, z + r * 1.1), r, ARGENT, parent, 6)


def etiquette(mots, x, y, parent, l=0.05, h=0.016, angle=0.0, z=0.0):
    boite(x, y, z, l, h, 0.0012, ETIQUETTE, parent, angle, 0)
    texte(mots, x, y, z + 0.0014, h * 0.62, ENCRE, parent, angle)


def velcro(x, y, parent, c=0.022, angle=0.0, z=0.0):
    boite(x, y, z, c, c, 0.002, VELCRO, parent, angle, 0)


def rampe(a, b, parent, haut=0.045):
    """Une rampe bleue où s'accrocher, sur deux pieds d'acier."""
    a, b = Vector((*a, 0)), Vector((*b, 0))
    axe, leve = (b - a).normalized(), Vector((0, 0, haut))
    tige(a + leve + axe * 0.012, b + leve - axe * 0.012, 0.0125, BLEU, parent, 32)
    for p, s in ((a, 1), (b, -1)):
        angle = math.degrees(math.atan2(axe.y, axe.x))
        boite(p.x, p.y, 0, 0.044, 0.036, 0.007, GRIS, parent, angle, 0.002)
        tige(p, p + leve, 0.0105, ARGENT, parent)
        tige(p + leve - axe * s * 0.008, p + leve + axe * s * 0.03, 0.0155, ARGENT, parent, 32)
        for c in (-1, 1):
            q = p + axe * 0.016 * c
            vis(q.x + axe.y * 0.012 * c, q.y - axe.x * 0.012 * c, 0.007, 0.0028, parent)


# ---- Un hublot : des cadres de plus en plus profonds, comme des marches
def contour(l, h, r, ecart, n=14):
    l, h, r = l / 2 + ecart, h / 2 + ecart, max(0.004, r + ecart)
    points = []
    for cx, cy, depart in ((l - r, h - r, 0), (-l + r, h - r, 90), (-l + r, -h + r, 180), (l - r, -h + r, 270)):
        points += [(cx + r * math.cos(t), cy + r * math.sin(t)) for t in (math.radians(depart + 90 * k / n) for k in range(n + 1))]
    return points


def regulier(points, pas):
    """Des points tous les `pas` le long du contour fermé, avec la direction du contour."""
    p = [Vector(q) for q in points]
    cotes = [(a, b) for a, b in zip(p, p[1:] + p[:1]) if (b - a).length > 1e-6]
    total = sum((b - a).length for a, b in cotes)
    nombre = round(total / pas)
    sortie, suivant, fait = [], 0.0, 0.0
    for a, b in cotes:
        d = (b - a).length
        while suivant < fait + d - 1e-9 and len(sortie) < nombre:
            q = a + (b - a) * ((suivant - fait) / d)
            sortie.append((q.x, q.y, math.degrees(math.atan2(b.y - a.y, b.x - a.x))))
            suivant += total / nombre
        fait += d
    return sortie


def hublot(y0, l, h, r, parent, bas, haut, cote):
    centre = repere("hublot", (0, y0, 0), 0)
    centre.parent = parent

    def bande(e1, z1, e2, z2, m):
        a, b = contour(l, h, r, e1), contour(l, h, r, e2)
        n = len(a)
        maille("bande", [(*p, z1) for p in a] + [(*p, z2) for p in b], [(k, (k + 1) % n, n + (k + 1) % n, n + k) for k in range(n)], m, centre, lisse=True)

    marches = [
        (0.066, 0.000, 0.066, 0.010, GRIS), (0.066, 0.010, 0.064, 0.012, ARGENT), (0.064, 0.012, 0.047, 0.012, MARCHE), (0.047, 0.012, 0.045, 0.010, ARGENT),
        (0.045, 0.010, 0.045, -0.014, MARCHE), (0.045, -0.014, 0.039, -0.014, MARCHE), (0.039, -0.014, 0.037, -0.011, JOINT), (0.037, -0.011, 0.034, -0.011, JOINT), (0.034, -0.011, 0.033, -0.030, JOINT),
        (0.033, -0.030, 0.019, -0.030, MARCHE), (0.019, -0.030, 0.018, -0.027, JOINT), (0.018, -0.027, 0.0155, -0.027, JOINT), (0.0155, -0.027, 0.015, -0.046, JOINT),
        (0.015, -0.046, 0.009, -0.046, ARGENT), (0.009, -0.046, 0.0085, -0.082, MANCHON), (0.0085, -0.082, 0.0055, -0.083, ARGENT), (0.0055, -0.083, 0.005, -0.125, MANCHON), (0.005, -0.125, -0.003, -0.128, ECRU), (-0.003, -0.128, -0.004, -0.150, ECRU),
    ]
    for m in marches:
        bande(*m)
    # Le panneau autour, percé.
    bord = contour(l, h, r, 0.066)
    dehors = []
    for x, y in bord:
        k = min(cote / max(abs(x), 1e-6), (haut - y0 if y > 0 else y0 - bas) / max(abs(y), 1e-6))
        dehors.append((x * k, y * k))
    # Les coins du panneau, sinon coupés en biais.
    n = len(bord)
    sommets = [(*p, 0) for p in bord] + [(*p, 0) for p in dehors]
    faces = [(k, n + k, n + (k + 1) % n, (k + 1) % n) for k in range(n)]
    for cx, cy in ((cote, haut - y0), (-cote, haut - y0), (-cote, bas - y0), (cote, bas - y0)):
        for k in range(n):
            a, b = dehors[k], dehors[(k + 1) % n]
            if (abs(a[0]) > cote - 1e-4 and a[0] * cx > 0 and abs(b[1] - cy) < 1e-6) or (abs(b[0]) > cote - 1e-4 and b[0] * cx > 0 and abs(a[1] - cy) < 1e-6):
                sommets.append((cx, cy, 0))
                faces.append((n + k, len(sommets) - 1, n + (k + 1) % n))
    maille("panneau", sommets, faces, BLANC, centre)
    for x, y, a in regulier(contour(l, h, r, 0.0555), 0.062):
        vis(x, y, 0.012, 0.0042, centre)
    # La glissière crantée entre les deux joints.
    for x, y, a in regulier(contour(l, h, r, 0.026), 0.0125):
        boite(x, y, -0.030, 0.0062, 0.0075, 0.004, GRIS, centre, a, 0)
    return centre


def plan(nom, origine, droite, haut):
    """Un repère posé sur une paroi : x le long de `droite`, y le long de `haut`, z vers la pièce."""
    x, y = Vector(droite).normalized(), Vector(haut).normalized()
    z = x.cross(y)
    o = bpy.data.objects.new(nom, None)
    m = o.matrix_world.to_3x3()
    m.col[0], m.col[1], m.col[2] = x, y, z
    o.matrix_world = m.to_4x4()
    o.location = origine
    monde.objects.link(o)
    return o


def panneau(x, y, l, h, m, parent, z=0.0, p=0.012, coins=True):
    boite(x, y, z, l, h, p, m, parent, 0, 0.004)
    if coins:
        for a in (-1, 1):
            for b in (-1, 1):
                vis(x + a * (l / 2 - 0.018), y + b * (h / 2 - 0.018), z + p, 0.0042, parent)


def prise(x, y, r, parent, z, m=None):
    """Un connecteur rond vissé."""
    tige((x, y, z), (x, y, z + r * 0.5), r * 1.35, GRIS, parent, 20)
    tige((x, y, z + r * 0.5), (x, y, z + r * 1.6), r, m or ARGENT, parent, 20)
    tige((x, y, z + r * 1.6), (x, y, z + r * 1.62), r * 0.72, ENCRE, parent, 16)


def poignee(x, y, l, parent, z, debout=False):
    a, b = ((0, -l / 2), (0, l / 2)) if debout else ((-l / 2, 0), (l / 2, 0))
    cable([(x + a[0], y + a[1], z), (x + a[0] * 0.96, y + a[1] * 0.96, z + 0.026), (x + b[0] * 0.96, y + b[1] * 0.96, z + 0.026), (x + b[0], y + b[1], z)], 0.0055, ARGENT, parent)


def notice(x, y, l, h, parent, z, angle=0.0, titre=None):
    """Une feuille de consignes scotchée : un titre de couleur et des lignes trop petites pour être lues."""
    boite(x, y, z, l, h, 0.0010, PAPIER, parent, angle, 0)
    boite(x, y + h / 2 - 0.009, z + 0.0010, l * 0.9, 0.010, 0.0004, random.choice((BLEU, ROUGE, VERT_MAT, GRIS_TEXTE)), parent, angle, 0)
    for k in range(int(h / 0.011) - 2):
        boite(x - l * 0.05 * random.random(), y + h / 2 - 0.023 - k * 0.011, z + 0.0010, l * random.uniform(0.5, 0.8), 0.0032, 0.0003, GRIS_TEXTE, parent, angle, 0)
    for c in (-1, 1):
        boite(x + c * l * 0.42, y + h / 2, z + 0.0012, 0.022, 0.012, 0.0004, VELCRO, parent, angle + 40 * c, 0)


MOTS = ["ALIMENTATION 28 V", "FLUIDES", "VIDE", "AZOTE", "EAU", "DONNÉES", "BIOLOGIE", "PHYSIOLOGIE", "CENTRIFUGE", "INCUBATEUR", "AIR", "REFROIDISSEMENT", "VIDÉO", "MATÉRIAUX", "STOCKAGE", "CAPTEURS"]


def titre(x, y, parent, z, taille=0.017):
    texte(random.choice(MOTS), x, y, z + 0.0006, taille, GRIS_TEXTE, parent)


def drapeau(x, y, parent, z, teintes, debout=True, l=0.10):
    """Trois bandes de couleur cousues sur la toile."""
    for k, m in enumerate(teintes):
        if debout:
            boite(x + (k - 1) * l / 3, y, z, l / 3, l * 0.62, 0.0012, m, parent, 0, 0)
        else:
            boite(x, y + (1 - k) * l * 0.62 / 3, z, l, l * 0.62 / 3, 0.0012, m, parent, 0, 0)


def tuyau(points, rayon, m, parent):
    """Un tuyau annelé."""
    cable(points, rayon, m, parent)
    suite = []
    for a, b in zip(points, points[1:]):
        a, b = Vector(a), Vector(b)
        n = max(2, int((b - a).length / (rayon * 1.1)))
        suite += [a.lerp(b, k / n) for k in range(n)]
    lisse = [sum((suite[max(0, min(len(suite) - 1, i + d))] for d in range(-6, 7)), Vector()) / 13 for i in range(len(suite))]
    o = bpy.data.curves.new("anneaux", "CURVE")
    o.dimensions, o.bevel_depth, o.bevel_resolution = "3D", rayon * 0.22, 2
    for a, b in zip(lisse, lisse[1:]):
        d = b - a
        if d.length < 1e-6:
            continue
        u = d.orthogonal().normalized()
        v = d.normalized().cross(u)
        s = o.splines.new("POLY")
        s.points.add(13)
        for k, q in enumerate(s.points):
            w = a + (u * math.cos(k * math.pi / 7) + v * math.sin(k * math.pi / 7)) * rayon
            q.co = (*w, 1)
        s.use_cyclic_u = True
    o.materials.append(GRIS if m is ARGENT else m)
    e = bpy.data.objects.new("anneaux", o)
    e.parent, e["peint"] = parent, True
    monde.objects.link(e)


def camera(x, y, parent, z, angle=0.0):
    """Un appareil photo au bout d'un bras articulé."""
    tige((x, y, z), (x + 0.02, y + 0.03, z + 0.09), 0.010, ARGENT, parent)
    tige((x + 0.02, y + 0.03, z + 0.09), (x - 0.02, y + 0.09, z + 0.15), 0.010, ARGENT, parent)
    boite(x - 0.02, y + 0.12, z + 0.12, 0.13, 0.09, 0.07, ENCRE, parent, angle, 0.012)
    tige((x - 0.02, y + 0.12, z + 0.18), (x - 0.02, y + 0.12, z + 0.27), 0.036, MARCHE, parent, 40)
    tige((x - 0.02, y + 0.12, z + 0.27), (x - 0.02, y + 0.12, z + 0.285), 0.040, ENCRE, parent, 40)
    tige((x - 0.02, y + 0.12, z + 0.285), (x - 0.02, y + 0.12, z + 0.286), 0.031, ECRAN, parent, 40)


def casque(x, y, parent, z):
    """Des écouteurs accrochés par leur arceau."""
    cable([(x - 0.07, y - 0.05, z + 0.03), (x - 0.06, y + 0.04, z + 0.03), (x, y + 0.075, z + 0.03), (x + 0.06, y + 0.04, z + 0.03), (x + 0.07, y - 0.05, z + 0.03)], 0.007, ENCRE, parent)
    for c in (-1, 1):
        tige((x + c * 0.085, y - 0.06, z + 0.03), (x + c * 0.05, y - 0.06, z + 0.03), 0.033, VERT_MAT, parent, 32)
    cable([(x - 0.07, y - 0.09, z + 0.03), (x - 0.05, y - 0.18, z + 0.06), (x + 0.03, y - 0.22, z + 0.03), (x + 0.05, y - 0.34, z + 0.02)], 0.004, ENCRE, parent)


def ordinateur(x, y, z, parent, angle=0.0, l=0.34):
    boite(x, y, z, l, l * 0.68, 0.018, ENCRE, parent, angle, 0.006)
    boite(x, y, z + 0.018, l * 0.9, l * 0.57, 0.0008, ECRAN, parent, angle, 0)
    for k in range(6):
        boite(x - l * random.uniform(0.10, 0.20), y + l * (0.2 - k * 0.075), z + 0.0188, l * random.uniform(0.18, 0.38), l * 0.014, 0.0004, TEXTE_ECRAN, parent, angle, 0)
    courbe_ecran(x, y, z, l, parent, angle)
    for c in (-1, 1):
        velcro(x + c * l * 0.47, y + l * 0.31, parent, 0.022, 0, z + 0.018)


def courbe_ecran(x, y, z, l, parent, angle):
    c, s = math.cos(math.radians(angle)), math.sin(math.radians(angle))
    q = [(l * (0.08 + 0.32 * k / 9), l * (0.03 + 0.11 * math.sin(k * 0.9 + x * 9) * (0.4 + k / 15))) for k in range(10)]
    cable([(x + a * c - b * s, y + a * s + b * c, z + 0.0192) for a, b in q], 0.0016, VERT, parent)
    for k in range(7):
        h = l * random.uniform(0.02, 0.10)
        boite(x + l * (0.10 + k * 0.045) * c, y - l * 0.2 + h / 2, z + 0.0188, l * 0.026, h, 0.0004, AMBRE if k == 4 else TEXTE_ECRAN, parent, angle, 0)


def sac(x, y, l, h, p, parent, z=0.0, angle=0.0, m=None):
    """Un sac de transport en toile, bombé, tenu par deux sangles."""
    o = boite(x, y, z, l, h, p, m or SAC, parent, angle, 0)
    o["peint"] = False
    d = o.modifiers.new("decoupe", "SUBSURF")
    d.levels = d.render_levels = 4
    o.data.attributes.new("crease_edge", "FLOAT", "EDGE").data.foreach_set("value", [0.72] * len(o.data.edges))
    bruit = bpy.data.textures.new("plis", "CLOUDS")
    bruit.noise_scale = 0.16
    f = o.modifiers.new("plis", "DISPLACE")
    f.texture, f.strength, f.texture_coords = bruit, 0.035, "GLOBAL"
    c, s = math.cos(math.radians(angle)), math.sin(math.radians(angle))
    for k in (-0.22, 0.24):
        q = [(k * l, -h * 0.5, z), (k * l, -h * 0.49, z + p * 0.93), (k * l, 0, z + p * 1.03), (k * l, h * 0.49, z + p * 0.93), (k * l, h * 0.5, z)]
        cable([(x + a * c - b * s, y + a * s + b * c, e) for a, b, e in q], 0.0075, VELCRO, parent)
        boite(x + k * l * c, y + k * l * s, z + p * 1.03, 0.030, 0.042, 0.008, ENCRE, parent, angle, 0.002)
    if l > 0.3 and h > 0.3:
        etiquette(f"N° {random.randint(100, 999)}", x + 0.02, y + h * 0.28, parent, 0.11, 0.045, angle, z + p * 1.02)


def baie(x0, l, h, parent, genre):
    """Une baie d'expériences, du sol au plafond ; `x0` : son bord gauche."""
    milieu = x0 + l / 2
    boite(milieu, 0, 0, l - 0.016, h - 0.01, 0.02, CREME if genre % 2 else BLANC, parent, 0, 0.006)
    z = 0.02
    for c in (-1, 1):  # les rails percés, de chaque côté
        boite(milieu + c * (l / 2 - 0.028), 0, z, 0.030, h - 0.03, 0.008, GRIS, parent, 0, 0)
        for k in range(int(h / 0.05)):
            tige((milieu + c * (l / 2 - 0.028), -h / 2 + 0.04 + k * 0.05, z + 0.008), (milieu + c * (l / 2 - 0.028), -h / 2 + 0.04 + k * 0.05, z + 0.0084), 0.0055, ENCRE, parent, 10)
    large, y = l - 0.115, h / 2 - 0.03
    while y > -h / 2 + 0.14:
        haut = min(random.choice((0.16, 0.20, 0.24, 0.30, 0.36)), y + h / 2 - 0.02)
        ou = y - haut / 2
        sorte = random.choice((0, 0, 1, 2, 3, 4, 5, 6, 7, 7, 7, 8, 8, 9)) if haut > 0.17 else random.choice((0, 1, 7, 7))
        if sorte == 0:  # un tiroir de métal, ses prises et ses voyants
            panneau(milieu, ou, large, haut - 0.012, METAL, parent, z, 0.022)
            for k in range(random.randint(4, 7)):
                prise(milieu - large * 0.38 + k * 0.066, ou + random.choice((-0.25, 0.1)) * haut, random.choice((0.013, 0.017)), parent, z + 0.022)
            titre(milieu - large * 0.2, ou + haut * 0.36, parent, z + 0.022, 0.013)
            for k in range(5):
                boite(milieu + large * 0.22 + k * 0.022, ou + haut * 0.28, z + 0.022, 0.009, 0.009, 0.002, VERT if random.random() < 0.75 else AMBRE, parent, 0, 0)
            poignee(milieu + large * 0.44, ou, haut * 0.6, parent, z + 0.022, True)
            poignee(milieu - large * 0.46, ou, haut * 0.6, parent, z + 0.022, True)
        elif sorte == 1:  # deux casiers blancs
            for c in (-1, 1):
                panneau(milieu + c * large / 4, ou, large / 2 - 0.01, haut - 0.012, random.choice((BLANC, CREME, METAL)), parent, z, 0.016)
                titre(milieu + c * large / 4, ou - haut * 0.36, parent, z + 0.016, 0.012)
                poignee(milieu + c * large / 4, ou - haut * 0.22, 0.10, parent, z + 0.016)
                notice(milieu + c * large / 4 - 0.05, ou + haut * 0.2, 0.09, 0.05, parent, z + 0.016)
        elif sorte == 2:  # une grille d'air et deux boutons
            panneau(milieu, ou, large, haut - 0.012, BLANC, parent, z, 0.018)
            for k in range(int((haut - 0.06) / 0.014)):
                boite(milieu - large * 0.18, ou + haut / 2 - 0.045 - k * 0.014, z + 0.018, large * 0.5, 0.006, 0.0008, ENCRE, parent, 0, 0)
            for c in (0.24, 0.38):
                tige((milieu + large * c, ou, z + 0.018), (milieu + large * c, ou, z + 0.045), 0.024, ENCRE, parent, 28)
                boite(milieu + large * c, ou + 0.01, z + 0.045, 0.004, 0.022, 0.001, ETIQUETTE, parent, 30, 0)
        elif sorte == 3:  # un écran et ses touches
            panneau(milieu, ou, large, haut - 0.012, METAL, parent, z, 0.020)
            ordinateur(milieu - large * 0.2, ou, z + 0.02, parent, 0, min(0.30, haut * 1.1))
            for i in range(3):
                for j in range(3):
                    boite(milieu + large * 0.22 + i * 0.042, ou + 0.045 - j * 0.042, z + 0.02, 0.03, 0.03, 0.008, BOITIER, parent, 0, 0.003)
        elif sorte == 4:  # une porte ronde de caisson
            panneau(milieu, ou, large, haut - 0.012, CREME, parent, z, 0.018)
            r = haut * 0.34
            tige((milieu, ou, z + 0.018), (milieu, ou, z + 0.035), r, GRIS, parent, 48)
            tige((milieu, ou, z + 0.035), (milieu, ou, z + 0.040), r * 0.78, MARCHE, parent, 48)
            for k in range(8):
                vis(milieu + r * 0.89 * math.cos(k * math.pi / 4), ou + r * 0.89 * math.sin(k * math.pi / 4), z + 0.035, 0.0045, parent)
            notice(milieu - large * 0.38, ou, 0.08, haut * 0.45, parent, z + 0.018)
            boite(milieu + large * 0.38, ou + haut * 0.2, z + 0.018, 0.07, 0.03, 0.001, JAUNE, parent, 0, 0)
        elif sorte == 5:  # une housse de toile
            sac(milieu, ou, large, haut - 0.02, 0.05, parent, z, 0, MATELAS)
        elif sorte == 7:  # un champ de connecteurs, entourés de traits et de noms
            m = random.choice((BLANC, BLANC, METAL))
            panneau(milieu, ou, large, haut - 0.012, m, parent, z, 0.018)
            f = z + 0.018
            titre(milieu - large * 0.2, ou + haut / 2 - 0.032, parent, f)
            n, lignes = 9, max(1, int((haut - 0.07) / 0.062))
            for j in range(lignes):
                yy = ou + haut / 2 - 0.078 - j * 0.062
                a = random.randint(0, 2)
                for i in range(a, n):
                    if random.random() < 0.82:
                        prise(milieu - large * 0.42 + i * large * 0.105, yy, random.choice((0.010, 0.013, 0.016)), parent, f, random.choice((None, None, None, LAITON, ENCRE, BLEU)))
                for e in (-0.031, 0.027):
                    boite(milieu, yy + e, f, large * 0.92, 0.0016, 0.0003, GRIS_TEXTE, parent, 0, 0)
                for i in range(n):
                    boite(milieu - large * 0.42 + i * large * 0.105, yy + 0.0225, f, 0.026, 0.0045, 0.0003, GRIS_TEXTE, parent, 0, 0)
        elif sorte == 8:  # une niche ouverte : cylindres, rails et tuyaux
            boite(milieu, ou, z - 0.012, large, haut - 0.012, 0.004, MARCHE, parent, 0, 0)
            for e in (-1, 1):
                boite(milieu, ou + e * (haut / 2 - 0.014), z, large, 0.018, 0.05, GRIS, parent, 0, 0.002)
                boite(milieu + e * (large / 2 - 0.01), ou, z, 0.018, haut - 0.04, 0.05, GRIS, parent, 0, 0.002)
            for k in range(3):
                x = milieu - large * 0.30 + k * large * 0.24
                rr = random.choice((0.030, 0.038, 0.045))
                hh = haut * 0.34
                tige((x, ou - hh, z + 0.045), (x, ou + hh, z + 0.045), rr, random.choice((ARGENT, GRIS, METAL, BLANC)), parent, 36)
                for e in (-0.7, 0.0, 0.7):
                    tige((x, ou + e * hh - 0.006, z + 0.045), (x, ou + e * hh + 0.006, z + 0.045), rr * 1.10, GRIS, parent, 36)
                etiquette(f"{random.randint(1, 9)}{random.choice('ABCD')}", x, ou + hh * 0.35, parent, 0.032, 0.018, 0, z + 0.045 + rr)
            tuyau([(milieu + large * 0.30, ou - haut * 0.4, z + 0.03), (milieu + large * 0.36, ou, z + 0.07), (milieu + large * 0.30, ou + haut * 0.4, z + 0.03)], 0.014, ARGENT, parent)
            tuyau([(milieu + large * 0.40, ou - haut * 0.4, z + 0.03), (milieu + large * 0.41, ou, z + 0.05), (milieu + large * 0.40, ou + haut * 0.4, z + 0.03)], 0.010, CABLE_BLEU, parent)
        elif sorte == 9:  # une boîte à gants : hublot sombre et deux manchons
            panneau(milieu, ou, large, haut - 0.012, BLANC, parent, z, 0.022)
            boite(milieu, ou + haut * 0.14, z + 0.022, large * 0.72, haut * 0.40, 0.008, GRIS, parent, 0, 0.004)
            boite(milieu, ou + haut * 0.14, z + 0.030, large * 0.66, haut * 0.33, 0.001, MARCHE, parent, 0, 0)
            for e in (-1, 1):
                tige((milieu + e * large * 0.18, ou - haut * 0.26, z + 0.022), (milieu + e * large * 0.18, ou - haut * 0.26, z + 0.040), min(0.052, haut * 0.15), GRIS, parent, 40)
                tige((milieu + e * large * 0.18, ou - haut * 0.26, z + 0.040), (milieu + e * large * 0.18, ou - haut * 0.26, z + 0.043), min(0.042, haut * 0.12), TOILE, parent, 40)
            titre(milieu, ou - haut * 0.42, parent, z + 0.022, 0.014)
        else:  # un grand panneau lisse et ses feuilles
            panneau(milieu, ou, large, haut - 0.012, BLANC, parent, z, 0.014)
            notice(milieu - large * 0.25, ou, 0.12, haut * 0.6, parent, z + 0.014, random.uniform(-2, 2))
            velcro(milieu + large * 0.1, ou + haut * 0.2, parent, 0.026, random.uniform(-9, 9), z + 0.014)
            velcro(milieu + large * 0.3, ou - haut * 0.15, parent, 0.026, random.uniform(-9, 9), z + 0.014)
            boite(milieu + large * 0.33, ou + haut * 0.2, z + 0.014, 0.05, 0.03, 0.001, ROUGE if random.random() < 0.4 else BLEU, parent, 0, 0)
        y -= haut


# ---- La paroi du fond, avec les deux hublots
OUVERTURE_1, OUVERTURE_2 = (0.815, 0.625), (0.835, 0.490)
MILIEU, BORD = 0.098, 0.53  # entre les hublots ; la demi-largeur des panneaux qui les portent
y1, y2 = MILIEU + OUVERTURE_1[1] / 2, -MILIEU - OUVERTURE_2[1] / 2
haut, bas = y1 + OUVERTURE_1[1] / 2 + 0.085, y2 - OUVERTURE_2[1] / 2 - 0.085
mur = plan("mur", (0, 0, 0), (1, 0, 0), (0, 1, 0))
h1 = hublot(y1, *OUVERTURE_1, 0.095, mur, 0, haut, BORD)
h2 = hublot(y2, *OUVERTURE_2, 0.085, mur, bas, 0, BORD)
montant = repere("montant", (0, 0, 0.0), 0)
boite(0, 0, 0, 2 * BORD, 0.036, 0.008, GRIS, montant)
for k in range(-8, 9):
    vis(k * 0.06 + 0.03, 0, 0.008, 0.0036, montant)
rampe((-0.20, 0.0), (0.17, 0.0), repere("devant", (0, 0, 0.008), 0), 0.05)
for mots, x in (("FENÊTRE 1", -0.36), ("FENÊTRE 2", 0.36)):
    etiquette(mots, x, 0, montant, 0.088, 0.019, 0, 0.0125)
for h, d, x, c in ((h1, OUVERTURE_1, 0.03, 1), (h2, OUVERTURE_2, -0.16, 1), (h1, OUVERTURE_1, 0.12, -1)):
    boite(x, c * (d[1] / 2 + 0.038), 0.002, 0.016, 0.05, 0.0015, ORANGE, h, 3, 0)
# Au-dessus et au-dessous des hublots
milieu = (haut + PLAFOND) / 2
panneau(0, milieu, 2 * BORD, PLAFOND - haut, BLANC, mur, -0.012, 0.014)
boite(0, milieu + 0.01, 0.002, 0.62, 0.17, 0.004, DRAPEAU, mur, 0, 0)
texte("COLUMBUS", 0, milieu + 0.030, 0.007, 0.088, ETIQUETTE, mur)
texte("LABORATOIRE EUROPÉEN", 0, milieu - 0.040, 0.007, 0.029, ETIQUETTE, mur)
milieu = (bas + SOL) / 2
panneau(0, milieu, 2 * BORD, bas - SOL, BLANC, mur, -0.012, 0.014)
rampe((-0.34, bas - 0.05), (0.34, bas - 0.05), mur, 0.055)
boite(0.02, milieu - 0.035, 0.002, 0.46, 0.17, 0.035, MARCHE, mur, 0, 0.006)
for i in range(6):
    x = -0.155 + i * 0.043
    tige((x, milieu + 0.005, 0.037), (x + 0.001, milieu + (0.014 if i % 3 else -0.004), 0.060), 0.0036, ARGENT, mur, 12)
    cable([(x - 0.014, milieu + 0.005, 0.037), (x - 0.013, milieu + 0.005, 0.062), (x + 0.013, milieu + 0.005, 0.062), (x + 0.014, milieu + 0.005, 0.037)], 0.0022, ARGENT, mur)
    boite(x, milieu - 0.045, 0.037, 0.026, 0.022, 0.006, BOITIER, mur, 0, 0.002)
    boite(x, milieu - 0.041, 0.043, 0.012, 0.0035, 0.0008, AMBRE if i == 4 else VERT, mur, 0, 0)
    etiquette(f"S{i + 1}", x, milieu - 0.075, mur, 0.022, 0.010, 0, 0.037)
tige((0.19, milieu - 0.03, 0.037), (0.19, milieu - 0.03, 0.062), 0.024, ROUGE, mur, 40)
notice(-0.37, milieu - 0.02, 0.13, 0.15, mur, 0.002, 2)
notice(0.39, milieu - 0.02, 0.12, 0.13, mur, 0.002, -3)
BANDES = {"fr": (BLEU, ETIQUETTE, ROUGE), "it": (VERT_MAT, ETIQUETTE, ROUGE), "de": (ENCRE, ROUGE, JAUNE)}
drapeau(-0.42, (haut + PLAFOND) / 2 + 0.01, mur, 0.002, BANDES["fr"])
drapeau(0.42, (haut + PLAFOND) / 2 + 0.01, mur, 0.002, BANDES["de"], False)
for x, y in ((-0.49, 0.9), (0.49, 0.9), (-0.49, -0.72), (0.49, -0.72)):
    velcro(x, y, mur, 0.024, random.uniform(-10, 10), 0.002)
etiquette("DIRECT NASA · CAMÉRAS EXTÉRIEURES", 0, bas - 0.012, mur, 0.34, 0.017, 0, 0.002)
# De chaque côté : sacs, ordinateurs, rampes, câbles
for c in (-1, 1):
    x = c * (BORD + COTE) / 2
    large = COTE - BORD
    boite(x, 0.05, -0.02, large, 2.14, 0.02, CREME, mur, 0, 0)
    boite(c * (BORD + 0.02), 0.05, 0, 0.034, 2.1, 0.012, GRIS, mur, 0, 0)
    for k in range(40):
        tige((c * (BORD + 0.02), -0.97 + k * 0.052, 0.012), (c * (BORD + 0.02), -0.97 + k * 0.052, 0.0124), 0.0055, ENCRE, mur, 10)
    sac(x + c * 0.02, 0.83, 0.42, 0.34, 0.16, mur, 0, 2 * c, MATELAS)
    sac(x + c * 0.02, 0.44, 0.40, 0.36, 0.14, mur, 0, -2 * c, BEIGE if c > 0 else SAC)
    drapeau(x, 0.86, mur, 0.17, BANDES["it"] if c < 0 else BANDES["fr"], True, 0.08)
    casque(x - c * 0.06, 0.60, mur, 0.14)
    sac(x + c * 0.02, -0.40, 0.42, 0.36, 0.17, mur, 0, c)
    sac(x + c * 0.02, -0.80, 0.42, 0.34, 0.15, mur, 0, -2 * c, MATELAS)
    ordinateur(x, 0.03, 0.10, mur, 3 * c, 0.37)
    cable([(x, 0.03, 0.0), (x, 0.03, 0.10)], 0.02, MARCHE, mur)
    rampe((c * (BORD + 0.065), -0.66), (c * (BORD + 0.065), -0.20), mur, 0.05)
    rampe((c * (BORD + 0.065), 0.28), (c * (BORD + 0.065), 0.74), mur, 0.05)
    cable([(x, -0.10, 0.10), (x + 0.10 * c, -0.17, 0.20), (x - 0.05, -0.24, 0.15), (x + 0.16 * c, -0.28, 0.06), (c * 1.0, -0.20, 0.03)], 0.006, CABLE_BLANC, mur)
    cable([(x + 0.03, -0.10, 0.10), (x - 0.06 * c, -0.20, 0.17), (x + 0.02, -0.22, 0.20), (c * 1.02, -0.16, 0.05)], 0.005, CABLE_BLEU, mur)

# ---- Les deux côtés : quatre baies chacun
LARGE = FOND / 4
debout = PLAFOND - SOL - 2 * COIN
centre_y = (PLAFOND + SOL) / 2
gauche = plan("gauche", (-COTE, centre_y, FOND), (0, 0, -1), (0, 1, 0))
droite = plan("droite", (COTE, centre_y, 0), (0, 0, 1), (0, 1, 0))
for cote in (gauche, droite):
    boite(FOND / 2, 0, -0.03, FOND + 0.1, debout + 0.2, 0.028, MARCHE, cote, 0, 0)  # rien ne se voit entre deux baies
    for k in range(4):
        baie(k * LARGE, LARGE, debout, cote, 1 + k + (cote is droite))
        if k:
            rampe((k * LARGE, -0.52), (k * LARGE, 0.50), cote, 0.06)
    for k in range(1, 4):
        tuyau([(k * LARGE + 0.05, 0.70, 0.02), (k * LARGE + 0.065, 0.30, 0.055), (k * LARGE + 0.05, -0.15, 0.045), (k * LARGE + 0.07, -0.72, 0.02)], 0.013, ARGENT if k % 2 else CABLE_BLANC, cote)
        for n in range(5):  # un faisceau de câbles le long du rail
            cable([(k * LARGE - 0.045 - n * 0.008, 0.72 - i * 0.24, 0.035 + random.uniform(0, 0.03)) for i in range(7)], random.choice((0.0045, 0.006)), random.choice((CABLE_BLANC, ENCRE, CABLE_BLEU, CUIVRE, ROUGE_CABLE, VELCRO)), cote)
        for i in range(6):
            boite(k * LARGE - 0.061, 0.60 - i * 0.24, 0.03, 0.055, 0.014, 0.045, ENCRE, cote, 0, 0.003)
    camera((1.35 if cote is droite else 2.45) * LARGE, 0.42, cote, 0.02, 12)
    casque((2.6 if cote is droite else 1.5) * LARGE, 0.36, cote, 0.03)
    for k in range(4):
        notice((k + random.uniform(0.25, 0.75)) * LARGE, random.uniform(-0.45, 0.55), 0.13, 0.17, cote, 0.046, random.uniform(-5, 5))
        drapeau((k + random.uniform(0.25, 0.75)) * LARGE, random.choice((0.64, -0.62)), cote, 0.046, random.choice(list(BANDES.values())), random.random() < 0.6, 0.09)
    for k in range(4):  # un ordinateur sur son bras, des câbles qui flottent
        if (k + (cote is droite)) % 2:
            x = (k + 0.42) * LARGE
            tige((x, 0.0, 0.03), (x, 0.02, 0.20), 0.012, ARGENT, cote)
            ordinateur(x, 0.05, 0.20, cote, random.uniform(-6, 6), 0.36)
        for n in range(5):
            x = (k + random.uniform(0.15, 0.85)) * LARGE
            d = random.uniform(-0.25, 0.25)
            cable([(x, random.uniform(0.2, 0.6), 0.03), (x + d * 0.4, random.uniform(0.1, 0.3), random.uniform(0.07, 0.13)), (x + d, random.uniform(-0.3, 0.0), random.uniform(0.08, 0.14)), (x + d * 1.3, -0.72, 0.04)],
                  random.choice((0.005, 0.006, 0.008)), random.choice((CABLE_BLANC, CABLE_BLANC, CABLE_BLEU, ENCRE, CUIVRE, ROUGE_CABLE)), cote)

# ---- Plafond et sol : panneaux blancs, rampes bleues en travers, sacs sanglés
dessus = plan("dessus", (0, PLAFOND, 0), (1, 0, 0), (0, 0, 1))
dessous = plan("dessous", (0, SOL, FOND), (1, 0, 0), (0, 0, -1))
large = 2 * (COTE - COIN)
for ou in (dessus, dessous):
    boite(0, FOND / 2, -0.03, large + 0.1, FOND + 0.1, 0.028, MARCHE, ou, 0, 0)
for k in range(4):
    for c in (-1, 1):
        sac(c * large / 4, (k + 0.5) * LARGE, large / 2 - 0.02, LARGE - 0.08, 0.045, dessus, 0, 0, MATELAS)
        panneau(c * large / 4, (k + 0.5) * LARGE, large / 2 - 0.006, LARGE - 0.05, BLANC, dessous, 0, 0.016)
        notice(c * large * 0.28, (k + 0.3) * LARGE, 0.10, 0.07, dessous, 0.016)
        boite(c * large * 0.06, (k + 0.75) * LARGE, 0.016, 0.03, 0.02, 0.001, JAUNE, dessous, 0, 0)
        notice(c * large * 0.12, (k + 0.62) * LARGE, 0.08, 0.11, dessous, 0.016)
        etiquette(f"SOL {k + 1}{'AB'[c > 0]}", c * large * 0.40, (k + 0.12) * LARGE, dessous, 0.09, 0.024, 0, 0.016)
        for n in range(7):
            vis(c * (0.03 + n * 0.11), (k + 0.055) * LARGE, 0.016, 0.0045, dessous)
            vis(c * (0.03 + n * 0.11), (k + 0.945) * LARGE, 0.016, 0.0045, dessous)
    boite(0, k * LARGE, 0, large, 0.042, 0.03, GRIS, dessus, 0, 0.003)
    boite(0, k * LARGE, 0, large, 0.042, 0.022, GRIS, dessous, 0, 0.003)
    if k:
        rampe((-0.42, k * LARGE), (0.42, k * LARGE), dessus, 0.085)
        rampe((-0.52, k * LARGE), (-0.06, k * LARGE), dessous, 0.06)
sac(-0.46, 0.62 * LARGE, 0.50, 0.62, 0.42, dessous, 0.02, 4)
sac(0.47, 1.45 * LARGE, 0.48, 0.70, 0.36, dessous, 0.02, -5)
sac(-0.48, 2.75 * LARGE, 0.44, 0.56, 0.30, dessous, 0.02, -3)
boite(0.42, 2.6 * LARGE, 0.016, 0.30, 0.34, 0.002, LAITON, dessous, 0, 0)

# Une goulotte d'air au milieu du plafond, avec ses grilles et ses voyants
boite(0, FOND / 2, 0, 0.11, FOND, 0.05, GRIS, dessus, 0, 0.004)
for k in range(4):
    for n in range(14):
        boite(0, (k + 0.24) * LARGE + n * 0.036, 0.05, 0.075, 0.014, 0.0008, ENCRE, dessus, 0, 0)
    etiquette(f"AIR {k + 1}", 0, (k + 0.14) * LARGE, dessus, 0.075, 0.022, 0, 0.05)
    boite(0, (k + 0.84) * LARGE, 0.05, 0.02, 0.02, 0.002, VERT, dessus, 0, 0)

# ---- Les quatre angles coupés : lampes en haut, gaines et câbles en bas
racine = math.sqrt(2)
for c in (-1, 1):
    for en_haut in (True, False):
        y = PLAFOND if en_haut else SOL
        s = 1 if en_haut else -1
        vers = Vector((-c, -s, 0))  # vers la pièce
        long = Vector((0, 0, 1))
        travers = vers.cross(long)
        angle = plan("angle", (c * (COTE - COIN / 2), y - s * COIN / 2, 0), long, travers)
        boite(FOND / 2, 0, -0.02, FOND, COIN * racine, 0.02, GRIS if en_haut else MARCHE, angle, 0, 0)
        for k in range(4):
            x = (k + 0.5) * LARGE
            if en_haut:
                boite(x, 0, 0, 0.66, 0.17, 0.045, BOITIER, angle, 0, 0.008)
                boite(x, 0, 0.045, 0.58, 0.105, 0.006, TUBE, angle, 0, 0.002)
                boite(x + 0.42, 0, 0, 0.13, 0.20, 0.05, ENCRE, angle, 0, 0.004)
                for n in range(9):
                    boite(x + 0.42, -0.08 + n * 0.02, 0.05, 0.11, 0.008, 0.003, GRIS, angle, 0, 0)
            else:
                boite(x - 0.2, 0.02, 0, 0.26, 0.20, 0.08, random.choice((ENCRE, BOITIER, BLEU)), angle, random.uniform(-4, 4), 0.008)
                boite(x + 0.2, -0.03, 0, 0.18, 0.16, 0.06, random.choice((ENCRE, GRIS)), angle, random.uniform(-6, 6), 0.006)
                for n in range(3):
                    prise(x + 0.15 + n * 0.045, -0.03, 0.014, angle, 0.06)
        for n in range(5):
            e = -0.15 + n * 0.075
            cable([(FOND * i / 7, e + random.uniform(-0.03, 0.03), random.uniform(0.03, 0.10) if not en_haut else 0.02) for i in range(8)], random.choice((0.006, 0.009, 0.014)),
                  random.choice((CABLE_BLANC, CABLE_BLEU, ENCRE, GRIS, VELCRO)) if not en_haut else GRIS, angle)

# ---- L'entrée : la cloison, l'écoutille carrée aux coins ronds, puis le couloir d'où l'on vient
ouverture, rond = 1.22, 0.30
cloison = plan("cloison", (0, 0.05, FOND), (-1, 0, 0), (0, 1, 0))


def cadre(e1, z1, e2, z2, m, parent):
    a, b = contour(ouverture, ouverture, rond, e1, 20), contour(ouverture, ouverture, rond, e2, 20)
    n = len(a)
    maille("cadre", [(*p, z1) for p in a] + [(*p, z2) for p in b], [(k, (k + 1) % n, n + (k + 1) % n, n + k) for k in range(n)], m, parent, lisse=True)


dehors = contour(2.4, 2.4, 0.05, 0, 20)
dedans = contour(ouverture, ouverture, rond, 0.10, 20)
n = len(dedans)
maille("cloison", [(*p, 0) for p in dedans] + [(*p, 0) for p in dehors], [(k, n + k, n + (k + 1) % n, (k + 1) % n) for k in range(n)], BLANC, cloison)
for p in ((0.10, 0, 0.10, 0.03, GRIS), (0.10, 0.03, 0.055, 0.03, OLIVE), (0.055, 0.03, 0.045, 0.045, JOINT), (0.045, 0.045, 0.03, 0.045, JOINT), (0.03, 0.045, 0.02, 0.0, GRIS), (0.02, 0.0, 0.0, -0.02, SAC), (0.0, -0.02, 0.02, -0.34, SAC),
          (0.02, -0.34, 0.05, -0.36, GRIS), (0.05, -0.36, 0.075, -0.36, JOINT), (0.075, -0.36, 0.09, -0.36, GRIS), (0.09, -0.36, 0.16, -0.35, OLIVE)):
    cadre(*p, cloison)
for x, y, a in regulier(contour(ouverture, ouverture, rond, 0.078, 20), 0.11):
    vis(x, y, 0.03, 0.006, cloison)
boite(0, 0.84, 0, 0.42, 0.115, 0.004, ETIQUETTE, cloison, 0, 0)
texte("SORTIE", 0, 0.84, 0.006, 0.085, ROUGE, cloison)
for x in (-0.82, 0.82):
    notice(x, 0.35, 0.17, 0.24, cloison, 0.002)
    drapeau(x, 0.83, cloison, 0.002, BANDES["it"] if x < 0 else BANDES["de"], x < 0, 0.13)
    rampe((x * 0.95, -0.55), (x * 0.95, 0.05), cloison, 0.055)
    velcro(x, 0.62, cloison, 0.03, 5)
tige((0.80, -0.78, 0.07), (0.80, -0.56, 0.07), 0.05, ROUGE, cloison, 32)
couloir = plan("couloir", (0, 0.05, FOND + 0.35), (1, 0, 0), (0, 1, 0))
dehors = contour(2.6, 3.4, 0.05, 0, 20)
dedans = contour(ouverture, ouverture, rond, 0.16, 20)
maille("cloison du couloir", [(*p, 0) for p in dedans] + [(*p, 0) for p in dehors], [(k, (k + 1) % n, n + (k + 1) % n, n + k) for k in range(n)], BLANC, couloir)
for c in (-1, 1):
    texte("COLUMBUS →" if c < 0 else "← COLUMBUS", c * 0.98, 0.12, 0.003, 0.05, ENCRE, couloir)
    notice(c * 0.98, -0.16, 0.16, 0.24, couloir, 0.001)
    etiquette("URGENCE", c * 0.95, 0.42, couloir, 0.13, 0.035)
    boite(c * 0.95, 0.36, 0, 0.13, 0.05, 0.001, ROUGE, couloir, 0, 0)
    rampe((c * 0.84, -0.50), (c * 0.84, 0.30), couloir, 0.05)
# Un tube fermé derrière l'œil : rien ne doit manquer quand on se retourne.
fin = FOND + 2.4
for a, b, m in (((-1.3, -1.65), (-1.3, 1.75), CREME), ((1.3, 1.75), (1.3, -1.65), CREME), ((-1.3, 1.75), (1.3, 1.75), BLANC), ((1.3, -1.65), (-1.3, -1.65), BLANC)):
    maille("couloir", [(a[0], a[1], FOND + 0.35), (b[0], b[1], FOND + 0.35), (b[0], b[1], fin), (a[0], a[1], fin)], [(0, 1, 2, 3)], m, None)
maille("bout", [(-1.3, -1.65, fin), (1.3, -1.65, fin), (1.3, 1.75, fin), (-1.3, 1.75, fin)], [(3, 2, 1, 0)], BLANC, None)
# Au fond du couloir, l'écoutille fermée du module d'en face, des sacs et des rampes.
face = plan("en face", (0, 0.05, fin - 0.002), (-1, 0, 0), (0, 1, 0))
for e1, z1, e2, z2, m in ((0.0, 0, 0.0, 0.05, GRIS), (0.0, 0.05, 0.07, 0.05, OLIVE), (0.07, 0.05, 0.10, 0.02, JOINT)):
    cadre(e1, z1, e2, z2, m, face)
boite(0, 0, 0.0, ouverture - 0.2, ouverture - 0.2, 0.03, CREME, face, 0, 0.02)
tige((0, 0, 0.03), (0, 0, 0.06), 0.17, GRIS, face, 48)
tige((0, 0, 0.06), (0, 0, 0.065), 0.14, MARCHE, face, 48)
for a in range(4):
    c, s = math.cos(a * math.pi / 2 + 0.4), math.sin(a * math.pi / 2 + 0.4)
    tige((c * 0.18, s * 0.18, 0.04), (c * 0.46, s * 0.46, 0.04), 0.014, ARGENT, face)
    boite(c * 0.47, s * 0.47, 0.03, 0.07, 0.07, 0.03, GRIS, face, math.degrees(0.4), 0.006)
titre(0, 0.34, face, 0.03, 0.05)
etiquette("FERMÉE", 0, -0.33, face, 0.20, 0.055, 0, 0.031)
for c in (-1, 1):
    rampe((c * 0.74, -0.45), (c * 0.74, 0.45), face, 0.06)
    sac(c * 1.02, -0.75, 0.46, 0.60, 0.30, face, 0, 3 * c)
    sac(c * 1.02, 0.55, 0.44, 0.50, 0.24, face, 0, -4 * c, BEIGE)


# ---- Lumière : les lampes des angles, la clarté de la Terre par les hublots
def lampe(place, vers, taille, force, couleur):
    d = bpy.data.lights.new("lampe", "AREA")
    d.shape, d.size, d.size_y, d.energy, d.color = "RECTANGLE", *taille, force, couleur
    o = bpy.data.objects.new("lampe", d)
    o.location = place
    o.rotation_euler = (Vector(vers) - Vector(place)).to_track_quat("-Z", "Y").to_euler()
    o.visible_camera = False
    monde.objects.link(o)


for c in (-1, 1):
    for k in range(4):
        z = (k + 0.5) * LARGE
        lampe((c * (COTE - 0.21), PLAFOND - 0.21, z), (0, -0.3, z), (0.12, 0.58), 6.2, (1.0, 0.94, 0.84))
lampe((0, y1, -0.42), (0, y1 - 0.05, 1), (1.0, 0.8), 2.5, (0.62, 0.80, 1.0))
lampe((0, y2, -0.42), (0, y2 + 0.05, 1), (1.0, 0.7), 2.2, (0.62, 0.80, 1.0))
lampe((0, 1.5, FOND + 1.3), (0, 0, FOND + 1.2), (1.2, 0.8), 14, (1.0, 0.95, 0.88))
ciel = bpy.data.worlds.new("ciel")
ciel.use_nodes = True
ciel.node_tree.nodes["Background"].inputs[0].default_value = (0, 0, 0, 1)
scene.world = ciel


# ---- Les images
bpy.context.view_layer.update()
r = scene.render
r.engine, r.film_transparent = "CYCLES", True
r.use_persistent_data = True  # la pièce n'est préparée qu'une fois
scene.cycles.use_denoising, scene.cycles.max_bounces = True, 5
scene.view_settings.view_transform = "AgX"
scene.view_settings.look = "AgX - High Contrast"
scene.view_settings.exposure = -0.1
r.image_settings.file_format, r.image_settings.color_mode, r.image_settings.quality = "WEBP", "RGB", 88


def photo(nom, place, regard, haut, focale, largeur, hauteur, essais, en_trou=False):
    """`focale` : en largeurs d'image."""
    d = bpy.data.cameras.new(nom)
    d.sensor_fit, d.sensor_width, d.lens, d.clip_start = "HORIZONTAL", 36, 36 * focale, 0.01
    o = bpy.data.objects.new(nom, d)
    z = -Vector(regard)
    x = Vector(haut).cross(z)
    m = o.matrix_world.to_3x3()
    m.col[0], m.col[1], m.col[2] = x, z.cross(x), z
    o.matrix_world = m.to_4x4()
    o.location = place
    monde.objects.link(o)
    scene.camera = o
    echelle = 0.34 if ESSAI else 1
    r.resolution_x, r.resolution_y = round(largeur * echelle), round(hauteur * echelle)
    scene.cycles.samples = 12 if ESSAI else essais
    r.image_settings.color_mode = "RGBA" if en_trou else "RGB"
    r.filepath = str((DOSSIER if ESSAI else RACINE / "res/drawable-nodpi") / f"{nom}.webp")
    bpy.ops.render.render(write_still=True)
    return r.filepath


if "face" in VUES:
    l, h = 1080, 2592
    fichier = photo("station_face", OEIL, (0, 0, -1), (0, 1, 0), 1.75, l, h, 40, en_trou=True)
    image = bpy.data.images.load(fichier)
    l, h = image.size
    points = np.empty(l * h * 4, dtype=np.float32)
    image.pixels.foreach_get(points)
    vide = points.reshape(h, l, 4)[::-1, :, 3] < 0.99
    coupe = round(h / 2 + 0.05 * l)
    for nom, debut, partie in (("HAUT", 0, vide[:coupe]), ("BAS", coupe, vide[coupe:])):
        lignes, colonnes = np.where(partie.any(1))[0], np.where(partie.any(0))[0]
        if len(lignes):
            print("TROU", nom, [round(float(v), 4) for v in (colonnes[0] / l, (lignes[0] + debut) / h, (colonnes[-1] + 1) / l, (lignes[-1] + 1 + debut) / h)])
# L'ordre des faces d'un cube pour la puce graphique : +x, -x, +y, -y, +z, -z ; chaque image est vue de l'intérieur, son haut vers la fin.
FACES = {"px": ((1, 0, 0), (0, 1, 0)), "nx": ((-1, 0, 0), (0, 1, 0)), "py": ((0, 1, 0), (0, 0, 1)), "ny": ((0, -1, 0), (0, 0, -1)), "pz": ((0, 0, 1), (0, 1, 0)), "nz": ((0, 0, -1), (0, 1, 0))}
for nom, (regard, vers_haut) in FACES.items():
    if "cube" in VUES or nom in VUES:
        photo("station_" + nom, OEIL, regard, vers_haut, 0.5, 2048, 2048, 16)
if "entree" in VUES:
    photo("station_entree", ENTREE, (0, 0, -1), (0, 1, 0), 0.5, 1400, 1400, 32)

# ---- La forme, pour la puce graphique
if "forme" in VUES:
    vue = bpy.context.evaluated_depsgraph_get()
    points, triangles = [], []
    for o in [o for o in bpy.data.objects if o.type in ("MESH", "CURVE") and not o.get("peint")]:
        if o.type == "CURVE":
            o.data.bevel_resolution, o.data.resolution_u = 1, 6
        for m in o.modifiers:
            if m.type == "BEVEL":
                m.show_viewport = False
            if m.type == "SUBSURF":
                m.levels = 2
    vue.update()
    for o in [o for o in bpy.data.objects if o.type in ("MESH", "CURVE") and not o.get("peint")]:
        forme = bpy.data.meshes.new_from_object(o.evaluated_get(vue))
        forme.transform(o.matrix_world)
        forme.calc_loop_triangles()
        depart = len(points)
        points += [v.co[:] for v in forme.vertices]
        triangles += [[depart + i for i in t.vertices] for t in forme.loop_triangles]
    points, triangles = np.array(points), np.array(triangles)
    print("AVANT", len(triangles), "triangles")
    arbre = BVHTree.FromPolygons([tuple(p) for p in points], [tuple(t) for t in triangles])
    t = points[triangles]
    for _ in range(12):  # les grandes parois sont découpées : la part visible se mesure à chaque sommet
        cotes = np.stack([np.linalg.norm(t[:, (i + 1) % 3] - t[:, i], axis=1) for i in range(3)], 1)
        grand = cotes.max(1) > 0.14
        if not grand.any():
            break
        i = cotes[grand].argmax(1)
        q, n = t[grand], np.arange(grand.sum())
        a, b, c = q[n, i], q[n, (i + 1) % 3], q[n, (i + 2) % 3]
        m = (a + b) / 2
        t = np.concatenate([t[~grand], np.stack([a, m, c], 1), np.stack([m, b, c], 1)])
    uniques, rangs = np.unique(np.round(t.reshape(-1, 3), 4), axis=0, return_inverse=True)
    rangs = rangs.reshape(-1, 3)
    rangs = rangs[(rangs[:, 0] != rangs[:, 1]) & (rangs[:, 1] != rangs[:, 2]) & (rangs[:, 0] != rangs[:, 2])]

    def visible(oeil):
        """255 si rien ne sépare ce sommet de l'œil, 0 sinon."""
        oeil, vus = Vector(oeil), np.zeros(len(uniques), np.uint8)
        for k, p in enumerate(uniques):
            p = Vector(p)
            d = p - oeil
            touche = arbre.ray_cast(oeil, d.normalized(), d.length - 0.012)
            vus[k] = 255 if touche[0] is None else 0
        return vus

    sommets = np.zeros(len(uniques), dtype=[("p", "<i2", 3), ("v", "u1", 2)])
    sommets["p"] = np.round(uniques * 4000)  # quarts de millimètre
    sommets["v"][:, 0], sommets["v"][:, 1] = visible(OEIL), visible(ENTREE)
    octets = struct.pack("<II", len(uniques), rangs.size) + sommets.tobytes() + rangs.astype("<u4").tobytes()
    ((DOSSIER if ESSAI else RACINE / "assets") / "station.bin").write_bytes(octets)
    print("FORME", len(uniques), "sommets", len(rangs), "triangles", len(octets) // 1024, "ko, vus :", (sommets["v"] > 0).mean(0).round(2))
