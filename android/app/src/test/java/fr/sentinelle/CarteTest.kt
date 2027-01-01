package fr.sentinelle

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import fr.sentinelle.ui.Application
import fr.sentinelle.ui.JournalViewModel
import fr.sentinelle.ui.ONDE
import fr.sentinelle.ui.Reglages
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
            Satellite.ISS to listOf(Point(18.68, -77.95), Point(16.36, -178.18)), Satellite.STARLINK to listOf(Point(-37.97, 39.77), Point(-39.81, 95.15)),
            Satellite.GPS to listOf(Point(50.45, 40.78), Point(-16.28, -28.18)), Satellite.SYRACUSE to listOf(Point(-0.04, 45.51), Point(-0.03, 45.50)),
            Satellite.CSO to listOf(Point(-4.50, 23.19), Point(32.56, 84.44)),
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
    fun `les releves des orbites sont gardes, et une panne laisse les derniers`(): Unit = runBlocking {
        val iss = "ISS (ZARYA)\r\n1 25544U 98067A   26365.95635041  .00007205  00000+0  13367-3 0  9991\r\n2 25544  51.6329  41.1918 0006380 189.2133 170.8740 15.50086949602413\r\n"
        val cso = "CSO 1\r\n1 43866U 18106A   26267.05670216 0.00000000  00000-0  00000-0 0    06\r\n2 43866  98.6273 205.4074 0001670 358.6811   1.3188 14.26736852    07\r\n"
        val archive = java.io.ByteArrayOutputStream().also { java.util.zip.ZipOutputStream(it).use { z -> z.putNextEntry(java.util.zip.ZipEntry("classfd.tle")); z.write(cso.toByteArray()) } }.toByteArray()
        val demandes = mutableListOf<String>()
        var panne = false
        val dossier = File(temporaire.root, "orbites")
        val releves = Releves(dossier, { url -> demandes += url; if (panne) throw java.io.IOException("panne"); if (url == Releves.OBSERVATEURS) archive else iss.toByteArray() }, Dispatchers.Unconfined)
        val jour = 86_400_000L
        val debut = 1_798_800_000_000
        val numeros = listOf(25544, 43866)
        assertEquals(numeros.toSet(), releves.lire(numeros, debut).keys)
        releves.lire(numeros, debut + jour / 2)
        assertEquals(listOf(Releves.CELESTRAK + 25544, Releves.OBSERVATEURS), demandes) // pas de nouvelle demande le même jour
        panne = true
        assertEquals(numeros.toSet(), releves.lire(numeros, debut + 2 * jour).keys)
        assertEquals(3, demandes.size) // CSO attend une semaine
        assertNull(lireOrbite(iss.replace("51.6329", "52.6329"), 25544)) // ligne abîmée
        assertNull(lireOrbite("No GP data found", 25544))
    }

    @Test
    fun `les modeles des satellites sont complets`() {
        val modeles = Modeles(ApplicationProvider.getApplicationContext<android.content.Context>().assets.open("satellites.bin").use { it.readBytes() })
        assertEquals(Satellite.entries.size, modeles.places.size)
        for ((s, place) in Satellite.entries.zip(modeles.places)) {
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
