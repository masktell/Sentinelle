package fr.sentinelle.donnees

import java.io.File
import java.io.IOException
import kotlinx.serialization.SerializationException

/** Journaux gardés sur le téléphone, pour lire sans réseau. */
class Kiosque(private val dossier: File) {
    /** Les jours qui ont un journal, le plus récent d'abord. */
    fun jours(): List<String> = fichiers().map { it.name.take(LONGUEUR_JOUR) }.distinct().sortedDescending()

    /** Le journal d'un jour. Un fichier abîmé est effacé, pour être repris au prochain téléchargement. */
    fun ouvrir(jour: String): Journal? {
        val fichier = fichiers().filter { it.name.startsWith(jour) }.maxByOrNull { it.lastModified() } ?: return null
        val journal = try {
            FORMAT.decodeFromString<Journal>(fichier.readText())
        } catch (_: SerializationException) {
            fichier.delete()
            return null
        } catch (_: IOException) {
            return null
        }
        return journal.takeIf { it.version == VERSION_LUE }
    }

    /** Télécharge les journaux qui manquent, et enlève ceux qui ont été refaits. Rend le nombre de nouveaux journaux. */
    fun actualiser(source: Dossier): Int {
        val distants = source.lister()
        val nomIndex = distants.keys.filter(NOM_INDEX::matches).maxOrNull()
            ?: throw ErreurPcloud("Le dossier ne contient encore aucun journal.", Raison.DOSSIER_VIDE)
        val index = decoder<Index>(source.telecharger(distants.getValue(nomIndex)))
        if (index.version != VERSION_LUE) throw ErreurPcloud("Ces journaux demandent une version plus récente de l’application.", Raison.SERVICE)
        dossier.mkdirs()
        if (index.alerte == null) fichierAlerte.delete() else fichierAlerte.writeText(FORMAT.encodeToString(index.alerte))
        val attendus = index.jours.map { it.fichier }.filter { NOM_JOURNAL.matches(it) && it in distants }
        val presents = fichiers().map { it.name }.toSet()
        val manquants = attendus.filter { it !in presents }
        for (nom in manquants) {
            val contenu = source.telecharger(distants.getValue(nom))
            decoder<Journal>(contenu)
            val provisoire = File(dossier, "$nom.tmp")
            provisoire.writeBytes(contenu)
            if (!provisoire.renameTo(File(dossier, nom))) throw IOException("écriture impossible")
        }
        fichiers().filter { it.name !in attendus }.forEach { it.delete() }
        return manquants.size
    }

    /** La dernière alerte du robot, s'il n'a pas réussi depuis. */
    fun alerte(): Alerte? = runCatching { FORMAT.decodeFromString<Alerte>(fichierAlerte.readText()) }.getOrNull()

    fun vider() {
        fichiers().forEach { it.delete() }
        fichierAlerte.delete()
    }

    private val fichierAlerte = File(dossier, "alerte.json")

    private fun fichiers(): List<File> = dossier.listFiles { f -> NOM_JOURNAL.matches(f.name) }.orEmpty().toList()

    private inline fun <reified T> decoder(contenu: ByteArray): T = try {
        FORMAT.decodeFromString<T>(contenu.decodeToString())
    } catch (_: SerializationException) {
        throw ErreurPcloud("Un journal est illisible. Réessayez plus tard.", Raison.SERVICE)
    }

    private companion object {
        const val LONGUEUR_JOUR = 10 // « 2026-12-23 »
    }
}
