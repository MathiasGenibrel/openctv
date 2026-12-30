package com.openctv.browser.core.security

import java.net.URI

/**
 * Seule lecture d'une adresse tapée par l'utilisateur, partagée par la barre d'adresse et la page de démarrage : ce que
 * l'une ouvre, l'autre l'accepte. Pure et locale.
 *
 * - `https://…` / `http://…` : adresse telle quelle, sans ses identifiants éventuels ;
 * - `arte.tv`, `arte.tv/replay`, `école.fr` : ouverte en `https` ;
 * - `localhost`, `localhost:8080`, IPv4 (`192.168.1.10:3000`), noms de réseau privé (`gitlab.tools.internal`,
 *   `.local`, `.lan`, `.home`, `.home.arpa`, `.localdomain`), IPv6 entre crochets (`[fd00::1]:8080`) : ouverte en
 *   `http` (pas de TLS en local) ;
 * - `admin:secret@nas.local` : adresse, sans ses identifiants ;
 * - tout le reste (`arte`, espaces, `nom@exemple.com`, autres schémas comme `javascript:` ou `file://`) : pas une adresse.
 *
 * Sert à lire une saisie, pas à décider de la sécurité d'une page : l'hôte d'une exception vient de [SiteHost], plus strict.
 */
object WebAddress {
    private val ExplicitScheme = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://")
    private val WebSchemes = setOf("http", "https")
    private const val MaxPort = 65535
    private const val SiteFilter = "site:"
    private val AuthorityEnd = charArrayOf('/', '\\', '?', '#')

    /**
     * Adresse complète [url] sans son `utilisateur:motdepasse@` éventuel, qui ne doit ni s'afficher ni rester sur la TV ; tout
     * le reste est conservé tel quel. Pour une adresse déjà ouverte ou stockée : une saisie passe par [fromInput].
     */
    fun withoutCredentials(url: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return url
        val start = schemeEnd + "://".length
        val end = url.indexOfAny(AuthorityEnd, start).takeIf { it >= 0 } ?: url.length
        return url.replaceRange(start, end, siteOf(url.substring(start, end)))
    }

    /** Adresse `http`/`https` désignée par [raw], sans identifiants ; `null` si ce n'en est pas une. */
    fun fromInput(raw: String): String? {
        val input = raw.trim()
        val hasWhitespace = input.any(Char::isWhitespace)
        if (hasWhitespace) return null

        val scheme = ExplicitScheme.find(input)
        if (scheme != null) return asExplicitWebAddress(input, scheme)

        val authority = authorityOf(input)
        val site = if (hasCredentials(authority)) siteOf(authority) else authority
        val host = hostOf(site) ?: return null
        val isLocal = isHttpByDefaultHost(host)
        val defaultScheme = if (isLocal) "http" else "https"
        return "$defaultScheme://$site${input.substring(authority.length)}"
    }

    private fun asExplicitWebAddress(input: String, scheme: MatchResult): String? {
        val isWebScheme = scheme.groupValues[1].lowercase() in WebSchemes
        if (!isWebScheme) return null
        val address = input.substring(scheme.range.last + 1)
        val authority = authorityOf(address)
        val site = siteOf(authority)
        val hasHost = hostOf(site, lenient = true) != null
        return if (hasHost) "${scheme.value}$site${address.substring(authority.length)}" else null
    }

    /**
     * Saisie qui n'est pas une adresse, mais dont une partie peut être un mot de passe : `http://admin:mot de passe@nas/`,
     * `http://admin:a/b@nas/` (le `/` coupe l'hôte), `admin:secret@nas`, `admin:a#b@nas`. Un `@` après un hôte lisible
     * (`https://youtube.com/@arte en direct`) n'annonce pas d'identifiants. Sans schéma, une saisie avec des espaces reste une
     * recherche : rien ne distingue `admin:mon code@nas` de `rendez-vous : nom@exemple.com`.
     */
    fun mayHoldCredentials(raw: String): Boolean {
        val input = raw.trim()
        val scheme = ExplicitScheme.find(input)
        if (scheme != null) {
            val address = input.substring(scheme.range.last + 1)
            val isHostReadable = hostOf(authorityOf(address), lenient = true) != null
            return '@' in address && !isHostReadable
        }
        val hasWhitespace = input.any(Char::isWhitespace)
        return !hasWhitespace && hasCredentials(input) && !isSiteSearch(input)
    }

