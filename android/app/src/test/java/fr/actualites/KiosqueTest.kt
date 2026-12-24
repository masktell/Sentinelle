package fr.actualites

import fr.actualites.donnees.Dossier
import fr.actualites.donnees.ErreurPcloud
import fr.actualites.donnees.Kiosque
import fr.actualites.donnees.Raison
import fr.actualites.donnees.Rubrique
import java.io.File
import org.junit.Assert.assertEquals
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
        assertEquals(listOf("2026-12-24", "2026-12-23"), kiosque.lire().map { it.jour })

        val second = FauxDossier(mapOf(
            "index-20261224T090000Z.json" to index(a, c), "index-20261224T020000Z.json" to index(a, b),
            a to journal("2026-12-23"), b to journal("2026-12-24"), c to journal("2026-12-24", "Refait"),
        ))
        assertEquals(1, kiosque.actualiser(second))
        assertEquals(listOf("index-20261224T090000Z.json", c), second.lus)
        assertEquals(listOf("Refait", "Titre"), kiosque.lire().map { it.fiches[0].titre })
    }

    @Test
    fun `un journal illisible n'efface pas ceux du telephone`() {
        kiosque.actualiser(FauxDossier(mapOf("index-20261224T020000Z.json" to index(a), a to journal("2026-12-23"))))
        assertThrows(ErreurPcloud::class.java) {
            kiosque.actualiser(FauxDossier(mapOf("index-20261224T090000Z.json" to index(a, b), a to journal("2026-12-23"), b to "{")))
        }
        assertEquals(listOf("2026-12-23"), kiosque.lire().map { it.jour })
    }

    @Test
    fun `un dossier sans index le dit`() {
        val erreur = assertThrows(ErreurPcloud::class.java) { kiosque.actualiser(FauxDossier(emptyMap())) }
        assertEquals(Raison.DOSSIER_VIDE, erreur.raison)
    }

    @Test
    fun `le classement suit l'ordre donne et ignore une place inconnue`() {
        kiosque.actualiser(FauxDossier(mapOf("index-20261224T020000Z.json" to index(a), a to journal("2026-12-23"))))
        val lu = kiosque.lire().single()
        assertEquals(listOf("Deux", "Titre"), lu.liste(Rubrique.FRANCE).map { it.titre })
        assertEquals(listOf("Titre"), lu.liste(Rubrique.MONDE).map { it.titre })
    }
}
