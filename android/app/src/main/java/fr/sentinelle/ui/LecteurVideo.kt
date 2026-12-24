package fr.sentinelle.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Color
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

/** Lit la vidéo sur place, avec le plein écran. La lecture s'arrête quand on quitte la fiche ou l'application. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LecteurVideo(adresse: String, verticale: Boolean, modifier: Modifier = Modifier) {
    val activite = LocalActivity.current
    val contexte = LocalContext.current
    val liens = LocalUriHandler.current
    var pleinEcran by remember { mutableStateOf<PleinEcran?>(null) }
    val page = remember {
        WebView(contexte).apply {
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
        onPauseOrDispose { page.onPause() }
    }
    DisposableEffect(page) {
        onDispose {
            pleinEcran?.fermer()
            page.destroy()
        }
    }
    AndroidView({ page }, modifier)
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
