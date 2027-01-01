package fr.sentinelle.ui

import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import android.annotation.SuppressLint
import android.graphics.Color
import android.view.ViewGroup
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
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

/** La place donnée à la page de Google pour qu'elle dessine ; ensuite, seule la hauteur du graphique est montrée. */
private val HAUTEUR = 280.dp
private const val PAUSE = 1_500L // millisecondes

private fun css(couleur: CouleurCompose) = "#%06X".format(couleur.toArgb() and 0xFFFFFF)

/** `assets/courbe.js` aux couleurs de l'application : le graphique de Google, allégé, avec des aires sous les courbes et le moment du pic. */
internal fun habiller(script: String, couleurs: ColorScheme, sombre: Boolean): String = mapOf(
    "fond" to css(couleurs.surfaceContainer), "pastille" to css(couleurs.surfaceContainerHighest), "bulle" to css(couleurs.surfaceContainerHighest),
    "texte" to css(couleurs.onSurface), "discret" to css(couleurs.onSurfaceVariant), "grille" to css(couleurs.outlineVariant),
    "premiere" to if (sombre) "#5B9DF5" else "#1F5FBF", "seconde" to if (sombre) "#FFB454" else "#B45309",
).entries.fold(script) { texte, (nom, valeur) -> texte.replace("$$nom$", valeur) }

/**
 * L'intérêt pour les mots tapés, avec le graphique de Google Trends ; la source est citée dans les réglages. Rien ne s'affiche tant qu'aucune des `courbes`,
 * essayées dans l'ordre, n'a de données : ni cadre, ni message, ni espace vide.
 */
@Composable
fun CarteGraphique(courbes: List<Courbe>, jour: LocalDate, modifier: Modifier = Modifier) {
    val aujourdhui = remember { LocalDate.now() }
    var essai by remember(courbes, jour) { mutableIntStateOf(0) }
    /** En dp ; 0 tant que rien n'est dessiné. */
    var hauteur by remember(courbes, jour) { mutableIntStateOf(0) }
    val courbe = courbes.getOrNull(essai) ?: return
    Column(if (hauteur > 0) modifier else Modifier) {
        if (hauteur > 0) Text(
            courbe.titre(jour, aujourdhui), Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp).semantics { heading() },
            fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold,
        )
        key(courbe) {
            Graphique(courbe.graphique(jour, aujourdhui), Modifier.fillMaxWidth().reserver(hauteur)) { if (it > 0) hauteur = it else essai++ }
        }
    }
}

/** La page a toujours sa vraie taille, pour que Google dessine ; elle ne prend de place à l'écran qu'une fois le graphique prêt. */
private fun Modifier.reserver(visible: Int) = clipToBounds().layout { mesurable, contraintes ->
    val hauteur = HAUTEUR.roundToPx()
    val page = mesurable.measure(contraintes.copy(minHeight = hauteur, maxHeight = hauteur))
    layout(page.width, visible.dp.roundToPx().coerceAtMost(hauteur)) { page.place(0, 0) }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun Graphique(adresse: String, modifier: Modifier, onReponse: (Int) -> Unit) {
    val contexte = LocalContext.current
    val sombre = LocalSombre.current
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
            webViewClient = ClientGraphique(habiller(contexte.assets.open("courbe.js").bufferedReader().use { it.readText() }, couleurs, sombre)) { reponse(it) }
            loadUrl(adresse)
        }
    }
    DisposableEffect(page) { onDispose { (page.webViewClient as ClientGraphique).arreter(); page.destroy() } }
    AndroidView({ page }, modifier)
}

/** La hauteur du graphique, en pixels de la page, si une courbe est dessinée ; « non » : Google annonce trop peu de données ; vide : pas encore de réponse. */
private const val QUESTION = """document.querySelector('.widget-error, .has-error') ? 'non' : document.querySelector('svg path[fill="none"]') ? '' + Math.ceil(document.querySelector('.line-chart svg').getBoundingClientRect().bottom + 12) : ''"""
private const val ATTENTE = 500L // millisecondes entre deux questions
private const val QUESTIONS = 40

/**
 * Dit si Google a une courbe à montrer. Google refuse parfois la toute première visite, le temps de poser son cookie :
 * un seul nouvel essai, puis on renonce.
 */
class ClientGraphique(private val habillage: String = "", /** La hauteur du graphique, ou 0 s'il n'y en a pas. */ private val onReponse: (Int) -> Unit) : WebViewClient() {
    private var reessaye = false
    private var refuse = false
    private var fini = false
    private var questions = 0

    fun arreter() { fini = true }

    private fun repondre(hauteur: Int) {
        if (fini) return
        fini = true
        onReponse(hauteur)
    }

    /** Le graphique ne devient jamais un navigateur. */
    override fun shouldOverrideUrlLoading(vue: WebView, demande: WebResourceRequest) = demande.isForMainFrame

    override fun onReceivedHttpError(vue: WebView, demande: WebResourceRequest, reponse: WebResourceResponse) {
        if (!demande.isForMainFrame) return
        if (reessaye) return repondre(0)
        reessaye = true
        refuse = true
        vue.postDelayed({ if (!fini) { refuse = false; vue.loadUrl(demande.url.toString()) } }, PAUSE)
    }

    override fun onPageFinished(vue: WebView, adresse: String) {
        if (!refuse && !fini && questions == 0) vue.evaluateJavascript(habillage) { demander(vue) }
    }

    private fun demander(vue: WebView) {
        if (fini) return
        if (questions++ == QUESTIONS) return repondre(0)
        vue.evaluateJavascript(QUESTION) { lire(vue, it) }
    }

    internal fun lire(vue: WebView, texte: String?) {
        val reponse = texte?.trim('"')
        val hauteur = reponse?.toIntOrNull() ?: 0
        when {
            hauteur > 0 -> { vue.alpha = 1f; repondre(hauteur) }
            reponse == "non" -> repondre(0)
            else -> vue.postDelayed({ demander(vue) }, ATTENTE)
        }
    }

    override fun onReceivedError(vue: WebView, demande: WebResourceRequest, erreur: WebResourceError) {
        if (demande.isForMainFrame) repondre(0)
    }
}
