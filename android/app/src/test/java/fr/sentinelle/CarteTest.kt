package fr.sentinelle

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import fr.sentinelle.donnees.Endroit
import fr.sentinelle.donnees.FORMAT
import fr.sentinelle.donnees.Favoris
import fr.sentinelle.donnees.Fiche
import fr.sentinelle.donnees.Journal
import fr.sentinelle.donnees.Kiosque
import fr.sentinelle.donnees.Lectures
import fr.sentinelle.donnees.Point
import fr.sentinelle.donnees.Position
import fr.sentinelle.donnees.Rubrique
import fr.sentinelle.donnees.endroit
import fr.sentinelle.donnees.lirePays
import fr.sentinelle.ui.Apparence
import fr.sentinelle.ui.Application
import fr.sentinelle.ui.JournalViewModel
import fr.sentinelle.ui.Reglages
import fr.sentinelle.ui.TailleTexte
import fr.sentinelle.ui.ThemeSentinelle
import fr.sentinelle.ui.Tour
import fr.sentinelle.ui.projeter
import fr.sentinelle.ui.tour
import java.io.File
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
class CarteTest {
    @get:Rule val ecran = createComposeRule()
    @get:Rule val temporaire = TemporaryFolder()

    private fun lire(nom: String) = ApplicationProvider.getApplicationContext<android.content.Context>().assets.open(nom).bufferedReader().readText()
    private val exemple: Journal by lazy { FORMAT.decodeFromString(lire("exemple.json")) }
    private val pays by lazy { lirePays(lire("pays.json")) }
    private val pantin = Position("Pantin", 48.9, 2.41)

    private fun ouvrir(journal: Journal, sombre: Boolean = true) {
        val reglages = object : Reglages {
            override var lien: String? = null
            override var apparence = Apparence.SOMBRE
            override var taille = TailleTexte.NORMAL
        }
        val modele = JournalViewModel(Kiosque(File(temporaire.root, "j")), Favoris(File(temporaire.root, "f")), Lectures(File(temporaire.root, "l")), reglages, { journal }, { FauxDossier(emptyMap()) }, Dispatchers.Unconfined)
        ecran.setContent { ThemeSentinelle(sombre) { Application(modele) } }
    }

