package fr.sentinelle

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import fr.sentinelle.donnees.Dossier
import fr.sentinelle.donnees.FORMAT
import fr.sentinelle.donnees.Journal
import fr.sentinelle.donnees.Kiosque
import fr.sentinelle.donnees.LIEN_APK
import fr.sentinelle.donnees.Rubrique
import fr.sentinelle.donnees.Video
import fr.sentinelle.ui.Application
import fr.sentinelle.ui.BandeauVersion
import fr.sentinelle.ui.EcranFiche
import fr.sentinelle.ui.JournalViewModel
import fr.sentinelle.ui.Reglages
import fr.sentinelle.ui.ThemeSentinelle
import fr.sentinelle.ui.lecteurIntegre
import java.io.File
import java.net.URL
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xhdpi")
class EcransTest {
    @get:Rule val ecran = createComposeRule()
    @get:Rule val temporaire = TemporaryFolder()

    private val exemple: Journal by lazy {
        val assets = ApplicationProvider.getApplicationContext<android.content.Context>().assets
        FORMAT.decodeFromString(assets.open("exemple.json").bufferedReader().readText())
    }
    private val reglages = object : Reglages { override var lien: String? = null }

    private fun ouvrir(dossier: Dossier = FauxDossier(emptyMap()), nouvelleVersion: String? = null) {
        val modele = JournalViewModel(Kiosque(File(temporaire.root, "j")), reglages, { exemple }, { dossier }, Dispatchers.Unconfined)
        ecran.setContent { ThemeSentinelle { Application(modele, nouvelleVersion) } }
    }

    /** Aucun accès au réseau pendant les tests ; les vraies photos sont chargées seulement pour les captures. */
    @Before
    fun photos() = SingletonImageLoader.setUnsafe { contexte ->
        ImageLoader.Builder(contexte).components {
            add(Interceptor { chaine ->
                val image = if (System.getenv("CAPTURES") == null) null else runCatching {
                    URL(chaine.request.data.toString()).openStream().use(BitmapFactory::decodeStream).asImage()
                }.getOrNull()
                SuccessResult(image ?: ColorImage(0xFF555555.toInt()), chaine.request, DataSource.MEMORY)
            })
        }.coroutineContext(Dispatchers.Unconfined).build()
    }

    /** Image de l'écran, écrite seulement si la variable CAPTURES donne un dossier. */
    private fun capturer(nom: String) {
        val dossier = System.getenv("CAPTURES") ?: return
        File(dossier, "$nom.png").outputStream().use {
            ecran.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun `de la liste a la fiche, puis retour`() {
        ouvrir()
        val premiere = exemple.liste(Rubrique.FRANCE).first()
        capturer("1-france")
        ecran.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(exemple.liste(Rubrique.FRANCE)[3].titre))
        capturer("1-france-suite")
        ecran.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(premiere.titre))
        ecran.onNodeWithText(premiere.titre).performClick()
        ecran.onNodeWithText("Pourquoi on en parle").assertExists()
        capturer("2-fiche")
        ecran.onNodeWithText("Recherches et pays").performScrollTo().performClick()
        capturer("3-fiche-bas")
        ecran.onNodeWithContentDescription("Retour").performScrollTo().performClick()
        ecran.onNodeWithText(premiere.titre).assertIsDisplayed()
        ecran.onNodeWithText("Monde").performClick()
        ecran.onNodeWithText(exemple.liste(Rubrique.MONDE).first().titre).assertIsDisplayed()
        capturer("4-monde")
    }

