package fr.sentinelle.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.ViewGroup
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as CouleurCompose
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import fr.sentinelle.donnees.Courbe
import fr.sentinelle.donnees.nomPays
import java.time.LocalDate

/** Hauteur du graphique de Google, logo compris. */
private val HAUTEUR = 318.dp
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
.embed-logo img { box-sizing: content-box; padding: 5px 12px; border-radius: 14px; background: #F2F2F4; }
svg path[fill="none"] { stroke-width: 5; stroke-linecap: round; stroke-linejoin: round; filter: drop-shadow(0 3px 6px rgba(91, 157, 245, .45)); }
svg rect[fill="#e0e0e0"], svg rect[fill="#9e9e9e"] { fill: ${css(couleurs.outlineVariant)}; }
svg text[fill="#9e9e9e"], svg text[fill="#bdbdbd"] { fill: ${css(couleurs.onSurfaceVariant)}; }
.fe-line-chart-tooltip { background: ${css(couleurs.surfaceContainerHighest)} !important; border: 0 !important; border-radius: 10px !important; color: ${css(couleurs.onSurface)} !important; }
.fe-line-chart-tooltip * { color: ${css(couleurs.onSurface)} !important; }
"""
private fun css(couleur: CouleurCompose) = "#%06X".format(couleur.toArgb() and 0xFFFFFF)

private fun habiller(couleurs: ColorScheme) =
    "(() => { const s = new CSSStyleSheet(); s.replaceSync(`${style(couleurs)}`); document.adoptedStyleSheets = [s]; })()"

/** L'intérêt pour les mots tapés, avec le graphique officiel de Google Trends. */
@Composable
fun CarteGraphique(courbe: Courbe, jour: LocalDate, modifier: Modifier = Modifier) {
    val aujourdhui = remember { LocalDate.now() }
    val adresse = remember(courbe, jour) { courbe.graphique(jour, aujourdhui) }
    var enPanne by remember(adresse) { mutableStateOf(false) }
    Column(modifier) {
        Column(Modifier.padding(16.dp, 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Courbe des recherches", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("${nomPays(courbe.pays)} : ${courbe.mots.joinToString(" · ")}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (enPanne) Text("Graphique indisponible pour le moment.", Modifier.padding(horizontal = 16.dp), fontSize = 15.sp)
        else Graphique(adresse, Modifier.fillMaxWidth().height(HAUTEUR)) { enPanne = true }
        Text(
            "Ouvrir dans Google Trends ↗",
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = ouvrirLien(courbe.page(jour, aujourdhui))).padding(16.dp, 14.dp),
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun Graphique(adresse: String, modifier: Modifier, enPanne: () -> Unit) {
    val contexte = LocalContext.current
    val couleurs = MaterialTheme.colorScheme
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
            webViewClient = ClientGraphique(habiller(couleurs), enPanne)
            loadUrl(adresse)
        }
    }
    DisposableEffect(page) { onDispose { page.destroy() } }
    AndroidView({ page }, modifier)
}

/** Google refuse parfois la toute première visite, le temps de poser son cookie : un seul nouvel essai, puis on renonce. */
class ClientGraphique(private val habillage: String = "", private val enPanne: () -> Unit) : WebViewClient() {
    private var reessaye = false
    private var refuse = false

    /** Le graphique ne devient jamais un navigateur. */
    override fun shouldOverrideUrlLoading(vue: WebView, demande: WebResourceRequest) = demande.isForMainFrame

    override fun onReceivedHttpError(vue: WebView, demande: WebResourceRequest, reponse: WebResourceResponse) {
        if (!demande.isForMainFrame) return
        if (reessaye) return enPanne()
        reessaye = true
        refuse = true
        vue.postDelayed({ refuse = false; vue.loadUrl(demande.url.toString()) }, PAUSE)
    }

    override fun onPageFinished(vue: WebView, adresse: String) {
        if (!refuse) vue.evaluateJavascript(habillage) { vue.alpha = 1f }
    }

    override fun onReceivedError(vue: WebView, demande: WebResourceRequest, erreur: WebResourceError) {
        if (demande.isForMainFrame) enPanne()
    }
}
