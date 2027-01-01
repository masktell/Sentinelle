package fr.sentinelle.donnees

import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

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
        val moisProchain = when (jours.size) {
            0 -> "Le robot reprendra le mois prochain."
            1 -> "Le journal manquant sera préparé le mois prochain."
            else -> "Les ${jours.size} journaux manquants seront préparés le mois prochain."
        }
        return when (raison) {
            "credit" -> "Crédit Claude épuisé : rechargez-le. $suite"
            "plafond" -> "Robot bloqué : le plafond de dépenses du mois est atteint. $moisProchain"
            "plafond_jour" -> "Robot bloqué : le plafond de dépenses du jour est atteint. $suite"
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

    /** Chaque sujet une seule fois, France d'abord. */
    fun articles(): List<Article> = Rubrique.entries.flatMap { r -> liste(r).map { Article(jour, r, it) } }.distinctBy { it.fiche }

    /** Places gagnées (+) ou perdues (−) depuis la veille par le sujet de rang `i` ; nul s'il n'était pas dans cette liste. */
    fun evolution(rubrique: Rubrique, i: Int): Int? =
        (if (rubrique == Rubrique.FRANCE) veille?.france else veille?.monde)?.getOrNull(i)?.let { hier -> hier - (i + 1) }

    /** Vrai si le sujet n'était pas dans cette liste la veille ; faux quand la veille est inconnue. */
    fun nouveau(rubrique: Rubrique, i: Int): Boolean = veille != null && evolution(rubrique, i) == null
}

/** Pour chaque sujet, dans l'ordre du journal, sa place de la veille dans la même liste ; nul s'il n'y était pas. */
@Serializable
data class Veille(val france: List<Int?>, val monde: List<Int?>)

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
    /** La ville, quand il y en a une. Absent des anciens journaux. */
    val position: Position? = null,
    /** Où il a été cherché, du plus au moins. */
    val pays: List<String> = emptyList(),
    /** « France » : journaux français indépendants qui en parlent. Absent des journaux d'avant le 30 décembre 2026. */
    val journaux: Int = 0,
    /** « Monde » : autres pays dont la presse en parle. */
    @SerialName("pays_echo") val paysEcho: Int = 0,
    @SerialName("volume_france") val volumeFrance: Int = 0,
    @SerialName("volume_monde") val volumeMonde: Int = 0,
    /** Donné par Baidu pour la Chine : ce n'est pas un nombre de recherches. */
    @SerialName("score_baidu") val scoreBaidu: Int = 0,
    /** Recherches faites hors de France et du pays où l'événement se passe : l'ordre de « Monde ». */
    @SerialName("recherches_etranger") val recherchesEtranger: Int = 0,
    /** Recherches par million d'internautes, dans le journal du 28 décembre 2026. */
    @SerialName("ratio_internautes") val ratioInternautes: Double = 0.0,
    /** La même chose par million d'habitants, dans les journaux d'avant le 28 décembre 2026. */
    @SerialName("ratio_monde") val ratioMonde: Double = 0.0,
    @SerialName("courbe_france") val courbeFrance: Courbe? = null,
    @SerialName("courbe_monde") val courbeMonde: Courbe? = null,
) {
    /** Les mots à montrer sur Google Trends. Un ancien journal ne les précise pas : le mot le plus tapé les remplace. */
    fun courbe(rubrique: Rubrique): Courbe? {
        val precise = if (rubrique == Rubrique.FRANCE) courbeFrance else courbeMonde
        val lieu = if (rubrique == Rubrique.FRANCE) "FR".takeIf { volumeFrance > 0 } else pays.firstOrNull { it != "CN" }
        return precise ?: if (lieu != null && recherches.isNotEmpty()) Courbe(lieu, recherches.take(1)) else null
    }

    /** Les courbes à essayer, dans l'ordre : le pays du sujet, puis le monde entier pour un sujet de « Monde » trop peu cherché sur place. */
    fun courbes(rubrique: Rubrique): List<Courbe> {
        val premiere = courbe(rubrique) ?: return emptyList()
        return if (rubrique == Rubrique.MONDE) listOf(premiere, premiere.copy(pays = "")) else listOf(premiere)
    }

    /** Le nombre de journaux ou, dans un ancien journal, le chiffre de chaque moteur de recherche ; vide si rien ne mesure le sujet. */
    fun chiffres(rubrique: Rubrique): String {
        if (rubrique == Rubrique.FRANCE) return when {
            journaux > 0 -> if (journaux == 1) "1 journal" else "$journaux journaux"
            volumeFrance > 0 -> google(volumeFrance)
            else -> ""
        }
        val baidu = when {
            scoreBaidu > 0 -> "Baidu : ${milliers(scoreBaidu)}"
            volumeMonde == 0 && "CN" in pays -> "Baidu : en tête des sujets" // ancien journal, sans le score
            else -> null
        }
        return listOfNotNull(google(volumeMonde).takeIf { volumeMonde > 0 }, baidu).joinToString(" · ")
    }

    /** « Repris dans 24 autres pays », ou l'unité d'un ancien journal ; vide si le journal ne donne rien. */
    fun ampleur(): String {
        if (paysEcho > 0) return if (paysEcho == 1) "Repris dans 1 autre pays" else "Repris dans $paysEcho autres pays"
        if (recherchesEtranger >= 1_000_000) return "%.1f M de recherches à l’étranger".format(Locale.FRENCH, recherchesEtranger / 1e6).replace(",0 M", " M")
        if (recherchesEtranger > 0) return "${milliers(recherchesEtranger)} recherches à l’étranger"
        val (ratio, base) = if (ratioInternautes > 0) ratioInternautes to "d’internautes" else ratioMonde to "d’hab."
        if (ratio <= 0) return ""
        val nombre = if (ratio < 10) "%.1f".format(Locale.FRENCH, ratio) else milliers(ratio.roundToInt())
        return "$nombre recherches / million $base"
    }

    /** Environ 240 mots par minute, la vitesse moyenne d'un adulte ; jamais moins d'une minute. */
    fun minutes(): Int = ((listOf(enBref, pourquoi) + article).sumOf { it.trim().split(' ').size } / 240.0).roundToInt().coerceAtLeast(1)

    private fun google(nombre: Int) = "Google : ${volume(nombre)}"
}

