package fr.sentinelle.donnees

import java.text.Normalizer
import java.util.Locale

private val ACCENTS = Regex("""\p{Mn}+""")
private val ESPACES = Regex("""\s+""")

/** Sans majuscule ni accent : « Séismes » et « seismes » se valent. */
internal fun simplifier(texte: String): String = Normalizer.normalize(texte, Normalizer.Form.NFD).replace(ACCENTS, "")
    .lowercase(Locale.ROOT).replace("œ", "oe").replace("æ", "ae").replace('’', '\'')

/** Tous les articles de l'historique, prêts à être cherchés. */
class Archives(journaux: Sequence<Journal>) {
    private val articles: List<Pair<Article, String>> = journaux.flatMap(Journal::articles).map { it to simplifier(texte(it.fiche)) }.toList()

    /** Les articles qui contiennent tous les mots, dans l'ordre des journaux. */
    fun chercher(demande: String): List<Article> {
        val mots = simplifier(demande).trim().split(ESPACES).filter { it.isNotEmpty() }
        if (mots.isEmpty()) return emptyList()
        return articles.filter { (_, texte) -> mots.all { it in texte } }.map { it.first }
    }

    private fun texte(fiche: Fiche): String =
        (listOf(fiche.titre, fiche.enBref, fiche.pourquoi) + fiche.article + fiche.recherches + (fiche.lieux + fiche.pays).map(::nomPays))
            .joinToString("\n").replace("**", "")
}
