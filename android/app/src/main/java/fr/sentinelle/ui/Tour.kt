package fr.sentinelle.ui

/**
 * Quel sujet la carte montre : le plus proche du centre (`centrer`), ou chacun à son tour, le moins récemment montré d'abord (`avancer`).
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

    /** Jusque-là, le sujet touché reste, même loin du centre. */
    private var tenu = fin

    init { if (depart in places.indices) derniers[depart] = ++numero }

    /** À appeler souvent. `visible` : le point du sujet est à l'écran. Un sujet sans point peut toujours être montré. */
    fun avancer(maintenant: Long, visible: (Int) -> Boolean): Int {
        val possibles = places.indices.filter { !places[it] || visible(it) }
        if (montre in possibles && (maintenant < fin || possibles.size == 1)) return montre
        val suivant = possibles.filter { it != montre }.minWithOrNull(compareBy({ derniers[it] }, { groupes[it] }, { it }))
        return montrer(suivant ?: -1, maintenant + DUREE)
    }

    /**
     * À appeler souvent. `distance` : du centre de l'écran au point du sujet, en dp ; rien s'il est hors de vue.
     * Les sujets d'un même endroit passent à tour de rôle ; ceux qui n'ont pas de point, quand aucun autre n'est en vue.
     */
    fun centrer(maintenant: Long, distance: (Int) -> Float?): Int {
        val distances = places.indices.map { if (places[it]) distance(it) else null }
        if (maintenant < tenu && montre in places.indices && (!places[montre] || distances[montre] != null)) return montre
        val minimum = distances.filterNotNull().minOrNull()
        val possibles = places.indices.filter { i -> if (minimum == null) !places[i] else distances[i]?.let { it <= minimum + MARGE } == true }
        if (montre in possibles && (maintenant < fin || possibles.size == 1)) return montre
        val suivant = possibles.filter { it != montre }.minWithOrNull(compareBy({ derniers[it] }, { distances[it] ?: 0f }, { it }))
        // Le plus proche d'abord ; le tour de rôle ne sert qu'une fois le sujet affiché assez longtemps.
        val choisi = if (montre in possibles || minimum == null) suivant else possibles.minBy { distances[it]!! }
        return montrer(choisi ?: -1, maintenant + DUREE)
    }

    /** Le lecteur touche un point : il a plus de temps pour lire. */
    fun choisir(i: Int, maintenant: Long): Int {
        tenu = maintenant + 2 * DUREE
        return montrer(i, tenu)
    }

    /** Le lecteur déplace la carte : le sujet touché ne reste plus. */
    fun liberer() { tenu = 0 }

    private fun montrer(i: Int, jusqua: Long): Int {
        montre = i
        fin = jusqua
        if (i >= 0) derniers[i] = ++numero
        return i
    }

    companion object {
        /** En millisecondes. */
        const val DUREE = 6_000L
        /** En dp : à moins que cela d'écart, deux sujets sont aussi proches du centre. Évite de passer sans cesse de l'un à l'autre. */
        const val MARGE = 8f
    }
}
