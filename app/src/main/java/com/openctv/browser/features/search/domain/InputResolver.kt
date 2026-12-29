package com.openctv.browser.features.search.domain

import com.openctv.browser.core.security.isHttpByDefaultHost
import com.openctv.browser.features.settings.domain.SearchEngine
import java.net.URI

/**
 * Décide si la saisie est une adresse ou une recherche. Pur et local : rien n'est envoyé au réseau.
 *
 * - `https://…` / `http://…` : adresse telle quelle, sans ses identifiants éventuels ;
 * - `arte.tv`, `arte.tv/replay` : adresse, ouverte en `https` ;
 * - `localhost`, `localhost:8080`, IPv4 (`192.168.1.10:3000`), noms de réseau privé (`gitlab.tools.internal`,
 *   `.local`, `.lan`, `.home`, `.home.arpa`, `.localdomain`), IPv6 entre crochets (`[fd00::1]:8080`) : adresse,
 *   ouverte en `http` (pas de TLS en local) ;
 * - `admin:secret@nas.local` : adresse, sans ses identifiants ;
 * - saisie illisible qui peut contenir un mot de passe (`http://admin:a/b@nas/`) : [ResolvedInput.Invalid] ;
 * - tout le reste (mots, espaces, `nom@exemple.com`, autres schémas comme `javascript:` ou `file://`) : recherche.
 *
 * Des identifiants tapés ne quittent donc jamais la saisie : ni ouverts, ni affichés, ni cherchés, ni mémorisés.
 * Seuls `http`/`https` sont donc jamais produits.
 */
object InputResolver {
    private val ExplicitScheme = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://")
    private val Whitespace = Regex("\\s+")
    private val WebSchemes = setOf("http", "https")
    private const val MaxPort = 65535

    /** `null` si la saisie est vide. */
    fun resolve(raw: String, engine: SearchEngine): ResolvedInput? {
        val input = raw.trim()
        if (input.isEmpty()) return null
        val address = asAddress(input)
        if (address != null) return ResolvedInput.Url(address)
        if (mayHoldCredentials(input)) return ResolvedInput.Invalid
        val query = input.replace(Whitespace, " ")
        return ResolvedInput.Search(query, engine.searchUrl(query))
    }

    private fun asAddress(input: String): String? {
        val hasWhitespace = input.any(Char::isWhitespace)
        if (hasWhitespace) return null

        val scheme = ExplicitScheme.find(input)
        if (scheme != null) return asExplicitWebAddress(input, scheme)

        val authority = authorityOf(input)
        val site = if (hasCredentials(authority)) withoutCredentials(authority) else authority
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
        val site = withoutCredentials(authority)
        val hasHost = hostOf(site, lenient = true) != null
        return if (hasHost) "${scheme.value}$site${address.substring(authority.length)}" else null
    }

    /**
     * Saisie qui n'est pas une adresse, mais dont une partie peut être un mot de passe : `http://admin:mot de passe@nas/`,
     * `http://admin:a/b@nas/` (le `/` coupe l'hôte), `admin:secret@nas`. Un `@` après un hôte lisible
     * (`https://youtube.com/@arte en direct`) n'annonce pas d'identifiants.
     */
    private fun mayHoldCredentials(input: String): Boolean {
        val scheme = ExplicitScheme.find(input)
        if (scheme != null) {
            val address = input.substring(scheme.range.last + 1)
            val isHostReadable = hostOf(authorityOf(address), lenient = true) != null
            return '@' in address && !isHostReadable
        }
        val hasWhitespace = input.any(Char::isWhitespace)
        return !hasWhitespace && hasCredentials(authorityOf(input))
    }

    /** `utilisateur:motdepasse@…` tapé sans schéma ; ni une adresse e-mail (`nom@exemple.com`), ni `mailto:`, ni `from:@compte`. */
    private fun hasCredentials(authority: String): Boolean {
        val credentials = authority.substringBeforeLast('@', missingDelimiterValue = "")
        val user = credentials.substringBefore(':', missingDelimiterValue = "")
        val password = credentials.substringAfter(':', missingDelimiterValue = "")
        val isMailLink = user.equals("mailto", ignoreCase = true)
        return user.isNotEmpty() && password.isNotEmpty() && !isMailLink
    }

    /** L'hôte suit le **dernier** `@`, comme pour le moteur : `http://arte.tv@evil.example` ouvre et affiche `evil.example`. */
    private fun withoutCredentials(authority: String): String = authority.substringAfterLast('@')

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
        val isAddress = isIpv4(host) || isIpv6(host)
        val isHostValid = host == "localhost" || isAddress || isDomain(host) || (lenient && isHostName(host))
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
