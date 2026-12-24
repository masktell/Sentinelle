package fr.sentinelle

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import fr.sentinelle.ui.lireMarques
import org.junit.Test

class TexteMarqueTest {
    private fun styles(texte: String) = lireMarques(texte, Color.Cyan).let { lu ->
        lu.text to lu.spanStyles.map { lu.text.substring(it.start, it.end) to it.item.fontWeight }
    }

    @Test
    fun `gras et chiffres, meme l'un dans l'autre`() {
        assertEquals(
            "Un délai de \u202F10\u00A0ans\u202F." to listOf("délai" to FontWeight.Bold, "\u202F10\u00A0ans\u202F" to FontWeight.Black),
            styles("Un **délai** de **==10 ans==**.").let { (t, s) -> t to s.filter { it.first.isNotEmpty() } },
        )
    }

    @Test
    fun `un texte sans marque reste tel quel`() = assertEquals("Prix = 3, 2 * 4." to emptyList<Any>(), styles("Prix = 3, 2 * 4."))

    @Test
    fun `une marque jamais fermee ne perd aucun mot`() = assertEquals("Un mot oublié", styles("Un **mot oublié").first)
}
