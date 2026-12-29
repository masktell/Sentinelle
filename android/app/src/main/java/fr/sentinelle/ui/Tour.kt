package fr.sentinelle.ui

/**
 * Quel sujet la carte montre : chacun à son tour, le moins récemment montré d'abord.
 *
 * `places` : ceux qui ont un point. `groupes` : l'ordre de passage, du plus petit au plus grand ; par défaut, ceux qui ont un point d'abord.
 */
internal class Tour(private val places: List<Boolean>, depart: Int = -1, private val groupes: List<Int> = places.map { if (it) 0 else 1 }) {
    /** −1 : aucun. */
    var montre = depart
        private set
    private val derniers = IntArray(places.size)
    private var numero = 0
    private var fin = if (depart < 0) 0L else DUREE

    init { if (depart in places.indices) derniers[depart] = ++numero }

    /** À appeler souvent. `visible` : le point du sujet est à l'écran. Un sujet sans point peut toujours être montré. */
    fun avancer(maintenant: Long, visible: (Int) -> Boolean): Int {
        val possibles = places.indices.filter { !places[it] || visible(it) }
        if (montre in possibles && (maintenant < fin || possibles.size == 1)) return montre
        val suivant = possibles.filter { it != montre }.minWithOrNull(compareBy({ derniers[it] }, { groupes[it] }, { it }))
        return montrer(suivant ?: -1, maintenant + DUREE)
    }

    /** Le lecteur touche un point : il a plus de temps pour lire. */
    fun choisir(i: Int, maintenant: Long) = montrer(i, maintenant + 2 * DUREE)

    private fun montrer(i: Int, jusqua: Long): Int {
        montre = i
        fin = jusqua
        if (i >= 0) derniers[i] = ++numero
        return i
    }

    companion object { /** En millisecondes. */ const val DUREE = 6_000L }
}
