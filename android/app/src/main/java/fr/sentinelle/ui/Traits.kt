package fr.sentinelle.ui

import android.opengl.GLES30
import fr.sentinelle.donnees.FORMAT
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.serialization.Serializable

/** `assets/traces.json`, fabriqué par `outils/traces.py`. Une suite de points s'écrit longitude, latitude, longitude, latitude… */
@Serializable
internal class Traces(val france: List<Terre>, val cables: List<List<Float>>) {
    /** Une terre ou des îles voisines. `rayon` : en degrés, du centre au point le plus loin. */
    @Serializable
    class Terre(val centre: List<Float>, val rayon: Float, val contours: List<List<Float>>)

    companion object {
        fun lire(texte: String): Traces = FORMAT.decodeFromString(texte)
    }
}

/** Des traits posés sur le globe : un segment tous les `NOMBRES` nombres. */
internal class Segments(val valeurs: FloatArray) {
    val nombre get() = valeurs.size / NOMBRES

    companion object {
        /** Les deux bouts (3 + 3), leur distance depuis le début du trait en radians (2), le centre et le rayon de la terre (4). */
        const val NOMBRES = 12

        fun contours(terres: List<Traces.Terre>) = Segments(terres.flatMap { terre ->
            val centre = surSphere(terre.centre[0], terre.centre[1])
            terre.contours.map { segments(it, 0f, centre, Math.toRadians(terre.rayon.toDouble()).toFloat()) }
        }.let(::joindre))

        /** Chaque câble commence à un endroit différent du motif, pour que les lumières ne partent pas toutes ensemble. */
        fun cables(cables: List<List<Float>>) = Segments(joindre(cables.mapIndexed { i, c -> segments(c, i * 0.37f % 1f * ONDE, FloatArray(3), 0f) }))

        private fun joindre(morceaux: List<FloatArray>): FloatArray {
            val tout = FloatArray(morceaux.sumOf { it.size })
            var place = 0
            for (m in morceaux) { m.copyInto(tout, place); place += m.size }
            return tout
        }

        private fun segments(points: List<Float>, debut: Float, centre: FloatArray, rayon: Float): FloatArray {
            val sortie = FloatArray((points.size / 2 - 1).coerceAtLeast(0) * NOMBRES)
            var parcouru = debut
            for (i in 0 until points.size / 2 - 1) {
                val a = surSphere(points[2 * i], points[2 * i + 1])
                val b = surSphere(points[2 * i + 2], points[2 * i + 3])
                val suivant = parcouru + acos((a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).coerceIn(-1f, 1f))
                (a + b + floatArrayOf(parcouru, suivant) + centre + floatArrayOf(rayon)).copyInto(sortie, i * NOMBRES)
                parcouru = suivant
            }
            return sortie
        }

        /** Rayon 1 ; x vers l'est, y vers le nord, z vers le méridien de Greenwich. */
        private fun surSphere(longitude: Float, latitude: Float): FloatArray {
            val (l, p) = Math.toRadians(longitude.toDouble()) to Math.toRadians(latitude.toDouble())
            return floatArrayOf((cos(p) * sin(l)).toFloat(), sin(p).toFloat(), (cos(p) * cos(l)).toFloat())
        }
    }
}

/** Radians entre deux lumières d'un même câble, globe vu en entier ; moitié moins chaque fois que la vue s'approche du double. */
internal const val ONDE = 0.9f

internal fun onde(zoom: Float) = ONDE / 2f.pow(floor(log2(zoom.coerceAtLeast(1f))))

/** Dessine des segments d'une épaisseur constante à l'écran, quel que soit l'agrandissement. À créer et à utiliser par la puce graphique seulement. */
internal class DessinTraits {
    private val programme = programme(SOMMETS_TRAITS, PIXELS_TRAITS)

