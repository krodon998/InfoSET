package me.rerere.rikkahub.data.vault

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import me.rerere.oauth.OAuthHttpClient
import me.rerere.oauth.OAuthLoopbackCallbackServer
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes

// Native consent, ephemeral per-scope grants.
internal object AireVaultGateway {
    private const val BASE = "https://dqlwhpuiyuabghyzkvoz.supabase.co/functions/v1/aire-private-vault/native"
    private const val CONSENT = "https://aire-private-vault-personal-20261028.icika.chatgpt.site/oauth/authorize"
    private const val READ = "$BASE/read"
    private const val ARCHIVE = "$BASE/archive"
    private const val DELETE = "$BASE/delete"
    private const val LIST = "$BASE/list"
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(25, TimeUnit.SECONDS).build()
    private val oauth = OAuthHttpClient(http)
    private val callback =
        OAuthLoopbackCallbackServer(port = 52135, callbackPath = "/infoset/vault", redirectHost = "127.0.0.1", showVaultReturn = true)

    // No credential or decrypted record is restored by backups or persisted to disk.
    private class Grant(
        override val ref: PrivateVaultRef,
        override val expiresAt: Long,
        private val bearer: String
    ) : VaultReadingGrant {
        override suspend fun read(ref: PrivateVaultRef): PrivateVaultEntry {
            check(ref == this.ref && System.currentTimeMillis() < expiresAt)
            val body = buildJsonObject { put("id", ref.id.toString()) }
            val request = Request.Builder().url(READ).header("Authorization", "Bearer $bearer")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            val result = requestJson(request)
            check(System.currentTimeMillis() < expiresAt && result.string("id") == ref.id.toString())
            return PrivateVaultEntry(
                ref,
                result.string("version"),
                result.string("plaintext"),
                result["title"]?.jsonPrimitive?.contentOrNull,
                result["category"]?.jsonPrimitive?.contentOrNull
            )
        }
    }

    private val current = kotlinx.coroutines.flow.MutableStateFlow<VaultReadingGrant?>(null)
    val grants: kotlinx.coroutines.flow.StateFlow<VaultReadingGrant?> get() = current

    fun forget() {
        current.value = null
    }

    data class MetadataEntry(
        val ref: PrivateVaultRef,
        val sourceTag: String,
        val title: String?,
        val category: String?,
    )

    class ListGrant internal constructor(
        val expiresAt: Long,
        private val bearer: String,
    ) {
        suspend fun list(limit: Int = 100): List<MetadataEntry> {
            check(System.currentTimeMillis() < expiresAt)
            val body = buildJsonObject { put("limit", limit.coerceIn(1, 100)) }
            val request = Request.Builder().url(LIST).header("Authorization", "Bearer $bearer")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            val result = requestJson(request)
            check(System.currentTimeMillis() < expiresAt)
            return result.getValue("entries").jsonArray.map { row ->
                val obj = row.jsonObject
                MetadataEntry(
                    ref = PrivateVaultRef(UUID.fromString(obj.getValue("id").jsonPrimitive.content)),
                    sourceTag = obj.getValue("source_tag").jsonPrimitive.content,
                    title = obj["title"]?.jsonPrimitive?.contentOrNull,
                    category = obj["category"]?.jsonPrimitive?.contentOrNull,
                )
            }
        }
    }

    class DeleteGrant internal constructor(
        val ref: PrivateVaultRef,
        val expiresAt: Long,
        private val bearer: String,
    ) {
        suspend fun delete(allowed: suspend () -> Boolean): Boolean {
            check(allowed() && System.currentTimeMillis() < expiresAt)
            val body = buildJsonObject { put("id", ref.id.toString()) }
            val request = Request.Builder().url(DELETE).header("Authorization", "Bearer $bearer")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            val result = requestJson(request)
            check(allowed() && System.currentTimeMillis() < expiresAt)
            return result["ok"]?.jsonPrimitive?.content == "true" &&
                result["id"]?.jsonPrimitive?.content == ref.id.toString()
        }
    }

