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

    // Never follow a Location with the POST body. Only the registered local
    // endpoint may receive the code, once, and only for the pending state.
    fun code(location: String): String {
        require(location.substringBefore('?') == redirect && '#' !in location)
        val pairs = URI(location).rawQuery.split('&').map {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to
                URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
        }
        require(pairs.none { it.first == "error" })
        require(pairs.single { it.first == "state" }.second == state)
        return pairs.single { it.first == "code" }.second.also { require(it.isNotBlank()) }
    }

    fun accepts(granted: String?): Boolean = target == null || target.toString() == granted
}