    private fun capturer(nom: String) {
        val dossier = System.getenv("CAPTURES") ?: return
        Thread.sleep(3000) // l'image de la carte se charge à part
        ecran.waitForIdle()
        File(dossier, "$nom.png").outputStream().use { ecran.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `la carte s'ouvre par defaut, et la liste reste a un bouton`() {
        val fiches = exemple.fiches.toMutableList()
        fiches[exemple.france[0]] = fiches[exemple.france[0]].copy(position = pantin, lieux = listOf("FR"))
        ouvrir(exemple.copy(fiches = fiches))
        val (premier, second) = exemple.liste(Rubrique.FRANCE)
        ecran.onNodeWithContentDescription("Carte de France des actualités").assertIsDisplayed()
        ecran.onNodeWithText("Pantin").assertIsDisplayed()
        ecran.onNodeWithText(second.titre).assertDoesNotExist() // une seule pop-up
        capturer("21-carte-france")
        ecran.onNodeWithText(premier.titre).performClick()
        ecran.onNodeWithText("Pourquoi on en parle").assertExists()
        ecran.onNodeWithContentDescription("Retour").performClick()
        ecran.onNodeWithText("Pantin").assertIsDisplayed()
        ecran.onNode(hasText("Monde") and isSelectable()).performClick()
        ecran.onNodeWithContentDescription("Globe des actualités").assertIsDisplayed()
        ecran.onNodeWithText("Voir la liste").performClick()
        ecran.onNodeWithContentDescription("Globe des actualités").assertDoesNotExist()
        ecran.onNodeWithText(exemple.liste(Rubrique.MONDE)[0].titre).assertIsDisplayed()
        ecran.onNodeWithText("Voir la carte").assertIsDisplayed()
    }

    @Test
    fun `deux sujets au meme endroit s'ouvrent l'un apres l'autre`() {
        val fiches = exemple.fiches.toMutableList()
        for (i in exemple.france.take(2)) fiches[i] = fiches[i].copy(position = pantin, lieux = listOf("FR"))
        ouvrir(exemple.copy(fiches = fiches))
        val (premier, second) = exemple.liste(Rubrique.FRANCE)
        for (attendu in listOf(second, premier)) {
            ecran.onRoot().performTouchInput { click(Offset(422f, 829f)) } // le point de Pantin, sur cet écran d'essai
            ecran.mainClock.advanceTimeBy(500)
            ecran.onNodeWithText(attendu.titre).assertIsDisplayed()
        }
    }

    @Test
    fun `un journal sans aucun lieu s'affiche quand meme`() {
        ouvrir(exemple.copy(fiches = exemple.fiches.map { it.copy(lieux = emptyList(), position = null) }), sombre = false)
        ecran.onNodeWithText("Sans lieu précis").assertIsDisplayed()
        capturer("22-carte-sans-lieu")
    }

    @Test
    fun `chaque sujet est place au bon endroit`() {
        fun lieu(rubrique: Rubrique, position: Position?, vararg lieux: String) = endroit(exemple.fiches[0].copy(position = position, lieux = lieux.toList()), rubrique, pays)
        val londres = Position("Londres", 51.5, -0.1)
        assertEquals(Endroit("Pantin", Point(48.9, 2.41)), lieu(Rubrique.FRANCE, pantin, "FR"))
        assertEquals(Endroit("France", null), lieu(Rubrique.FRANCE, null, "FR"))
        assertEquals(Endroit("États-Unis", null), lieu(Rubrique.FRANCE, null, "US"))
        assertEquals(Endroit("Saint-Denis", null), lieu(Rubrique.FRANCE, Position("Saint-Denis", -20.88, 55.45), "FR")) // La Réunion
        assertEquals(Endroit("Londres, Royaume-Uni", Point(51.5, -0.1)), lieu(Rubrique.MONDE, londres, "GB", "US"))
        assertEquals(Endroit("États-Unis", pays.getValue("US").centre), lieu(Rubrique.MONDE, londres, "US")) // hors du pays
        assertEquals(Endroit("Miami, États-Unis", Point(25.8, -80.2)), lieu(Rubrique.MONDE, Position("Miami", 25.8, -80.2), "US"))
        assertEquals(Endroit("Moscou, Russie", Point(55.8, 37.6)), lieu(Rubrique.MONDE, Position("Moscou", 55.8, 37.6), "RU"))
        assertEquals(Endroit("Singapour", Point(1.3, 103.8)), lieu(Rubrique.MONDE, Position("Singapour", 1.3, 103.8), "SG"))
        assertEquals(Endroit("Sans lieu précis", null), lieu(Rubrique.MONDE, null))
    }

    @Test
    fun `le journal donne la position, les anciens s'en passent`() {
        val ancienne = """{"titre":"t","en_bref":"b","pourquoi":"p","article":[],"categorie":"sport","sources":[]"""
        assertNull(FORMAT.decodeFromString<Fiche>("$ancienne}").position)
        assertNull(FORMAT.decodeFromString<Fiche>("""$ancienne,"position":null}""").position)
        assertEquals(pantin, FORMAT.decodeFromString<Fiche>("""$ancienne,"position":{"nom":"Pantin","latitude":48.9,"longitude":2.41}}""").position)
    }

    @Test
    fun `les sujets defilent chacun a leur tour`() {
        val tour = Tour(listOf(true, false, true))
        val tous = { _: Int -> true }
        assertEquals(0, tour.avancer(0, tous))
        assertEquals(0, tour.avancer(Tour.DUREE - 1, tous))
        assertEquals(2, tour.avancer(Tour.DUREE, tous)) // ceux qui ont un point d'abord
        assertEquals(1, tour.avancer(2 * Tour.DUREE, tous))
        assertEquals(0, tour.avancer(3 * Tour.DUREE, tous))
        assertEquals(1, tour.avancer(3 * Tour.DUREE + 1) { false }) // son point a quitté la face visible
        assertEquals(2, tour.choisir(2, 0))
        assertEquals(2, tour.avancer(2 * Tour.DUREE - 1, tous))
        assertEquals(-1, Tour(listOf(true)).avancer(0) { false })
        assertEquals(-1, Tour(emptyList()).avancer(0, tous))
    }

    @Test
    fun `le globe place les villes du bon cote`() {
        val face = projeter(Point(48.0, 2.0), 2f, 48f)
        assertEquals(0f, face.x, 1e-5f); assertEquals(0f, face.y, 1e-5f); assertEquals(1f, face.z, 1e-5f)
        assertTrue(projeter(Point(0.0, 30.0), 0f, 0f).x > 0) // l'est est à droite
        assertTrue(projeter(Point(30.0, 0.0), 0f, 0f).y > 0) // le nord est en haut
        assertTrue(projeter(Point(0.0, 180.0), 0f, 0f).z < 0) // l'autre face est cachée
        assertTrue(projeter(Point(0.0, -179.0), 179f, 0f).x > 0) // au passage du méridien 180
        assertEquals(-170f, tour(190f), 1e-3f); assertEquals(170f, tour(-190f), 1e-3f)
    }
}
