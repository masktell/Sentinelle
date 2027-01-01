package fr.sentinelle.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Log
import android.view.TextureView
import fr.sentinelle.R
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.hypot
import kotlin.math.min

/** Une image du voyage : l'approche tant que `dedans` vaut 0, puis la pièce vue par `oeil`. */
internal class Instant(val vol: Float, val dedans: Float, val approche: Approche?, val oeil: Oeil, val parti: Boolean)

/**
 * L'ISS de près, puis l'intérieur de Columbus, en trois dimensions. La vue est transparente autour de l'ISS, où l'on voit la planète, et dans les deux hublots, où passent les vidéos.
 *
 * La pièce est une vraie forme (`station.bin`) sur laquelle sont projetées des photos prises depuis l'endroit où l'on se tient et depuis l'entrée :
 * elle est aussi détaillée que ses photos, et reste juste quand on la traverse.
 */
@SuppressLint("ViewConstructor")
internal class VueStation(contexte: Context, private val onIss: () -> Unit, private val onPiece: () -> Unit) : TextureView(contexte), TextureView.SurfaceTextureListener {
    private var dessin: Dessin? = null
    @Volatile private var instant: Instant? = null

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    fun montrer(nouveau: Instant) {
        instant = nouveau
        dessin?.demander { }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, largeur: Int, hauteur: Int) {
        dessin = Dessin(surface, largeur, hauteur).also { it.start() }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, largeur: Int, hauteur: Int) {
        dessin?.demander { dessin?.taille(largeur, hauteur) }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        dessin?.finir()
        dessin = null
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    /** Le fil qui parle à la puce graphique : il attend les demandes, puis dessine la dernière image voulue. */
    private inner class Dessin(private val surface: SurfaceTexture, private var largeur: Int, private var hauteur: Int) : Thread("station") {
        private val demandes = LinkedBlockingQueue<() -> Unit>()
        /** Les photos à donner à la puce : une par image, pour que le vol reste fluide. */
        private val photos = ConcurrentLinkedQueue<() -> Unit>()
        @Volatile private var fini = false
        private var iss: DessinIss? = null
        private var piece: DessinPiece? = null

        fun demander(quoi: () -> Unit) { demandes.offer(quoi) }
        fun taille(l: Int, h: Int) { largeur = l; hauteur = h }
        fun finir() { fini = true; demander { }; join(500) }

        override fun run() {
            val ecran = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            EGL14.eglInitialize(ecran, IntArray(1), 0, IntArray(1), 0)
            val reglage = choisir(ecran) ?: return Unit.also { Log.w("Station", "aucune surface OpenGL ES 3") }
            val contexteGl = EGL14.eglCreateContext(ecran, reglage, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            val toile = EGL14.eglCreateWindowSurface(ecran, reglage, surface, intArrayOf(EGL14.EGL_NONE), 0)
            EGL14.eglMakeCurrent(ecran, toile, toile, contexteGl)
            try {
                iss = DessinIss(context.assets.open("iss.bin").use { it.readBytes() })
                lire()
                while (!fini) {
                    demandes.take()()
                    // Une seule image pour toutes les demandes déjà là.
                    while (true) demandes.poll()?.invoke() ?: break
                    if (fini) break
                    val i = instant ?: continue
                    photos.poll()?.invoke()
                    if (photos.isNotEmpty()) demander { }
                    dessiner(i)
                    EGL14.eglSwapBuffers(ecran, toile)
                    if (iss?.vue == false) { iss?.vue = true; post(onIss) }
                }
            } catch (e: Exception) {
                Log.w("Station", e)
            } finally {
                EGL14.eglMakeCurrent(ecran, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(ecran, toile)
                EGL14.eglDestroyContext(ecran, contexteGl)
            }
        }

        private fun choisir(ecran: android.opengl.EGLDisplay): EGLConfig? = listOf(4, 2, 0).firstNotNullOfOrNull { lissage ->
            val trouves = arrayOfNulls<EGLConfig>(1)
            val nombre = IntArray(1)
            val voulu = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_DEPTH_SIZE, 24,
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SAMPLE_BUFFERS, if (lissage > 0) 1 else 0, EGL14.EGL_SAMPLES, lissage, EGL14.EGL_NONE,
            )
            if (EGL14.eglChooseConfig(ecran, voulu, 0, trouves, 0, 1, nombre, 0) && nombre[0] > 0) trouves[0] else null
        }

        /** Les photos se lisent à part pendant l'approche, plusieurs à la fois : la pièce doit être prête avant que la porte ne s'ouvre. */
        private fun lire() {
            val p = DessinPiece(context.assets.open("station.bin").use { it.readBytes() }).also { piece = it }
            val options = BitmapFactory.Options().apply { inScaled = false }
            val autour = listOf(R.drawable.station_px, R.drawable.station_nx, R.drawable.station_py, R.drawable.station_ny, R.drawable.station_pz, R.drawable.station_nz)
            val restantes = AtomicInteger(autour.size + 2)
            val lecteurs = Executors.newFixedThreadPool(3)
            fun photo(numero: Int, donner: (Bitmap) -> Unit) = lecteurs.execute {
                if (fini) return@execute
                val image = BitmapFactory.decodeResource(resources, numero, options)
                photos += { donner(image); if (restantes.decrementAndGet() == 0) { p.prete = true; post(onPiece) } }
                demander { }
            }
            photo(R.drawable.station_entree) { p.entree = poser(it) }
            photo(R.drawable.station_face) { p.face = poser(it) }
            for ((n, numero) in autour.withIndex()) photo(numero) { p.autour(n, it) }
            lecteurs.shutdown()
        }

        private fun dessiner(i: Instant) {
            GLES30.glViewport(0, 0, largeur, hauteur)
            GLES30.glClearColor(0f, 0f, 0f, 0f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            if (!i.parti) return
            val ouverte = piece?.prete == true
            if (ouverte && i.vol > OUVERTURE) piece?.dessiner(i.oeil, largeur, hauteur)
            if (i.dedans > 0 || i.vol >= 1) return
            // La porte est devant la pièce, que l'on voit par son ouverture.
            GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
            val ouverture = if (ouverte) ((i.vol - OUVERTURE) / (1 - OUVERTURE)).coerceAtLeast(0f).let { it * it } * 0.56f * hypot(largeur.toFloat(), hauteur.toFloat()) else 0f
            i.approche?.let { iss?.dessiner(i.vol, approcher(i.vol, it, FOCALE_DEHORS * largeur, largeur.toFloat(), hauteur.toFloat()), it, ouverture, largeur, hauteur) }
        }
    }
}

private const val FOCALE_DEHORS = 1.85f

/** La largeur du décor à l'écran : moins que l'écran s'il est trop large pour montrer les deux hublots. */
internal fun largeurDecor(largeur: Float, hauteur: Float) = min(largeur, hauteur / 1.6f)

private fun tampon(octets: ByteArray) = ByteBuffer.allocateDirect(octets.size).order(ByteOrder.nativeOrder()).put(octets).also { it.rewind() }

private fun poser(image: Bitmap): Int {
    val numero = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, numero)
    for (nom in listOf(GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_TEXTURE_MAG_FILTER)) GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, nom, GLES30.GL_LINEAR)
    for (nom in listOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T)) GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, nom, GLES30.GL_CLAMP_TO_EDGE)
    GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, image, 0)
    image.recycle()
    return numero
}

