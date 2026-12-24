package fr.sentinelle

import androidx.compose.ui.text.font.FontWeight
import fr.sentinelle.ui.lireMarques
import org.junit.Assert.assertEquals
import org.junit.Test

class TexteMarqueTest {
    private fun gras(texte: String) = lireMarques(texte).let { lu ->
        lu.text to lu.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }.map { lu.text.substring(it.start, it.end) }
    }

    @Test
    fun `les passages marques sont en gras`() = assertEquals("Un délai de 10 ans." to listOf("délai", "10 ans"), gras("Un **délai** de **10 ans**."))

    @Test
    fun `un texte sans marque reste tel quel`() = assertEquals("Prix = 3, 2 * 4." to emptyList<String>(), gras("Prix = 3, 2 * 4."))

    @Test
    fun `une marque jamais fermee ne perd aucun mot`() = assertEquals("Un mot oublié", gras("Un **mot oublié").first)
}
