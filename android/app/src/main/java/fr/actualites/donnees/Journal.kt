package fr.actualites.donnees

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val VERSION_LUE = 1
val FORMAT = Json { ignoreUnknownKeys = true }

@Serializable
data class Index(val version: Int, val jours: List<Entree>) {
    @Serializable
    data class Entree(val jour: String, val fichier: String)
}

/** Les fiches d'une journée. `france` et `monde` donnent leur classement : des places dans `fiches`. */
@Serializable
data class Journal(
    val version: Int,
    val jour: String,
    @SerialName("pays_lus") val paysLus: Int,
    val fiches: List<Fiche>,
    val france: List<Int>,
    val monde: List<Int>,
    val ecartes: List<Ecarte> = emptyList(),
) {
    fun liste(rubrique: Rubrique): List<Fiche> =
        (if (rubrique == Rubrique.FRANCE) france else monde).mapNotNull(fiches::getOrNull)
}

@Serializable
data class Fiche(
    val titre: String,
    @SerialName("en_bref") val enBref: String,
    val pourquoi: String,
    val article: List<String>,
    val categorie: String,
    val sources: List<Source>,
    val recherches: List<String> = emptyList(),
    val pays: List<String> = emptyList(),
    @SerialName("volume_france") val volumeFrance: Int = 0,
    @SerialName("volume_monde") val volumeMonde: Int = 0,
)

@Serializable
data class Source(val site: String, val titre: String, val url: String)

@Serializable
data class Ecarte(val nom: String, val raison: String, val volume: Int = 0)

enum class Rubrique(val nom: String) { FRANCE("France"), MONDE("Monde") }

/** JJ/MM/AA ; le texte d'origine s'il est illisible. */
fun dateCourte(jour: String): String =
    runCatching { LocalDate.parse(jour).format(DateTimeFormatter.ofPattern("dd/MM/yy")) }.getOrDefault(jour)

/** « 100 000+ » : Google arrondit vers le bas. */
fun volume(nombre: Int): String = "%,d".format(java.util.Locale.ROOT, nombre).replace(',', '\u202F') + "+"
