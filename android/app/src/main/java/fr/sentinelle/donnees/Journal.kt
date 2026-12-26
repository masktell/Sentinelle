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
data class Index(val version: Int, val jours: List<Entree>, val alerte: Alerte? = null) {
    @Serializable
    data class Entree(val jour: String, val fichier: String)
}

/** Le robot n'a pas pu préparer un journal. `jours` : ceux qui attendent. */
@Serializable
data class Alerte(val raison: String, val jours: List<String> = emptyList()) {
    fun texte(): String {
        val suite = when (jours.size) {
            0 -> "Le robot réessaiera à son prochain passage."
            1 -> "Le journal manquant sera préparé au prochain passage du robot."
            else -> "Les ${jours.size} journaux manquants seront préparés aux prochains passages du robot."
        }
        return when (raison) {
            "credit" -> "Crédit Claude épuisé : rechargez-le. $suite"
            "plafond" -> "Le plafond de dépenses du mois est atteint. $suite"
            else -> "Le robot n’a pas pu préparer le dernier journal. $suite"
        }
    }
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
    /** Nul si le journal de la veille manque. */
    val veille: Veille? = null,
) {
    fun liste(rubrique: Rubrique): List<Fiche> =
        (if (rubrique == Rubrique.FRANCE) france else monde).mapNotNull(fiches::getOrNull)

    /** La place de chaque sujet et son évolution ; vide si la veille est inconnue. */
    fun places(rubrique: Rubrique): List<Place> {
        val hier = veille?.let { if (rubrique == Rubrique.FRANCE) it.france else it.monde } ?: return emptyList()
        val ailleurs = if (rubrique == Rubrique.FRANCE) veille.ailleurs.france else veille.ailleurs.monde
        return liste(rubrique).indices.map { Place(it + 1, hier.getOrNull(it), ailleurs.getOrElse(it) { false }) }
    }
}

/** Pour chaque sujet, dans l'ordre du journal, sa place de la veille dans la même liste ; nul s'il n'y était pas. */
@Serializable
data class Veille(val france: List<Int?>, val monde: List<Int?>, val ailleurs: Ailleurs = Ailleurs())

/** Vrai pour un sujet qui était la veille dans l'autre liste. */
@Serializable
data class Ailleurs(val france: List<Boolean> = emptyList(), val monde: List<Boolean> = emptyList())

data class Place(val rang: Int, val hier: Int?, val ailleurs: Boolean = false) {
    val nouveau: Boolean = hier == null && !ailleurs

    /** « +2 » : deux places gagnées ; « = » : même place ; vide pour un sujet absent de cette liste la veille. */
    val signe: String = when {
        hier == null -> ""
        hier > rang -> "+${hier - rang}"
        hier < rang -> "−${rang - hier}"
        else -> "="
    }

    val description: String = when {
        hier == null -> if (ailleurs) "déjà là hier dans l’autre liste" else "nouveau"
        hier == rang -> "même place qu’hier"
        hier > rang -> places(hier - rang, "gagnée")
        else -> places(rang - hier, "perdue")
    }

    private fun places(nombre: Int, mot: String) = if (nombre > 1) "$nombre places ${mot}s" else "1 place $mot"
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
    /** Où l'événement se passe. */
    val lieux: List<String> = emptyList(),
    /** Où il a été cherché, du plus au moins. */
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

fun nomPays(code: String): String = Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.FRENCH)

/** « 100 000+ » : Google arrondit vers le bas. */
fun volume(nombre: Int): String = "%,d".format(Locale.ROOT, nombre).replace(',', '\u202F') + "+"
