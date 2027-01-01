package fr.sentinelle

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import fr.sentinelle.donnees.Endroit
import fr.sentinelle.donnees.FORMAT
import fr.sentinelle.donnees.Favoris
import fr.sentinelle.donnees.Fiche
import fr.sentinelle.donnees.Journal
import fr.sentinelle.donnees.Kiosque
import fr.sentinelle.donnees.Lectures
import fr.sentinelle.donnees.POINT_NEMO
import fr.sentinelle.donnees.Point
import fr.sentinelle.donnees.Position
import fr.sentinelle.donnees.Releves
import fr.sentinelle.donnees.Rubrique
import fr.sentinelle.donnees.endroit
import fr.sentinelle.donnees.lireOrbite
import fr.sentinelle.donnees.lirePays
import fr.sentinelle.ui.Apparence
import fr.sentinelle.ui.Approche
import fr.sentinelle.ui.Cadrage
import fr.sentinelle.ui.PORTE
import fr.sentinelle.ui.appliquer
import fr.sentinelle.ui.approcher
import fr.sentinelle.ui.coinsVitre
import fr.sentinelle.ui.largeurDecor
import fr.sentinelle.ui.oeil
import fr.sentinelle.ui.Application
import fr.sentinelle.ui.JournalViewModel
import fr.sentinelle.ui.ONDE
import fr.sentinelle.ui.PART_GLOBE
import fr.sentinelle.ui.Ciel
import fr.sentinelle.ui.axesLune
import fr.sentinelle.ui.eclipse
import fr.sentinelle.ui.heure
import fr.sentinelle.ui.eloignement
import fr.sentinelle.ui.lune
import fr.sentinelle.ui.placer
import fr.sentinelle.ui.Reglages
import fr.sentinelle.ui.Modele
import fr.sentinelle.ui.Modeles
import fr.sentinelle.ui.Regard
import fr.sentinelle.ui.Satellite
import fr.sentinelle.ui.poses
import fr.sentinelle.ui.soleil
import fr.sentinelle.ui.Segments
import fr.sentinelle.ui.TailleTexte
import fr.sentinelle.ui.ThemeSentinelle
import fr.sentinelle.ui.Tour
import fr.sentinelle.ui.Traces
import fr.sentinelle.ui.Tuiles
import fr.sentinelle.ui.deprojeter
import fr.sentinelle.ui.ecart
import fr.sentinelle.ui.onde
import fr.sentinelle.ui.projeter
import fr.sentinelle.ui.reunir
import fr.sentinelle.ui.tour
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.math.sqrt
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
    fun `le globe s'ouvre en premier, et le filtre ne change que les sujets`() {
        val fiches = exemple.fiches.toMutableList()
        exemple.france.forEachIndexed { n, i -> fiches[i] = fiches[i].copy(position = if (n == 0) pantin else Position("Lima", -12.0, -77.0), lieux = listOf(if (n == 0) "FR" else "PE")) }
        ouvrir(exemple.copy(fiches = fiches))
        val (premier, second) = exemple.liste(Rubrique.FRANCE)
        ecran.onNodeWithContentDescription("Globe des actualités").assertIsDisplayed()
        ecran.onNodeWithText("Pantin").assertIsDisplayed()
        ecran.onNodeWithText(second.titre).assertDoesNotExist() // une seule pop-up
        capturer("21-globe-france")
        ecran.onNodeWithText(premier.titre).performClick()
        ecran.onNodeWithText("Pourquoi on en parle").assertExists()
        ecran.onNodeWithContentDescription("Retour").performClick()
        ecran.onNodeWithText("Pantin").assertIsDisplayed()
        ecran.onNode(hasText("Monde") and isSelectable()).performClick()
        ecran.onNodeWithContentDescription("Globe des actualités").assertIsDisplayed()
        ecran.onNodeWithText("Pantin").assertDoesNotExist()
        ecran.onNodeWithText("Liste").performClick()
        ecran.onNodeWithContentDescription("Globe des actualités").assertDoesNotExist()
        ecran.onNodeWithText(exemple.liste(Rubrique.MONDE)[0].titre).assertIsDisplayed()
        ecran.onNode(hasText("France") and isSelectable()).performClick()
        ecran.onNodeWithText(premier.titre).assertIsDisplayed() // toujours la liste
        ecran.onNodeWithText("Planète").performClick()
        ecran.onNodeWithContentDescription("Globe des actualités").assertIsDisplayed()
    }

    @Test
    fun `un toucher dans le vide masque les pop-up, un point touche les ramene`() {
        ouvrir(exemple.copy(fiches = exemple.fiches.map { it.copy(position = pantin, lieux = listOf("FR")) }))
        val globe = ecran.onNodeWithContentDescription("Globe des actualités")
        fun visible() = ecran.onAllNodesWithText("Pantin ·", substring = true).fetchSemanticsNodes().isNotEmpty()
        assertTrue(visible())
        globe.performTouchInput { click(Offset(10f, 10f)) }
        assertTrue(!visible())
        // Toujours masquées après un changement de filtre ou un passage par la liste.
        ecran.onNode(hasText("Monde") and isSelectable()).performClick()
        assertTrue(!visible())
        ecran.onNode(hasText("France") and isSelectable()).performClick()
        ecran.onNodeWithText("Liste").performClick()
        ecran.onNodeWithText("Planète").performClick()
        assertTrue(!visible())
        // À l'ouverture, le globe est tourné vers la longitude du premier sujet, à 18° de latitude.
        val point = projeter(Point(48.9, 2.41), 2.41f, 18f)
        globe.performTouchInput { click(Offset(width / 2 + point.x * minOf(width, height) * PART_GLOBE, height / 2 - point.y * minOf(width, height) * PART_GLOBE)) }
        assertTrue(visible())
    }

    @Test
    fun `un seul pincement zoome jusqu'au bout, meme quand des points se separent`() {
        val fiches = exemple.fiches.toMutableList()
        val villes = listOf(Position("Port-au-Prince", 18.54, -72.34) to "HT", Position("Saint-Domingue", 18.48, -69.9) to "DO", Position("Kingston", 17.97, -76.79) to "JM")
        exemple.france.forEachIndexed { n, i -> villes[minOf(n, 2)].let { (ville, code) -> fiches[i] = fiches[i].copy(position = ville, lieux = listOf(code)) } }
        ouvrir(exemple.copy(fiches = fiches))
        ecran.onNodeWithText("Port-au-Prince, Haïti et alentours · ${exemple.france.size} actualités").assertExists()
        // Les doigts ne se lèvent pas : Kingston se sépare d'abord, Saint-Domingue bien plus loin.
        ecran.onNodeWithContentDescription("Globe des actualités").performTouchInput {
            down(0, center - Offset(0f, 20f))
            down(1, center + Offset(0f, 20f))
        }
        for (ecart in 40..480 step 20) ecran.onNodeWithContentDescription("Globe des actualités").performTouchInput {
            updatePointerTo(0, center - Offset(0f, minOf(ecart.toFloat(), height / 2f - 5)))
            updatePointerTo(1, center + Offset(0f, minOf(ecart.toFloat(), height / 2f - 5)))
            move()
        }
        ecran.onNodeWithContentDescription("Globe des actualités").performTouchInput { up(0); up(1) }
        ecran.onNodeWithText("Port-au-Prince, Haïti").assertExists()
        ecran.onNodeWithText("actualités", substring = true).assertDoesNotExist()
        // Un doigt sur la pop-up, l'autre sur le globe : la vue recule, et les points se réunissent de nouveau.
        val pop = ecran.onNodeWithText("Port-au-Prince, Haïti").fetchSemanticsNode().boundsInRoot.center
        ecran.onRoot().performTouchInput {
            val autre = Offset(pop.x, height * 0.75f)
            down(0, pop)
            down(1, autre)
            for (pas in 1..19) {
                updatePointerTo(0, pop + (autre - pop) * (pas / 40f))
                updatePointerTo(1, autre + (pop - autre) * (pas / 40f))
                move()
            }
            up(0)
            up(1)
        }
        ecran.onNodeWithText("actualités", substring = true).assertExists()
    }

    @Test
    fun `les sujets d'un meme endroit sont dans une seule pop-up`() {
        ouvrir(exemple.copy(fiches = exemple.fiches.map { it.copy(position = pantin, lieux = listOf("FR")) }))
        val sujets = exemple.liste(Rubrique.FRANCE)
        ecran.onNodeWithText("Pantin · ${sujets.size} actualités").assertIsDisplayed()
        capturer("22-plusieurs-sujets")
        ecran.onNodeWithText(sujets[0].titre).assertIsDisplayed()
        ecran.onNodeWithText(sujets.last().titre).performScrollTo().performClick()
        ecran.onNodeWithText("France · ${sujets.size} sur ${sujets.size}").assertIsDisplayed()
    }

    @Test
    fun `un journal sans aucun lieu s'affiche au point Nemo`() {
        ouvrir(exemple.copy(fiches = exemple.fiches.map { it.copy(lieux = emptyList(), position = null) }), sombre = false)
        ecran.onNodeWithText("Sans lieu précis (point Nemo) · ${exemple.france.size} actualités").assertIsDisplayed()
        ecran.onNodeWithContentDescription("Globe des actualités").assertIsDisplayed()
    }

    @Test
    fun `chaque sujet est place au bon endroit`() {
        fun lieu(rubrique: Rubrique, position: Position?, vararg lieux: String) = endroit(exemple.fiches[0].copy(position = position, lieux = lieux.toList()), rubrique, pays)
        val londres = Position("Londres", 51.5, -0.1)
        assertEquals(Endroit("Pantin", Point(48.9, 2.41)), lieu(Rubrique.FRANCE, pantin, "FR"))
        assertEquals(Endroit("France", Point(48.857, 2.352)), lieu(Rubrique.FRANCE, null, "FR")) // tout le pays : à Paris
        assertEquals(Endroit("France", Point(48.857, 2.352)), lieu(Rubrique.MONDE, null, "FR"))
        assertEquals(Endroit("New York", Point(40.7, -74.0)), lieu(Rubrique.FRANCE, Position("New York", 40.7, -74.0))) // le siège de l'ONU, sans pays
        assertEquals(Endroit("États-Unis", pays.getValue("US").centre), lieu(Rubrique.FRANCE, null, "US"))
        assertEquals(Endroit("Saint-Denis", Point(-20.88, 55.45)), lieu(Rubrique.FRANCE, Position("Saint-Denis", -20.88, 55.45), "FR")) // La Réunion
        assertEquals(Endroit("Londres, Royaume-Uni", Point(51.5, -0.1)), lieu(Rubrique.MONDE, londres, "GB", "US"))
        assertEquals(Endroit("États-Unis", pays.getValue("US").centre), lieu(Rubrique.MONDE, londres, "US")) // hors du pays
        assertEquals(Endroit("Miami, États-Unis", Point(25.8, -80.2)), lieu(Rubrique.MONDE, Position("Miami", 25.8, -80.2), "US"))
        assertEquals(Endroit("Moscou, Russie", Point(55.8, 37.6)), lieu(Rubrique.MONDE, Position("Moscou", 55.8, 37.6), "RU"))
        assertEquals(Endroit("Singapour", Point(1.3, 103.8)), lieu(Rubrique.MONDE, Position("Singapour", 1.3, 103.8), "SG"))
        for (r in Rubrique.entries) assertEquals(Endroit("Sans lieu précis (point Nemo)", POINT_NEMO), lieu(r, null))
    }

    @Test
    fun `le journal donne la position, les anciens s'en passent`() {
        val ancienne = """{"titre":"t","en_bref":"b","pourquoi":"p","article":[],"categorie":"sport","sources":[]"""
        assertNull(FORMAT.decodeFromString<Fiche>("$ancienne}").position)
        assertNull(FORMAT.decodeFromString<Fiche>("""$ancienne,"position":null}""").position)
        assertEquals(pantin, FORMAT.decodeFromString<Fiche>("""$ancienne,"position":{"nom":"Pantin","latitude":48.9,"longitude":2.41}}""").position)
    }

    @Test
    fun `l'endroit le plus au centre s'affiche tout de suite`() {
        val tour = Tour(3)
        fun a(instant: Long, vararg distances: Float?) = tour.centrer(instant) { distances[it] }
        assertEquals(1, a(0, 90f, 40f, null))
        assertEquals(1, a(10, 60f, 65f, null)) // presque à égalité : pas de va-et-vient
        assertEquals(0, a(20, 50f, 75f, null)) // sans attendre
        assertEquals(2, a(30, 50f, 75f, 10f))
        assertEquals(-1, a(40, null, null, null)) // aucun point en vue
        assertEquals(1, a(50, null, 200f, null))
        // À égalité : à tour de rôle.
        assertEquals(0, a(100, 20f, 90f, 20f))
        assertEquals(2, a(100 + Tour.DUREE, 20f, 90f, 20f))
        assertEquals(0, a(100 + 2 * Tour.DUREE, 20f, 90f, 20f))
        // Touché : il reste, jusqu'au prochain déplacement ou jusqu'à ce qu'il sorte de l'écran.
        tour.choisir(1, 20_000)
        assertTrue(tour.tient(20_010))
        assertEquals(1, a(20_010, 20f, 90f, null))
        tour.liberer()
        assertEquals(0, a(20_020, 20f, 90f, null))
        tour.choisir(1, 20_030)
        assertEquals(0, a(20_040, 20f, null, null))
        // La pop-up touchée reste le temps de lire.
        tour.tenir(30_000)
        assertEquals(0, a(30_000 + 2 * Tour.DUREE - 1, 90f, 10f, null))
        assertEquals(1, a(30_000 + 2 * Tour.DUREE, 90f, 10f, null))
        assertEquals(-1, Tour(0).centrer(0) { 0f })
    }

    @Test
    fun `les points trop proches pour etre distingues sont reunis, et se separent de pres`() {
        val points = listOf(Point(48.86, 2.35), Point(-12.0, -77.0), Point(45.76, 4.84), Point(48.86, 2.35))
        assertEquals(listOf(listOf(0, 2, 3), listOf(1)), reunir(points, 6.0))
        assertEquals(listOf(listOf(0, 3), listOf(1), listOf(2)), reunir(points, 1.0))
    }

    @Test
    fun `tous les territoires francais ont leur contour`() {
        val traces = Traces.lire(lire("traces.json"))
        for ((nom, lieu) in mapOf(
            "métropole" to Point(46.5, 2.5), "Corse" to Point(42.1, 9.1), "Guadeloupe" to Point(16.2, -61.5), "Martinique" to Point(14.65, -61.0), "Guyane" to Point(4.0, -53.0),
            "La Réunion" to Point(-21.1, 55.5), "Mayotte" to Point(-12.8, 45.15), "Saint-Pierre-et-Miquelon" to Point(46.95, -56.3), "Saint-Martin" to Point(18.08, -63.05),
            "Saint-Barthélemy" to Point(17.9, -62.83), "Wallis" to Point(-13.28, -176.2), "Futuna" to Point(-14.28, -178.13), "Tahiti" to Point(-17.65, -149.45), "Marquises" to Point(-9.8, -139.0),
            "Nouvelle-Calédonie" to Point(-21.3, 165.5), "Kerguelen" to Point(-49.3, 69.5), "Crozet" to Point(-46.4, 51.8), "Saint-Paul" to Point(-38.72, 77.53), "Europa" to Point(-22.35, 40.36),
            "Juan de Nova" to Point(-17.06, 42.73), "Tromelin" to Point(-15.89, 54.52), "Glorieuses" to Point(-11.56, 47.3), "Clipperton" to Point(10.3, -109.22), "terre Adélie" to Point(-66.8, 139.5),
        )) assertTrue(nom, traces.france.any { terre ->
            terre.contours.any { c -> c.chunked(2).any { (longitude, latitude) -> ecart(lieu, Point(latitude.toDouble(), longitude.toDouble())) < if (nom == "métropole") 5.5 else 1.5 } }
        })
        val segments = Segments.cables(traces.cables)
        assertEquals(traces.cables.sumOf { it.size / 2 - 1 }, segments.nombre)
        assertTrue(segments.valeurs.all { it.isFinite() })
        assertTrue(Segments.contours(traces.france).valeurs.all { it.isFinite() })
        assertEquals(listOf(ONDE, ONDE, ONDE / 2, ONDE / 8), listOf(1f, 1.9f, 2f, 9f).map(::onde))
    }

    @Test
    fun `les satellites sont a leur vraie place`() {
        // Positions données par le calcul de référence (SGP4), à partir des mêmes relevés.
        val attendues = mapOf(
            Satellite.ISS to listOf(Point(18.68, -77.95), Point(16.36, -178.18)), 
            Satellite.SYRACUSE_4A to listOf(Point(-0.04, 45.51), Point(-0.03, 45.50)),
            Satellite.SYRACUSE_4B to listOf(Point(-0.04, -6.44), Point(-0.01, -6.45)),
            Satellite.CSO_1 to listOf(Point(-4.50, 23.19), Point(32.56, 84.44)), Satellite.CSO_2 to listOf(Point(74.37, -4.22), Point(45.60, 83.20)),
            Satellite.CSO_3 to listOf(Point(-2.34, -157.94), Point(-39.28, -97.21)),
        )
        val instants = listOf("2027-01-01T12:00:00Z", "2027-01-04T07:30:00Z").map { java.time.Instant.parse(it).toEpochMilli() }
        for ((s, points) in attendues) for ((instant, point) in instants.zip(points)) {
            val ecart = ecart(s.survole(instant), point)
            assertTrue("${s.name} : $ecart degrés", ecart < 0.5)
            assertTrue(s.name, ecart(s.survole(instant), s.survole(instant + 1000)) < 0.1) // sans saut
        }
        assertEquals(setOf(Satellite.entries.size), setOf(attendues.size))
        assertTrue(Satellite.entries.all { it == Satellite.ISS || it.taille < Satellite.ISS.taille })
    }

    @Test
    fun `l'ISS se touche la ou elle se voit, jamais a travers la Terre`() {
        var vues = 0
        var cachees = 0
        for (longitude in 0 until 360 step 60) for (minute in 0 until 93 step 3) {
            val regard = Regard(longitude.toFloat(), 30f)
            regard.instant = 1_798_800_000_000 + minute * 60_000L
            val iss = poses(regard, 497f, 1080f, 1645f, 2.8f).first { it.satellite == Satellite.ISS }
            val ici = Offset(iss.x * 497, -iss.y * 497)
            val derriere = iss.z < 0 && ici.getDistance() <= 497
            assertEquals(!derriere, iss.touche(ici + Offset(20f, 0f), 497f, 78f))
            assertTrue(!iss.touche(ici + Offset(300f, 0f), 497f, 78f))
            if (derriere) cachees++ else vues++
        }
        assertTrue("$vues vues, $cachees cachées", vues > 20 && cachees > 10)
    }

    @Test
    fun `le voyage part de l'ISS du globe et arrive contre sa porte`() {
        val (l, h) = 1080f to 2400f
        val focale = 1.85f * l
        val axes = poses(Regard(0f, 18f), 497f, l, 1645f, 2.8f).first { it.satellite == Satellite.ISS }.axes
        val depart = Approche(700f, 900f, 112f, axes, floatArrayOf(0f, 0f, 1f))
        /** Un point de l'ISS à l'écran. */
        fun Cadrage.voir(p: FloatArray) = appliquer(tourne, p).let { v -> FloatArray(3) { v[it] + place[it] } }.let { v -> Triple(l / 2 + focale * v[0] / -v[2], h / 2 - focale * v[1] / -v[2], -v[2]) }
        val debut = approcher(0f, depart, focale, l, h)
        val centre = debut.voir(floatArrayOf(0f, 0f, 0f))
        assertEquals(700f, centre.first, 1f)
        assertEquals(900f, centre.second, 1f)
        assertEquals(112f, focale / centre.third, 0.5f)
        for (i in axes.indices) assertEquals(axes[i], debut.tourne[i], 1e-3f)
        // La porte vient au milieu de l'écran et se rapproche sans jamais reculer ni nous traverser.
        val distances = (0..40).map { approcher(it / 40f, depart, focale, l, h).voir(PORTE).third }
        assertTrue(distances.zipWithNext().all { (a, b) -> b in 0f..a })
        val fin = approcher(1f, depart, focale, l, h)
        val porte = fin.voir(PORTE)
        assertEquals(l / 2, porte.first, 2f)
        assertEquals(h / 2, porte.second, 2f)
        assertTrue(porte.third < 0.005f)
        assertEquals(1f, appliquer(fin.tourne, floatArrayOf(-1f, 0f, 0f))[2], 1e-3f) // elle s'ouvre vers nous
    }

    @Test
    fun `les hublots grandissent pendant la traversee, puis tournent avec la piece`() {
        fun coins(dedans: Float, lacet: Float = 0f, tangage: Float = 0f) = coinsVitre(oeil(dedans, lacet, tangage), 1080f, 1080f, 2400f)
        val largeurs = (0..20).map { coins(it / 20f)!!.let { c -> c[2] - c[0] } }
        assertTrue(largeurs.zipWithNext().all { (a, b) -> b > a })
        val face = coins(1f)!!
        assertEquals(1080f, face[0] + face[2], 0.5f) // bien en face
        assertEquals(face[1], face[3], 0.5f)
        assertTrue(coins(1f, lacet = 0.4f)!![0] < face[0]) // on regarde à droite : ils partent à gauche
        assertTrue(coins(1f, tangage = 0.4f)!![1] > face[1]) // vers le haut : ils descendent
        assertNull(coins(1f, lacet = 3.1f)) // derrière nous
        assertTrue(largeurDecor(2400f, 1080f) * 1.6f <= 1080f) // en paysage, les deux restent entiers
    }

    @Test
    fun `les releves des orbites sont gardes, et une panne laisse les derniers`(): Unit = runBlocking {
        val iss = "ISS (ZARYA)\r\n1 25544U 98067A   26365.95635041  .00007205  00000+0  13367-3 0  9991\r\n2 25544  51.6329  41.1918 0006380 189.2133 170.8740 15.50086949602413\r\n"
        val cso = "CSO 1\r\n1 43866U 18106A   26267.05670216 0.00000000  00000-0  00000-0 0    06\r\n2 43866  98.6273 205.4074 0001670 358.6811   1.3188 14.26736852    07\r\nCSO 3\r\n1 63156U 25044A   26257.06189853 0.00000000  00000-0  00000-0 0    01\r\n2 63156  98.6196 195.5628 0003136 359.6920   0.3079 14.26736992    03\r\n"
        val archive = java.io.ByteArrayOutputStream().also { java.util.zip.ZipOutputStream(it).use { z -> z.putNextEntry(java.util.zip.ZipEntry("classfd.tle")); z.write(cso.toByteArray()) } }.toByteArray()
        val demandes = mutableListOf<String>()
        var panne = false
        val dossier = File(temporaire.root, "orbites")
        val releves = Releves(dossier, { url -> demandes += url; if (panne) throw java.io.IOException("panne"); if (url == Releves.OBSERVATEURS) archive else iss.toByteArray() }, Dispatchers.Unconfined)
        val jour = 86_400_000L
        val debut = 1_798_800_000_000
        val numeros = listOf(25544, 43866, 63156)
        assertEquals(numeros.toSet(), releves.lire(numeros, debut).keys)
        releves.lire(numeros, debut + jour / 24)
        assertEquals(listOf(Releves.CELESTRAK + 25544, Releves.OBSERVATEURS), demandes) // une seule archive pour les CSO, et rien de plus une heure après
        panne = true
        assertEquals(numeros.toSet(), releves.lire(numeros, debut + jour / 8).keys)
        assertEquals(3, demandes.size) // l'ISS toutes les deux heures, les CSO chaque jour
        assertEquals(numeros.toSet(), releves.lire(numeros, debut + 2 * jour).keys)
        assertEquals(5, demandes.size)
        assertNull(lireOrbite(iss.replace("51.6329", "52.6329"), 25544)) // ligne abîmée
        assertNull(lireOrbite("No GP data found", 25544))
    }

    @Test
    fun `les modeles des satellites sont complets`() {
        val modeles = Modeles(ApplicationProvider.getApplicationContext<android.content.Context>().assets.open("satellites.bin").use { it.readBytes() })
        assertEquals(Modele.entries.size, modeles.places.size)
        for ((s, place) in Modele.entries.zip(modeles.places)) {
            assertEquals(s.name, 0, place.second % 3)
            assertTrue("${s.name} : ${place.second / 3} triangles", place.second / 3 in 900..40_000)
        }
    }

    @Test
    fun `les satellites gardent leur forme et s'effacent sous la pop-up`() {
        val regard = Regard(12f, 30f)
        for (temps in 0..400 step 7) {
            regard.temps = temps.toFloat()
            regard.instant = 1_798_800_000_000 + temps * 60_000L
            for (pose in poses(regard, 497f, 1080f, 1645f, 2.8f)) {
                val axes = pose.axes.toList().chunked(3)
                for (i in 0..2) for (j in 0..2) assertEquals(if (i == j) 1f else 0f, axes[i].zip(axes[j]).map { (a, b) -> a * b }.sum(), 0.01f)
                assertEquals(1f, pose.force, 0.001f)
                // Jamais dans la Terre, même par le bout d'une aile.
                assertTrue(pose.satellite.name, sqrt(pose.x * pose.x + pose.y * pose.y + pose.z * pose.z) * 497 >= 497 + pose.rayon - 0.5f)
            }
        }
        val pose = poses(regard, 497f, 1080f, 1645f, 2.8f).first()
        val ou = Offset(540 + pose.x * 497, 822.5f - pose.y * 497)
        regard.bulle = Rect(ou, 50f)
        assertTrue(poses(regard, 497f, 1080f, 1645f, 2.8f).first().force < 0.2f)
        regard.zoom = 3f
        assertTrue(poses(regard, 497f, 1080f, 1645f, 2.8f).isEmpty())
    }

    @Test
    fun `la lune est a sa vraie place`() {
        // Positions et distances calculées par la bibliothèque astronomique PyEphem.
        for ((instant, place, distance) in listOf(
            Triple("2027-01-01T12:00:00Z", Point(-16.32, -73.90), 61.8), Triple("2027-01-08T03:30:00Z", Point(-24.40, 132.95), 63.7),
            Triple("2027-06-20T18:45:00Z", Point(-24.20, 100.37), 63.5), Triple("2028-03-15T00:00:00Z", Point(-22.12, 51.90), 58.9),
        )) {
            val t = java.time.Instant.parse(instant).toEpochMilli()
            assertEquals(instant, 0.0, ecart(place, lune(t)), 0.05)
            assertEquals(instant, distance, eloignement(t), 0.06)
        }
    }

    @Test
    fun `l'ombre de la lune tombe au bon endroit pendant une eclipse`() {
        // Le milieu des éclipses de Soleil selon la bibliothèque Astronomy Engine.
        for ((instant, place) in listOf(
            "2027-02-06T15:59:33Z" to Point(-31.29, -48.47), "2027-08-02T10:06:35Z" to Point(25.49, 33.19),
            "2028-01-26T15:07:42Z" to Point(2.97, -51.55), "2028-07-22T02:55:25Z" to Point(-15.60, 126.71),
        )) {
            val ciel = Ciel(java.time.Instant.parse(instant).toEpochMilli())
            fun vers(p: Point, d: Double) = projeter(p, 0f, 0f).let { doubleArrayOf(it.x * d, it.y * d, it.z * d) }
            val (l, s) = vers(ciel.lune, ciel.eloignement) to vers(ciel.soleil, ciel.eloignementSoleil)
            // La droite du Soleil à la Lune, prolongée jusqu'au sol.
            val axe = DoubleArray(3) { l[it] - s[it] }.let { v -> val n = sqrt(v.sumOf { it * it }); DoubleArray(3) { v[it] / n } }
            val b = (0..2).sumOf { l[it] * axe[it] }
            val chemin = -b - sqrt(b * b - l.sumOf { it * it } + 1)
            val sol = DoubleArray(3) { l[it] + chemin * axe[it] }
            val ombre = Point(Math.toDegrees(kotlin.math.asin(sol[1])), Math.toDegrees(kotlin.math.atan2(sol[0], sol[2])))
            assertEquals("$instant $ombre", 0.0, ecart(place, ombre), 1.5)
        }
    }

    @Test
    fun `une eclipse en cours est nommee avec son pourcentage`() {
        fun a(instant: String) = eclipse(Ciel(java.time.Instant.parse(instant).toEpochMilli()))
        assertNull(a("2027-01-01T12:00:00Z"))
        assertNull(a("2027-01-22T12:17:00Z")) // une pleine lune ordinaire
        val totale = a("2027-08-02T10:06:35Z")!!
        assertEquals("Éclipse de Soleil totale" to 100, totale.nom to totale.pourcentage)
        assertEquals(0.0, ecart(Point(25.49, 33.19), totale.centre!!), 1.5)
        assertEquals(listOf(75, 50, 25), totale.lignes.keys.toList())
        // Plus le pourcentage est petit, plus la ligne est loin du centre.
        val loin = totale.lignes.values.map { l -> l.filterNotNull().map { ecart(totale.centre!!, it) }.average() }
        assertTrue("$loin", loin[0] in 3.0..loin[1] && loin[1] < loin[2] && loin[2] < 40)
        assertEquals("Éclipse de Soleil partielle", a("2027-08-02T07:50:00Z")!!.nom) // l'ombre n'a pas encore touché la Terre
        val anneau = a("2027-02-06T15:59:33Z")!!
        assertEquals("Éclipse de Soleil annulaire", anneau.nom)
        assertEquals(86.0, anneau.pourcentage.toDouble(), 1.5)
        val partielle = a("2028-07-06T18:19:38Z")!!
        assertEquals("Éclipse de Lune partielle", partielle.nom)
        assertEquals(33.0, partielle.pourcentage.toDouble(), 4.0)
        assertEquals("Éclipse de Lune totale" to 100, a("2028-12-31T16:52:00Z")!!.let { it.nom to it.pourcentage })
        assertEquals("Éclipse de Lune par la pénombre", a("2027-02-20T23:12:44Z")!!.nom)
    }

    @Test
    fun `le bandeau de l'eclipse tourne la vue vers l'ombre`() {
        heure = { java.time.Instant.parse("2027-08-02T10:06:35Z").toEpochMilli() }
        try {
            ouvrir(exemple)
            ecran.onNodeWithText("100 % du Soleil caché au cœur de l’ombre", substring = true).assertIsDisplayed()
            ecran.onNodeWithText("Éclipse de Soleil totale").performClick()
            capturer("25-eclipse")
        } finally {
            heure = System::currentTimeMillis
        }
    }

    @Test
    fun `le soleil et la lune passent loin derriere la Terre`() {
        val ciel = Ciel(java.time.Instant.parse("2027-01-01T12:00:00Z").toEpochMilli())
        val (terre, focale) = 432f to 648f
        // De face, la Lune est dans notre dos ; de l'autre côté, elle est derrière la Terre, au centre.
        assertNull(placer(ciel.lune, ciel.eloignement, -73.9f, -16.3f, terre, focale, 34f))
        val cachee = placer(ciel.lune, ciel.eloignement, 106.1f, 16.3f, terre, focale, 34f)!!
        assertEquals(0f, sqrt(cachee.x * cachee.x + cachee.y * cachee.y), 8f)
        // La Terre tourne vers l'est : la Lune traverse l'écran et finit par sortir de derrière la planète.
        val sortie = placer(ciel.lune, ciel.eloignement, 106.1f + 37, 16.3f, terre, focale, 34f)!!
        assertTrue("${sortie.x}", kotlin.math.abs(sortie.x) in 440f..540f)
        // Trois axes perpendiculaires, et la face visible tournée vers la Terre.
        val axes = axesLune(ciel, 40f, 20f).toList().chunked(3)
        for (i in 0..2) for (j in 0..2) assertEquals(if (i == j) 1f else 0f, axes[i].zip(axes[j]).map { (a, b) -> a * b }.sum(), 0.01f)
        val vers = projeter(ciel.lune, 40f, 20f)
        assertEquals(-1f, axes[0][0] * vers.x + axes[0][1] * vers.y + axes[0][2] * vers.z, 0.001f)
    }

    @Test
    fun `le soleil suit l'heure et la saison`() {
        fun a(instant: String) = soleil(java.time.Instant.parse(instant).toEpochMilli())
        assertEquals(0.0, a("2026-03-20T14:46:00Z").latitude, 0.05) // équinoxe de printemps
        assertEquals(23.44, a("2026-06-21T08:24:00Z").latitude, 0.02) // solstice d'été
        assertEquals(-23.44, a("2026-12-21T20:50:00Z").latitude, 0.02) // solstice d'hiver
        // Midi solaire à Greenwich : 12 h 03 le 1er janvier, 11 h 44 le 3 novembre.
        assertEquals(0.0, a("2027-01-01T12:03:30Z").longitude, 0.3)
        assertEquals(0.0, a("2026-11-03T11:43:35Z").longitude, 0.3)
        assertEquals(-90.0, a("2027-01-01T18:03:40Z").longitude, 0.3) // six heures plus tard, le Soleil est à l'ouest
        fun hauteur(p: Point, instant: String) = 90 - ecart(p, a(instant))
        // À Paris, le 1er janvier 2027, le Soleil se lève à 8 h 44 et se couche à 17 h 04.
        assertEquals(-0.8, hauteur(Point(48.853, 2.349), "2027-01-01T07:44:00Z"), 0.3)
        assertEquals(-0.8, hauteur(Point(48.853, 2.349), "2027-01-01T16:04:00Z"), 0.3)
        assertTrue(hauteur(Point(78.2, 15.6), "2027-01-01T11:00:00Z") < -6) // nuit polaire au Spitzberg
        assertTrue(hauteur(Point(-66.7, 140.0), "2026-12-21T14:30:00Z") > -1) // soleil de minuit en terre Adélie
    }

    @Test
    fun `seules les tuiles utiles au jour et a la nuit sont lues`() {
        val midi = Point(-23.0, 0.0)
        val (jour, nuit, soir) = listOf(Point(10.0, 5.0), Point(10.0, 175.0), Point(0.0, 90.0)).map { Tuiles.sous(it, 2) }
        assertEquals(listOf(jour), Tuiles.eclairees(jour, midi))
        assertEquals(listOf(nuit + Tuiles.NOMBRE), Tuiles.eclairees(nuit, midi))
        assertEquals(listOf(soir, soir + Tuiles.NOMBRE), Tuiles.eclairees(soir, midi))
        assertTrue((0 until Tuiles.NOMBRE).all { Tuiles.eclairees(it, midi).isNotEmpty() })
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