/** Des mots à comparer sur Google Trends, dans un pays ; `pays` vide : dans le monde entier. */
@Serializable
data class Courbe(val pays: String, val mots: List<String>) {
    fun lieu(): String = if (pays.isEmpty()) "Monde entier" else nomPays(pays)

    /** « Recherches France · 7 jours » ; pour un journal plus ancien, les dates : « Recherches France · 16 nov. – 3 déc. ». */
    fun titre(jour: LocalDate, aujourdhui: LocalDate): String {
        val date = DateTimeFormatter.ofPattern("d MMM", Locale.FRENCH)
        val quand = if (recente(jour, aujourdhui)) "7 jours" else "${jour.minusDays(15).format(date)} – ${jour.plusDays(2).format(date)}"
        return "Recherches ${if (pays.isEmpty()) "monde entier" else lieu()} · $quand"
    }

    private fun recente(jour: LocalDate, aujourdhui: LocalDate) = jour >= aujourdhui.minusDays(5)

    /** Le graphique que Google propose d'intégrer. */
    fun graphique(jour: LocalDate, aujourdhui: LocalDate): String {
        val demande = buildJsonObject {
            putJsonArray("comparisonItem") {
                for (mot in mots) addJsonObject {
                    put("keyword", mot)
                    put("geo", pays)
                    put("time", periode(jour, aujourdhui))
                }
            }
            put("category", 0)
            put("property", "")
        }
        return "https://trends.google.com/trends/embed/explore/TIMESERIES?req=${coder(demande.toString())}&tz=-60&hl=fr"
    }

    /** Heure par heure pour les derniers jours ; ensuite, Google ne donne plus qu'un point par jour. */
    private fun periode(jour: LocalDate, aujourdhui: LocalDate): String =
        if (recente(jour, aujourdhui)) "now 7-d" else "${jour.minusDays(15)} ${jour.plusDays(2)}"

    private fun coder(texte: String) = URLEncoder.encode(texte, "UTF-8").replace("+", "%20")
}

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

/** « 23 décembre 2026 » ; le texte d'origine s'il est illisible. */
fun dateAnnee(jour: String): String = runCatching {
    LocalDate.parse(jour).format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRENCH))
}.getOrDefault(jour)

fun nomPays(code: String): String = Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.FRENCH)

/** « 100 000+ » : Google arrondit vers le bas. */
fun volume(nombre: Int): String = milliers(nombre) + "+"

fun milliers(nombre: Int): String = "%,d".format(Locale.ROOT, nombre).replace(',', '\u202F')
