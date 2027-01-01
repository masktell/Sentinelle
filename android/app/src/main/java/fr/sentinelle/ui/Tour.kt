package fr.sentinelle.ui

/** Quel endroit le globe montre : le plus proche du centre de l'écran. `nombre` : d'endroits ; `depart` : celui déjà affiché, −1 pour aucun. */
internal class Tour(nombre: Int, depart: Int = -1) {
    private val places = 0 until nombre
    /** −1 : aucun. */
    var montre = depart
        private set
    private val derniers = IntArray(nombre)
    private var numero = 0
    private var fin = if (depart < 0) 0L else DUREE

    /** Jusque-là, l'endroit touché reste, même loin du centre. */
    private var tenu = fin

    init { if (depart in places) derniers[depart] = ++numero }

    /**
     * À appeler souvent. `distance` : du centre de l'écran à l'endroit, en dp ; rien s'il est hors de vue.
     * Deux endroits aussi proches du centre passent à tour de rôle.
     */
    fun centrer(maintenant: Long, distance: (Int) -> Float?): Int {
        val distances = places.map(distance)
        if (tient(maintenant) && distances.getOrNull(montre) != null) return montre
        val minimum = distances.filterNotNull().minOrNull() ?: return montrer(-1, maintenant)
        val possibles = places.filter { i -> distances[i]?.let { it <= minimum + MARGE } == true }
        if (montre in possibles && (maintenant < fin || possibles.size == 1)) return montre
        // Le plus proche d'abord ; le tour de rôle ne sert qu'une fois l'endroit affiché assez longtemps.
        val choisi = if (montre in possibles) possibles.filter { it != montre }.minWith(compareBy({ derniers[it] }, { distances[it] })) else possibles.minBy { distances[it]!! }
        return montrer(choisi, maintenant + DUREE)
    }

    /** Le lecteur touche un point : il a plus de temps pour lire. */
    fun choisir(i: Int, maintenant: Long): Int {
        tenir(maintenant)
        return montrer(i, tenu)
    }

    /** Le lecteur touche la pop-up : elle reste. */
    fun tenir(maintenant: Long) { tenu = maintenant + 2 * DUREE }

    fun tient(maintenant: Long) = maintenant < tenu

    /** Le lecteur déplace le globe : l'endroit touché ne reste plus. */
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
        /** En dp : à moins que cela d'écart, deux endroits sont aussi proches du centre. Évite de passer sans cesse de l'un à l'autre. */
        const val MARGE = 8f
    }
}
