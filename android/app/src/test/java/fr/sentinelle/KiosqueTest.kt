package fr.sentinelle

import fr.sentinelle.donnees.Dossier
import fr.sentinelle.donnees.ErreurPcloud
import fr.sentinelle.donnees.FORMAT
import fr.sentinelle.donnees.Journal
import fr.sentinelle.donnees.Kiosque
import fr.sentinelle.donnees.Place
import fr.sentinelle.donnees.Raison
import fr.sentinelle.donnees.Rubrique
import fr.sentinelle.donnees.Veille
import fr.sentinelle.donnees.lieux
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

fun journal(jour: String, titre: String = "Titre") = """{"version":1,"jour":"$jour","pays_lus":3,"france":[1,0],"monde":[0,9],"ecartes":[],
    "fiches":[{"titre":"$titre","en_bref":"b","pourquoi":"p","article":["a"],"categorie":"sport","sources":[]},
    {"titre":"Deux","en_bref":"b","pourquoi":"p","article":["a"],"categorie":"inconnue","sources":[]}]}"""

class FauxDossier(private val fichiers: Map<String, String>) : Dossier {
    val lus = mutableListOf<String>()
    override fun lister() = fichiers.keys.withIndex().associate { (i, nom) -> nom to i.toLong() }
    override fun telecharger(fileid: Long) = fichiers.keys.elementAt(fileid.toInt()).let { lus += it; fichiers.getValue(it).toByteArray() }
}

class KiosqueTest {
    @Test
    fun `l'evolution se lit en places gagnees ou perdues`() {
        assertEquals(listOf("", "+3", "−2", "="), listOf(null, 5, 2, 4).zip(listOf(1, 2, 4, 4)) { hier, rang -> Place(rang, hier).signe })
        val sans = FORMAT.decodeFromString<Journal>(journal("2026-12-23"))
        assertEquals(emptyList<Place>(), sans.places(Rubrique.FRANCE))
        assertEquals(listOf(Place(1, 2), Place(2, null)), sans.copy(veille = Veille(listOf(2, null), emptyList())).places(Rubrique.FRANCE))
    }

    @get:Rule val temporaire = TemporaryFolder()
    private val kiosque by lazy { Kiosque(File(temporaire.root, "journaux")) }
    private val a = "2026-12-23_journal-aaaaaaaaaaaa.json"
    private val b = "2026-12-24_journal-bbbbbbbbbbbb.json"
    private val c = "2026-12-24_journal-cccccccccccc.json"

    private fun index(vararg noms: String) =
        """{"version":1,"jours":[${noms.joinToString { """{"jour":"${it.take(10)}","fichier":"$it"}""" }}]}"""

    @Test
    fun `le dernier index fait foi, et rien n'est telecharge deux fois`() {
        val premier = FauxDossier(mapOf("index-20261224T020000Z.json" to index(a, b), a to journal("2026-12-23"), b to journal("2026-12-24")))
        assertEquals(2, kiosque.actualiser(premier))
        assertEquals(listOf("2026-12-24", "2026-12-23"), kiosque.jours())

        val second = FauxDossier(mapOf(
            "index-20261224T090000Z.json" to index(a, c), "index-20261224T020000Z.json" to index(a, b),
            a to journal("2026-12-23"), b to journal("2026-12-24"), c to journal("2026-12-24", "Refait"),
        ))
        assertEquals(1, kiosque.actualiser(second))
        assertEquals(listOf("index-20261224T090000Z.json", c), second.lus)
        assertEquals(listOf("Refait", "Titre"), kiosque.jours().map { kiosque.ouvrir(it)!!.fiches[0].titre })
    }

    @Test
    fun `un journal illisible n'efface pas ceux du telephone`() {
        kiosque.actualiser(FauxDossier(mapOf("index-20261224T020000Z.json" to index(a), a to journal("2026-12-23"))))
        assertThrows(ErreurPcloud::class.java) {
            kiosque.actualiser(FauxDossier(mapOf("index-20261224T090000Z.json" to index(a, b), a to journal("2026-12-23"), b to "{")))
        }
        assertEquals(listOf("2026-12-23"), kiosque.jours())
    }

    @Test
    fun `un dossier sans index le dit`() {
        val erreur = assertThrows(ErreurPcloud::class.java) { kiosque.actualiser(FauxDossier(emptyMap())) }
        assertEquals(Raison.DOSSIER_VIDE, erreur.raison)
    }

    @Test
    fun `le classement suit l'ordre donne et ignore une place inconnue`() {
        kiosque.actualiser(FauxDossier(mapOf("index-20261224T020000Z.json" to index(a), a to journal("2026-12-23"))))
        val lu = kiosque.ouvrir("2026-12-23")!!
        assertEquals(listOf("Deux", "Titre"), lu.liste(Rubrique.FRANCE).map { it.titre })
        assertEquals(listOf("Titre"), lu.liste(Rubrique.MONDE).map { it.titre })
    }

    @Test
    fun `les journaux de plus de deux mois sont gardes`() {
        val noms = (0L until 70).map { "${LocalDate.of(2026, 12, 23).plusDays(it)}_journal-aaaaaaaaaaaa.json" }
        val dossier = FauxDossier(mapOf("index-20270304T020000Z.json" to index(*noms.toTypedArray())) + noms.associateWith { journal(it.take(10)) })
        assertEquals(70, kiosque.actualiser(dossier))
        assertEquals(0, kiosque.actualiser(dossier))
        assertEquals("2026-12-23", kiosque.jours().last())
        assertEquals("2026-12-23", kiosque.ouvrir("2026-12-23")!!.jour)
    }

    @Test
    fun `un journal abime sur le telephone est repris`() {
        val dossier = FauxDossier(mapOf("index-20261224T020000Z.json" to index(a), a to journal("2026-12-23")))
        kiosque.actualiser(dossier)
        File(temporaire.root, "journaux/$a").writeText("{")
        assertNull(kiosque.ouvrir("2026-12-23"))
        assertEquals(1, kiosque.actualiser(dossier))
        assertEquals("2026-12-23", kiosque.ouvrir("2026-12-23")!!.jour)
    }

    @Test
    fun `une fiche du monde nomme les pays de l evenement`() {
        assertEquals("États-Unis", lieux(listOf("US"), listOf("CL", "PE")))
        assertEquals("Russie, Ukraine", lieux(listOf("RU", "UA"), listOf("MD")))
    }

    @Test
    fun `sans lieu connu une fiche dit seulement ou le sujet est cherche`() {
        assertEquals("Recherché dans 1 pays", lieux(emptyList(), listOf("BR")))
        assertEquals("Recherché dans 10 pays", lieux(emptyList(), List(10) { "BR" }))
        assertEquals("", lieux(emptyList(), emptyList()))
    }
}
