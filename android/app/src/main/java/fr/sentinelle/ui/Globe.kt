package fr.sentinelle.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.util.Log
import androidx.annotation.DrawableRes
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.concurrent.thread

/** Un point à dessiner : position en pixels depuis le centre du globe (y vers le haut), couleur, rayon en pixels. */
internal class Repere3D(val x: Float, val y: Float, val z: Float, val rouge: Float, val vert: Float, val bleu: Float, val rayon: Float)

/** Une image du globe. `rayon` en pixels ; angles en degrés. */
internal class Scene(val longitude: Float, val latitude: Float, val rayon: Float, val zoom: Float, val reperes: List<Repere3D>)

/**
 * La Terre, dessinée par la puce graphique : pour chaque pixel, le point du globe qui s'y trouve.
 *
 * De près, des tuiles plus fines remplacent l'image du globe entier, partout sur la planète (`Tuiles.kt`).
 * `masque` : le territoire et le contour de la France, à mettre en valeur ; rien pour « Monde ».
 */
@SuppressLint("ViewConstructor")
internal class VueGlobe(contexte: Context, @param:DrawableRes private val image: Int, private val fichier: String, @param:DrawableRes private val masque: Int?, private val fond: FloatArray, private val nuit: Boolean) : GLSurfaceView(contexte) {
    @Volatile private var scene: Scene? = null
    /** Lit les tuiles, une à la fois, sans retarder l'affichage. */
    private val lecteur = Executors.newSingleThreadExecutor()
    private val tuiles by lazy { FichierTuiles(contexte, fichier) } // par `lecteur` seulement

    init {
        setEGLContextClientVersion(3)
        setRenderer(Dessin())
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun montrer(nouvelle: Scene) {
        scene = nouvelle
        requestRender()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        lecteur.execute { tuiles.close() }
        lecteur.shutdown()
    }

    private inner class Dessin : Renderer {
        private var programme = 0
        private var texture = 0
        private var textureMasque = 0
        private var pile = 0
        private var index = 0
        /** La tuile de chaque couche de la pile ; −1 : libre. */
        private val couches = IntArray(COUCHES) { -1 }
        private val usages = LongArray(COUCHES)
        private var numero = 0L
        private var enLecture = false
        private var illisible = false
        private var largeur = 0
        private var hauteur = 0

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            GLES30.glClearColor(fond[0], fond[1], fond[2], 1f)
            texture = 0
            textureMasque = 0
            couches.fill(-1)
            pile = creerPile()
            index = creerIndex()
            enLecture = false
            programme = programme()
            val maximum = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
            // Lire l'image prend un moment : le fond s'affiche en attendant.
            thread {
                val options = BitmapFactory.Options().apply { inScaled = false; if (maximum < LARGEUR_IMAGE) inSampleSize = 2 }
                val terre = BitmapFactory.decodeResource(resources, image, options)
                queueEvent { texture = envoyer(terre); requestRender() }
                if (masque != null) {
                    val france = BitmapFactory.decodeResource(resources, masque, options)
                    queueEvent { textureMasque = envoyer(france); requestRender() }
                }
            }
        }

        override fun onSurfaceChanged(gl: GL10?, l: Int, h: Int) {
            largeur = l
            hauteur = h
            GLES30.glViewport(0, 0, l, h)
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            val s = scene ?: return
            if (texture == 0 || programme == 0) return
            fun place(nom: String) = GLES30.glGetUniformLocation(programme, nom)
            GLES30.glUseProgram(programme)
            preparerTuiles(s)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureMasque)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, pile)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, index)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            GLES30.glUniform1i(place("terre"), 0)
            GLES30.glUniform1i(place("france"), 1)
            GLES30.glUniform1i(place("tuiles"), 2)
            GLES30.glUniform1i(place("index"), 3)
            // Vue de loin, la France n'est pas mise en valeur.
            GLES30.glUniform1f(place("detail"), if (textureMasque == 0) 0f else ((s.zoom - 2.5f) / 3.5f).coerceIn(0f, 1f))
            GLES30.glUniform2f(place("centre"), largeur / 2f, hauteur / 2f)
            GLES30.glUniform1f(place("rayon"), s.rayon)
            GLES30.glUniform2f(place("face"), Math.toRadians(s.longitude.toDouble()).toFloat(), Math.toRadians(s.latitude.toDouble()).toFloat())
            GLES30.glUniform3fv(place("fond"), 1, fond, 0)
            GLES30.glUniform1f(place("nuit"), if (nuit) 1f else 0f)
            // Le point montré, plus grand, est dessiné en dernier, donc au-dessus.
            val visibles = s.reperes.filter { it.z > 0 }.sortedBy { it.rayon }.takeLast(REPERES)
            GLES30.glUniform1i(place("nombre"), visibles.size)
            if (visibles.isNotEmpty()) {
                GLES30.glUniform4fv(place("reperes"), visibles.size, visibles.flatMap { listOf(it.x, it.y, it.z, it.rayon) }.toFloatArray(), 0)
                GLES30.glUniform3fv(place("couleurs"), visibles.size, visibles.flatMap { listOf(it.rouge, it.vert, it.bleu) }.toFloatArray(), 0)
            }
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        }

        /** Demande la première tuile qui manque à l'écran ; son arrivée provoque un nouveau dessin, donc la suivante. */
        private fun preparerTuiles(s: Scene) {
            numero++
            val voulues = Tuiles.visibles(s.longitude, s.latitude, s.rayon, largeur, hauteur, COUCHES)
            for (rang in voulues) couches.indexOf(rang).let { if (it >= 0) usages[it] = numero }
            val manquante = voulues.firstOrNull { it !in couches }
            if (manquante == null || enLecture || illisible || lecteur.isShutdown) return
            enLecture = true
            runCatching {
                lecteur.execute {
                    val image = runCatching { tuiles.image(manquante) }.onFailure { Log.w("Globe", it) }.getOrNull()
                    queueEvent {
                        enLecture = false
                        if (image == null) illisible = true else poser(manquante, image)
                        requestRender()
                    }
                }
            }
        }

        /** Met la tuile à la place de celle qui n'a pas servi depuis le plus longtemps. */
        private fun poser(rang: Int, image: Bitmap) {
            val couche = couches.indices.minBy { if (couches[it] < 0) -1L else usages[it] }
            couches[couche] = rang
            usages[couche] = numero
            val pixels = ByteBuffer.allocateDirect(image.byteCount).order(ByteOrder.nativeOrder())
            image.copyPixelsToBuffer(pixels)
            pixels.rewind()
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, pile)
            GLES30.glTexSubImage3D(GLES30.GL_TEXTURE_2D_ARRAY, 0, 0, 0, couche, image.width, image.height, 1, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            image.recycle()
            // Pour chaque case de la planète, la tuile la plus fine : sa couche (à partir de 1) et son niveau.
            val (lignes, colonnes) = Tuiles.LIGNES.last() to 2 * Tuiles.LIGNES.last()
            val cases = ByteArray(lignes * colonnes * 2)
            for (c in couches.indices.filter { couches[it] >= 0 }.sortedBy { Tuiles.niveau(couches[it]) }) {
                val (y, x) = Tuiles.cases(couches[c])
                for (ligne in y) for (colonne in x) {
                    cases[2 * (ligne * colonnes + colonne)] = (c + 1).toByte()
                    cases[2 * (ligne * colonnes + colonne) + 1] = Tuiles.niveau(couches[c]).toByte()
                }
            }
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, index)
            GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, colonnes, lignes, GLES30.GL_RG_INTEGER, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.allocateDirect(cases.size).put(cases).rewind())
        }
    }
}

