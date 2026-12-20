package me.rerere.rikkahub.data.vault

import java.net.URI
import java.net.URLDecoder
import java.util.UUID

internal class VaultForm(
    private val client: String,
    private val redirect: String,
    private val scope: String,
    private val resource: String,
    private val state: String,
    private val challenge: String,
    private val target: UUID?,
) {
    init {
        require(scope in setOf("read", "delete", "organize", "archive", "list"))
        require((target != null) == (scope in setOf("read", "delete", "organize")))
        require(state.isNotBlank() && challenge.isNotBlank() && client.isNotBlank())
    }

    fun fields(approved: Boolean, secret: String): Map<String, String> = buildMap {
        require(!approved || secret.isNotBlank())
        put("response_type", "code")
        put("client_id", client)
        put("redirect_uri", redirect)
        put("scope", scope)
        put("resource", resource)
        put("state", state)
        put("code_challenge", challenge)
        put("code_challenge_method", "S256")
        target?.let { put("entry_tag", it.toString()) }
        put("vault_token", if (approved) secret else "")
        put("decision", if (approved) "approve" else "deny")
    }

    // Native consent is a direct app-to-server exchange. Validate the returned binding
    // without routing the authorization code through a loopback URL.
    fun nativeAuthorizationCode(
        returnedState: String,
        returnedIssuer: String,
        code: String,
        issuer: String,
    ): String {
        require(returnedState == state)
        require(returnedIssuer == issuer)
        return code.also {
            require(it.isNotBlank() && it.none { ch -> ch.isWhitespace() || ch.isISOControl() })
        }
    }

    // Kept for compatibility tests around URL-bound OAuth callbacks.
    fun authorizationCode(status: Int, locations: List<String>, issuer: String): String {
        require(status == 303)
        return code(locations.single(), issuer)
    }

    fun code(location: String, issuer: String? = null): String {
        require(location.substringBefore('?') == redirect && '#' !in location)
        val pairs = requireNotNull(URI(location).rawQuery).split('&').map {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to
                URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
        }
        require(pairs.none { it.first == "error" })
        if (issuer != null && pairs.any { it.first == "iss" }) {
            require(pairs.single { it.first == "iss" }.second == issuer)
        }
        require(pairs.single { it.first == "state" }.second == state)
        return pairs.single { it.first == "code" }.second.also { require(it.isNotBlank() && it.none { ch -> ch.isWhitespace() || ch.isISOControl() }) }
    }

    fun accepts(granted: String?): Boolean = target?.toString() == granted
}
