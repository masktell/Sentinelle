package fr.actualites.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.actualites.donnees.ClientPcloud
import fr.actualites.donnees.Dossier
import fr.actualites.donnees.ErreurLien
import fr.actualites.donnees.ErreurPcloud
import fr.actualites.donnees.Journal
import fr.actualites.donnees.Kiosque
import fr.actualites.donnees.LienPcloud
import fr.actualites.donnees.lireLien
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Le lien de lecture, saisi une fois et gardé sur le téléphone. */
interface Reglages {
    var lien: String?
}

data class Etat(
    val journaux: List<Journal> = emptyList(),
    /** Vrai tant qu'aucun lien n'est réglé : l'application montre un journal d'exemple. */
    val exemple: Boolean = false,
    val chargement: Boolean = false,
    val message: String? = null,
)

class JournalViewModel(
    private val kiosque: Kiosque,
    private val reglages: Reglages,
    private val exemple: () -> Journal,
    private val ouvrir: (LienPcloud) -> Dossier = { ClientPcloud(it) },
    private val fond: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _etat = MutableStateFlow(Etat())
    val etat: StateFlow<Etat> = _etat.asStateFlow()

    init {
        viewModelScope.launch { relire() }
        actualiser()
    }

    fun actualiser() {
        val lien = reglages.lien ?: return
        if (_etat.value.chargement) return
        _etat.update { it.copy(chargement = true, message = null) }
        viewModelScope.launch {
            val message = try {
                withContext(fond) { kiosque.actualiser(ouvrir(lireLien(lien))) }
                null
            } catch (e: ErreurPcloud) {
                e.message
            } catch (e: ErreurLien) {
                e.message
            } catch (_: IOException) {
                "Le téléphone n’a pas pu enregistrer le journal."
            }
            relire()
            _etat.update { it.copy(chargement = false, message = message) }
        }
    }

    /** Rend le message d'erreur, ou nul si le lien est accepté. */
    fun changerLien(texte: String): String? {
        try {
            lireLien(texte)
        } catch (e: ErreurLien) {
            return e.message
        }
        if (texte.trim() != reglages.lien) {
            reglages.lien = texte.trim()
            kiosque.vider()
        }
        actualiser()
        return null
    }

    private suspend fun relire() {
        val sansLien = reglages.lien == null
        val journaux = withContext(fond) { if (sansLien) listOf(exemple()) else kiosque.lire() }
        _etat.update { it.copy(journaux = journaux, exemple = sansLien) }
    }
}
