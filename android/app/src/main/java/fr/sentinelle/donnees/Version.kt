package fr.sentinelle.donnees

import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

const val DERNIERE_VERSION = "https://api.github.com/repos/masktell/Sentinelle/releases/latest"
const val LIEN_APK = "https://github.com/masktell/Sentinelle/releases/latest/download/sentinelle.apk"
private val ETIQUETTE = Regex("""v(\d{1,6}(?:\.\d{1,6})*)""")

@Serializable
private data class Publication(@SerialName("tag_name") val etiquette: String)

/** Nom de la version décrite par la réponse de GitHub, comme « 3.1 » ; nul si elle est illisible. */
fun lireVersion(json: String): String? = try {
    ETIQUETTE.matchEntire(FORMAT.decodeFromString<Publication>(json).etiquette)?.groupValues?.get(1)
} catch (_: SerializationException) {
    null
}

/** Vrai si `a` est plus récente que `b` : 2.10 l'est plus que 2.9. */
fun plusRecente(a: String, b: String): Boolean {
    fun nombres(version: String) = version.split('.').map { it.toIntOrNull() ?: 0 }
    val (x, y) = nombres(a) to nombres(b)
    for (i in 0 until maxOf(x.size, y.size)) {
        val ecart = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
        if (ecart != 0) return ecart > 0
    }
    return false
}

/** Garde un texte d'une ouverture à l'autre. */
interface Memoire {
    var texte: String?
}

/**
 * Version publiée sur GitHub, plus récente que celle installée. Elle est retenue sur le téléphone : elle reste donc
 * signalée à chaque ouverture, même sans réseau, jusqu'à son installation.
 */
class NouvelleVersion(
    private val installee: String,
    private val memoire: Memoire,
    private val http: Http = HttpReel,
    private val fil: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _nom = MutableStateFlow(memoire.texte?.takeIf { plusRecente(it, installee) })
    val nom: StateFlow<String?> = _nom

    suspend fun chercher() {
        val publiee = try {
            withContext(fil) { lireVersion(http.lire(DERNIERE_VERSION).decodeToString()) }
        } catch (_: IOException) {
            null // sans réseau, ou GitHub en panne : la version retenue reste signalée
        } ?: return
        memoire.texte = publiee
        _nom.value = publiee.takeIf { plusRecente(it, installee) }
    }
}
