package com.openctv.browser.features.bookmarks.domain

import java.net.URI
import java.net.URLDecoder

/** Comparaison et nom des adresses de favoris. Un favori garde l'adresse exacte de sa page, hors [withoutCredentials]. */
object BookmarkUrl {
    private val AuthorityEnd = charArrayOf('/', '\\', '?', '#')

    /** [url] sans son `utilisateur:motdepasse@` éventuel, qui ne doit pas rester sur la TV ; tout le reste est conservé tel quel. */
    fun withoutCredentials(url: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return url
        val start = schemeEnd + "://".length
        val end = url.indexOfAny(AuthorityEnd, start).takeIf { it >= 0 } ?: url.length
        // Le dernier `@` avant le chemin, comme pour le moteur : le mot de passe peut en contenir un.
        val authority = url.substring(start, end)
        return url.replaceRange(start, end, authority.substringAfterLast('@'))
    }

    /**
     * Deux écritures de la même page donnent la même adresse :
     * - espaces autour retirés, schéma et hôte en minuscules ;
     * - fragment (`#...`) retiré ;
     * - `/` final retiré (`https://arte.tv/` == `https://arte.tv`) ;
     * - chemin, requête et port conservés tels quels.
     * Une chaîne qui n'est pas une URL valide est seulement nettoyée (trim).
     */
    fun normalize(raw: String): String {
        val trimmed = raw.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if (scheme == null || host == null) return trimmed

        val port = if (uri.port == -1) "" else ":${uri.port}"
        val path = (uri.rawPath ?: "").trimEnd('/')
        val query = uri.rawQuery?.let { "?$it" } ?: ""
        return "$scheme://$host$port$path$query"
    }

    /**
     * Clé de comparaison d'un site : [normalize] sans le schéma ni le `www.` initial. Une redirection
     * `wikipedia.org` -> `https://www.wikipedia.org` ou `http` -> `https` désigne le même favori. Le fragment n'y compte que
     * s'il est la route d'une application (`#/films`, `#!/films`) : c'est alors une autre page.
     */
    fun key(raw: String): String {
        val normalized = normalize(withoutCredentials(raw).substringBefore('#'))
        val withoutScheme = normalized.substringAfter("://", missingDelimiterValue = normalized)
        return withoutScheme.removePrefix("www.") + routeOf(raw)
    }

    /** Route portée par le fragment, sans `/` final ; vide pour une ancre (`#top`) ou l'entrée de l'application (`#/`). */
    private fun routeOf(raw: String): String {
        val fragment = raw.trim().substringAfter('#', missingDelimiterValue = "").trimEnd('/')
        val isRoute = fragment.startsWith("/") || fragment.startsWith("!")
        val isAppEntry = fragment == "!"
        return if (isRoute && !isAppEntry) "#$fragment" else ""
    }

    /** Nom d'un favori : [pageTitle], ou [siteName] si la page n'en a pas (le moteur donne alors son adresse pour titre). */
    fun titleOf(url: String, pageTitle: String): String {
        val title = pageTitle.trim()
        val isAddress = key(readable(title)) == key(readable(url))
        return if (title.isEmpty() || isAddress) siteName(url) else title
    }

    /**
     * Adresse complète et lisible : le moteur titre `nas.maison/mes films/` la page `http://nas.maison/mes%20films/`. Sans
     * schéma, [normalize] n'y lirait pas une adresse et garderait son `/` final.
     */
    private fun readable(address: String): String {
        val hasScheme = address.startsWith("http://", ignoreCase = true) || address.startsWith("https://", ignoreCase = true)
        val complete = if (hasScheme) address else "http://$address"
        return runCatching { URLDecoder.decode(complete, "UTF-8") }.getOrDefault(complete)
    }

    /** Ce qui suit le nom du site : port, chemin, requête, route (`/@arte`) ; vide pour sa page d'accueil. */
    fun pageOf(url: String): String = key(url).removePrefix(siteName(url)).trimEnd('/')

    /**
     * Nom lisible du site : hôte en minuscules sans `www.` ni port ni identifiants (`https://www.arte.tv/fr` -> `arte.tv`),
     * ou la saisie brute si aucun hôte n'est lisible. Titre par défaut d'un favori et libellé du navigateur.
     */
    fun siteName(url: String): String {
        val withoutScheme = url.trim().substringAfter("://")
        val authority = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostAndPort = authority.substringAfterLast('@').lowercase()
        val isIpv6 = hostAndPort.startsWith("[") && ']' in hostAndPort
        val host = if (isIpv6) hostAndPort.substringBefore(']') + "]" else hostAndPort.substringBefore(':').removePrefix("www.")
        return host.ifEmpty { url }
    }
}
