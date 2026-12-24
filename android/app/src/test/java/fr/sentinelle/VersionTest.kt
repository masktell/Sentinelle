package fr.sentinelle.donnees

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class VersionTest {
    private val memoire = object : Memoire { override var texte: String? = null }

    private fun ouvrir(installee: String, reponse: () -> String): String? {
        val http = Http { reponse().toByteArray() }
        val version = NouvelleVersion(installee, memoire, http, Dispatchers.Unconfined)
        runBlocking { version.chercher() }
        return version.nom.value
    }

    private fun publiee(nom: String) = """{"tag_name": "$nom", "id": 1, "assets": []}"""

    @Test
    fun `une reponse illisible ne donne aucune version`() {
        assertEquals("3.1", lireVersion(publiee("v3.1")))
        for (json in listOf(publiee("essai"), """{"message": "Not Found"}""", "pas du JSON")) assertEquals(json, null, lireVersion(json))
    }

    @Test
    fun `les versions se comparent nombre par nombre`() {
        assertEquals(true, plusRecente("2.10", "2.9"))
        assertEquals(true, plusRecente("3", "2.14"))
        assertEquals(false, plusRecente("2.14", "2.14"))
        assertEquals(false, plusRecente("2.9", "2.10"))
    }

    @Test
    fun `la nouvelle version reste signalee jusqu'a son installation`() {
        assertEquals("3.1", ouvrir("3.0") { publiee("v3.1") })
        assertEquals("3.1", ouvrir("3.0") { throw IOException("sans réseau") })
        assertEquals("3.1", ouvrir("3.0") { "pas du JSON" })
        assertEquals(null, ouvrir("3.1") { throw IOException("sans réseau") })
        assertEquals(null, ouvrir("3.1") { publiee("v3.1") })
        assertEquals("3.2", ouvrir("3.1") { publiee("v3.2") })
    }
}
