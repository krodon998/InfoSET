package me.rerere.rikkahub.data.vault

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal object DeviceJournal {
    private val revision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val changes: kotlinx.coroutines.flow.StateFlow<Long> get() = revision
    @Synchronized fun changed() { revision.value += 1L }

    private const val alias = "infoset.private.journal.v1"

    @Synchronized
    internal fun open(context: Context, binding: VaultBrainBinding): LocalJournal {
        val base = File(context.noBackupFilesDir, "private-journal-v1")
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = store.getKey(alias, null) as? SecretKey ?: run {
            check(!base.exists())
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
            }.generateKey()
        }
        return LocalJournal(File(base, binding.actor.toString()), key)
    }

    suspend fun append(context: Context, binding: VaultBrainBinding, kind: VaultRecordKind,
        request: UUID, body: String, allowed: suspend () -> Boolean): PrivateVaultRef = withContext(Dispatchers.IO) {
        val journal = open(context, binding)
        check(allowed())
        PrivateVaultRef(journal.append(request, kind.prefix, body)).also { changed() }
    }

    suspend fun remove(context: Context, binding: VaultBrainBinding, ref: PrivateVaultRef,
        allowed: suspend () -> Boolean) = withContext(Dispatchers.IO) {
        val journal = open(context, binding)
        check(allowed())
        journal.remove(ref.id)
        changed()
    }

    suspend fun list(context: Context, binding: VaultBrainBinding, limit: Int) = withContext(Dispatchers.IO) {
        val journal = open(context, binding)
        journal.storedIds(Int.MAX_VALUE).asSequence().mapNotNull { id ->
            val data = journal.load(id)
            if (data.handoffArchived()) return@mapNotNull null
            if (data.field("kind") == "JRN" && (data.field("owner") != "aire" || data.field("visibility") != "private")) {
                return@mapNotNull null
            }
            AireVaultGateway.MetadataEntry(PrivateVaultRef(id), data.text("source_tag"), data.text("title"), data.text("category"))
        }.take(limit).toList()
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    fun reader(context: Context, binding: VaultBrainBinding, target: PrivateVaultRef) = object : VaultReadingGrant {
        override val ref = target
        override val expiresAt = System.currentTimeMillis() + 120_000L
        override suspend fun read(ref: PrivateVaultRef): PrivateVaultEntry = withContext(Dispatchers.IO) {
            check(ref == target && System.currentTimeMillis() < expiresAt)
            val data = open(context, binding).aireRecord(ref.id)
            PrivateVaultEntry(ref, data.text("version"), data.text("body"), data.text("title"), data.text("category"))
        }
    }

    fun metadata(context: Context, binding: VaultBrainBinding, target: PrivateVaultRef) = object : VaultMetadataGrant {
        override val ref = target
        override val expiresAt = System.currentTimeMillis() + 120_000L
        override suspend fun inspect(): JsonObject = withContext(Dispatchers.IO) {
            check(System.currentTimeMillis() < expiresAt)
            JsonObject(open(context, binding).aireRecord(ref.id).filterKeys { it in setOf("title", "version", "category") })
        }
        private suspend fun update(version: String, patch: JsonObject?) = withContext(Dispatchers.IO) {
            check(System.currentTimeMillis() < expiresAt)
            open(context, binding).revise(ref.id, version, patch)
            changed()
        }
        override suspend fun revise(version: String, patch: JsonObject) = update(version, patch)
        override suspend fun rollback(version: String) = update(version, null)
    }
}
