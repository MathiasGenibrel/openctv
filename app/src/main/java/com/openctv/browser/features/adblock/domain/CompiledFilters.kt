package com.openctv.browser.features.adblock.domain

/**
 * Structure immuable précompilée : domaine de règle -> règles. Construite hors du chemin de
 * navigation, partagée sans verrou entre threads.
 */
class CompiledFilters private constructor(private val rulesByDomain: Map<String, List<NetworkRule>>) {

    val isEmpty: Boolean get() = rulesByDomain.isEmpty()
    val size: Int get() = rulesByDomain.values.sumOf { it.size }

    fun rulesFor(domain: String): List<NetworkRule>? = rulesByDomain[domain]

    companion object {
        val EMPTY = CompiledFilters(emptyMap())

        fun of(rules: Iterable<NetworkRule>): CompiledFilters {
            val byDomain = HashMap<String, List<NetworkRule>>()
            for (rule in rules) {
                val known = byDomain[rule.domain]
                // Presque tous les domaines n'ont qu'une règle : liste d'un élément, sans la capacité de réserve d'une
                // ArrayList (`groupBy` en garde une par domaine, 4,4 Mo de tas pour EasyList).
                byDomain[rule.domain] = if (known == null) listOf(rule) else known + rule
            }
            return if (byDomain.isEmpty()) EMPTY else CompiledFilters(byDomain)
        }
    }
}