private const val LARGEUR_IMAGE = 4096
private const val REPERES = 16
/** Tuiles gardées en mémoire graphique, un mégaoctet chacune. */
private const val COUCHES = 48

private fun creerPile() = nouvelle(GLES30.GL_TEXTURE_2D_ARRAY, GLES30.GL_LINEAR) {
    GLES30.glTexStorage3D(GLES30.GL_TEXTURE_2D_ARRAY, 1, GLES30.GL_RGBA8, Tuiles.COTE_ENTIER, Tuiles.COTE_ENTIER, COUCHES)
}

private fun creerIndex() = nouvelle(GLES30.GL_TEXTURE_2D, GLES30.GL_NEAREST) {
    val (lignes, colonnes) = Tuiles.LIGNES.last() to 2 * Tuiles.LIGNES.last()
    GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RG8UI, colonnes, lignes)
    GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, colonnes, lignes, GLES30.GL_RG_INTEGER, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.allocateDirect(lignes * colonnes * 2))
}

private fun nouvelle(genre: Int, filtre: Int, remplir: () -> Unit): Int {
    val numero = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
    GLES30.glBindTexture(genre, numero)
    for (nom in listOf(GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_TEXTURE_MAG_FILTER)) GLES30.glTexParameteri(genre, nom, filtre)
    for (nom in listOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T)) GLES30.glTexParameteri(genre, nom, GLES30.GL_CLAMP_TO_EDGE)
    remplir()
    return numero
}

private fun envoyer(image: Bitmap): Int {
    GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    val numero = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, numero)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
    GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, image, 0)
    GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
    image.recycle()
    return numero
}

/** 0 si la puce graphique refuse le programme : seul le fond s'affiche, avec les pop-ups. */
private fun programme(): Int {
    val numero = GLES30.glCreateProgram()
    for ((genre, texte) in listOf(GLES30.GL_VERTEX_SHADER to SOMMETS, GLES30.GL_FRAGMENT_SHADER to PIXELS)) {
        val partie = GLES30.glCreateShader(genre)
        GLES30.glShaderSource(partie, texte)
        GLES30.glCompileShader(partie)
        GLES30.glAttachShader(numero, partie)
        GLES30.glGetShaderInfoLog(partie).takeIf { it.isNotBlank() }?.let { Log.w("Globe", it) }
    }
    GLES30.glLinkProgram(numero)
    val etat = IntArray(1).also { GLES30.glGetProgramiv(numero, GLES30.GL_LINK_STATUS, it, 0) }[0]
    return if (etat == GLES30.GL_TRUE) numero else 0
}

