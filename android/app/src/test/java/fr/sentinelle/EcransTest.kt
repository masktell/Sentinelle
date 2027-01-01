package fr.sentinelle

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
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
import fr.sentinelle.donnees.Article
import fr.sentinelle.donnees.Courbe
import fr.sentinelle.donnees.Dossier
import fr.sentinelle.donnees.FORMAT
import fr.sentinelle.donnees.Favoris
import fr.sentinelle.donnees.Journal
import fr.sentinelle.donnees.Kiosque
import fr.sentinelle.donnees.LIEN_APK
import fr.sentinelle.donnees.Lectures
import fr.sentinelle.donnees.Rubrique
import fr.sentinelle.donnees.Video
import fr.sentinelle.ui.AMBRE_CLAIR
import fr.sentinelle.ui.AMBRE_SOMBRE
import fr.sentinelle.ui.Apparence
import fr.sentinelle.ui.Application
import fr.sentinelle.ui.BandeauVersion
import fr.sentinelle.ui.CLAIR
import fr.sentinelle.ui.Calendrier
import fr.sentinelle.ui.ClientGraphique
import fr.sentinelle.ui.habiller
import fr.sentinelle.ui.DIRECTS
import fr.sentinelle.ui.EcranFiche
import fr.sentinelle.ui.EcranIss
import fr.sentinelle.ui.EcranReglages
import fr.sentinelle.ui.Genre
import fr.sentinelle.ui.JournalViewModel
import fr.sentinelle.ui.Reglages
import fr.sentinelle.ui.SOMBRE
import fr.sentinelle.ui.TailleTexte
import fr.sentinelle.ui.ThemeSentinelle
import fr.sentinelle.ui.clientPhotos
import fr.sentinelle.ui.estSombre
import fr.sentinelle.ui.lecteurIntegre
import fr.sentinelle.ui.largeurVideo
import fr.sentinelle.ui.lecteurNu
import fr.sentinelle.ui.genre
import fr.sentinelle.ui.parCategorie
import fr.sentinelle.ui.voile
import java.io.File
import java.net.URL
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    private val reglages = object : Reglages {
        override var lien: String? = null
        override var apparence = Apparence.SOMBRE
        override var taille = TailleTexte.NORMAL
    }

    private fun ouvrir(dossier: Dossier = FauxDossier(emptyMap()), nouvelleVersion: String? = null) {
        val modele = JournalViewModel(Kiosque(File(temporaire.root, "j")), Favoris(File(temporaire.root, "favoris.json")), Lectures(File(temporaire.root, "lus.json")), reglages, { exemple }, { dossier }, Dispatchers.Unconfined)
        ecran.setContent { ThemeSentinelle { Application(modele, nouvelleVersion, carteDefaut = false) } }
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
        ecran.onNodeWithContentDescription("Retour").assertIsDisplayed().performClick()
        ecran.onNodeWithText(premiere.titre).assertIsDisplayed()
        ecran.onNodeWithText("Monde").performClick()
        ecran.onNodeWithText(exemple.liste(Rubrique.MONDE).first().titre).assertIsDisplayed()
        capturer("4-monde")
    }

    @Test
    fun `au retour d'une fiche, chaque liste est la ou on l'avait laissee`() {
        ouvrir()
        val (france, monde) = Rubrique.entries.map { exemple.liste(it)[7].titre }
        for (titre in listOf(france, monde)) {
            ecran.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(titre))
            ecran.onNodeWithText(titre).performClick()
            ecran.onNodeWithText("Pourquoi on en parle").assertExists()
            ecran.onNodeWithContentDescription("Retour").performClick()
            ecran.onNodeWithText(titre).assertIsDisplayed()
            ecran.onNode(hasText(if (titre == france) "Monde" else "France") and isSelectable()).performClick()
        }
        ecran.onNodeWithText(france).assertIsDisplayed()
    }

    @Test
    fun `on lit le journal d'un article a l'autre, jusqu'a la fin`() {
        ouvrir()
        val france = exemple.liste(Rubrique.FRANCE).let { liste -> parCategorie(liste).flatten().map(liste::get) }
        ecran.onNodeWithText("${france.size} articles").assertIsDisplayed()
        ecran.onNodeWithText(france[0].titre).performClick()
        for (i in 1..france.lastIndex) {
            ecran.onNodeWithText("France · $i sur ${france.size}").assertIsDisplayed()
            if (i == 3) {
                ecran.onNodeWithText("Article suivant").performScrollTo()
                capturer("14-suivant")
            }
            ecran.onNodeWithText(france[i].titre).performScrollTo().performClick()
        }
        ecran.onNodeWithText("Article suivant").assertDoesNotExist()
        ecran.onNodeWithContentDescription("Retour").performClick()
        ecran.onNodeWithText(france.last().titre).assertIsDisplayed() // la liste s'ouvre sur le dernier article lu
        ecran.onNodeWithText("Tout est lu").assertIsDisplayed()
        capturer("15-fin")
        ecran.onNodeWithText("Voir « Monde »").performScrollTo().performClick()
        ecran.onNodeWithText(exemple.liste(Rubrique.MONDE).first().titre).assertIsDisplayed()
    }

    @Test
    fun `la liste est rangee par categories`() {
        val france = exemple.liste(Rubrique.FRANCE)
        val categories = parCategorie(france)
        assertEquals(france.indices.toList(), categories.flatten().sorted()) // aucun sujet perdu ni répété
        assertEquals(france.map { genre(it.categorie) }.distinct(), categories.map { genre(france[it[0]].categorie) }) // la catégorie du premier sujet d'abord
        assertTrue(categories.all { rangs -> rangs == rangs.sorted() && rangs.map { genre(france[it].categorie) }.distinct().size == 1 })
        ouvrir()
        for (rangs in categories) {
            ecran.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(genre(france[rangs[0]].categorie).nom))
            ecran.onNodeWithText(genre(france[rangs[0]].categorie).nom).assertIsDisplayed()
        }
    }

    @Test
    fun `un article ouvert est marque lu, meme apres un redemarrage`() {
        val titre = exemple.liste(Rubrique.FRANCE).first().titre
        ouvrir()
        ecran.onNode(hasText(titre) and hasText("Lu")).assertDoesNotExist()
        ecran.onNodeWithText(titre).performClick()
        ecran.onNodeWithContentDescription("Retour").performClick()
        ecran.onNode(hasText(titre) and hasText("Lu")).assertIsDisplayed()
        ecran.onNodeWithText("1 lu", substring = true).assertIsDisplayed()
        capturer("16-lu")
        assertEquals(setOf(Article(exemple.jour, Rubrique.MONDE, exemple.liste(Rubrique.FRANCE).first()).cle), Lectures(File(temporaire.root, "lus.json")).lire())
    }

    @Test
    fun `la fiche explique la pastille`() {
        ouvrir()
        ecran.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(exemple.liste(Rubrique.FRANCE)[1].titre))
        ecran.onNodeWithText(exemple.liste(Rubrique.FRANCE)[1].titre).performClick()
        ecran.onNodeWithText("1 place de moins qu’hier").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `le mode clair et la taille du texte s'appliquent tout de suite`() {
        val modele = JournalViewModel(Kiosque(File(temporaire.root, "j")), Favoris(File(temporaire.root, "favoris.json")), Lectures(File(temporaire.root, "lus.json")), reglages, { exemple }, { FauxDossier(emptyMap()) }, Dispatchers.Unconfined)
        ecran.setContent {
            val etat by modele.etat.collectAsState()
            ThemeSentinelle(etat.apparence.estSombre(), etat.taille) { Application(modele, carteDefaut = false) }
        }
        ecran.onNodeWithContentDescription("Réglages").performClick()
        ecran.onNodeWithText("Clair").performClick()
        ecran.onNodeWithText("Très grand").performClick()
        assertEquals(Apparence.CLAIR to TailleTexte.TRES_GRAND, reglages.apparence to reglages.taille)
        capturer("17-reglages-clair")
        ecran.onNodeWithContentDescription("Retour").performClick()
        capturer("18-tres-grand")
        ecran.runOnIdle { modele.changerTaille(TailleTexte.NORMAL) }
        capturer("19-france-clair")
        ecran.onNodeWithText(exemple.liste(Rubrique.FRANCE).first().titre).performClick()
        capturer("20-fiche-claire")
    }

    @Test
    fun `chaque texte se detache assez de son fond`() {
        fun rapport(a: Color, b: Color) = (maxOf(a.luminance(), b.luminance()) + 0.05) / (minOf(a.luminance(), b.luminance()) + 0.05)
        for ((couleurs, ambre, genres) in listOf(
            Triple(SOMBRE, AMBRE_SOMBRE, Genre.entries.map { it.surSombre }), Triple(CLAIR, AMBRE_CLAIR, Genre.entries.map { it.surClair }),
        )) for (texte in genres + ambre + couleurs.primary + couleurs.onSurface + couleurs.onSurfaceVariant) for (fond in listOf(couleurs.background, couleurs.surfaceContainer)) {
            assertTrue("$texte sur $fond : ${rapport(texte, fond)}", rapport(texte, fond) >= 4.5)
        }
        // La pop-up posée sur le globe : texte blanc sur la neige au soleil, texte noir sur l'océan la nuit.
        for ((couleurs, sombre, terre) in listOf(Triple(SOMBRE, true, Color.White), Triple(CLAIR, false, Color(0xFF000308)))) {
            val fond = couleurs.background.copy(alpha = voile(sombre)).compositeOver(terre)
            assertTrue("pop-up, sombre=$sombre : ${rapport(couleurs.primary, fond)}", rapport(couleurs.primary, fond) >= 4.5)
        }
    }

    @Test
    fun `chaque sujet porte son evolution depuis la veille`() {
        ouvrir()
        fun voir(rubrique: Rubrique, i: Int, signe: String, description: String) {
            val titre = exemple.liste(rubrique)[i].titre
            ecran.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(titre))
            ecran.onNode(hasText(titre) and hasText(signe) and hasContentDescription(description)).assertExists()
        }
        voir(Rubrique.FRANCE, 0, "New", "nouveau sujet")
        voir(Rubrique.FRANCE, 1, "−1", "1 place de moins qu’hier")
        voir(Rubrique.FRANCE, 2, "+2", "2 places de mieux qu’hier")
        voir(Rubrique.FRANCE, 7, "=", "même place qu’hier")
        ecran.onNode(hasText("Monde") and isSelectable()).performClick()
        voir(Rubrique.MONDE, 0, "+2", "2 places de mieux qu’hier")
    }

    @Test
    fun `la video se lit dans la fiche, et son titre ouvre le site`() {
        val ouverts = mutableListOf<String>()
        val liens = object : UriHandler { override fun openUri(uri: String) { ouverts += uri } }
        val video = Video("https://www.youtube.com/watch?v=abc-efg_ijk", "Le but de la victoire", "YouTube", "https://i.ytimg.com/v.jpg", 42, true)
        val fiche = exemple.fiches.first().copy(video = video)
        ecran.setContent { CompositionLocalProvider(LocalUriHandler provides liens) { ThemeSentinelle { EcranFiche(fiche, Rubrique.FRANCE, LocalDate.of(2026, 12, 26)) {} } } }
        ecran.onNodeWithText("42 s · Ouvrir dans YouTube ↗", useUnmergedTree = true).performScrollTo()
        capturer("5-video")
        ecran.onNodeWithText(video.titre).performClick()
        assertEquals(listOf(video.url), ouverts)
        ecran.onNodeWithContentDescription("Lire la vidéo").performClick()
        ecran.onNodeWithContentDescription("Lire la vidéo").assertDoesNotExist()
        assertEquals(1, ouverts.size)
    }

    @Test
    fun `une fiche du monde dit ou elle se passe, et en dessous les recherches faites a l etranger`() {
        val fiche = exemple.fiches.first().copy(image = null, lieux = listOf("RU", "UA"), pays = List(59) { "BR" }, volumeMonde = 232_600, ratioMonde = 12_480.4)
        var montree by mutableStateOf(fiche)
        ecran.setContent { ThemeSentinelle { EcranFiche(montree, Rubrique.MONDE, LocalDate.of(2026, 12, 26)) {} } }
        ecran.onNodeWithText("Russie, Ukraine").assertIsDisplayed()
        ecran.onNodeWithText("12\u202F480 recherches / million d’hab.").assertIsDisplayed()
        ecran.onNodeWithText("Google :", substring = true).assertDoesNotExist()
        montree = fiche.copy(ratioMonde = 1.77)
        ecran.onNodeWithText("1,8 recherches / million d’hab.").assertIsDisplayed()
        montree = fiche.copy(ratioInternautes = 15_000.2)
        ecran.onNodeWithText("15\u202F000 recherches / million d’internautes").assertIsDisplayed()
        montree = fiche.copy(recherchesEtranger = 232_400)
        ecran.onNodeWithText("232\u202F400 recherches à l’étranger").assertIsDisplayed()
        assertEquals("2,4 M de recherches à l’étranger", fiche.copy(recherchesEtranger = 2_410_000).ampleur())
        assertEquals("3 M de recherches à l’étranger", fiche.copy(recherchesEtranger = 3_000_000).ampleur())
        montree = fiche.copy(ratioMonde = 0.0) // ancien journal
        ecran.onNodeWithText("recherches / million", substring = true).assertDoesNotExist()
        assertEquals("Google : 232\u202F600+", fiche.chiffres(Rubrique.MONDE))
        assertEquals("Google : 232\u202F600+ · Baidu : 7\u202F800\u202F000", fiche.copy(scoreBaidu = 7_800_000).chiffres(Rubrique.MONDE))
        assertEquals("Google : 50+", fiche.copy(volumeFrance = 50, scoreBaidu = 9).chiffres(Rubrique.FRANCE))
        assertEquals("27 journaux", fiche.copy(journaux = 27).chiffres(Rubrique.FRANCE))
        assertEquals("1 journal", fiche.copy(journaux = 1).chiffres(Rubrique.FRANCE))
        assertEquals("", fiche.copy(volumeFrance = 0).chiffres(Rubrique.FRANCE))
        assertEquals("Repris dans 24 autres pays", fiche.copy(paysEcho = 24).ampleur())
        val chine = fiche.copy(lieux = listOf("CN"), pays = listOf("CN"), volumeMonde = 0)
        assertEquals("Baidu : en tête des sujets", chine.chiffres(Rubrique.MONDE))
        assertEquals("Baidu : 7\u202F800\u202F000", chine.copy(scoreBaidu = 7_800_000).chiffres(Rubrique.MONDE))
        montree = fiche
        ecran.onNodeWithText("Recherches et pays").performScrollTo().performClick()
        ecran.onNodeWithText("Tous pays confondus · Google : 232\u202F600+").performScrollTo().assertIsDisplayed()
        montree = fiche.copy(recherches = emptyList(), pays = emptyList(), volumeMonde = 0)
        ecran.onNodeWithText("Recherches et pays").assertDoesNotExist()
    }

    @Test
    fun `un article mis en favori se retrouve dans l'onglet, meme sans son journal`() {
        reglages.lien = "https://e.pcloud.link/publink/show?code=abc"
        var source = dossier("2026-12-23")
        val modele = JournalViewModel(Kiosque(File(temporaire.root, "j")), Favoris(File(temporaire.root, "favoris.json")), Lectures(File(temporaire.root, "lus.json")), reglages, { exemple }, { source }, Dispatchers.Unconfined)
        ecran.setContent { ThemeSentinelle { Application(modele, carteDefaut = false) } }
        ecran.onNodeWithText("Favoris").performClick()
        ecran.onNodeWithText("Touchez l’étoile", substring = true).assertIsDisplayed()
        ecran.onNodeWithText("Liste").performClick()
        ecran.onNodeWithText("Journal du 2026-12-23").performClick()
        ecran.onNodeWithContentDescription("Ajouter aux favoris").performClick()
        ecran.onNodeWithContentDescription("Retirer des favoris").assertExists()
        ecran.onNodeWithContentDescription("Retour").performClick()
        source = dossier("2026-12-24")
        ecran.runOnIdle { modele.actualiser() }
        ecran.onNodeWithText("Journal du 2026-12-23").assertDoesNotExist()
        ecran.onNodeWithText("Favoris").performClick()
        ecran.onNodeWithText("23 décembre 2026 · France").assertExists()
        ecran.onNodeWithText("Journal du 2026-12-23").performClick()
        ecran.onNodeWithContentDescription("Retirer des favoris").performClick()
        ecran.onNodeWithContentDescription("Ajouter aux favoris").assertExists()
        ecran.onNodeWithContentDescription("Retour").performClick()
        ecran.onNodeWithText("Touchez l’étoile", substring = true).assertIsDisplayed()
    }

    @Test
    fun `la recherche ouvre un article d'un ancien journal`() {
        reglages.lien = "https://e.pcloud.link/publink/show?code=abc"
        ouvrir(dossier("2026-12-23", "2026-12-24", "2027-02-02"))
        ecran.onNodeWithContentDescription("Rechercher").performClick()
        ecran.onNode(hasSetTextAction()).performTextInput("journal 2026-12")
        ecran.onNodeWithText("2 articles").assertIsDisplayed()
        ecran.onNodeWithText("Journal du 2027-02-02").assertDoesNotExist()
        ecran.onNodeWithText("Journal du 2026-12-23").performClick()
        ecran.onNodeWithText("Pourquoi on en parle").assertExists()
        ecran.onNodeWithContentDescription("Retour").performClick()
        ecran.onNodeWithText("2 articles").assertIsDisplayed()
        ecran.onNodeWithContentDescription("Effacer").performClick()
        ecran.onNode(hasSetTextAction()).performTextInput("introuvable")
        ecran.onNodeWithText("Aucun article trouvé.").assertIsDisplayed()
        ecran.onNodeWithContentDescription("Retour").performClick()
        ecran.onNodeWithText("Journal du 2027-02-02").assertIsDisplayed()
    }

    @Test
    fun `la recherche et les favoris se lisent d'un coup d'oeil`() {
        ouvrir()
        for (i in 0..2) {
            val titre = exemple.liste(Rubrique.FRANCE)[i].titre
            ecran.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(titre))
            ecran.onNodeWithText(titre).performClick()
            ecran.onNodeWithContentDescription("Ajouter aux favoris").performClick()
            if (i == 0) capturer("11-etoile")
            ecran.onNodeWithContentDescription("Retour").performClick()
        }
        ecran.onNodeWithText("Favoris").performClick()
        capturer("12-favoris")
        ecran.onNodeWithContentDescription("Rechercher").performClick()
        ecran.onNode(hasSetTextAction()).performTextInput("etats-unis")
        capturer("13-recherche")
        ecran.onNodeWithText("Aucun article trouvé.").assertDoesNotExist()
    }

    @Test
    fun `une fiche montre la courbe du bon pays, sauf pour un sujet de Baidu`() {
        val match = exemple.fiches.first().copy(
            pays = listOf("US", "GB", "FR"), volumeFrance = 50, recherches = listOf("hull"),
            courbeFrance = Courbe("FR", listOf("hull city – liverpool")), courbeMonde = Courbe("GB", listOf("hull", "hull vs liverpool")),
        )
        assertEquals(match.courbeMonde, match.courbe(Rubrique.MONDE))
        val ancien = match.copy(courbeFrance = null, courbeMonde = null)
        assertEquals(Courbe("FR", listOf("hull")), ancien.courbe(Rubrique.FRANCE))
        assertEquals(Courbe("US", listOf("hull")), ancien.courbe(Rubrique.MONDE))
        assertEquals(listOf("GB", ""), match.courbes(Rubrique.MONDE).map { it.pays })
        assertEquals(listOf("FR"), match.courbes(Rubrique.FRANCE).map { it.pays })
        assertEquals("Monde entier", match.courbes(Rubrique.MONDE).last().lieu())
        assertEquals(emptyList<Courbe>(), ancien.copy(pays = listOf("CN"), volumeFrance = 0).courbes(Rubrique.MONDE))
        ecran.setContent { ThemeSentinelle { EcranFiche(match, Rubrique.MONDE, LocalDate.of(2026, 12, 26)) {} } }
        ecran.onNodeWithText("Recherches Royaume-Uni", substring = true).assertDoesNotExist() // tant que Google n'a rien dessiné
    }

    @Test
    fun `l'adresse du graphique suit le jour du journal`() {
        val courbe = Courbe("GB", listOf("hull vs liverpool", "é&\""))
        val recente = java.net.URLDecoder.decode(courbe.graphique(LocalDate.of(2026, 12, 26), LocalDate.of(2026, 12, 27)), "UTF-8")
        assertEquals(
            """https://trends.google.com/trends/embed/explore/TIMESERIES?req={"comparisonItem":[""" +
                """{"keyword":"hull vs liverpool","geo":"GB","time":"now 7-d"},{"keyword":"é&\"","geo":"GB","time":"now 7-d"}],""" +
                """"category":0,"property":""}&tz=-60&hl=fr""",
            recente,
        )
        val ancienne = Courbe("FR", listOf("a b")).graphique(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 27))
        assertTrue("2026-11-16 2026-12-03" in java.net.URLDecoder.decode(ancienne, "UTF-8"))
        val (recent, aujourdhui) = LocalDate.of(2026, 12, 26) to LocalDate.of(2026, 12, 27)
        assertEquals("Recherches Royaume-Uni · 7 jours", courbe.titre(recent, aujourdhui))
        assertEquals("Recherches monde entier · 7 jours", courbe.copy(pays = "").titre(recent, aujourdhui))
        assertEquals("Recherches France · 16 nov. – 3 déc.", courbe.copy(pays = "FR").titre(LocalDate.of(2026, 12, 1), aujourdhui))
        val script = ApplicationProvider.getApplicationContext<android.content.Context>().assets.open("courbe.js").bufferedReader().use { it.readText() }
        assertNull(Regex("""\$[a-z]+\$""").find(habiller(script, androidx.compose.material3.darkColorScheme(), true))?.value) // toutes les couleurs sont posées
    }

    @Test
    fun `un graphique refuse deux fois ou sans assez de donnees ne s'affiche pas`() {
        val reponses = mutableListOf<Int>()
        val client = ClientGraphique { reponses += it }
        val vue = WebView(ApplicationProvider.getApplicationContext())
        val refus = WebResourceResponse("text/html", "utf-8", 429, "Too Many Requests", emptyMap(), null)
        fun demande(principale: Boolean) = object : WebResourceRequest {
            override fun getUrl() = Uri.parse("https://trends.google.com/x")
            override fun isForMainFrame() = principale
            override fun isRedirect() = false
            override fun hasGesture() = false
            override fun getMethod() = "GET"
            override fun getRequestHeaders() = emptyMap<String, String>()
        }
        client.onReceivedHttpError(vue, demande(false), refus)
        client.onReceivedHttpError(vue, demande(true), refus)
        assertEquals(emptyList<Int>(), reponses)
        client.onReceivedHttpError(vue, demande(true), refus)
        client.onReceivedHttpError(vue, demande(true), refus)
        assertEquals(listOf(0), reponses)
        for ((texte, attendu) in listOf("\"236\"" to listOf(236), "\"non\"" to listOf(0), "\"\"" to emptyList(), null to emptyList())) {
            val lues = mutableListOf<Int>()
            ClientGraphique { lues += it }.lire(vue, texte)
            assertEquals(attendu, lues)
        }
    }

    @Test
    fun `les photos sont demandees au nom de l'application`() {
        var agent: String? = null
        val client = clientPhotos().newBuilder().addInterceptor { chaine ->
            agent = chaine.request().header("User-Agent")
            Response.Builder().request(chaine.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body("".toResponseBody()).build()
        }.build()
        client.newCall(Request.Builder().url("https://thumb.wikimedia.org/p.jpg").build()).execute().close()
        assertEquals("Mozilla/5.0 (compatible; Sentinelle/1.0)", agent)
    }

    @Test
    fun `l'ecran de l'ISS lance les deux directs`() {
        var retour = false
        ecran.setContent { ThemeSentinelle { EcranIss(onRetour = { retour = true }) } }
        ecran.onNodeWithText("En direct", substring = true).assertDoesNotExist() // le décor seul
        // Dans le hublot presque carré, les bandes noires sortent du cadre ; une image large y reste entière.
        val (l, h) = 340f to 258f
        assertTrue(largeurVideo(l, h, etroite = true) * 0.7365f in l..l * 1.06f)
        assertTrue(largeurVideo(l, h, etroite = true) * 9 / 16 >= h)
        assertEquals(l, largeurVideo(l, h, etroite = false))
        assertTrue(largeurVideo(l, 201f, etroite = false) * 9 / 16 >= 201f) // le second hublot est rempli
        ecran.onAllNodesWithText("Connexion au direct…").assertCountEquals(2) // rien de YouTube ne se voit avant l'image
        capturer("24-iss")
        assertEquals(2, DIRECTS.mapNotNull { lecteurNu(it, true) }.distinct().size)
        assertEquals("https://www.youtube.com/embed/1NnJYU17ulc?autoplay=1&playsinline=1&rel=0&hl=fr&controls=0&disablekb=1&fs=0&iv_load_policy=3&mute=1", lecteurNu(DIRECTS[1], muet = true))
        ecran.onNodeWithContentDescription("Retour").performClick()
        ecran.waitForIdle()
        assertTrue(retour)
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
        ecran.setContent { ThemeSentinelle { EcranFiche(fiche, Rubrique.FRANCE, LocalDate.of(2026, 12, 26)) {} } }
        ecran.onNodeWithText(fiche.titre).assertIsDisplayed()
        ecran.onNodeWithText("Photo :", substring = true).assertDoesNotExist()
        capturer("6-sans-photo")
    }

    /** Un dossier où chaque journal porte le titre « Journal du … ». */
    private fun dossier(vararg jours: String): FauxDossier {
        val noms = jours.map { "${it}_journal-aaaaaaaaaaaa.json" }
        val index = noms.joinToString { """{"jour":"${it.take(10)}","fichier":"$it"}""" }
        return FauxDossier(mapOf("index-20270101T020000Z.json" to """{"version":1,"jours":[$index]}""") + noms.associateWith { journal(it.take(10), "Journal du ${it.take(10)}") })
    }

    @Test
    fun `le calendrier ouvre un journal d'un autre mois`() {
        reglages.lien = "https://e.pcloud.link/publink/show?code=abc"
        ouvrir(dossier("2026-12-23", "2026-12-24", "2027-02-02"))
        ecran.onNodeWithText("Journal du 2027-02-02").assertIsDisplayed()
        ecran.onNodeWithContentDescription("Mardi 2 février").performClick()
        ecran.onNodeWithText("Février 2027").assertIsDisplayed()
        ecran.onNodeWithContentDescription("Mois suivant").assertIsNotEnabled()
        ecran.onNodeWithContentDescription("Mois précédent").performClick()
        ecran.onNodeWithContentDescription("Mois précédent").performClick()
        ecran.onNodeWithText("Décembre 2026").assertIsDisplayed()
        ecran.onNodeWithContentDescription("Mois précédent").assertIsNotEnabled()
        ecran.onNodeWithContentDescription("Vendredi 25 décembre").assertIsNotEnabled()
        ecran.onNodeWithContentDescription("Mercredi 23 décembre").performClick()
        ecran.onNodeWithText("Décembre 2026").assertDoesNotExist()
        ecran.onNodeWithText("Journal du 2026-12-23").assertIsDisplayed()
        ecran.onNodeWithContentDescription("Jour suivant").performClick()
        ecran.onNodeWithText("Journal du 2026-12-24").assertIsDisplayed()
    }

    @Test
    fun `une alerte du robot s'affiche jusqu'au journal suivant`() {
        reglages.lien = "https://e.pcloud.link/publink/show?code=abc"
        val nom = "2026-12-23_journal-aaaaaaaaaaaa.json"
        val jours = """"version":1,"jours":[{"jour":"2026-12-23","fichier":"$nom"}]"""
        val echec = mapOf("index-20261226T020000Z.json" to """{$jours,"alerte":{"raison":"credit","jours":["2026-12-25","2026-12-24"]}}""", nom to journal("2026-12-23", "Ancien"))
        var source = FauxDossier(echec)
        val modele = JournalViewModel(Kiosque(File(temporaire.root, "j")), Favoris(File(temporaire.root, "favoris.json")), Lectures(File(temporaire.root, "lus.json")), reglages, { exemple }, { source }, Dispatchers.Unconfined)
        ecran.setContent { ThemeSentinelle { Application(modele, carteDefaut = false) } }
        val alerte = "Crédit Claude épuisé : rechargez-le. Les 2 journaux manquants seront préparés aux prochains passages du robot."
        ecran.onNodeWithText(alerte).assertIsDisplayed()
        ecran.onNodeWithText("Ancien").assertIsDisplayed()
        capturer("9-alerte")
        source = FauxDossier(echec + ("index-20261227T020000Z.json" to "{$jours}"))
        ecran.runOnIdle { modele.actualiser() }
        ecran.onNodeWithText(alerte).assertDoesNotExist()
    }

    private fun alerteAffichee(raison: String, texte: String) {
        reglages.lien = "https://e.pcloud.link/publink/show?code=abc"
        val source = FauxDossier(mapOf("index-20261226T020000Z.json" to """{"version":1,"jours":[],"alerte":{"raison":"$raison","jours":["2026-12-25"]}}"""))
        val modele = JournalViewModel(Kiosque(File(temporaire.root, "j")), Favoris(File(temporaire.root, "favoris.json")), Lectures(File(temporaire.root, "lus.json")), reglages, { exemple }, { source }, Dispatchers.Unconfined)
        ecran.setContent { ThemeSentinelle { Application(modele, carteDefaut = false) } }
        ecran.onNodeWithText(texte).assertIsDisplayed()
    }

    @Test
    fun `le plafond du jour est signalé`() =
        alerteAffichee("plafond_jour", "Robot bloqué : le plafond de dépenses du jour est atteint. Le journal manquant sera préparé au prochain passage du robot.")

    @Test
    fun `le plafond du mois est signalé`() =
        alerteAffichee("plafond", "Robot bloqué : le plafond de dépenses du mois est atteint. Le journal manquant sera préparé le mois prochain.")

    @Test
    fun `le calendrier se lit d'un coup d'oeil`() {
        ecran.setContent { ThemeSentinelle { Calendrier(listOf("2026-12-25", "2026-12-24", "2026-12-23"), "2026-12-24", {}) {} } }
        ecran.onNodeWithText("Décembre 2026").assertIsDisplayed()
        System.getenv("CAPTURES")?.let { sortie ->
            File(sortie, "8-calendrier.png").outputStream().use {
                ecran.onNode(isDialog()).captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    @Test
    fun `un journal qui arrive ne remplace pas la fiche en cours de lecture`() {
        reglages.lien = "https://e.pcloud.link/publink/show?code=abc"
        var source = dossier("2026-12-23")
        val modele = JournalViewModel(Kiosque(File(temporaire.root, "j")), Favoris(File(temporaire.root, "favoris.json")), Lectures(File(temporaire.root, "lus.json")), reglages, { exemple }, { source }, Dispatchers.Unconfined)
        ecran.setContent { ThemeSentinelle { Application(modele, carteDefaut = false) } }
        ecran.onNodeWithText("Journal du 2026-12-23").performClick()
        source = dossier("2026-12-23", "2026-12-24")
        ecran.runOnIdle { modele.actualiser() }
        ecran.onNodeWithText("Pourquoi on en parle").assertExists()
        ecran.onNodeWithText("Journal du 2026-12-23").assertExists()
        ecran.onNodeWithContentDescription("Retour").performClick()
        ecran.onNodeWithText("Journal du 2026-12-24").assertIsDisplayed()
    }

    @Test
    fun `les credits menent a github et a buy me a coffee`() {
        val ouverts = mutableListOf<String>()
        val liens = object : UriHandler { override fun openUri(uri: String) { ouverts += uri } }
        ecran.setContent { ThemeSentinelle { CompositionLocalProvider(LocalUriHandler provides liens) { EcranReglages(Apparence.SOMBRE, TailleTexte.NORMAL, {}, {}, { null }) {} } } }
        ecran.onNodeWithText("github.com/masktell").performScrollTo().performClick()
        ecran.onNodeWithText("M’offrir un café avec Buy Me a Coffee").performScrollTo().performClick()
        assertEquals(listOf("https://github.com/masktell", "https://buymeacoffee.com/masktell"), ouverts)
        capturer("10-credits")
    }

    @Test
    fun `les reglages expliquent les tris et les plateformes, dans des menus fermes au depart`() {
        ecran.setContent { ThemeSentinelle { EcranReglages(Apparence.SOMBRE, TailleTexte.NORMAL, {}, {}, { null }) {} } }
        ecran.onNodeWithText("3. Compter les journaux").assertDoesNotExist()
        ecran.onNodeWithText("Le tri « France »").performScrollTo().performClick()
        ecran.onNodeWithText("5. Classer").performScrollTo().assertIsDisplayed()
        capturer("14-tri-france")
        ecran.onNodeWithText("Le tri « France »").performScrollTo().performClick()
        ecran.onNodeWithText("3. Compter les journaux").assertDoesNotExist()
        ecran.onNodeWithText("Le tri « Monde »").performScrollTo().performClick()
        ecran.onNodeWithText("Un exemple inventé").performScrollTo().assertIsDisplayed()
        capturer("15-tri-monde")
        ecran.onNodeWithText("Le tri « Monde »").performScrollTo().performClick()
        ecran.onNodeWithText("Les plateformes utilisées").performScrollTo().performClick()
        ecran.onNodeWithText("Pour la courbe des recherches").performScrollTo().assertIsDisplayed()
        capturer("23-plateformes")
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
