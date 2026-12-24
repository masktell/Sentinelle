package fr.actualites.donnees

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable

enum class Raison { LIEN, DOSSIER_VIDE, RESEAU, SERVICE }

/** Message destiné à l'utilisateur. Il ne contient jamais le code du lien, et la cause n'est pas enchaînée. */
class ErreurPcloud(message: String, val raison: Raison) : Exception(message)

fun interface Http {
    /** Contenu de l'adresse ; `IOException` en cas de panne. */
    fun lire(url: String): ByteArray
}

object HttpReel : Http {
    private const val TAILLE_MAX = 2 * 1024 * 1024

    override fun lire(url: String): ByteArray {
        require(url.startsWith("https://"))
        val connexion = URL(url).openConnection() as HttpURLConnection
        try {
            connexion.connectTimeout = 15_000
            connexion.readTimeout = 30_000
            connexion.instanceFollowRedirects = false
            if (connexion.responseCode != 200) throw IOException("réponse HTTP ${connexion.responseCode}")
            val sortie = ByteArrayOutputStream()
            connexion.inputStream.use { flux ->
                val tampon = ByteArray(16 * 1024)
                var lus = flux.read(tampon)
                while (lus >= 0) {
                    sortie.write(tampon, 0, lus)
                    if (sortie.size() > TAILLE_MAX) throw IOException("réponse trop longue")
                    lus = flux.read(tampon)
                }
            }
            return sortie.toByteArray()
        } finally {
            connexion.disconnect()
        }
    }
}

val NOM_INDEX = Regex("""index-\d{8}T\d{6}Z\.json""")
val NOM_JOURNAL = Regex("""\d{4}-\d{2}-\d{2}_journal-[0-9a-f]{12}\.json""")
private val CODES_INCONNUS = setOf(7001, 2012)

interface Dossier {
    /** Fichiers du préparateur : nom → identifiant. */
    fun lister(): Map<String, Long>

    fun telecharger(fileid: Long): ByteArray
}

/** Lecture seule d'un dossier pCloud par son lien public. Aucune fonction d'écriture. */
class ClientPcloud(private val lien: LienPcloud, private val http: Http = HttpReel) : Dossier {
    private var hote = lien.hote

    @Serializable
    private data class Element(
        val name: String = "",
        val isfolder: Boolean = false,
        val fileid: Long? = null,
        val contents: List<Element> = emptyList(),
    )

    @Serializable
    private data class Reponse(
        val result: Int,
        val metadata: Element? = null,
        val hosts: List<String> = emptyList(),
        val path: String = "",
    )

    override fun lister(): Map<String, Long> {
        var reponse = appeler(hote, "showpublink")
        if (reponse.result in CODES_INCONNUS) {
            val autre = if (hote == HOTE_EUROPE) HOTE_US else HOTE_EUROPE
            reponse = appeler(autre, "showpublink")
            if (reponse.result == 0) hote = autre
        }
        val dossier = reussie(reponse).metadata
        if (dossier == null || !dossier.isfolder) {
            throw ErreurPcloud("Ce lien ne mène pas à un dossier. Il faut le lien du dossier entier.", Raison.LIEN)
        }
        // pCloud range chaque dépôt dans un sous-dossier « Files from Preparateur on … ».
        return tousLesFichiers(dossier)
            .filter { it.fileid != null && (NOM_INDEX.matches(it.name) || NOM_JOURNAL.matches(it.name)) }
            .associate { it.name to it.fileid!! }
    }

    private fun tousLesFichiers(dossier: Element): List<Element> =
        dossier.contents.flatMap { if (it.isfolder) tousLesFichiers(it) else listOf(it) }

    override fun telecharger(fileid: Long): ByteArray {
        val reponse = reussie(appeler(hote, "getpublinkdownload", "&fileid=$fileid"))
        val serveurs = reponse.hosts.filter { it.endsWith(".pcloud.com") }
        if (serveurs.isEmpty() || !reponse.path.startsWith("/")) throw ErreurPcloud(ILLISIBLE, Raison.SERVICE)
        for (serveur in serveurs) {
            try {
                return http.lire("https://$serveur${reponse.path}")
            } catch (_: IOException) {
                continue
            }
        }
        throw ErreurPcloud(PANNE, Raison.RESEAU)
    }

    private fun appeler(serveur: String, methode: String, suite: String = ""): Reponse {
        val contenu = try {
            http.lire("https://$serveur/$methode?code=${lien.code}$suite")
        } catch (_: IOException) {
            throw ErreurPcloud(PANNE, Raison.RESEAU)
        }
        return try {
            FORMAT.decodeFromString<Reponse>(contenu.decodeToString())
        } catch (_: SerializationException) {
            throw ErreurPcloud(ILLISIBLE, Raison.SERVICE)
        }
    }

    private fun reussie(reponse: Reponse): Reponse = when (reponse.result) {
        0 -> reponse
        in CODES_INCONNUS -> throw ErreurPcloud("Le dossier des fiches est introuvable. Vérifiez le lien dans les réglages.", Raison.LIEN)
        7002 -> throw ErreurPcloud("L’accès aux fiches a été supprimé. Vérifiez le lien dans les réglages.", Raison.LIEN)
        7004 -> throw ErreurPcloud("L’accès aux fiches a expiré. Vérifiez le lien dans les réglages.", Raison.LIEN)
        7005, 7006 -> throw ErreurPcloud("Trop de téléchargements en ce moment. Réessayez plus tard.", Raison.SERVICE)
        else -> throw ErreurPcloud("pCloud a refusé la demande (code ${reponse.result}). Réessayez plus tard.", Raison.SERVICE)
    }

    private companion object {
        const val PANNE = "Pas de connexion à pCloud. Vérifiez Internet, puis réessayez."
        const val ILLISIBLE = "pCloud a envoyé une réponse illisible. Réessayez plus tard."
    }
}
