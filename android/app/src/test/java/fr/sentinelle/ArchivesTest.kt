package fr.sentinelle

import fr.sentinelle.donnees.Archives
import fr.sentinelle.donnees.Article
import fr.sentinelle.donnees.FORMAT
import fr.sentinelle.donnees.Favoris
import fr.sentinelle.donnees.Journal
import fr.sentinelle.donnees.Rubrique
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchivesTest {
    @get:Rule val temporaire = TemporaryFolder()

    private fun lire(jour: String, titre: String) = FORMAT.decodeFromString<Journal>(journal(jour, titre))

    @Test
    fun `la recherche ignore les accents et demande tous les mots`() {
        val seisme = lire("2026-12-24", "Séisme au cœur de la Colombie").let { j ->
            j.copy(fiches = j.fiches.map { it.copy(recherches = listOf("terremoto"), pays = listOf("CO"), article = listOf("Un **bilan** lourd")) }.take(1), france = emptyList(), monde = listOf(0))
        }
        val archives = Archives(sequenceOf(seisme, lire("2026-12-23", "Séisme oublié")))
        fun titres(demande: String) = archives.chercher(demande).map { it.fiche.titre }
        assertEquals(listOf("Séisme au cœur de la Colombie", "Séisme oublié"), titres(" SEISME "))
        for (demande in listOf("séisme coeur", "terremoto", "colombie", "bilan lourd")) assertEquals(listOf("Séisme au cœur de la Colombie"), titres(demande))
        assertEquals(emptyList<String>(), titres("séisme japon"))
        assertEquals(emptyList<String>(), titres("  "))
    }

    @Test
    fun `un sujet des deux listes n'est trouve qu'une fois`() {
        assertEquals(listOf(Rubrique.FRANCE), Archives(sequenceOf(lire("2026-12-23", "Unique"))).chercher("unique").map { it.rubrique })
    }

    @Test
    fun `les favoris survivent a la fermeture, le dernier ajoute d'abord`() {
        val fichier = File(temporaire.root, "favoris.json")
        val (a, b) = listOf("A", "B").map { Article("2026-12-23", Rubrique.MONDE, lire("2026-12-23", it).fiches[0]) }
        Favoris(fichier).basculer(a)
        Favoris(fichier).basculer(b)
        assertEquals(listOf(b, a), Favoris(fichier).lire())
        assertEquals(listOf(a), Favoris(fichier).basculer(b))
    }

    @Test
    fun `des favoris illisibles sont mis de cote`() {
        val fichier = File(temporaire.root, "favoris.json").apply { writeText("{") }
        assertEquals(emptyList<Article>(), Favoris(fichier).lire())
        assertTrue(File(temporaire.root, "favoris.json.abime").exists())
    }
}
