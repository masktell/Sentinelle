package fr.sentinelle.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.Paint
import android.graphics.Canvas
import android.opengl.EGLExt
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.util.Log
import fr.sentinelle.R
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import kotlin.concurrent.thread
import kotlin.math.log2

/** Un point à dessiner : position en pixels depuis le centre du globe (y vers le haut), couleur, rayon en pixels. */
internal class Repere3D(val x: Float, val y: Float, val z: Float, val rouge: Float, val vert: Float, val bleu: Float, val rayon: Float, val sujets: Int = 1)

/** Une image du globe. `rayon` en pixels ; angles en degrés. `france` : entourer ses territoires. `avance` : le chemin fait par les lumières des câbles, en radians. `ciel` : où sont le Soleil et la Lune. `fond` : la couleur autour de la planète. */
internal class Scene(val longitude: Float, val latitude: Float, val rayon: Float, val zoom: Float, val reperes: List<Repere3D>, val france: Boolean, val avance: Float, val satellites: List<Pose>, val ciel: Ciel, val fond: FloatArray) {
    /** La direction du Soleil, vue de face : x vers la droite, y vers le haut, z vers nous. */
    val lumiere = projeter(ciel.soleil, longitude, latitude).let { floatArrayOf(it.x, it.y, it.z) }
    /** La place de la Lune, vue de face elle aussi, en rayons de la Terre. */
    val lune = projeter(ciel.lune, longitude, latitude).let { p -> ciel.eloignement.toFloat().let { floatArrayOf(p.x * it, p.y * it, p.z * it) } }
}

/**
 * La Terre, dessinée par la puce graphique : pour chaque pixel, le point du globe qui s'y trouve.
 *
 * Une face est au soleil, l'autre dans la nuit avec les lumières des villes, selon l'heure et la saison (`Soleil.kt`), avec l'ombre de la Lune pendant une éclipse.
 * De près, des tuiles plus fines remplacent l'image du globe entier, partout sur la planète (`Tuiles.kt`).
 * Derrière elle, le Soleil et la Lune (`Ciel.kt`). Par-dessus, les câbles sous-marins, le contour des territoires français (`Traits.kt`), les satellites (`Satellites.kt`), puis les points des sujets.
 */
@SuppressLint("ViewConstructor")
internal class VueGlobe(contexte: Context) : GLSurfaceView(contexte) {
    @Volatile private var scene: Scene? = null
    /** Lit les tuiles, une à la fois, sans retarder l'affichage. */
    private val lecteur = Executors.newSingleThreadExecutor()
    private val tuiles by lazy { listOf("terre_jour.tuiles", "terre_nuit.tuiles").map { FichierTuiles(contexte, it) } } // par `lecteur` seulement

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(BordsLisses())
        setRenderer(Dessin())
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun montrer(nouvelle: Scene) {
        scene = nouvelle
        requestRender()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        lecteur.execute { tuiles.forEach { it.close() } }
        lecteur.shutdown()
    }

