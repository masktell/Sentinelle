package fr.sentinelle.ui

import android.annotation.SuppressLint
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
private val HAUTEUR = 366.dp
private const val PAUSE = 1_500L // millisecondes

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
    val page = remember(adresse) {
        WebView(contexte).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            isVerticalScrollBarEnabled = false
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = ClientGraphique(enPanne)
            loadUrl(adresse)
        }
    }
    DisposableEffect(page) { onDispose { page.destroy() } }
    AndroidView({ page }, modifier)
}

/** Google refuse parfois la toute première visite, le temps de poser son cookie : un seul nouvel essai, puis on renonce. */
class ClientGraphique(private val enPanne: () -> Unit) : WebViewClient() {
    private var reessaye = false

    /** Le graphique ne devient jamais un navigateur. */
    override fun shouldOverrideUrlLoading(vue: WebView, demande: WebResourceRequest) = demande.isForMainFrame

    override fun onReceivedHttpError(vue: WebView, demande: WebResourceRequest, reponse: WebResourceResponse) {
        if (!demande.isForMainFrame) return
        if (reessaye) return enPanne()
        reessaye = true
        vue.postDelayed({ vue.loadUrl(demande.url.toString()) }, PAUSE)
    }

    override fun onReceivedError(vue: WebView, demande: WebResourceRequest, erreur: WebResourceError) {
        if (demande.isForMainFrame) enPanne()
    }
}