    /** Un ensemble de segments envoyé à la puce graphique. */
    inner class Lot(segments: Segments) {
        val nombre = segments.nombre
        val objet = IntArray(1).also { GLES30.glGenVertexArrays(1, it, 0) }[0]

        init {
            val tampon = IntArray(1).also { GLES30.glGenBuffers(1, it, 0) }[0]
            val octets = ByteBuffer.allocateDirect(segments.valeurs.size * 4).order(ByteOrder.nativeOrder())
            octets.asFloatBuffer().put(segments.valeurs)
            GLES30.glBindVertexArray(objet)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, tampon)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, octets.capacity(), octets, GLES30.GL_STATIC_DRAW)
            var place = 0
            for ((i, taille) in listOf(3, 3, 2, 4).withIndex()) {
                GLES30.glEnableVertexAttribArray(i)
                GLES30.glVertexAttribPointer(i, taille, GLES30.GL_FLOAT, false, Segments.NOMBRES * 4, place * 4)
                GLES30.glVertexAttribDivisor(i, 1)
                place += taille
            }
            GLES30.glBindVertexArray(0)
        }
    }

    /**
     * `epaisseur`, `halo` et `minimum` en pixels ; `minimum` : le rayon en dessous duquel une terre est grossie pour rester visible.
     * `lumiere` : la force des lumières qui avancent, 0 pour un trait simple.
     */
    fun dessiner(lot: Lot, s: Scene, largeur: Int, hauteur: Int, couleur: FloatArray, force: Float, epaisseur: Float, halo: Float, minimum: Float = 0f, lumiere: Float = 0f) {
        if (programme == 0) return
        fun place(nom: String) = GLES30.glGetUniformLocation(programme, nom)
        GLES30.glUseProgram(programme)
        GLES30.glUniform2f(place("ecran"), largeur.toFloat(), hauteur.toFloat())
        GLES30.glUniform2f(place("face"), Math.toRadians(s.longitude.toDouble()).toFloat(), Math.toRadians(s.latitude.toDouble()).toFloat())
        GLES30.glUniform1f(place("rayon"), s.rayon)
        GLES30.glUniform1f(place("minimum"), minimum)
        GLES30.glUniform3fv(place("couleur"), 1, couleur, 0)
        GLES30.glUniform4f(place("trait"), epaisseur / 2, halo, force, lumiere)
        GLES30.glUniform2f(place("onde"), onde(s.zoom), s.avance)
        GLES30.glBindVertexArray(lot.objet)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLES, 0, 6, lot.nombre)
        GLES30.glBindVertexArray(0)
    }
}

private const val SOMMETS_TRAITS = """#version 300 es
precision highp float;
layout(location = 0) in vec3 debut;
layout(location = 1) in vec3 fin;
layout(location = 2) in vec2 parcours;
layout(location = 3) in vec4 terre;
uniform vec2 ecran, face;
uniform float rayon, minimum;
uniform vec4 trait;
out vec2 lieu;
out float profondeur;
flat out vec2 a, b, distances;

vec3 voir(vec3 p) {
    if (terre.w > 0.) p = terre.xyz + (p - terre.xyz) * max(1., minimum / (terre.w * rayon));
    float x = p.x * cos(face.x) - p.z * sin(face.x), z = p.z * cos(face.x) + p.x * sin(face.x);
    return vec3(x, p.y * cos(face.y) - z * sin(face.y), p.y * sin(face.y) + z * cos(face.y));
}

void main() {
    vec3 p = voir(debut), q = voir(fin);
    a = p.xy * rayon;
    b = q.xy * rayon;
    distances = parcours;
    vec2 sens = distance(a, b) > .001 ? normalize(b - a) : vec2(1., 0.);
    float bout = gl_VertexID == 1 || gl_VertexID == 3 || gl_VertexID == 4 ? 1. : 0.;
    float cote = gl_VertexID == 2 || gl_VertexID == 4 || gl_VertexID == 5 ? 1. : -1.;
    float marge = trait.x + trait.y + 1.;
    lieu = mix(a, b, bout) + sens * (bout * 2. - 1.) * marge + vec2(-sens.y, sens.x) * cote * marge;
    profondeur = mix(p.z, q.z, bout);
    gl_Position = vec4(lieu / ecran * 2., 0., 1.);
}
"""

private const val PIXELS_TRAITS = """#version 300 es
precision highp float;
in vec2 lieu;
in float profondeur;
flat in vec2 a, b, distances;
uniform vec3 couleur;
uniform vec4 trait;
uniform vec2 onde;
out vec4 sortie;
void main() {
    vec2 ab = b - a;
    float t = clamp(dot(lieu - a, ab) / max(dot(ab, ab), 1e-6), 0., 1.);
    float e = distance(lieu, a + ab * t);
    float coeur = clamp(trait.x - e + .5, 0., 1.);
    float autour = trait.y > 0. ? pow(max(0., 1. - max(0., e - trait.x) / trait.y), 2.) : 0.;
    vec3 c = couleur;
    float force = max(coeur, autour * .35) * trait.z;
    if (trait.w > 0.) {
        // Une comète : la tête devant, la traîne derrière.
        float f = fract((mix(distances.x, distances.y, t) - onde.y) / onde.x);
        float comete = pow(smoothstep(.78, .985, f), 2.) * (1. - smoothstep(.985, 1., f)) * trait.w;
        force = max(force * (1. - comete), max(coeur, autour * .3) * comete);
        c = mix(c, vec3(.92, 1., 1.), comete * coeur);
    }
    force *= smoothstep(0., .18, profondeur);
    sortie = vec4(c * force, force);
}
"""