    private inner class Dessin : Renderer {
        private var programme = 0
        private var jour = 0
        private var nuit = 0
        private var programmeReperes = 0
        private var chiffres = 0
        private var traits: DessinTraits? = null
        private var cables: DessinTraits.Lot? = null
        private var contours: DessinTraits.Lot? = null
        private var satellites: DessinSatellites? = null
        private var ciel: DessinCiel? = null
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
            jour = 0
            nuit = 0
            cables = null
            contours = null
            satellites = null
            ciel = null
            couches.fill(-1)
            pile = creerPile()
            index = creerIndex()
            enLecture = false
            programme = programme(SOMMETS, PIXELS)
            programmeReperes = programme(SOMMETS, PIXELS_REPERES)
            chiffres = creerChiffres()
            val dessin = DessinTraits().also { traits = it }
            val maximum = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
            // Lire l'image prend un moment : le fond s'affiche en attendant.
            thread {
                val options = BitmapFactory.Options().apply { inScaled = false; if (maximum < LARGEUR_IMAGE) inSampleSize = 2 }
                val terre = BitmapFactory.decodeResource(resources, R.drawable.terre_jour, options)
                queueEvent { jour = envoyer(terre); requestRender() }
                val villes = BitmapFactory.decodeResource(resources, R.drawable.terre_nuit, options)
                queueEvent { nuit = envoyer(villes); requestRender() }
                val carteLune = BitmapFactory.decodeResource(resources, R.drawable.lune, BitmapFactory.Options().apply { inScaled = false })
                queueEvent { if (traits === dessin) { ciel = DessinCiel(carteLune); requestRender() } }
                val lus = Traces.lire(context.assets.open("traces.json").bufferedReader().use { it.readText() })
                val (c, f) = Segments.cables(lus.cables) to Segments.contours(lus.france)
                queueEvent { if (traits === dessin) { cables = dessin.Lot(c); contours = dessin.Lot(f); requestRender() } }
                val modeles = Modeles(context.assets.open("satellites.bin").use { it.readBytes() })
                queueEvent { if (traits === dessin) { satellites = DessinSatellites(modeles); requestRender() } }
            }
        }

        override fun onSurfaceChanged(gl: GL10?, l: Int, h: Int) {
            largeur = l
            hauteur = h
            GLES30.glViewport(0, 0, l, h)
        }

        override fun onDrawFrame(gl: GL10?) {
            val s = scene
            s?.fond?.let { GLES30.glClearColor(it[0], it[1], it[2], 1f) }
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            if (s == null || jour == 0 || nuit == 0 || programme == 0) return
            fun place(nom: String) = GLES30.glGetUniformLocation(programme, nom)
            GLES30.glUseProgram(programme)
            preparerTuiles(s)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, pile)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, index)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, jour)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, nuit)
            GLES30.glUniform1i(place("terre"), 0)
            GLES30.glUniform1i(place("villes"), 4)
            GLES30.glUniform1i(place("tuiles"), 2)
            GLES30.glUniform1i(place("index"), 3)
            GLES30.glUniform2f(place("centre"), largeur / 2f, hauteur / 2f)
            GLES30.glUniform1f(place("rayon"), s.rayon)
            GLES30.glUniform2f(place("face"), Math.toRadians(s.longitude.toDouble()).toFloat(), Math.toRadians(s.latitude.toDouble()).toFloat())
            GLES30.glUniform3fv(place("fond"), 1, s.fond, 0)
            GLES30.glUniform3fv(place("soleil"), 1, s.lumiere, 0)
            GLES30.glUniform3fv(place("lune"), 1, s.lune, 0)
            GLES30.glUniform1f(place("loinSoleil"), s.ciel.eloignementSoleil.toFloat())
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            val dp = resources.displayMetrics.density
            ciel?.dessiner(s, largeur, hauteur, dp)
            cables?.let { traits?.dessiner(it, s, largeur, hauteur, CABLE, 0.3f, 1 * dp, 2.2f * dp, lumiere = 0.4f) }
            if (s.france) contours?.let { traits?.dessiner(it, s, largeur, hauteur, BORDURE, 0.85f, finesse(s.zoom) * dp, finesse(s.zoom) * dp, minimum = 3.5f * dp) }
            satellites?.dessiner(s, largeur, hauteur)
            reperes(s)
        }

        private fun reperes(s: Scene) {
            if (programmeReperes == 0) return
            fun place(nom: String) = GLES30.glGetUniformLocation(programmeReperes, nom)
            GLES30.glUseProgram(programmeReperes)
            GLES30.glUniform2f(place("centre"), largeur / 2f, hauteur / 2f)
            // Le point montré, plus grand, est dessiné en dernier, donc au-dessus.
            val visibles = s.reperes.filter { it.z > 0 }.sortedBy { it.rayon }.takeLast(REPERES)
            GLES30.glUniform1i(place("nombre"), visibles.size)
            if (visibles.isNotEmpty()) {
                GLES30.glUniform4fv(place("reperes"), visibles.size, visibles.flatMap { listOf(it.x, it.y, it.z, it.rayon) }.toFloatArray(), 0)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, chiffres)
                GLES30.glUniform1i(place("chiffres"), 5)
                GLES30.glUniform1fv(place("sujets"), visibles.size, FloatArray(visibles.size) { visibles[it].sujets.toFloat() }, 0)
                GLES30.glUniform3fv(place("couleurs"), visibles.size, visibles.flatMap { listOf(it.rouge, it.vert, it.bleu) }.toFloatArray(), 0)
            }
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        }

        /** Demande la première tuile qui manque à l'écran ; son arrivée provoque un nouveau dessin, donc la suivante. */
        private fun preparerTuiles(s: Scene) {
            numero++
            val voulues = Tuiles.visibles(s.longitude, s.latitude, s.rayon, largeur, hauteur, COUCHES).flatMap { Tuiles.eclairees(it, s.ciel.soleil) }.take(COUCHES)
            for (rang in voulues) couches.indexOf(rang).let { if (it >= 0) usages[it] = numero }
            val manquante = voulues.firstOrNull { it !in couches }
            if (manquante == null || enLecture || illisible || lecteur.isShutdown) return
            enLecture = true
            runCatching {
                lecteur.execute {
                    val image = runCatching { tuiles[manquante / Tuiles.NOMBRE].image(manquante % Tuiles.NOMBRE) }.onFailure { Log.w("Globe", it) }.getOrNull()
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
            // Pour chaque case de la planète, la tuile la plus fine, de jour puis de nuit : sa couche (à partir de 1) et son niveau.
            val (lignes, colonnes) = Tuiles.LIGNES.last() to 2 * Tuiles.LIGNES.last()
            val cases = ByteArray(lignes * colonnes * 4)
            for (c in couches.indices.filter { couches[it] >= 0 }.sortedBy { Tuiles.niveau(couches[it] % Tuiles.NOMBRE) }) {
                val tuile = couches[c] % Tuiles.NOMBRE
                val (y, x) = Tuiles.cases(tuile)
                val face = 2 * (couches[c] / Tuiles.NOMBRE)
                for (ligne in y) for (colonne in x) {
                    cases[4 * (ligne * colonnes + colonne) + face] = (c + 1).toByte()
                    cases[4 * (ligne * colonnes + colonne) + face + 1] = Tuiles.niveau(tuile).toByte()
                }
            }
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, index)
            GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, colonnes, lignes, GLES30.GL_RGBA_INTEGER, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.allocateDirect(cases.size).put(cases).rewind())
        }
    }
}

