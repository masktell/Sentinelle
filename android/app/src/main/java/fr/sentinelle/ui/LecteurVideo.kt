package fr.sentinelle.ui

import androidx.compose.ui.graphics.Color as CouleurCompose
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.animation.fadeOut
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.AnimatedVisibility
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect

/** YouTube demande à chaque application de s'annoncer par son identifiant. */
private const val ORIGINE = "https://fr.sentinelle"
private val YOUTUBE = Regex("""https://www\.youtube\.com/watch\?v=([\w-]{11})""")

/** Adresse du lecteur officiel de cette vidéo ; nul si elle ne peut s'ouvrir que dans le navigateur. */
fun lecteurIntegre(url: String): String? =
    YOUTUBE.matchEntire(url)?.let { "https://www.youtube.com/embed/${it.groupValues[1]}?autoplay=1&playsinline=1&rel=0&hl=fr" }

/** Le lecteur sans barre, ni plein écran, ni annotations, avec les réglages prévus par YouTube ; `muet` : sans le son. */
fun lecteurNu(url: String, muet: Boolean): String? =
    lecteurIntegre(url)?.let { "$it&controls=0&disablekb=1&fs=0&iv_load_policy=3" + if (muet) "&mute=1" else "" }

/** « true » quand la vidéo avance et que YouTube a fini de montrer le titre et le bouton pause, affichés à chaque démarrage. */
private const val IMAGE_SEULE = """(function () {
    var video = document.querySelector('video');
    if (!video || video.paused || video.readyState < 3) return false;
    return !Array.from(document.querySelectorAll('.player-control-play-pause-icon, .ytmVideoInfoLink, .ytp-large-play-button, .ytp-chrome-top'))
        .some(function (e) { return e.getBoundingClientRect().width > 0 && e.checkVisibility({ opacityProperty: true, visibilityProperty: true }); });
})()"""
/** « etroite » si l'image est diffusée entre deux bandes noires, « large » si elle va jusqu'aux bords ; rien quand il fait trop sombre pour le dire. */
private const val BANDES = """(function () {
    var video = document.querySelector('video');
    if (!video || video.readyState < 3) return '';
    try {
        var toile = window.toileBandes || (window.toileBandes = document.createElement('canvas'));
        toile.width = 64; toile.height = 36;
        var dessin = toile.getContext('2d', { willReadFrequently: true });
        dessin.drawImage(video, 0, 0, 64, 36);
        var p = dessin.getImageData(0, 0, 64, 36).data;
        function clarte(debut, fin) {
            var m = 0;
            for (var y = 1; y < 35; y++) for (var x = debut; x < fin; x++) { var i = 4 * (64 * y + x); m = Math.max(m, p[i], p[i + 1], p[i + 2]); }
            return m;
        }
        var bords = Math.max(clarte(0, 7), clarte(57, 64));
        return bords > 32 ? 'large' : bords < 20 && clarte(8, 55) > 60 ? 'etroite' : '';
    } catch (e) { return ''; }
})()"""
private const val REGARD = 300L // millisecondes
/** Au-delà, la page est montrée telle quelle : YouTube a sans doute un message à donner. */
private const val PATIENCE = 20_000L