    /** `site:youtube.com/@arte` : recherche limitée à un site, pas un utilisateur nommé `site`. */
    private fun isSiteSearch(input: String): Boolean {
        val isSiteFilter = input.startsWith(SiteFilter, ignoreCase = true)
        return isSiteFilter && hostOf(authorityOf(input.substring(SiteFilter.length))) != null
    }

    /** `utilisateur:motdepasse@…` tapé sans schéma ; ni une adresse e-mail (`nom@exemple.com`), ni `mailto:`, ni `from:@compte`. */
    private fun hasCredentials(input: String): Boolean {
        val credentials = input.substringBeforeLast('@', missingDelimiterValue = "")
        val user = credentials.substringBefore(':', missingDelimiterValue = "")
        val password = credentials.substringAfter(':', missingDelimiterValue = "")
        val isMailLink = user.equals("mailto", ignoreCase = true)
        return user.isNotEmpty() && password.isNotEmpty() && !isMailLink
    }

    /** L'hôte suit le **dernier** `@`, comme pour le moteur : `http://arte.tv@evil.example` ouvre et affiche `evil.example`. */
    private fun siteOf(authority: String): String = authority.substringAfterLast('@')

    private fun authorityOf(text: String): String = text.takeWhile { it != '/' && it != '?' && it != '#' }

    /** Hôte de `host[:port]` si l'autorité est valide (port compris), sinon `null`. */
    private fun hostOf(authority: String, lenient: Boolean = false): String? {
        val hasUserInfo = '@' in authority
        if (hasUserInfo) return null
        // Les `:` d'une IPv6 sont entre crochets : le port est cherché après.
        val separator = authority.indexOf(':', startIndex = authority.lastIndexOf(']') + 1)
        val host = if (separator >= 0) authority.substring(0, separator) else authority
        val port = if (separator >= 0) authority.substring(separator + 1) else null
        val isPortValid = port == null || isPort(port)
        if (!isPortValid) return null
        // Nom complet, avec son point final (`nas.lan.`) : le même hôte pour le moteur, gardé tel que tapé.
        val name = host.removeSuffix(".")
        val isAddress = isIpv4(name) || isIpv6(host)
        val isHostValid = name == "localhost" || isAddress || isDomain(name) || (lenient && isHostName(name))
        return host.takeIf { isHostValid }
    }

    private fun isPort(text: String): Boolean {
        val isNumeric = text.isNotEmpty() && text.all { it in '0'..'9' }
        return isNumeric && text.length <= 5 && text.toInt() in 1..MaxPort
    }

    private fun isIpv4(host: String): Boolean {
        val octets = host.split('.')
        val hasFourOctets = octets.size == 4
        return hasFourOctets && octets.all { octet ->
            val isNumeric = octet.isNotEmpty() && octet.length <= 3 && octet.all { it in '0'..'9' }
            isNumeric && octet.toInt() <= 255
        }
    }

    /** IPv6 entre crochets ; jamais avec une zone (`%eth0`), que ni le moteur ni `SiteHost` ne lisent. */
    private fun isIpv6(host: String): Boolean {
        val isBracketed = host.startsWith('[') && host.endsWith(']')
        val hasZone = '%' in host
        if (!isBracketed || hasZone) return false
        return runCatching { URI("http://$host").host }.getOrNull() == host
    }

    /** Nom de domaine : au moins deux libellés, extension alphabétique d'au moins 2 lettres. */
    private fun isDomain(host: String): Boolean {
        val labels = host.split('.')
        val hasExtension = labels.size >= 2
        if (!hasExtension || !labels.all(::isLabel)) return false
        val extension = labels.last()
        val isPunycode = extension.startsWith("xn--")
        val isAlphabetic = extension.length >= 2 && extension.all(Char::isLetter)
        return isAlphabetic || isPunycode
    }

    /** Hôte d'une adresse explicite (`http://intranet/`) : un seul libellé accepté. */
    private fun isHostName(host: String): Boolean = host.split('.').all(::isLabel)

    private fun isLabel(label: String): Boolean {
        val isNotEmpty = label.isNotEmpty()
        val hasValidEdges = !label.startsWith('-') && !label.endsWith('-')
        val hasValidChars = label.all { it.isLetterOrDigit() || it == '-' }
        return isNotEmpty && hasValidEdges && hasValidChars
    }
}