/** L'ISS vue de dehors. `iss.bin` : le même format que `satellites.bin`, avec un seul modèle. */
private class DessinIss(octets: ByteArray) {
    private val programme = programme(SOMMETS_ISS, PIXELS_ISS)
    private val nombre = ByteBuffer.wrap(octets).order(ByteOrder.LITTLE_ENDIAN).int
    private val objet = IntArray(1).also { GLES30.glGenVertexArrays(1, it, 0) }[0]
    var vue = false

    init {
        GLES30.glBindVertexArray(objet)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, IntArray(1).also { GLES30.glGenBuffers(1, it, 0) }[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, octets.size, tampon(octets), GLES30.GL_STATIC_DRAW)
        for (n in 0..2) GLES30.glEnableVertexAttribArray(n)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_SHORT, true, Modeles.SOMMET, 4)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_BYTE, true, Modeles.SOMMET, 12)
        GLES30.glVertexAttribPointer(2, 3, GLES30.GL_UNSIGNED_BYTE, true, Modeles.SOMMET, 16)
        GLES30.glBindVertexArray(0)
    }

    fun dessiner(vol: Float, c: Cadrage, a: Approche, ouverture: Float, largeur: Int, hauteur: Int) {
        if (programme == 0) return
        fun place(nom: String) = GLES30.glGetUniformLocation(programme, nom)
        GLES30.glUseProgram(programme)
        GLES30.glUniformMatrix3fv(place("tourne"), 1, false, c.tourne, 0)
        GLES30.glUniform3fv(place("place"), 1, c.place, 0)
        GLES30.glUniform2f(place("focale"), 2 * FOCALE_DEHORS, 2 * FOCALE_DEHORS * largeur / hauteur)
        val porte = -(appliquer(c.tourne, PORTE)[2] + c.place[2])
        GLES30.glUniform2f(place("bornes"), porte * 0.05f, -c.place[2] + 1.2f)
        // Le Soleil et la clarté douce tournent avec la station, comme si c'était nous qui bougions.
        fun suivre(v: FloatArray) = appliquer(c.tourne, FloatArray(3) { a.axes[3 * it] * v[0] + a.axes[3 * it + 1] * v[1] + a.axes[3 * it + 2] * v[2] })
        GLES30.glUniform3fv(place("soleil"), 1, suivre(a.lumiere), 0)
        GLES30.glUniform3fv(place("doux"), 1, norme(floatArrayOf(-0.5f, 0.6f, 0.65f)), 0)
        GLES30.glUniform3f(place("ouverture"), largeur / 2f, hauteur / 2f, ouverture)
        GLES30.glUniform1f(place("pres"), adoucir(0.05f, 0.45f, vol))
        GLES30.glBindVertexArray(objet)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, nombre)
        GLES30.glBindVertexArray(0)
    }
}

