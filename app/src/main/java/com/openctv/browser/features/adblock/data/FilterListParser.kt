package com.openctv.browser.features.adblock.data

import com.openctv.browser.features.adblock.domain.CompiledFilters
import com.openctv.browser.features.adblock.domain.HostUtils
import com.openctv.browser.features.adblock.domain.NetworkRule
import java.util.Locale

/**
 * Parse une liste au format EasyList / Adblock Plus, orientée filtrage réseau.
 *
 * Supporté : `||domaine^` (et `||domaine`), exceptions `@@||domaine^`, options
 * `third-party`/`3p`, `~third-party`/`~3p`, `domain=a.com|~b.com`, `important`, `popup` (règle à part, cf.
 * [NetworkRule.isPopup] ; `document,popup` compris).
 *
 * Ignoré (sans erreur) : commentaires (`!`, en-tête `[Adblock`), règles cosmétiques
 * (`##`, `#@#`, `#?#`, `#$#`), règles à chemin (`||d.com/path`), motifs génériques ou regex,
 * règles avec une autre option (types de ressource, `csp`, `redirect`…) : les appliquer au
 * domaine entier bloquerait trop. Toute ligne invalide est ignorée.
 */
object FilterListParser {

    private val cosmeticMarkers = listOf("##", "#@#", "#?#", "#$#", "#@?#", "#@$#")
    private val acceptedFlagOptions = setOf("important")

    fun parse(content: String): CompiledFilters = parse(content.lineSequence())

    fun parse(lines: Sequence<String>): CompiledFilters =
        CompiledFilters.of(lines.mapNotNull { parseLine(it) }.asIterable())

    fun parseLine(raw: String): NetworkRule? = try {
        parseRule(raw.trim())
    } catch (_: RuntimeException) {
        null
    }

    /** `true` si la ligne a la forme `||…` ou `@@||…` : la seule que ce parseur garde. */
    fun isDomainRule(raw: String): Boolean = raw.trim().let { it.startsWith("||") || it.startsWith("@@||") }

    private fun parseRule(line: String): NetworkRule? {
        // Préfixe d'abord : la plupart des lignes écartées (commentaires compris) le sont sans allocation ni recherche.
        val isException = line.startsWith("@@")
        val patternStart = if (isException) 4 else 2
        if (!line.startsWith("||", startIndex = patternStart - 2)) return null
        val isCosmetic = '#' in line && cosmeticMarkers.any { it in line }
        if (isCosmetic) return null

        val optionsIndex = line.lastIndexOf('$')
        val patternEnd = if (optionsIndex >= 0) optionsIndex else line.length
        val optionsText = if (optionsIndex >= 0) line.substring(optionsIndex + 1) else ""

        val domain = extractDomain(line, patternStart, patternEnd) ?: return null
        val options = parseOptions(optionsText) ?: return null
        return NetworkRule(
            domain = domain,
            isException = isException,
            thirdPartyOnly = options.thirdPartyOnly,
            firstPartyOnly = options.firstPartyOnly,
            includePageDomains = options.include,
            excludePageDomains = options.exclude,
            isPopup = options.isPopup,
        )
    }

    /** Le motif doit être `domaine` ou `domaine^` : pas de chemin, de joker ni de port. */
    private fun extractDomain(line: String, start: Int, end: Int): String? {
        val hasSeparator = end > start && line[end - 1] == '^'
        val domain = line.substring(start, if (hasSeparator) end - 1 else end).lowercase(Locale.ROOT)
        return domain.takeIf(HostUtils::isPlainDomain)
    }

    private class Options(
        val thirdPartyOnly: Boolean = false,
        val firstPartyOnly: Boolean = false,
        val include: Set<String> = emptySet(),
        val exclude: Set<String> = emptySet(),
        val isPopup: Boolean = false,
    )

    private val noOptions = Options()

    /** `null` si une option non supportée rend la règle inapplicable telle quelle. */
    private fun parseOptions(text: String): Options? {
        if (text.isEmpty()) return noOptions
        var thirdPartyOnly = false
        var firstPartyOnly = false
        var isPopup = false
        var isDocument = false
        // Créés au premier domaine seulement : presque aucune règle à option n'en a.
        var include: MutableSet<String>? = null
        var exclude: MutableSet<String>? = null
        for (option in text.split(',')) {
            val name = option.trim().lowercase(Locale.ROOT)
            when {
                name == "third-party" || name == "3p" -> thirdPartyOnly = true
                name == "~third-party" || name == "~3p" -> firstPartyOnly = true
                name == "popup" -> isPopup = true
                name == "document" -> isDocument = true
                name in acceptedFlagOptions -> Unit
                name.startsWith("domain=") -> {
                    for (entry in name.removePrefix("domain=").split('|')) {
                        if (entry.isEmpty()) return null
                        if (entry.startsWith("~")) {
                            exclude = (exclude ?: LinkedHashSet()).apply { add(entry.substring(1)) }
                        } else {
                            include = (include ?: LinkedHashSet()).apply { add(entry) }
                        }
                    }
                }
                else -> return null
            }
        }
        // `document` seul vise toute page, même demandée par l'utilisateur : non supporté.
        if (isDocument && !isPopup) return null
        return Options(thirdPartyOnly, firstPartyOnly, include.orEmpty(), exclude.orEmpty(), isPopup)
    }
}
