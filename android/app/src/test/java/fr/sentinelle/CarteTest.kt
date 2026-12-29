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
import fr.sentinelle.ui.Tuiles
import fr.sentinelle.ui.Vue
import fr.sentinelle.ui.deprojeter
import fr.sentinelle.ui.ecart
import fr.sentinelle.ui.projeter
import fr.sentinelle.ui.reculer
import fr.sentinelle.ui.tour
import fr.sentinelle.ui.trajet
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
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
    fun `la France s'ouvre en liste et le monde sur le globe, l'autre vue reste a un bouton`() {
        val fiches = exemple.fiches.toMutableList()
        fiches[exemple.france[0]] = fiches[exemple.france[0]].copy(position = pantin, lieux = listOf("FR"))
        ouvrir(exemple.copy(fiches = fiches))
        val (premier, second) = exemple.liste(Rubrique.FRANCE)
        ecran.onNodeWithContentDescription("Carte de France des actualités").assertDoesNotExist()
        ecran.onNodeWithText(premier.titre).assertIsDisplayed()
        ecran.onNodeWithText("Voir la carte").performClick()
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
        ecran.onNode(hasText("France") and isSelectable()).performClick()
        ecran.onNodeWithContentDescription("Carte de France des actualités").assertIsDisplayed() // chacune garde sa vue
    }

    @Test
    fun `deux sujets au meme endroit s'ouvrent l'un apres l'autre`() {
        val fiches = exemple.fiches.toMutableList()
        for (i in exemple.france.take(2)) fiches[i] = fiches[i].copy(position = pantin, lieux = listOf("FR"))
        ouvrir(exemple.copy(fiches = fiches))
        val (premier, second) = exemple.liste(Rubrique.FRANCE)
        ecran.onNodeWithText("Voir la carte").performClick()
        for (attendu in listOf(second, premier)) {
            ecran.onRoot().performTouchInput { click(Offset(422f, 829f)) } // le point de Pantin, sur cet écran d'essai
            ecran.mainClock.advanceTimeBy(500)
            ecran.onNodeWithText(attendu.titre).assertIsDisplayed()
        }
    }

    @Test
    fun `un journal sans aucun lieu s'affiche quand meme`() {
        ouvrir(exemple.copy(fiches = exemple.fiches.map { it.copy(lieux = emptyList(), position = null) }), sombre = false)
        ecran.onNodeWithText("Voir la carte").performClick()
        ecran.onNodeWithText("Sans lieu précis").assertIsDisplayed()
        capturer("22-carte-sans-lieu")
    }

    @Test
    fun `chaque sujet est place au bon endroit`() {
        fun lieu(rubrique: Rubrique, position: Position?, vararg lieux: String) = endroit(exemple.fiches[0].copy(position = position, lieux = lieux.toList()), rubrique, pays)
        val londres = Position("Londres", 51.5, -0.1)
        assertEquals(Endroit("Pantin", Point(48.9, 2.41)), lieu(Rubrique.FRANCE, pantin, "FR"))
        assertEquals(Endroit("France", null), lieu(Rubrique.FRANCE, null, "FR"))
        assertEquals(Endroit("États-Unis", pays.getValue("US").centre), lieu(Rubrique.FRANCE, null, "US"))
        assertEquals(Endroit("Saint-Denis", Point(-20.88, 55.45)), lieu(Rubrique.FRANCE, Position("Saint-Denis", -20.88, 55.45), "FR")) // La Réunion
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
    fun `le sujet le plus au centre s'affiche tout de suite`() {
        val tour = Tour(listOf(true, true, false, true))
        fun a(instant: Long, vararg distances: Float?) = tour.centrer(instant) { distances[it] }
        assertEquals(1, a(0, 90f, 40f, null, null))
        assertEquals(1, a(10, 60f, 65f, null, null)) // presque à égalité : pas de va-et-vient
        assertEquals(0, a(20, 50f, 75f, null, null)) // sans attendre
        assertEquals(3, a(30, 50f, 75f, null, 10f))
        assertEquals(2, a(40, null, null, null, null)) // aucun point en vue
        assertEquals(1, a(50, null, 200f, null, null))
        // Au même endroit : à tour de rôle.
        assertEquals(0, a(100, 20f, 90f, null, 20f))
        assertEquals(3, a(100 + Tour.DUREE, 20f, 90f, null, 20f))
        assertEquals(0, a(100 + 2 * Tour.DUREE, 20f, 90f, null, 20f))
        // Touché : il reste, jusqu'au prochain déplacement ou jusqu'à ce qu'il sorte de l'écran.
        tour.choisir(1, 20_000)
        assertEquals(1, a(20_010, 20f, 90f, null, null))
        tour.liberer()
        assertEquals(0, a(20_020, 20f, 90f, null, null))
        tour.choisir(1, 20_030)
        assertEquals(0, a(20_040, 20f, null, null, null))
        assertEquals(-1, Tour(emptyList()).centrer(0) { 0f })
    }

    @Test
    fun `les sujets de l'etranger passent apres ceux de France`() {
        val tour = Tour(listOf(true, false, true, true), groupes = listOf(2, 1, 0, 2)) // Cuba, impôts, Pantin, Finlande
        assertEquals(listOf(2, 1, 0, 3, 2), (0..4).map { tour.avancer(it * Tour.DUREE) { true } })
    }

    @Test
    fun `la vue recule assez pour montrer un sujet lointain et la France`() {
        val france = Point(46.4, 2.2)
        for (lieu in listOf(Point(53.5, 9.9), Point(23.1, -82.4), Point(35.7, 139.7), Point(-41.3, 174.8), Point(-20.9, 55.4))) {
            val vue = reculer(france, lieu, 11f)
            assertTrue(vue.zoom in 1f..11f)
            val vu = projeter(lieu, vue.longitude, vue.latitude)
            assertTrue("$lieu", vu.z > 0.5f && hypot(vu.x, vu.y) * vue.zoom < 0.95f)
            val depart = projeter(france, vue.longitude, vue.latitude)
            if (ecart(france, lieu) < 100) assertTrue("France, $lieu", depart.z > 0.5f && hypot(depart.x, depart.y) * vue.zoom < 0.95f)
        }
    }

    @Test
    fun `le trajet part et arrive au bon endroit, par le plus court chemin`() {
        val (depart, but) = Vue(170f, 10f, 8f) to Vue(-170f, 10f, 1f)
        fun proche(a: Vue, b: Vue) { assertEquals(a.longitude, b.longitude, 0.05f); assertEquals(a.latitude, b.latitude, 0.05f); assertEquals(a.zoom, b.zoom, 0.01f) }
        proche(depart, trajet(depart, but, 0f))
        proche(but, trajet(depart, but, 1f))
        assertEquals(180f, abs(trajet(depart, but, 0.65f).longitude), 0.5f) // à mi-chemin, par le Pacifique
        assertEquals(8f, trajet(but, depart, 1f).zoom, 0.01f)
        proche(Vue(2f, 46f, 3f), trajet(Vue(2f, 46f, 3f), Vue(2f, 46f, 3f), 0.4f))
    }

    @Test
    fun `la planete est aussi nette partout`() {
        // Largeur d'écran 1080 : globe entier, puis France à l'écran, puis agrandissement maximal.
        assertEquals(listOf(-1, 2, 2), listOf(497f, 5_600f, 12_300f).map(Tuiles::niveauPour))
        for (lieu in listOf(Point(46.4, 2.2), Point(41.9, -87.6), Point(-33.9, 151.2), Point(64.1, -21.9), Point(-18.0, 179.9))) {
            val vues = Tuiles.visibles(lieu.longitude.toFloat(), lieu.latitude.toFloat(), 5_600f, 1080, 1560, 48)
            assertEquals(Tuiles.sous(lieu, 2), vues.first()) // le centre d'abord
            assertTrue("$lieu : ${vues.size}", vues.size in 6..47)
            assertTrue(vues.all { Tuiles.niveau(it) == 2 })
        }
        assertTrue(Tuiles.visibles(0f, 80f, 5_600f, 1080, 1560, 48).size <= 48)
    }

    @Test
    fun `chaque tuile est a sa place dans le fichier`() {
        assertEquals(2 * (64 + 256 + 1024), Tuiles.NOMBRE)
        assertEquals(0, Tuiles.sous(Point(90.0, -180.0), 0))
        assertEquals(Tuiles.NOMBRE - 1, Tuiles.sous(Point(-90.0, 180.0), 2))
        assertEquals(8..11 to (32..35), Tuiles.cases(Tuiles.sous(Point(44.0, 1.0), 0)))
        val fichiers = File("src/main/assets").listFiles { f -> f.extension == "tuiles" }!!
        assertEquals(2, fichiers.size)
        for (f in fichiers) f.inputStream().use { flux ->
            val places = java.io.DataInputStream(flux.buffered()).let { d -> IntArray(Tuiles.NOMBRE + 1) { d.readInt() } }
            assertEquals(f.length(), places.last().toLong())
            assertTrue(places.toList().zipWithNext().all { (a, b) -> a < b })
        }
    }

    @Test
    fun `un point de l'ecran redonne le meme lieu`() {
        for (p in listOf(Point(48.9, 2.4), Point(-33.9, 151.2), Point(10.0, -179.5))) {
            val vu = projeter(p, p.longitude.toFloat() + 12f, 20f)
            val lu = deprojeter(vu.x, vu.y, p.longitude.toFloat() + 12f, 20f)!!
            assertEquals(p.latitude, lu.latitude, 0.05); assertEquals(p.longitude, lu.longitude, 0.05)
        }
        assertNull(deprojeter(0.9f, 0.9f, 0f, 0f))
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