private const val SOMMETS_ISS = """#version 300 es
precision highp float;
layout(location = 0) in vec3 position;
layout(location = 1) in vec3 normale;
layout(location = 2) in vec3 teinte;
uniform mat3 tourne;
uniform vec3 place;
uniform vec2 focale, bornes;
out vec3 n, c;
void main() {
    vec3 v = tourne * position + place;
    n = tourne * normale;
    c = teinte;
    gl_Position = vec4(v.xy * focale, (-v.z * (bornes.y + bornes.x) - 2. * bornes.x * bornes.y) / (bornes.y - bornes.x), -v.z);
}
"""

/** La même lumière que celle des satellites au-dessus du globe. */
private const val PIXELS_ISS = """#version 300 es
precision highp float;
in vec3 n, c;
uniform vec3 soleil, doux;
uniform vec3 ouverture;
uniform float pres;
out vec4 sortie;
void main() {
    // La porte s'ouvre depuis son milieu ; son bord reste dans l'ombre.
    float bord = distance(gl_FragCoord.xy, ouverture.xy) - ouverture.z;
    if (ouverture.z > 0. && bord < 0.) discard;
    vec3 m = normalize(n);
    float jour = max(0., dot(m, soleil));
    float reflet = pow(max(0., dot(m, normalize(soleil + vec3(0., 0., 1.001)))), 24.);
    // De loin, une clarté forte la détache de la planète ; de près, des ombres franches montrent ses formes.
    vec3 t = c * ((.9 * jour + .75 * max(0., dot(m, doux))) * mix(1., .6, pres) + vec3(.42, .46, .54) * mix(1., .42, pres) + .12 * max(0., -m.y)) + .5 * reflet * c * c * (1. - pres);
    if (ouverture.z > 0.) t *= .35 + .65 * smoothstep(0., ouverture.x * .12, bord);
    sortie = vec4(min(t, 1.), 1.);
}
"""

/** `station.bin`, fabriqué par `outils/station.py` : le nombre de sommets et d'indices, les sommets (position en quarts de millimètre, puis ce qu'en voient l'œil et l'entrée), les triangles. */
private class DessinPiece(octets: ByteArray) {
    private val programme = programme(SOMMETS_PIECE, PIXELS_PIECE)
    private val lecture = ByteBuffer.wrap(octets).order(ByteOrder.LITTLE_ENDIAN)
    private val sommets = lecture.getInt(0)
    private val indices = lecture.getInt(4)
    private val objet = IntArray(1).also { GLES30.glGenVertexArrays(1, it, 0) }[0]
    private val photos = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
    var entree = 0
    var face = 0
    /** Toutes ses photos sont là. */
    var prete = false

