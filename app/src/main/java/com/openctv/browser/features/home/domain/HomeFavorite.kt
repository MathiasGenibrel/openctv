package com.openctv.browser.features.home.domain

import com.openctv.browser.features.bookmarks.domain.Bookmark
import com.openctv.browser.features.bookmarks.domain.BookmarkUrl

/** Favori tel qu'affiché sur l'accueil : monogramme, nom et seconde ligne. [index] fixe forme et couleur du monogramme. */
data class HomeFavorite(
    val url: String,
    val name: String,
    /** Domaine, ou page du site (`/@arte`) quand le domaine ne suffirait pas à reconnaître le favori. */
    val detail: String,
    val monogram: String,
    val index: Int,
)

/**
 * Deux favoris du même site se distinguent par leur page : un long titre est coupé, et les anciens favoris n'ont que le
 * domaine pour nom.
 */
fun List<Bookmark>.toHomeFavorites(): List<HomeFavorite> {
    val domains = map { BookmarkUrl.siteName(it.url) }
    val favoritesByDomain = domains.groupingBy { it }.eachCount()
    return mapIndexed { index, bookmark ->
        val domain = domains[index]
        val name = bookmark.title.ifBlank { domain }
        val isNamedAfterSite = name.equals(domain, ignoreCase = true)
        val isOnlyOneOfSite = favoritesByDomain[domain] == 1
        val isDomainEnough = !isNamedAfterSite && isOnlyOneOfSite
        val detail = if (isDomainEnough) domain else BookmarkUrl.pageOf(bookmark.url).ifEmpty { domain }
        val monogram = name.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"
        HomeFavorite(url = bookmark.url, name = name, detail = detail, monogram = monogram, index = index)
    }
}