/** Un seul grand triangle couvre l'écran. */
private const val SOMMETS = """#version 300 es
void main() { gl_Position = vec4(gl_VertexID == 1 ? 3. : -1., gl_VertexID == 2 ? 3. : -1., 0., 1.); }
"""

private const val PIXELS = """#version 300 es
precision highp float;
uniform sampler2D terre, france;
uniform highp sampler2DArray tuiles;
uniform highp usampler2D index;
uniform vec2 centre, face;
uniform float rayon, nuit, detail;
uniform vec3 fond;
uniform int nombre;
uniform vec4 reperes[$REPERES];
uniform vec3 couleurs[$REPERES];
out vec4 sortie;
const float PI = 3.14159265;
// Ouest, sud, est, nord du masque de la France, en degrés ; les mêmes que dans outils/images-terre.py.
const vec4 CADRE = vec4(-9., 36., 13., 57.);

vec3 globe(vec2 p) {
    vec3 n = vec3(p, sqrt(max(0., 1. - dot(p, p))));
    float y = n.y * cos(face.y) + n.z * sin(face.y);
    float z = n.z * cos(face.y) - n.y * sin(face.y);
    float longitude = atan(n.x, z) + face.x, latitude = asin(clamp(y, -1., 1.));
    vec2 uv = vec2(longitude / (2. * PI) + .5, .5 - latitude / PI);
    // Finesse choisie ici : le calcul automatique laisserait un trait au méridien 180.
    float finesse = log2(max(1., float(textureSize(terre, 0).x) / (2. * PI * rayon) / max(n.z, .3)));
    vec3 c = textureLod(terre, uv, finesse).rgb;
    vec2 planete = vec2(fract(uv.x), clamp(uv.y, 0., .999999));
    uvec2 tuile = texelFetch(index, ivec2(planete * vec2(${2 * 32}., 32.)), 0).rg;
    if (tuile.r > 0u) {
        float lignes = float(8 << int(tuile.g));
        vec2 dedans = (fract(planete * vec2(2. * lignes, lignes)) * ${Tuiles.COTE}. + 1.) / ${Tuiles.COTE_ENTIER}.;
        c = textureLod(tuiles, vec3(dedans, float(tuile.r - 1u)), 0.).rgb;
    }
    if (detail > 0.) {
        vec2 degres = degrees(vec2(mod(longitude + PI, 2. * PI) - PI, latitude));
        vec2 bord = min(degres - CADRE.xy, CADRE.zw - degres);
        // L'effet s'efface sur les deux derniers degrés.
        float force = detail * smoothstep(0., 2., min(bord.x, bord.y));
        if (force > 0.) {
            vec2 place = vec2(degres.x - CADRE.x, CADRE.w - degres.y) / (CADRE.zw - CADRE.xy);
            float f = log2(max(1., float(textureSize(france, 0).y) / radians(CADRE.w - CADRE.y) / rayon));
            vec2 m = textureLod(france, place, f).rg;
            c *= mix(1., mix(.72, 1.06, m.r), force);
            c = mix(c, mix(vec3(1.), vec3(.55, .73, 1.), nuit), .9 * m.g * force);
        }
    }
    vec3 air = mix(vec3(.45, .70, 1.), vec3(.25, .42, .85), nuit);
    c *= mix(mix(.45, 1.12, pow(n.z, .55)), mix(.6, 1.15, n.z), nuit);
    return mix(c, air, pow(1. - n.z, 3.) * mix(.65, .5, nuit));
}

void main() {
    vec2 q = gl_FragCoord.xy - centre;
    float d = length(q);
    vec3 air = mix(vec3(.45, .70, 1.), vec3(.25, .42, .85), nuit);
    vec3 c = mix(fond, air, .5 * exp(-max(0., d / rayon - 1.) * 16.));
    float dedans = clamp(rayon - d + .5, 0., 1.);
    if (dedans > 0.) c = mix(c, globe(q / max(rayon, d)), dedans);
    for (int i = 0; i < nombre; i++) {
        float e = distance(q, reperes[i].xy), r = reperes[i].w;
        float force = smoothstep(0., .2, reperes[i].z);
        c = mix(c, vec3(0.), .35 * force * (1. - smoothstep(r, r * 1.7, e)));
        c = mix(c, vec3(1.), force * clamp(r - e + .5, 0., 1.));
        c = mix(c, couleurs[i], force * clamp(r * .72 - e + .5, 0., 1.));
    }
    sortie = vec4(c, 1.);
}
"""