/**
 * Lit la vidéo sur place, avec le plein écran. La lecture s'arrête quand on quitte la fiche ou l'application.
 * `nu` : l'image seule. Les touches passent au travers, pour que les commandes ne s'affichent pas ; la page peut toujours défiler.
 * Un écran noir couvre le lecteur tant que l'image n'est pas seule. `onBandes` dit alors si elle est bordée de deux bandes noires.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LecteurVideo(adresse: String, verticale: Boolean, modifier: Modifier = Modifier, nu: Boolean = false, onBandes: (etroite: Boolean) -> Unit = {}) {
    val activite = LocalActivity.current
    val contexte = LocalContext.current
    val liens = LocalUriHandler.current
    var seule by remember { mutableStateOf(false) }
    var couvert by remember { mutableStateOf(nu) }
    var interrompu by remember { mutableStateOf(false) }
    var pleinEcran by remember { mutableStateOf<PleinEcran?>(null) }
    val page = remember {
        object : WebView(contexte) {
            override fun dispatchTouchEvent(geste: MotionEvent) = if (nu) false else super.dispatchTouchEvent(geste)
        }.apply {
            // Sans taille imposée, la page se croit haute de zéro : le son passe, mais l'image reste invisible.
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false // l'appui sur ▶ vient d'avoir lieu
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                /** Un lien touché dans le lecteur s'ouvre dehors : le lecteur ne devient jamais un navigateur. */
                override fun shouldOverrideUrlLoading(vue: WebView, demande: WebResourceRequest): Boolean {
                    if (!demande.isForMainFrame) return false
                    if (demande.url.scheme == "https") runCatching { liens.openUri(demande.url.toString()) }
                    return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowCustomView(vue: View, fin: CustomViewCallback) {
                    if (activite == null || pleinEcran != null) fin.onCustomViewHidden() else pleinEcran = PleinEcran(activite, vue, fin, verticale)
                }

                override fun onHideCustomView() {
                    pleinEcran?.fermer()
                    pleinEcran = null
                }
            }
            loadUrl(adresse, mapOf("Referer" to ORIGINE))
        }
    }
    BackHandler(pleinEcran != null) {
        // Le lecteur n'annonce pas toujours la fin du plein écran : on le ferme ici, puis on le prévient.
        val fini = pleinEcran
        pleinEcran = null
        fini?.fermer()
        fini?.prevenir()
    }
    LifecycleResumeEffect(page) {
        page.onResume()
        // Sans commandes, rien ne permettrait de relancer un direct interrompu.
        if (nu && interrompu) page.reload()
        onPauseOrDispose { interrompu = true; seule = false; couvert = nu; page.onPause() }
    }
    val bandes by rememberUpdatedState(onBandes)
    if (nu) LaunchedEffect(page) {
        var attente = 0L
        var tour = 0
        var avant = ""
        while (true) {
            // Deux réponses identiques de suite, pour ne pas suivre une image passagère ; puis un coup d'œil toutes les trois secondes.
            if (couvert || tour++ % 10 == 0) page.evaluateJavascript(BANDES) { brut ->
                val lu = brut?.trim('"').orEmpty()
                if (lu.isNotEmpty() && lu == avant) bandes(lu == "etroite")
                if (lu.isNotEmpty()) avant = lu
            }
            page.evaluateJavascript(IMAGE_SEULE) { seule = it == "true" }
            delay(REGARD)
            attente = if (seule) 0 else attente + REGARD
            couvert = !seule && attente < PATIENCE
        }
    }
    DisposableEffect(page) {
        onDispose {
            pleinEcran?.fermer()
            page.destroy()
        }
    }
    Box(modifier) {
        AndroidView({ page }, Modifier.fillMaxSize())
        AnimatedVisibility(couvert, Modifier.fillMaxSize(), enter = EnterTransition.None, exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(CouleurCompose.Black), Alignment.Center) { Text("Connexion au direct…", color = CouleurCompose(0xFF9AA0A8), fontSize = 14.sp) }
        }
    }
}

/** La vidéo posée par-dessus toute l'application, sans les barres du téléphone, et en paysage si elle n'est pas verticale. */
private class PleinEcran(
    private val activite: Activity, private val vue: View, private val fin: WebChromeClient.CustomViewCallback, verticale: Boolean,
) {
    private val racine = activite.window.decorView as ViewGroup
    private val barres = WindowCompat.getInsetsController(activite.window, racine)

    init {
        vue.setBackgroundColor(Color.BLACK)
        racine.addView(vue, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        barres.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        barres.hide(WindowInsetsCompat.Type.systemBars())
        if (!verticale) activite.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    fun prevenir() = fin.onCustomViewHidden()

    fun fermer() {
        racine.removeView(vue)
        barres.show(WindowInsetsCompat.Type.systemBars())
        activite.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }
}