/** Une surface aux bords lissés, pour les fines ailes des satellites ; sans lissage si la puce graphique n'en propose pas. */
private class BordsLisses : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, ecran: EGLDisplay): EGLConfig {
        for (lissage in listOf(4, 2, 0)) {
            val voulu = intArrayOf(
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_DEPTH_SIZE, 16,
                EGL10.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL10.EGL_SAMPLE_BUFFERS, if (lissage > 0) 1 else 0, EGL10.EGL_SAMPLES, lissage, EGL10.EGL_NONE,
            )
            val trouves = arrayOfNulls<EGLConfig>(1)
            val nombre = IntArray(1)
            if (egl.eglChooseConfig(ecran, voulu, trouves, 1, nombre) && nombre[0] > 0) return trouves[0]!!
        }
        error("Aucune surface OpenGL ES 3")
    }
}

private const val LARGEUR_IMAGE = 4096
private const val REPERES = 24

/** Les nombres de 0 à 63, en blanc, dans une grille de huit sur huit : dessinés avec les points, ils ne s'en détachent jamais. */
private fun creerChiffres(): Int {
    val cote = 64
    val image = Bitmap.createBitmap(8 * cote, 8 * cote, Bitmap.Config.ARGB_8888)
    val crayon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = cote * 0.6f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    val milieu = (crayon.descent() + crayon.ascent()) / 2
    Canvas(image).apply { for (n in 0..63) drawText("$n", (n % 8 + 0.5f) * cote, (n / 8 + 0.5f) * cote - milieu, crayon) }
    val numero = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, numero)
    for (nom in listOf(GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_TEXTURE_MAG_FILTER)) GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, nom, GLES30.GL_LINEAR)
    GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, image, 0)
    image.recycle()
    return numero
}
/** L'épaisseur de la bordure, en dp : plus fine de loin, pour que les petites terres gardent un contour. */
private fun finesse(zoom: Float) = (0.6f + 0.3f * log2(zoom)).coerceIn(0.6f, 1.6f)
private val CABLE = floatArrayOf(0.26f, 0.85f, 0.91f)
private val BORDURE = floatArrayOf(0.25f, 0.56f, 1f)
/** Tuiles gardées en mémoire graphique, un mégaoctet chacune. */
private const val COUCHES = 64

