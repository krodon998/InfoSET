package me.rerere.rikkahub.data.vault

import me.rerere.rikkahub.data.ai.prompts.privateOrganization

import me.rerere.rikkahub.data.ai.prompts.TaskPrompt

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.repository.*

internal interface VaultMetadataGrant {
    val ref: PrivateVaultRef
    val expiresAt: Long
    suspend fun inspect(): JsonObject
    suspend fun revise(version: String, patch: JsonObject)
    suspend fun rollback(version: String) {
        throw UnsupportedOperationException("Vault metadata rollback is unavailable")
    }
}

internal enum class VaultMetadataChange(val fields: Set<String>) {
    TITLE(setOf("title")), CATEGORY(setOf("category")), BOTH(setOf("title", "category")),
    CLEAR_TITLE(emptySet()), ROLLBACK(emptySet())
}

internal class VaultOrganization(val lease: VaultActorLease, val grant: VaultMetadataGrant)

internal object VaultOrganizer {
    val current = MutableStateFlow<VaultOrganization?>(null)

    suspend fun organize(home: DaddyHomeRepository, brain: VaultBrain, change: VaultMetadataChange, useBody: Boolean): String {
        val session = current.value
        val reader = if (useBody) VaultActorSession.reading.value else null
        suspend fun allowed(): Boolean {
            if (session == null || current.value !== session || session.lease.binding != brain.binding ||
                !session.lease.active(home) || session.grant.expiresAt <= System.currentTimeMillis()) return false
            if (!useBody) return true
            return reader != null && reader.binding == brain.binding && VaultActorSession.reading.value === reader &&
                reader.read?.ref == session.grant.ref && reader.active(home)
        }
        var success = false
        try {
            check(allowed())
            val grant = checkNotNull(session).grant
            val snapshot = grant.inspect()
            val version = snapshot.getValue("version").jsonPrimitive.content
            if (change == VaultMetadataChange.ROLLBACK) {
                check(allowed())
                grant.rollback(version)
                check(allowed())
                success = true
                return "已整理"
            }
            val patch = if (change == VaultMetadataChange.CLEAR_TITLE) {
                buildJsonObject { put("clear_title", true) }
            } else {
                check(allowed())
                val input = buildJsonObject {
                    put("title", snapshot.getValue("title"))
                    put("category", snapshot.getValue("category"))
                    if (useBody) {
                        val record = checkNotNull(reader?.read).read(grant.ref)
                        check(record.ref == grant.ref)
                        put("record", record.plaintext)
                    }
                }
                check(allowed())
                val output = brain.run(brain.instruction(TaskPrompt.PRIVATE_ORGANIZE,
                    privateOrganization).replace("{{fields}}", change.fields.joinToString()), input.toString())
                val fields = Json.parseToJsonElement(output).jsonObject
                require(fields.keys == change.fields)
                for ((key, element) in fields) {
                    val value = element.jsonPrimitive
                    require(value.isString && value.content.isNotBlank() && value.content.length <= (if (key == "title") 200 else 64))
                    require(value.content.none { it.isISOControl() } && (key != "category" || value.content.none { it == '/' || it == '\\' }))
                }
                fields
            }
            check(allowed())
            grant.revise(version, patch)
            success = true
            return "已整理"
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return "私密操作暂不可用"
        } finally {
            val result = if (success) ActivityResult.SUCCEEDED else ActivityResult.FAILED
            home.recordAudit("PRIVATE_VAULT_ORGANIZE", DaddyCapability.PRIVATE_VAULT_ORGANIZE,
                result = result.name, executionSource = "VAULT_ACTOR")
            if (home.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)) {
                home.recordInstantActivity(ActivityCategory.WORK, "整理私密记录", executionSource = "VAULT_ACTOR", result = result)
            }
        }
    }
}
