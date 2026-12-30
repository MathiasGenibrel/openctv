package com.openctv.browser.core.security

import java.security.MessageDigest

/**
 * Exception de sécurité choisie par l'utilisateur pour un site : seule manière, avec l'avertissement ou la question qui la
 * précède, d'afficher une page HTTP, de continuer malgré un certificat invalide ou de lire une vidéo protégée.
 * - [Http] : cet hôte peut être affiché en HTTP ;
 * - [Certificate] : cet hôte peut être affiché avec CE certificat (empreinte SHA-256). Un autre certificat pour
 *   le même hôte ne la satisfait pas : l'avertissement revient ;
 * - [ProtectedMedia] : ce site peut lire des vidéos protégées (DRM), donc recevoir l'identifiant lié à la TV.
 *
 * L'exception porte sur l'hôte exact (cf. [SiteHost]) : `www.nas.maison` et `nas.maison` sont deux sites.
 */
sealed interface SiteException {
    val host: String

    data class Http(override val host: String) : SiteException

    data class Certificate(override val host: String, val fingerprint: String) : SiteException

    /** [host] : hôte de l'origine qui demande, suivi de son port s'il n'est pas celui du HTTPS (`tv.example:8443`). */
    data class ProtectedMedia(override val host: String) : SiteException {
        companion object {
            private const val HTTPS = "https://"
            private const val HTTPS_PORT = "443"

            /**
             * Exception de l'origine [origin] (`https://hôte[:port]`, telle que la donne le moteur). `null` pour tout le reste
             * (HTTP, cadre isolé sans origine, hôte ambigu, adresse complète) : rien à autoriser.
             */
            fun of(origin: String?): ProtectedMedia? {
                val candidate = origin.orEmpty().trim()
                if (!candidate.startsWith(HTTPS, ignoreCase = true)) return null
                val authority = candidate.substring(HTTPS.length).removeSuffix("/")
                val isOriginOnly = authority.none { it in "/\\?#@" }
                val host = SiteHost.of(candidate).takeIf { isOriginOnly } ?: return null
                val port = authority.substringAfterLast(']').substringAfter(':', missingDelimiterValue = "")
                val isDefaultPort = port.isEmpty() || port == HTTPS_PORT
                return ProtectedMedia(if (isDefaultPort) host else "$host:$port")
            }
        }
    }
}

/** Forme stockée d'une exception (`http|hôte`, `cert|hôte|empreinte`, `drm|hôte[:port]`) ; une entrée illisible est ignorée. */
object SiteExceptionCodec {
    private const val SEPARATOR = '|'

    fun encode(exception: SiteException): String = when (exception) {
        is SiteException.Http -> "http$SEPARATOR${exception.host}"
        is SiteException.Certificate -> "cert$SEPARATOR${exception.host}$SEPARATOR${exception.fingerprint}"
        is SiteException.ProtectedMedia -> "drm$SEPARATOR${exception.host}"
    }

    fun decode(stored: String): SiteException? {
        val parts = stored.split(SEPARATOR)
        val host = parts.getOrNull(1)?.takeIf { it.isNotEmpty() }
        return when {
            host == null -> null
            parts[0] == "http" && parts.size == 2 -> SiteException.Http(host)
            parts[0] == "cert" && parts.size == 3 && parts[2].isNotEmpty() -> SiteException.Certificate(host, parts[2])
            parts[0] == "drm" && parts.size == 2 -> SiteException.ProtectedMedia(host)
            else -> null
        }
    }
}

/** Empreinte SHA-256 d'un certificat : hexadécimal minuscule, sans séparateur (forme stockée et comparée). */
object CertificateFingerprint {
    fun sha256(encodedCertificate: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(encodedCertificate).joinToString("") { "%02x".format(it) }

    /** Début lisible d'une empreinte pour l'affichage : `ab:cd:ef:01:23:45:67:89…`. */
    fun abbreviated(fingerprint: String, bytes: Int = AbbreviatedBytes): String {
        val shown = fingerprint.chunked(2).take(bytes).joinToString(":")
        val isTruncated = fingerprint.length > bytes * 2
        return if (isTruncated) "$shown…" else shown
    }

    private const val AbbreviatedBytes = 8
}
