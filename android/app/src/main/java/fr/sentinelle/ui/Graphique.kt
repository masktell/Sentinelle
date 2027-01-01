package fr.sentinelle.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.ViewGroup
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as CouleurCompose
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import fr.sentinelle.donnees.Courbe
import java.time.LocalDate

/** Hauteur du graphique de Google. */
private val HAUTEUR = 262.dp
private const val PAUSE = 1_500L // millisecondes

/** Les couleurs de l'application sur la page de Google. Si Google change sa page, le graphique reprend simplement son aspect d'origine. */
private fun style(couleurs: ColorScheme) = """
html, body { background: ${css(couleurs.surfaceContainer)} !important; }
.trends-wrapper, .embed-container, .embed-content, .embed-footer, .fe-line-chart-content-container, .fe-line-chart-legend, .fe-line-chart-legend-item,
.line-chart-body-wrapper, .line-chart, .chart-cover { background: transparent !important; border: 0 !important; box-shadow: none !important; }
.embed-header { min-height: 24px !important; padding: 0 16px !important; background: transparent !important; }
.embed-header:after, .embed-title { display: none !important; }
.embed-subtitle { margin: 0 !important; line-height: 20px !important; color: ${css(couleurs.onSurfaceVariant)} !important; }
.fe-line-chart-legend-text { color: ${css(couleurs.onSurface)} !important; }
.embed-footer, .embed-logo { display: none !important; }
svg path[fill="none"] { stroke-width: 5; stroke-linecap: round; stroke-linejoin: round; filter: drop-shadow(0 3px 6px rgba(91, 157, 245, .45)); }
svg rect[fill="#e0e0e0"], svg rect[fill="#9e9e9e"] { fill: ${css(couleurs.outlineVariant)}; }
svg text[fill="#9e9e9e"], svg text[fill="#bdbdbd"] { fill: ${css(couleurs.onSurfaceVariant)}; }
.fe-line-chart-tooltip { background: ${css(couleurs.surfaceContainerHighest)} !important; border: 0 !important; border-radius: 10px !important; color: ${css(couleurs.onSurface)} !important; }
.fe-line-chart-tooltip * { color: ${css(couleurs.onSurface)} !important; }
"""
private fun css(couleur: CouleurCompose) = "#%06X".format(couleur.toArgb() and 0xFFFFFF)

private fun habiller(couleurs: ColorScheme) =
    "(() => { const s = new CSSStyleSheet(); s.replaceSync(`${style(couleurs)}`); document.adoptedStyleSheets = [s]; })()"

/**
 * L'intérêt pour les mots tapés, avec le graphique de Google Trends ; la source est citée dans les réglages. Rien ne s'affiche tant qu'aucune des `courbes`,
 * essayées dans l'ordre, n'a de données : ni cadre, ni message, ni espace vide.
 */
@Composable
fun CarteGraphique(courbes: List<Courbe>, jour: LocalDate, modifier: Modifier = Modifier) {
    val aujourdhui = remember { LocalDate.now() }
    var essai by remember(courbes, jour) { mutableIntStateOf(0) }
    var trace by remember(courbes, jour) { mutableStateOf(false) }
    val courbe = courbes.getOrNull(essai) ?: return
    Column(if (trace) modifier else Modifier) {
        if (trace) Column(Modifier.padding(16.dp, 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Courbe des recherches", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("${courbe.lieu()} : ${courbe.mots.joinToString(" · ")}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        key(courbe) {
            Graphique(courbe.graphique(jour, aujourdhui), Modifier.fillMaxWidth().reserver(trace)) { if (it) trace = true else essai++ }
        }
    }
}

/** La page a toujours sa vraie taille, pour que Google dessine ; elle ne prend de place à l'écran qu'une fois le graphique prêt. */
private fun Modifier.reserver(visible: Boolean) = layout { mesurable, contraintes ->
    val hauteur = HAUTEUR.roundToPx()
    val page = mesurable.measure(contraintes.copy(minHeight = hauteur, maxHeight = hauteur))
    layout(page.width, if (visible) hauteur else 0) { page.place(0, 0) }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun Graphique(adresse: String, modifier: Modifier, onReponse: (Boolean) -> Unit) {
    val contexte = LocalContext.current
    val couleurs = MaterialTheme.colorScheme
    val reponse by rememberUpdatedState(onReponse)
    val page = remember(adresse, couleurs) {
        WebView(contexte).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Color.TRANSPARENT)
            alpha = 0f // caché le temps d'être habillé, sinon la page blanche éblouit
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = ClientGraphique(habiller(couleurs)) { reponse(it) }
            loadUrl(adresse)
        }
    }
    DisposableEffect(page) { onDispose { (page.webViewClient as ClientGraphique).arreter(); page.destroy() } }
    AndroidView({ page }, modifier)
}

/** « oui » : une courbe est dessinée ; « non » : Google annonce trop peu de données ; vide : pas encore de réponse. */
private const val QUESTION = """document.querySelector('.widget-error, .has-error') ? 'non' : document.querySelector('svg path[fill="none"]') ? 'oui' : ''"""
private const val ATTENTE = 500L // millisecondes entre deux questions
private const val QUESTIONS = 40

/**
 * Dit si Google a une courbe à montrer. Google refuse parfois la toute première visite, le temps de poser son cookie :
 * un seul nouvel essai, puis on renonce.
 */
class ClientGraphique(private val habillage: String = "", private val onReponse: (Boolean) -> Unit) : WebViewClient() {
    private var reessaye = false
    private var refuse = false
    private var fini = false
    private var questions = 0

    fun arreter() { fini = true }

    private fun repondre(trace: Boolean) {
        if (fini) return
        fini = true
        onReponse(trace)
    }

    /** Le graphique ne devient jamais un navigateur. */
    override fun shouldOverrideUrlLoading(vue: WebView, demande: WebResourceRequest) = demande.isForMainFrame

    override fun onReceivedHttpError(vue: WebView, demande: WebResourceRequest, reponse: WebResourceResponse) {
        if (!demande.isForMainFrame) return
        if (reessaye) return repondre(false)
        reessaye = true
        refuse = true
        vue.postDelayed({ if (!fini) { refuse = false; vue.loadUrl(demande.url.toString()) } }, PAUSE)
    }

    override fun onPageFinished(vue: WebView, adresse: String) {
        if (!refuse && !fini && questions == 0) vue.evaluateJavascript(habillage) { demander(vue) }
    }

    private fun demander(vue: WebView) {
        if (fini) return
        if (questions++ == QUESTIONS) return repondre(false)
        vue.evaluateJavascript(QUESTION) { lire(vue, it) }
    }

    internal fun lire(vue: WebView, texte: String?) {
        when (texte?.trim('"')) {
            "oui" -> { vue.alpha = 1f; repondre(true) }
            "non" -> repondre(false)
            else -> vue.postDelayed({ demander(vue) }, ATTENTE)
        }
    }

    override fun onReceivedError(vue: WebView, demande: WebResourceRequest, erreur: WebResourceError) {
        if (demande.isForMainFrame) repondre(false)
    }
}