    @Test
    fun `la video se lit dans la fiche, et son titre ouvre le site`() {
        val ouverts = mutableListOf<String>()
        val liens = object : UriHandler { override fun openUri(uri: String) { ouverts += uri } }
        val video = Video("https://www.youtube.com/watch?v=abc-efg_ijk", "Le but de la victoire", "YouTube", "https://i.ytimg.com/v.jpg", 42, true)
        val fiche = exemple.fiches.first().copy(video = video)
        ecran.setContent { CompositionLocalProvider(LocalUriHandler provides liens) { ThemeSentinelle { EcranFiche(fiche, Rubrique.FRANCE) {} } } }
        ecran.onNodeWithText("42 s · Ouvrir dans YouTube ↗", useUnmergedTree = true).performScrollTo()
        capturer("5-video")
        ecran.onNodeWithText(video.titre).performClick()
        assertEquals(listOf(video.url), ouverts)
        ecran.onNodeWithContentDescription("Lire la vidéo").performClick()
        ecran.onNodeWithContentDescription("Lire la vidéo").assertDoesNotExist()
        assertEquals(1, ouverts.size)
    }

    @Test
    fun `seules les videos connues ont un lecteur`() {
        assertEquals("https://www.youtube.com/embed/abc-efg_ijk?autoplay=1&playsinline=1&rel=0&hl=fr", lecteurIntegre("https://www.youtube.com/watch?v=abc-efg_ijk"))
        assertNull(lecteurIntegre("https://www.youtube.com.exemple.fr/watch?v=abc-efg_ijk"))
        assertNull(lecteurIntegre("https://exemple.fr/video"))
    }

    @Test
    fun `le bandeau de nouvelle version ouvre le telechargement`() {
        val ouverts = mutableListOf<String>()
        val liens = object : UriHandler { override fun openUri(uri: String) { ouverts += uri } }
        ecran.setContent { CompositionLocalProvider(LocalUriHandler provides liens) { BandeauVersion("9.1") } }
        ecran.onNodeWithText("Télécharger").performClick()
        assertEquals(listOf(LIEN_APK), ouverts)
    }

    @Test
    fun `l'accueil signale une nouvelle version`() {
        ouvrir(nouvelleVersion = "9.1")
        ecran.onNodeWithText("Nouvelle version 9.1 disponible").assertIsDisplayed()
        capturer("7-version")
    }

    @Test
    fun `un journal sans photo ni video reste lisible`() {
        val fiche = exemple.fiches.first().copy(image = null, video = null)
        ecran.setContent { ThemeSentinelle { EcranFiche(fiche, Rubrique.FRANCE) {} } }
        ecran.onNodeWithText(fiche.titre).assertIsDisplayed()
        ecran.onNodeWithText("Photo :", substring = true).assertDoesNotExist()
        capturer("6-sans-photo")
    }

    @Test
    fun `un mauvais lien est refuse, un bon remplace l'exemple`() {
        val nom = "2026-12-23_journal-aaaaaaaaaaaa.json"
        ouvrir(FauxDossier(mapOf("index-20261224T020000Z.json" to """{"version":1,"jours":[{"jour":"2026-12-23","fichier":"$nom"}]}""", nom to journal("2026-12-23", "Vrai journal"))))
        ecran.onNodeWithContentDescription("Réglages").performClick()
        ecran.onNode(hasSetTextAction()).performTextInput("https://exemple.fr/")
        ecran.onNodeWithText("Enregistrer").performClick()
        ecran.onNodeWithText("Ce lien n’est pas un lien de lecture", substring = true).assertIsDisplayed()
        assertNull(reglages.lien)
        ecran.onNode(hasSetTextAction()).performTextInput("https://e.pcloud.link/publink/show?code=abc")
        // Le texte s'ajoute au début du champ : on repart d'un champ vide.
        ecran.onNodeWithContentDescription("Retour").performClick()
        ecran.onNodeWithContentDescription("Réglages").performClick()
        ecran.onNode(hasSetTextAction()).performTextInput("https://e.pcloud.link/publink/show?code=abc")
        ecran.onNodeWithText("Enregistrer").performClick()
        ecran.waitForIdle()
        ecran.onNodeWithText("Vrai journal").assertIsDisplayed()
        assertEquals("https://e.pcloud.link/publink/show?code=abc", reglages.lien)
    }
}
