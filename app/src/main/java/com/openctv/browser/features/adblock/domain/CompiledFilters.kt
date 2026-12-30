package com.openctv.browser.features.adblock.domain

/**
 * Structure immuable précompilée : domaine de règle -> règles. Construite hors du chemin de
 * navigation, partagée sans verrou entre threads. Les règles de pop-up ont leur propre index : celles des requêtes,
 * appliquées à une page, bloqueraient des liens voulus.
 */
class CompiledFilters private constructor(
    private val rulesByDomain: Map<String, List<NetworkRule>>,
    private val popupRulesByDomain: Map<String, List<NetworkRule>>,
) {

    val isEmpty: Boolean get() = rulesByDomain.isEmpty() && popupRulesByDomain.isEmpty()
    val size: Int get() = rulesByDomain.values.sumOf { it.size }

    fun rulesFor(domain: String): List<NetworkRule>? = rulesByDomain[domain]

    fun popupRulesFor(domain: String): List<NetworkRule>? = popupRulesByDomain[domain]

    companion object {
        val EMPTY = CompiledFilters(emptyMap(), emptyMap())

        fun of(rules: Iterable<NetworkRule>): CompiledFilters {
            val requests = HashMap<String, List<NetworkRule>>()
            val popups = HashMap<String, List<NetworkRule>>()
            for (rule in rules) {
                val byDomain = if (rule.isPopup) popups else requests
                // Presque tous les domaines n'ont qu'une règle : liste d'un élément, sans la capacité de réserve d'une
                // ArrayList (`groupBy` en garde une par domaine, 4,4 Mo de tas pour EasyList).
                val known = byDomain.put(rule.domain, listOf(rule))
                if (known != null) byDomain[rule.domain] = known + rule
            }
            return if (requests.isEmpty() && popups.isEmpty()) EMPTY else CompiledFilters(requests, popups)
        }
    }
}