    class AppendGrant internal constructor(val expiresAt: Long, private val bearer: String) {
        suspend fun append(
            kind: VaultRecordKind,
            requestId: UUID,
            text: String,
            allowed: suspend () -> Boolean
        ): PrivateVaultRef {
            check(allowed() && System.currentTimeMillis() < expiresAt)
            val key = requestJson(Request.Builder().url(BASE.substringBeforeLast("/") + "?action=public-key").build())
            val tag = "AIRE-" + kind.prefix + "-" + requestId
            val body = buildJsonObject {
                put("source_tag", tag)
                put("cipher_envelope", sealVaultText(tag, text, key))
            }
            val request = Request.Builder().url(ARCHIVE).header("Authorization", "Bearer $bearer")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            check(allowed() && System.currentTimeMillis() < expiresAt)
            val result = requestJson(request)
            return PrivateVaultRef(UUID.fromString(result.string("id")))
        }
    }

    suspend fun authorize(context: Context, entryHint: PrivateVaultRef? = null): VaultReadingGrant {
        val token = authorizeScope(context, "read", READ, entryHint ?: chooseRecord(context))
        return Grant(
            PrivateVaultRef(UUID.fromString(token.string("entry_id"))),
            expiry(token),
            token.string("access_token")
        ).also { current.value = it }
    }

    suspend fun authorizeAppend(context: Context): AppendGrant {
        val token = authorizeScope(context, "archive", ARCHIVE)
        return AppendGrant(expiry(token), token.string("access_token"))
    }

    suspend fun authorizeList(context: Context): ListGrant {
        val token = authorizeScope(context, "list", LIST)
        return ListGrant(expiry(token), token.string("access_token"))
    }

    suspend fun authorizeDelete(context: Context, ref: PrivateVaultRef): DeleteGrant {
        val token = authorizeScope(context, "delete", DELETE, ref)
        val granted = PrivateVaultRef(UUID.fromString(token.string("entry_id")))
        check(granted == ref) { "Delete grant selected a different record" }
        return DeleteGrant(granted, expiry(token), token.string("access_token"))
    }

    suspend fun authorizeMetadata(context: Context): VaultMetadataGrant {
        val url = "$BASE/metadata"
        val token = authorizeScope(context, "organize", url, chooseRecord(context))
        val bearer = token.string("access_token")
        return object : VaultMetadataGrant {
            override val ref = PrivateVaultRef(UUID.fromString(token.string("entry_id")))
            override val expiresAt = expiry(token)
            private suspend fun invoke(action: String, params: JsonObject): JsonObject {
                check(System.currentTimeMillis() < expiresAt)
                val body = buildJsonObject {
                    put("id", ref.id.toString())
                    put("action", action)
                    params.forEach { (key, value) -> put(key, value) }
                }
                val request = Request.Builder().url(url).header("Authorization", "Bearer $bearer")
                    .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                return requestJson(request)
            }
            override suspend fun inspect() = invoke("inspect", JsonObject(emptyMap()))
            override suspend fun revise(version: String, patch: JsonObject) {
                val params = buildJsonObject {
                    put("version", version)
                    patch.forEach { (key, value) -> put(key, value) }
                }
                check(invoke("revise", params)["ok"]?.jsonPrimitive?.content == "true")
            }
            override suspend fun rollback(version: String) {
                val params = buildJsonObject { put("version", version) }
                check(invoke("rollback", params)["ok"]?.jsonPrimitive?.content == "true")
            }
        }
    }

    private suspend fun chooseRecord(context: Context): PrivateVaultRef {
        val entries = authorizeList(context).list()
        if (entries.isEmpty()) throw VaultReturnIssue("私库目录暂无可选择的记录。")
        val choice = VaultConsentActivity.ask(context, "pick", entries.map { it.title ?: it.sourceTag })
        return entries.getOrNull(choice.index ?: -1)?.ref ?: throw VaultReturnIssue("已取消选择。")
    }

