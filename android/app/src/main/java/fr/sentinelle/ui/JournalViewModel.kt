package fr.sentinelle.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.sentinelle.donnees.ClientPcloud
import fr.sentinelle.donnees.Dossier
import fr.sentinelle.donnees.ErreurLien
import fr.sentinelle.donnees.ErreurPcloud
import fr.sentinelle.donnees.Journal
import fr.sentinelle.donnees.Kiosque
import fr.sentinelle.donnees.LienPcloud
import fr.sentinelle.donnees.lireLien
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
    /** Les jours qui ont un journal, le plus récent d'abord. */
    val jours: List<String> = emptyList(),
    /** Le journal affiché. */
    val journal: Journal? = null,
    /** Vrai tant qu'aucun lien n'est réglé : l'application montre un journal d'exemple. */
    val exemple: Boolean = false,
    val chargement: Boolean = false,
    val message: String? = null,
    /** Ce que le robot signale quand il n'a pas pu préparer un journal. */
    val alerte: String? = null,
)

class JournalViewModel(
    private val kiosque: Kiosque,
    private val reglages: Reglages,
    private val exemple: () -> Journal,
    private val ouvrir: (LienPcloud) -> Dossier = { ClientPcloud(it) },
    private val fond: CoroutineDispatcher = Dispatchers.IO,
    private val memoire: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val _etat = MutableStateFlow(Etat())
    val etat: StateFlow<Etat> = _etat.asStateFlow()

    /** Le jour choisi ; nul pour suivre le plus récent. */
    private var choisi: String?
        get() = memoire["jour"]
        set(valeur) { memoire["jour"] = valeur }

    /** Le jour de la fiche ouverte : un journal qui arrive pendant la lecture ne la remplace pas. */
    private var enLecture: String?
        get() = memoire["lecture"]
        set(valeur) { memoire["lecture"] = valeur }

    init {
        viewModelScope.launch { relire() }
        actualiser()
    }

    fun choisir(jour: String) {
        choisi = jour.takeIf { it != _etat.value.jours.firstOrNull() }
        viewModelScope.launch { relire() }
    }

    fun commencerFiche() {
        enLecture = _etat.value.journal?.jour
    }

    fun finirFiche() {
        enLecture = null
        viewModelScope.launch { relire() }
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
            choisi = null
        }
        actualiser()
        return null
    }

    private suspend fun relire() {
        val sansLien = reglages.lien == null
        val (jours, journal) = withContext(fond) {
            if (sansLien) exemple().let { listOf(it.jour) to it }
            else {
                val jours = kiosque.jours()
                jours to ((enLecture ?: choisi)?.takeIf { it in jours } ?: jours.firstOrNull())?.let(kiosque::ouvrir)
            }
        }
        val alerte = if (sansLien) null else withContext(fond) { kiosque.alerte()?.texte() }
        _etat.update { it.copy(jours = jours, journal = journal, exemple = sansLien, alerte = alerte) }
    }
}