private fun creerPile() = nouvelle(GLES30.GL_TEXTURE_2D_ARRAY, GLES30.GL_LINEAR) {
    GLES30.glTexStorage3D(GLES30.GL_TEXTURE_2D_ARRAY, 1, GLES30.GL_RGBA8, Tuiles.COTE_ENTIER, Tuiles.COTE_ENTIER, COUCHES)
}

private fun creerIndex() = nouvelle(GLES30.GL_TEXTURE_2D, GLES30.GL_NEAREST) {
    val (lignes, colonnes) = Tuiles.LIGNES.last() to 2 * Tuiles.LIGNES.last()
    GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8UI, colonnes, lignes)
    GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, colonnes, lignes, GLES30.GL_RGBA_INTEGER, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.allocateDirect(lignes * colonnes * 4))
}

private fun nouvelle(genre: Int, filtre: Int, remplir: () -> Unit): Int {
    val numero = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
    GLES30.glBindTexture(genre, numero)
    for (nom in listOf(GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_TEXTURE_MAG_FILTER)) GLES30.glTexParameteri(genre, nom, filtre)
    for (nom in listOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T)) GLES30.glTexParameteri(genre, nom, GLES30.GL_CLAMP_TO_EDGE)
    remplir()
    return numero
}

internal fun envoyer(image: Bitmap): Int {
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
internal fun programme(sommets: String, pixels: String): Int {
    val numero = GLES30.glCreateProgram()
    for ((genre, texte) in listOf(GLES30.GL_VERTEX_SHADER to sommets, GLES30.GL_FRAGMENT_SHADER to pixels)) {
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
internal const val SOMMETS = """#version 300 es
void main() { gl_Position = vec4(gl_VertexID == 1 ? 3. : -1., gl_VertexID == 2 ? 3. : -1., 0., 1.); }
"""

private const val PIXELS = """#version 300 es
precision highp float;
uniform sampler2D terre, villes;
uniform highp sampler2DArray tuiles;
uniform highp usampler2D index;
uniform vec2 centre, face;
uniform float rayon;
uniform vec3 fond, soleil, lune;
uniform float loinSoleil;
out vec4 sortie;
const float PI = 3.14159265;
$ECLIPSE
vec3 air(float jour) { return mix(vec3(.25, .42, .85), vec3(.45, .70, 1.), jour); }

// L'image du globe entier, ou la tuile plus fine qui la couvre.
vec3 lire(sampler2D image, vec2 uv, vec2 planete, float finesse, uvec2 tuile) {
    if (tuile.r == 0u) return textureLod(image, uv, finesse).rgb;
    float lignes = float(8 << int(tuile.g));
    vec2 dedans = (fract(planete * vec2(2. * lignes, lignes)) * ${Tuiles.COTE}. + 1.) / ${Tuiles.COTE_ENTIER}.;
    return textureLod(tuiles, vec3(dedans, float(tuile.r - 1u)), 0.).rgb;
}

vec3 globe(vec2 p) {
    vec3 n = vec3(p, sqrt(max(0., 1. - dot(p, p))));
    float y = n.y * cos(face.y) + n.z * sin(face.y);
    float z = n.z * cos(face.y) - n.y * sin(face.y);
    float longitude = atan(n.x, z) + face.x, latitude = asin(clamp(y, -1., 1.));
    vec2 uv = vec2(longitude / (2. * PI) + .5, .5 - latitude / PI);
    // Finesse choisie ici : le calcul automatique laisserait un trait au méridien 180.
    float finesse = log2(max(1., float(textureSize(terre, 0).x) / (2. * PI * rayon) / max(n.z, .3)));
    vec2 planete = vec2(fract(uv.x), clamp(uv.y, 0., .999999));
    uvec4 tuile = texelFetch(index, ivec2(planete * vec2(${2 * 32}., 32.)), 0);
    // La hauteur du Soleil à cet endroit : le crépuscule fond le jour dans la nuit.
    float hauteur = dot(n, soleil);
    float jour = smoothstep(float($NUIT_TOMBEE), float($JOUR_LEVE), hauteur);
    // Éclipse de Soleil : l'ombre de la Lune passe sur la Terre.
    float eclaire = dot(normalize(lune), soleil) > .999 ? 1. - .97 * cachee(n, lune, .2725, soleil * loinSoleil) : 1.;
    vec3 c = vec3(0.);
    if (jour > 0.) {
        vec3 clair = lire(terre, uv, planete, finesse, tuile.rg) * mix(.45, 1.12, pow(n.z, .55)) * mix(.4, 1., smoothstep(-.05, .5, hauteur));
        // Le Soleil bas dore le paysage.
        c += eclaire * jour * clair * mix(vec3(1.25, .95, .72), vec3(1.), smoothstep(0., .3, hauteur));
    }
    if (jour < 1.) c += (1. - jour) * lire(villes, uv, planete, finesse, tuile.ba) * mix(.6, 1.15, n.z);
    return mix(c, air(jour) * mix(1., eclaire, jour), pow(1. - n.z, 3.) * mix(.5, .65, jour));
}

void main() {
    vec2 q = gl_FragCoord.xy - centre;
    float d = length(q);
    float jour = smoothstep(-.3, .3, dot(vec3(q / max(d, 1.), 0.), soleil));
    vec3 c = mix(fond, air(jour), mix(.4, .55, jour) * exp(-max(0., d / rayon - 1.) * 16.));
    float dedans = clamp(rayon - d + .5, 0., 1.);
    if (dedans > 0.) c = mix(c, globe(q / max(rayon, d)), dedans);
    sortie = vec4(c, 1.);
}
"""

/** Les points des sujets : une ombre, un bord blanc, la couleur du genre. */
private const val PIXELS_REPERES = """#version 300 es
precision highp float;
uniform vec2 centre;
uniform int nombre;
uniform vec4 reperes[$REPERES];
uniform vec3 couleurs[$REPERES];
uniform float sujets[$REPERES];
uniform sampler2D chiffres;
out vec4 sortie;
void main() {
    vec2 q = gl_FragCoord.xy - centre;
    vec4 c = vec4(0.);
    for (int i = 0; i < nombre; i++) {
        float e = distance(q, reperes[i].xy), r = reperes[i].w;
        float force = smoothstep(0., .2, reperes[i].z);
        c = mix(c, vec4(0., 0., 0., 1.), .35 * force * (1. - smoothstep(r, r * 1.7, e)));
        c = mix(c, vec4(1.), force * clamp(r - e + .5, 0., 1.));
        c = mix(c, vec4(couleurs[i], 1.), force * clamp(r * .72 - e + .5, 0., 1.));
        if (sujets[i] > 1.5 && e < r) {
            vec2 m = vec2(.5, -.5) * (q - reperes[i].xy) / (r * .95) + .5; // dans sa case, y vers le bas
            float n = min(sujets[i], 63.);
            if (all(lessThan(abs(m - .5), vec2(.5)))) c = mix(c, vec4(1.), force * textureLod(chiffres, (vec2(mod(n, 8.), floor(n / 8.)) + m) / 8., 0.).a);
        }
    }
    sortie = c;
}
"""
