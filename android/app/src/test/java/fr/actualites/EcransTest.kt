package fr.actualites

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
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
import fr.actualites.donnees.Dossier
import fr.actualites.donnees.FORMAT
import fr.actualites.donnees.Journal
import fr.actualites.donnees.Kiosque
import fr.actualites.donnees.Rubrique
import fr.actualites.ui.Application
import fr.actualites.ui.JournalViewModel
import fr.actualites.ui.Reglages
import fr.actualites.ui.ThemeActualites
import java.io.File
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    private fun ouvrir(dossier: Dossier = FauxDossier(emptyMap())) {
        val modele = JournalViewModel(Kiosque(File(temporaire.root, "j")), reglages, { exemple }, { dossier }, Dispatchers.Unconfined)
        ecran.setContent { ThemeActualites { Application(modele) } }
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
        ecran.onNodeWithText(premiere.titre).performClick()
        ecran.onNodeWithText("Pourquoi on en parle").assertIsDisplayed()
        capturer("2-fiche")
        ecran.onNodeWithText("Recherches et pays").performScrollTo().performClick()
        capturer("3-fiche-bas")
        ecran.onNodeWithContentDescription("Retour").performClick()
        ecran.onNodeWithText(premiere.titre).assertIsDisplayed()
        ecran.onNodeWithText("Monde").performClick()
        ecran.onNodeWithText(exemple.liste(Rubrique.MONDE).first().titre).assertIsDisplayed()
        capturer("4-monde")
    }

    @Test
    fun `les sujets ecartes sont fermes, puis montrent leur raison`() {
        ouvrir()
        ecran.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Sujets écartés"))
        ecran.onNodeWithText(exemple.ecartes.first().nom).assertDoesNotExist()
        ecran.onNodeWithText("Sujets écartés").performClick()
        ecran.onNodeWithText(exemple.ecartes.first().nom).assertExists()
        capturer("5-ecartes")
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