    private fun expiry(token: JsonObject): Long {
        val seconds = token.getValue("expires_in").jsonPrimitive.long
        check(seconds in 1L..3600L)
        return System.currentTimeMillis() + seconds * 1000L
    }

    private suspend fun authorizeScope(
        context: Context,
        scope: String,
        resource: String,
        entryHint: PrivateVaultRef? = null,
    ): JsonObject {
        val state = oauth.generateState()
        val pkce = oauth.generatePkce()
        val session = try {
            callback.openSession(context, state)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw VaultReturnIssue("手机未能启动授权回调，请回到前台后重试。")
        }
        try {
            val client = oauth.registerClient("$BASE/register", OAuthHttpClient.ClientRegistrationRequest(
                clientName = "InfoSET Private Vault",
                redirectUris = listOf(session.redirectUri),
                grantTypes = listOf("authorization_code"),
                scope = scope,
            ))
            val consent = VaultForm(client.clientId, session.redirectUri, scope, resource,
                state, pkce.challenge, entryHint?.id)
            val choice = VaultConsentActivity.ask(context, scope)
            val approved = choice.secret != null
            val body = FormBody.Builder().apply {
                consent.fields(approved, choice.secret.orEmpty()).forEach { (key, value) -> add(key, value) }
            }.build()
            val expectedCode = try {
                withContext(Dispatchers.IO) {
                    val post = Request.Builder().url(CONSENT).post(body).build()
                    val code = http.newCall(post).execute().use { reply ->
                        if (!approved) throw VaultReturnIssue("本次授权已拒绝。")
                        if (reply.code !in listOf(302, 303))
                            throw VaultReturnIssue("私库未返回授权跳转（HTTP ${reply.code}）。请检查授权服务及令牌。")
                        consent.code(reply.headers("Location").single())
                    }
                    // Rebuild a GET, dropping every other parameter. Never proxy the loopback.
                    val local = session.redirectUri.toHttpUrl().newBuilder()
                        .addQueryParameter("state", state).addQueryParameter("code", code).build()
                    http.newBuilder().proxy(java.net.Proxy.NO_PROXY).build()
                        .newCall(Request.Builder().url(local).build()).execute().use { check(it.isSuccessful) }
                    code
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (issue: VaultReturnIssue) {
                throw issue
            } catch (_: Exception) {
                throw VaultReturnIssue(if (approved) "私库授权或本机回调失败，请重新申请。" else "授权已取消。")
            }
            val response = session.awaitCallback(5.minutes)
                ?: throw VaultReturnIssue("五分钟内未收到回调，请重新申请。")
            check(response.state == state && response.code == expectedCode)
            if (response.error != null) throw VaultReturnIssue("本次授权未获准，可以重新申请。")
            val form = FormBody.Builder().add("grant_type", "authorization_code")
                .add("code", checkNotNull(response.code)).add("code_verifier", pkce.verifier)
                .add("redirect_uri", session.redirectUri).add("client_id", client.clientId).add("resource", resource).build()
            val token = try {
                requestJson(Request.Builder().url("$BASE/token").post(form).build())
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                throw VaultReturnIssue("已收到回调，但换取授权失败，请重新申请。")
            }
            check(token.string("scope") == scope && token.string("token_type").equals("bearer", true))
            check(consent.accepts(token["entry_id"]?.jsonPrimitive?.contentOrNull))
            return token
        } finally {
            withContext(NonCancellable) { session.close() }
        }
    }

    private suspend fun requestJson(request: Request): JsonObject = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use {
            check(it.isSuccessful)
            Json.parseToJsonElement(it.body.string()).jsonObject
        }
    }

    private fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.also { check(it.isString) }.content
}

internal class VaultReturnIssue(val hint: String) : IllegalStateException()