    init {
        GLES30.glBindVertexArray(objet)
        val tampons = IntArray(2).also { GLES30.glGenBuffers(2, it, 0) }
        val tout = tampon(octets)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, tampons[0])
        tout.position(8)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, sommets * 8, tout, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, tampons[1])
        tout.position(8 + sommets * 8)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices * 4, tout, GLES30.GL_STATIC_DRAW)
        for (n in 0..1) GLES30.glEnableVertexAttribArray(n)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_SHORT, false, 8, 0)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_UNSIGNED_BYTE, true, 8, 6)
        GLES30.glBindVertexArray(0)
    }

    private var reservee = false

    /** Une des six photos prises autour de l'œil. */
    fun autour(n: Int, image: Bitmap) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, photos)
        if (!reservee) {
            reservee = true
            GLES30.glTexStorage3D(GLES30.GL_TEXTURE_2D_ARRAY, 1, GLES30.GL_RGBA8, image.width, image.height, 6)
            for (nom in listOf(GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_TEXTURE_MAG_FILTER)) GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, nom, GLES30.GL_LINEAR)
            for (nom in listOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T)) GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, nom, GLES30.GL_CLAMP_TO_EDGE)
        }
        val pixels = ByteBuffer.allocateDirect(image.byteCount).order(ByteOrder.nativeOrder())
        image.copyPixelsToBuffer(pixels)
        pixels.rewind()
        GLES30.glTexSubImage3D(GLES30.GL_TEXTURE_2D_ARRAY, 0, 0, 0, n, image.width, image.height, 1, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        image.recycle()
    }

    fun dessiner(o: Oeil, largeur: Int, hauteur: Int) {
        if (programme == 0) return
        fun place(nom: String) = GLES30.glGetUniformLocation(programme, nom)
        GLES30.glUseProgram(programme)
        for ((n, quoi) in listOf(GLES30.GL_TEXTURE_2D_ARRAY to photos, GLES30.GL_TEXTURE_2D to entree, GLES30.GL_TEXTURE_2D to face).withIndex()) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + n)
            GLES30.glBindTexture(quoi.first, quoi.second)
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glUniform1i(place("autour"), 0)
        GLES30.glUniform1i(place("entree"), 1)
        GLES30.glUniform1i(place("face"), 2)
        GLES30.glUniform3f(place("oeil"), 0f, OEIL_Y, o.z)
        GLES30.glUniform3fv(place("droite"), 1, o.droite, 0)
        GLES30.glUniform3fv(place("haut"), 1, o.haut, 0)
        GLES30.glUniform3fv(place("devant"), 1, o.devant, 0)
        val decor = 2 * o.focale * largeurDecor(largeur.toFloat(), hauteur.toFloat())
        GLES30.glUniform2f(place("focale"), decor / largeur, decor / hauteur)
        GLES30.glBindVertexArray(objet)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, indices, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glBindVertexArray(0)
    }
}

private const val SOMMETS_PIECE = """#version 300 es
precision highp float;
layout(location = 0) in vec3 position;
layout(location = 1) in vec2 visible;
uniform vec3 oeil, droite, haut, devant;
uniform vec2 focale;
out vec3 lieu;
out vec2 vu;
void main() {
    lieu = position / 4000.;
    vu = visible;
    vec3 d = lieu - oeil;
    float p = dot(d, devant);
    const float pres = .04, loin = 12.;
    gl_Position = vec4(vec2(dot(d, droite), dot(d, haut)) * focale, (p * (loin + pres) - 2. * loin * pres) / (loin - pres), p);
}
"""

private const val PIXELS_PIECE = """#version 300 es
precision highp float;
precision highp sampler2DArray;
uniform sampler2DArray autour;
uniform sampler2D entree, face;
uniform vec3 oeil;
in vec3 lieu;
in vec2 vu;
out vec4 sortie;

// Les photos prises autour de l'œil : +x, −x, +y, −y, +z, −z, dans le sens où outils/station.py les a cadrées.
vec3 photo(vec3 d) {
    vec3 a = abs(d);
    float n, p;
    vec2 q;
    if (a.x >= a.y && a.x >= a.z) { p = a.x; n = d.x > 0. ? 0. : 1.; q = vec2(d.x > 0. ? d.z : -d.z, d.y); }
    else if (a.y >= a.z) { p = a.y; n = d.y > 0. ? 2. : 3.; q = vec2(d.x, d.y > 0. ? d.z : -d.z); }
    else { p = a.z; n = d.z > 0. ? 4. : 5.; q = vec2(d.z > 0. ? -d.x : d.x, d.y); }
    return textureLod(autour, vec3(.5 + .5 * q.x / p, .5 - .5 * q.y / p, n), 0.).rgb;
}

void main() {
    vec3 d = lieu - vec3(0., ${OEIL_Y}, ${OEIL_Z});
    vec3 c = photo(d);
    // Devant nous, la photo fine des hublots.
    if (d.z < 0.) {
        vec2 q = d.xy / -d.z * ${OEIL_Z};
        float dedans = min(smoothstep(.5, .47, abs(q.x)), smoothstep(1.2, 1.15, abs(q.y)));
        vec4 f = textureLod(face, vec2(.5 + q.x, .5 - q.y / 2.4), 0.);
        if (dedans > 0. && f.a > .3) c = mix(c, f.rgb / f.a, dedans);
    }
    // Pendant la traversée, la photo prise depuis l'entrée montre ce que l'on ne voit pas d'ici.
    float loin = smoothstep(2.1, 4.3, oeil.z);
    vec3 e = lieu - vec3(0., ${OEIL_Y}, ${ENTREE_Z});
    vec2 q = e.xy / max(-e.z, .001);
    float cadre = e.z < 0. ? smoothstep(1., .94, max(abs(q.x), abs(q.y))) : 0.;
    float ici = vu.x * (1. - loin) + .002, la = vu.y * cadre * loin;
    if (la > 0.) c = mix(c, textureLod(entree, vec2(.5 + .5 * q.x, .5 - .5 * q.y), 0.).rgb, la / (ici + la));
    sortie = vec4(c, 1.);
}
"""
