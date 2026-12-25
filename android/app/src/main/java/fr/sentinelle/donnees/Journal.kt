package fr.sentinelle.donnees

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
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
    val image: Image? = null,
    val video: Video? = null,
    val recherches: List<String> = emptyList(),
    val pays: List<String> = emptyList(),
    @SerialName("volume_france") val volumeFrance: Int = 0,
    @SerialName("volume_monde") val volumeMonde: Int = 0,
)

@Serializable
data class Source(val site: String, val titre: String, val url: String)

/** Photo affichée depuis le site du journal qui la publie. */
@Serializable
data class Image(val url: String, val site: String)

@Serializable
data class Video(
    val url: String, val titre: String, val site: String, val vignette: String,
    /** En secondes. */
    val duree: Int = 0,
    val verticale: Boolean = false,
)

enum class Rubrique(val nom: String) { FRANCE("France"), MONDE("Monde") }

/** « Mercredi 23 décembre » ; le texte d'origine s'il est illisible. */
fun dateLongue(jour: String): String = runCatching {
    LocalDate.parse(jour).format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)).replaceFirstChar { it.titlecase(Locale.FRENCH) }
}.getOrDefault(jour)

/** « Brésil », « Brésil et 3 autres pays » : le pays étranger où le sujet a été le plus cherché, puis le nombre d'autres. */
fun lieux(pays: List<String>): String {
    val premier = pays.firstOrNull { it != "FR" } ?: pays.firstOrNull() ?: return ""
    val nom = nomPays(premier)
    return when (val autres = pays.size - 1) {
        0 -> nom
        1 -> "$nom et 1 autre pays"
        else -> "$nom et $autres autres pays"
    }
}

fun nomPays(code: String): String = Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.FRENCH)

/** « 100 000+ » : Google arrondit vers le bas. */
fun volume(nombre: Int): String = "%,d".format(Locale.ROOT, nombre).replace(',', '\u202F') + "+"
