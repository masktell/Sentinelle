package fr.sentinelle.donnees

import java.net.URI
import java.net.URISyntaxException

/** Lien public de lecture d'un dossier pCloud. */
data class LienPcloud(val hote: String, val code: String) {
    override fun toString() = "LienPcloud($hote, ***)"
}

class ErreurLien(message: String) : Exception(message)

const val HOTE_EUROPE = "eapi.pcloud.com"
const val HOTE_US = "api.pcloud.com"

private val DOMAINE = Regex("""(?:.+\.)?(?:pcloud\.com|pcloud\.link|pc\.cd)""")
private val CODE = Regex("[A-Za-z0-9_-]+")

/** Accepte « publink/show?code=… », « #/publink?code=… », « #page=publink&code=… » et le lien court « e.pc.cd/… ». */
fun lireLien(texte: String): LienPcloud {
    val uri = try {
        URI(texte.trim())
    } catch (_: URISyntaxException) {
        throw ErreurLien(ILLISIBLE)
    }
    val domaine = uri.host?.lowercase().orEmpty()
    if (uri.scheme?.lowercase() != "https" || !DOMAINE.matches(domaine)) throw ErreurLien(ILLISIBLE)
    if ("puplink" in uri.rawPath.orEmpty() || "puplink" in uri.rawFragment.orEmpty()) {
        throw ErreurLien("C’est le lien de dépôt. Collez ici le lien de lecture (« lien pour accéder ») du dossier.")
    }
    val code = parametreCode(uri.rawQuery)
        ?: parametreCode(uri.rawFragment?.substringAfterLast('?'))
        ?: uri.rawPath.orEmpty().trim('/').takeIf { domaine.endsWith("pc.cd") }
    if (code == null || !CODE.matches(code)) throw ErreurLien(ILLISIBLE)
    val europe = Regex("""e[.\d].*""").matches(domaine)
    return LienPcloud(if (europe) HOTE_EUROPE else HOTE_US, code)
}

private const val ILLISIBLE = "Ce lien n’est pas un lien de lecture pCloud. Copiez-le en entier, depuis « https:// »."

private fun parametreCode(requete: String?): String? =
    requete?.split('&')?.firstOrNull { it.startsWith("code=") }?.removePrefix("code=")
