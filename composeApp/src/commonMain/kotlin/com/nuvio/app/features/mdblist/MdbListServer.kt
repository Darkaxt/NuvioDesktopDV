package com.nuvio.app.features.mdblist

import com.nuvio.app.features.profiles.ProfilePinCrypto
import io.ktor.http.Url

/**
 * The user's own scores server: one address and one key per profile, kept on this device only
 * (docs/POSTER_SCORES_SPEC.md, "The scores server"). Neither may appear in logs or error texts.
 */
class MdbListServer private constructor(internal val address: String, internal val key: String) {
    override fun equals(other: Any?): Boolean =
        other is MdbListServer && other.address == address && other.key == key

    override fun hashCode(): Int = 31 * address.hashCode() + key.hashCode()

    override fun toString(): String = "MdbListServer()"

    companion object {
        /** Null unless both are there and usable. */
        internal fun of(address: String, key: String): MdbListServer? {
            val normalized = normalizeAddress(address) ?: return null
            // Anything else cannot stand in a header.
            val trimmed = key.trim().takeIf { it.isNotEmpty() && it.all { char -> char in '!'..'~' } } ?: return null
            return MdbListServer(normalized, trimmed)
        }

        /** The address as it is asked, or null when it is not an https address. */
        internal fun normalizeAddress(address: String): String? {
            val trimmed = address.trim()
            val full = if ("://" in trimmed) trimmed else "https://$trimmed"
            if (!addressPattern.matches(full)) return null
            val url = runCatching { Url(full) }.getOrNull()?.takeIf { it.host.isNotBlank() } ?: return null
            val port = if (url.port == HTTPS_PORT) "" else ":${url.port}"
            return "https://${url.host.lowercase()}$port${url.encodedPath.trimEnd('/')}"
        }

        // No user or password, question mark or fragment: only a host, a port and a path.
        private val addressPattern =
            Regex("""https://[^\s/?#@\\:]+(:[0-9]{1,5})?(/[^\s?#@\\]*)?""", RegexOption.IGNORE_CASE)
        private const val HTTPS_PORT = 443
    }
}

/** Who may be asked for scores: the server first, then MDBList with [credential]; one of them is there. */
internal data class MdbListScoresAccess(
    val server: MdbListServer? = null,
    val credential: MdbListRatingsCredential? = null,
)

/**
 * The name the scores are kept under on the device: they belong to the server and account that gave them.
 * [accounts] names an MDBList account, best first.
 */
internal fun MdbListScoresAccess.accountName(accounts: (MdbListRatingsCredential) -> List<String>): String? {
    val account = credential?.let(accounts)?.firstOrNull()
    if (server == null) return account
    return ProfilePinCrypto.sha256Hex("server:${server.address}\n${server.key}\n${account.orEmpty()}")
}

/** The one decision for every place that shows scores; null means that nobody may be asked. */
internal fun MdbListSettings.scoresAccess(): MdbListScoresAccess? =
    if (isActive) MdbListScoresAccess(server, credential) else null
