package fr.sentinelle.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.sentinelle.donnees.Archives
import fr.sentinelle.donnees.Article
import fr.sentinelle.donnees.ClientPcloud
import fr.sentinelle.donnees.Dossier
import fr.sentinelle.donnees.ErreurLien
import fr.sentinelle.donnees.ErreurPcloud
import fr.sentinelle.donnees.Favoris
import fr.sentinelle.donnees.Journal
import fr.sentinelle.donnees.Kiosque
import fr.sentinelle.donnees.Lectures
import fr.sentinelle.donnees.LienPcloud
import fr.sentinelle.donnees.lireLien
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Les choix faits dans l'application, gardés sur le téléphone. */
interface Reglages {
    /** Le lien de lecture, saisi une fois. */
    var lien: String?
    var apparence: Apparence
    var taille: TailleTexte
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
    /** Le dernier ajouté d'abord. */
    val favoris: List<Article> = emptyList(),
    /** Les clés des articles déjà ouverts. */
    val lus: Set<String> = emptySet(),
    val apparence: Apparence = Apparence.SOMBRE,
    val taille: TailleTexte = TailleTexte.NORMAL,
    /** Ce que la recherche a trouvé, du plus récent au plus ancien ; nul tant qu'elle n'a pas fini. */
    val resultats: List<Article>? = null,
)

class JournalViewModel(
    private val kiosque: Kiosque,
    private val favoris: Favoris,
    private val lectures: Lectures,
    private val reglages: Reglages,
    private val exemple: () -> Journal,
    private val ouvrir: (LienPcloud) -> Dossier = { ClientPcloud(it) },
    private val fond: CoroutineDispatcher = Dispatchers.IO,
    private val memoire: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val _etat = MutableStateFlow(Etat(apparence = reglages.apparence, taille = reglages.taille))
    val etat: StateFlow<Etat> = _etat.asStateFlow()

    /** Le jour choisi ; nul pour suivre le plus récent. */
    private var choisi: String?
        get() = memoire["jour"]
        set(valeur) { memoire["jour"] = valeur }

    /** Le jour de la fiche ouverte : un journal qui arrive pendant la lecture ne la remplace pas. */
    private var enLecture: String?
        get() = memoire["lecture"]
        set(valeur) { memoire["lecture"] = valeur }

    /** L'historique, lu à la première recherche. */
    private var archives: Deferred<Archives>? = null
    private var recherche: Job? = null
    private var demande = ""

    init {
        viewModelScope.launch { relire() }
        viewModelScope.launch {
            val gardes = withContext(fond) { runCatching(favoris::lire).getOrDefault(emptyList()) }
            _etat.update { it.copy(favoris = gardes) }
        }
        viewModelScope.launch {
            val lus = withContext(fond) { runCatching(lectures::lire).getOrDefault(emptySet()) }
            _etat.update { it.copy(lus = it.lus + lus) }
        }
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

    /** Ajoute l'article aux favoris, ou l'en retire. */
    fun basculerFavori(article: Article) {
        viewModelScope.launch {
            try {
                val gardes = withContext(fond) { favoris.basculer(article) }
                _etat.update { it.copy(favoris = gardes) }
            } catch (_: IOException) {
                _etat.update { it.copy(message = "Le téléphone n’a pas pu enregistrer ce favori.") }
            }
        }
    }

    fun marquerLu(article: Article) {
        if (article.cle in _etat.value.lus) return
        _etat.update { it.copy(lus = it.lus + article.cle) }
        viewModelScope.launch { withContext(fond) { runCatching { lectures.ajouter(article) } } } // sans place, le repère dure le temps de la séance
    }

    fun changerApparence(apparence: Apparence) {
        reglages.apparence = apparence
        _etat.update { it.copy(apparence = apparence) }
    }

    fun changerTaille(taille: TailleTexte) {
        reglages.taille = taille
        _etat.update { it.copy(taille = taille) }
    }

    fun chercher(texte: String) {
        recherche?.cancel()
        demande = texte
        if (texte.isBlank()) return _etat.update { it.copy(resultats = null) }
        val lecture = archives ?: viewModelScope.async(fond) {
            Archives(if (reglages.lien == null) sequenceOf(exemple()) else kiosque.jours().asSequence().mapNotNull(kiosque::ouvrir))
        }.also { archives = it }
        recherche = viewModelScope.launch {
            val trouves = withContext(fond) { lecture.await().chercher(texte) }
            _etat.update { it.copy(resultats = trouves) }
        }
    }

    /** Rend la mémoire prise par l'historique. */
    fun finirRecherche() {
        chercher("")
        archives = null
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
            archives = null
            if (demande.isNotBlank()) chercher(demande)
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
