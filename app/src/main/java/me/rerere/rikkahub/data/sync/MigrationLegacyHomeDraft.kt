package me.rerere.rikkahub.data.sync

import android.content.Context
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.vault.DeviceJournal
import me.rerere.rikkahub.data.vault.JournalPack
import me.rerere.rikkahub.data.vault.VaultBrainBinding
import java.io.Closeable
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.uuid.Uuid

/**
 * Unified OLD-SIDE draft staging experiment. All domain helpers read one
 * verified local generation then release the writer fence before sealing.
 *
 * This is deliberately NOT reachable from backup UI and NOT the final
 * portable native-home contract. It cannot grant, activate or replay anything.
 * The eventual old-side native projector must replace draft row/file schemas
 * before sending payload to a production new-app receiver. Composer receives
 * only recipient-encrypted ciphertext, never the raw source database or key.
 */
internal object MigrationLegacyHomeDraft {
    const val FORMAT = "OLD-HOME-DRAFT-1"
    const val METADATA_FORMAT = "OLD-METADATA-DRAFT-1"
    const val JOURNAL_FORMAT = "OLD-JOURNAL-CIPHERTEXT-DRAFT-1"
    const val JOURNAL_KEY_FORMAT = "OLD-JOURNAL-KEY-DRAFT-1"
    private const val CHUNK_BYTES = 32L * 1024 * 1024

    internal data class Report(val generation: String, val sourceSchema: Int, val monitoredPaths: Int,
        val declaredRawInputs: Int, val verifiedRawInputs: Int, val missingRawInputs: Int,
        val unclaimedFiles: Int, val attachments: Int, val historicalRecords: Int, val workspaceEntries: Int,
        val workspaceReferences: Int, val journalActors: Int, val unresolvedJournalActors: Int,
        val blockers: List<String>, val migrationReady: Boolean = false)

    // A unique random actor secret is retained only in memory and emitted once
    // inside the authenticated recipient envelope. Never user-visible, shared,
    // logged, or included in the ordinary/password-openable preparation ZIP.
    internal class JournalPacket(
        val actor: String, val file: File, val hash: String, val count: Int,
        private val secret: CharArray,
    ) {
        fun keyGroup(generation: String): (DataOutputStream) -> Unit = { out ->
            out.writeUTF(JOURNAL_KEY_FORMAT); out.writeUTF("HOLD_KEY_UNTIL_ACTOR_AUTHORISED")
            out.writeUTF(generation); out.writeUTF(actor); out.writeInt(secret.size)
            secret.forEach { out.writeByte(it.code) }
        }
        fun wipe() = secret.fill('\u0000')
    }

    internal class Capture internal constructor(
        private val context: Context,
        private val staging: File,
        private val snapshot: File,
        private val snapshotHash: String,
        private val proof: MigrationFenceProof,
        private val attachments: List<MigrationLegacyFileDraft.CapturedFile>,
        private val history: MigrationHistoricalSnapshotDraft.Capture,
        private val workspace: MigrationWorkspaceDraft.Captured,
        private val journal: List<JournalPacket>,
        private val metadata: Map<String, ByteArray>,
        private val unresolved: List<String>,
        private val unresolvedJournalActors: Int,
    ) : Closeable {

        val report: Report = Report(proof.generation, MigrationMailSeal.SOURCE_SCHEMA, proof.monitoredPaths,
            proof.localInputs.declaredRawInputs, proof.localInputs.verifiedRawInputs,
            proof.localInputs.missingRequiredRawInputs, proof.localInputs.unclaimedLocalFiles,
            attachments.size, history.report.verifiedCount, workspace.entries.size,
            workspace.references.size, journal.size, unresolvedJournalActors,
            (unresolved + listOf("LEGACY_DRAFT_NEVER_ACTIVATABLE", "NATIVE_RECORD_CONTRACT_REQUIRED",
                "EXTERNAL_ORIGINALS_AUTHORISED_CUTOFF_NOT_PROVEN", "ALL_DOMAIN_NATIVE_RECOVERY_NOT_PROVEN")).distinct())

        private var closed = false
        private var consumed = false
        private fun verifyStaging() {
            check(!closed && !consumed)
            check(snapshot.isFile && MigrationMailSealCodec.fileDigest(snapshot) == snapshotHash)
            MigrationLegacyFileDraft.verifyStaging(attachments)
            MigrationWorkspaceDraft.verifyStaging(workspace)
            for (packet in journal) check(packet.file.isFile && MigrationMailSealCodec.fileDigest(packet.file) == packet.hash)
        }

        private fun manifest(out: DataOutputStream, generation: String, groups: Int, rows: Map<String, Long>) {
            out.writeUTF(FORMAT)
            out.writeUTF("NOT_ACTIVATABLE")
            out.writeUTF(generation)
            val manifest = buildJsonObject {
                put("migrationReady", false)
                put("sourceSchema", report.sourceSchema); put("groups", groups)
                put("startedAt", proof.startedAt); put("validatedAt", proof.validatedAt)
                put("allWritersProven", proof.allWritersProven)
                put("historicalTaskCount", proof.dispositions.size)
                put("reconciliationCount", proof.dispositions.count { it.needsManualReconciliation })
                put("localInputs", Json.encodeToJsonElement(proof.localInputs))
                put("blockers", JsonArray(report.blockers.map(::JsonPrimitive)))
                put("roomRows", JsonObject(rows.mapValues { JsonPrimitive(it.value) }))
                put("attachments", attachments.size); put("historicalRecords", history.report.verifiedCount)
                put("workspaceEntries", workspace.entries.size); put("journalActors", journal.size)
                put("unresolvedJournalActors", unresolvedJournalActors)
            }.toString().toByteArray(Charsets.UTF_8)
            try { out.writeInt(manifest.size); out.write(manifest) } finally { manifest.fill(0) }
        }

        /** Internal callback used by the production verified-recipient wrapper
         * below; also a test seam for synthetic keys only. The callback must
         * synchronously consume all groups inside this call (the row DB is closed
         * afterwards). Never return or write a plaintext group to a file. */
        @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
        internal fun <T> useDraftGroups(checkpoint: () -> Unit = {}, encode: (List<(DataOutputStream) -> Unit>) -> T): T {
            verifyStaging()
            check(history.report.complete) { "Historical source coverage unresolved" }
            check(unresolved.none { it == "PRIVATE_JOURNAL_UNRESOLVED" }) { "Private journal source unresolved" }
            return try {
                MigrationLegacyRowDraft.withGroups(context, snapshot, proof.generation, checkpoint) { rowGroups, counts ->
                    val other = buildList<(DataOutputStream) -> Unit> {
                        for ((domain, safeBytes) in metadata) add { output ->
                            checkpoint()
                            output.writeUTF(METADATA_FORMAT); output.writeUTF("NOT_ACTIVATABLE")
                            output.writeUTF(proof.generation); output.writeUTF(domain)
                            output.writeInt(safeBytes.size); output.write(safeBytes)
                        }
                        for (packet in journal) {
                            // Every actor has a distinct held key, never an
                            // owner-readable shared pass. Receiver must persist
                            // this separately and re-authorise that actor first.
                            add(packet.keyGroup(proof.generation))
                            val total = packet.file.length()
                            val digest = MessageDigest.getInstance("SHA-256")
                            var next = 0L
                            val segments = if (total == 0L) 1L else (total - 1) / CHUNK_BYTES + 1
                            require(segments <= MigrationMailSealCodec.MAX_GROUPS - size)
                            for (segment in 0 until segments.toInt()) add { output ->
                                checkpoint()
                                val start = segment * CHUNK_BYTES
                                val bytes = minOf(CHUNK_BYTES, total - start)
                                check(start == next)
                                output.writeUTF(JOURNAL_FORMAT); output.writeUTF("NOT_ACTIVATABLE")
                                output.writeUTF(proof.generation); output.writeUTF(packet.actor)
                                output.writeInt(packet.count); output.writeUTF(packet.hash)
                                output.writeLong(total); output.writeLong(start); output.writeLong(bytes)
                                java.io.RandomAccessFile(packet.file, "r").use { input ->
                                    input.seek(start)
                                    val buffer = ByteArray(128 * 1024)
                                    try {
                                        var remaining = bytes
                                        while (remaining > 0) {
                                            checkpoint()
                                            val n = minOf(remaining, buffer.size.toLong()).toInt()
                                            input.readFully(buffer, 0, n)
                                            digest.update(buffer, 0, n); output.write(buffer, 0, n)
                                            remaining -= n
                                        }
                                    } finally { buffer.fill(0) }
                                }
                                next += bytes
                                if (segment == segments.toInt() - 1) {
                                    check(next == total && digest.digest().joinToString("") { "%02x".format(it) } == packet.hash)
                                }
                            }
                        }
                        addAll(MigrationLegacyFileDraft.groups(attachments, proof.generation, checkpoint))
                        addAll(history.groups(proof.generation, checkpoint))
                        addAll(MigrationWorkspaceDraft.groups(workspace, proof.generation, checkpoint))
                        addAll(rowGroups)
                    }
                    require(other.size < MigrationMailSealCodec.MAX_GROUPS)
                    encode(listOf<(DataOutputStream) -> Unit>({ out ->
                        manifest(out, proof.generation, other.size + 1, counts)
                    }) + other)
                }.also { verifyStaging() }
            } finally {
                // One emission only, including a cancelled or failed attempt.
                consumed = true
            }
        }

        /** Only an authenticated same-signature destination can receive bytes
         * on a real device. The result is still an OLD DRAFT, unactivatable by
         * future native recovery. Ordinary preparation UI never calls this. */
        internal fun sealVerified(recipient: VerifiedMigrationMailRecipient, out: File,
            checkpoint: () -> Unit = {}): MigrationMailSealCodec.Receipt {
            require(!out.exists() && out.parentFile?.isDirectory == true &&
                out.canonicalFile.toPath().startsWith(context.cacheDir.canonicalFile.toPath()) &&
                !Files.isSymbolicLink(out.toPath()))
            try {
                return useDraftGroups(checkpoint) { groups ->
                    val binding = recipient.claim(context)
                    MigrationMailSealCodec.write(out, binding, recipient.key, recipient.originSigning, groups)
                        .also { recipient.checkTrusted(context) }
                }
            } catch (failure: Throwable) {
                out.delete()
                throw failure
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            metadata.values.forEach { it.fill(0) }
            journal.forEach(JournalPacket::wipe)
            check(staging.deleteRecursively() || !staging.exists()) { "Cannot clear private migration staging" }
        }
    }

    // Real old app has no verified per-actor migration-authorisation receiver
    // yet, so this production entry never opens any actor's private journal.
    suspend fun capture(context: Context, database: AppDatabase, settingsStore: SettingsStore, json: Json,
        progress: (MigrationFenceProgress) -> Unit = {}): Capture =
        captureWithActors(context, database, settingsStore, json, emptySet(), progress)

    /** Synthetic device fixture only. The final native migration must replace
     * this with genuine per-actor authorization binding, never a caller-supplied
     * list or app-owner-wide implicit consent. */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal suspend fun captureSyntheticForTest(context: Context, database: AppDatabase,
        settingsStore: SettingsStore, json: Json, authorisedActorIds: Set<String>): Capture =
        captureWithActors(context, database, settingsStore, json, authorisedActorIds, {})

    private suspend fun captureWithActors(context: Context, database: AppDatabase, settingsStore: SettingsStore,
        json: Json, authorisedActorIds: Set<String>, progress: (MigrationFenceProgress) -> Unit): Capture =
        withContext(Dispatchers.IO) {
        val stage = Files.createTempDirectory(context.cacheDir.toPath(), "old-home-draft-").toFile()
        val snapshot = File(stage, "old-snapshot.db")
        var metadata: Map<String, ByteArray> = emptyMap()
        val stagedSecrets = mutableListOf<CharArray>()
        try {
            val captured = MigrationWriteFence.withFrozenSnapshot(context, database, settingsStore, progress) { scope ->
                val captureCancellation = currentCoroutineContext()
                scope.stageDatabaseSnapshot(snapshot)
                check(SelectiveDatabaseRestore.snapshotSchemaVersion(context, snapshot) == MigrationMailSeal.SOURCE_SCHEMA)
                val hash = MigrationMailSealCodec.fileDigest(snapshot)
                val attachments = MigrationLegacyFileDraft.stageKnownAttachments(context, scope,
                    File(stage, "attachments").apply { mkdir() })
                val historical = MigrationHistoricalSnapshotDraft.capture(scope, context.noBackupFilesDir,
                    File(stage, "history").apply { mkdir() })
                val workspace = MigrationWorkspaceDraft.stage(context, scope, snapshot,
                    File(stage, "workspaces").apply { mkdir() })
                val settings = settingsStore.awaitLoaded()
                val (launch, version) = settingsStore.migrationOriginMetadata()
                val prefs = MigrationPreferenceFacts.capture(context)
                val fullJson = Json(json) { encodeDefaults = true }
                fun JsonElement.bytes() = toString().toByteArray(Charsets.UTF_8)
                metadata = mapOf(
                    "settings" to MigrationPreparationCollector.migrationSettings(fullJson.encodeToJsonElement(settings).jsonObject).bytes(),
                    "preferences" to prefs.facts.bytes(),
                    "source-settings-facts" to buildJsonObject {
                        put("launchCount", launch); put("sourceDataVersion", version?.let(::JsonPrimitive) ?: JsonNull)
                        put("oldWebServerEnabled", settings.webServerEnabled); put("activation", "NEVER_REPLAY")
                    }.bytes(),
                )
                val blockers = mutableListOf<String>()
                if (prefs.inventory.any { it.state == MigrationCaptureState.BLOCKED }) blockers += "PREFERENCE_SOURCE_UNCLASSIFIED"
                if (!historical.report.complete) blockers += historical.report.blockers.keys.map { "HISTORY/" + it.name }
                blockers += workspace.reasonCounts.keys.map { "WORKSPACE/$it" }
                val packets = mutableListOf<JournalPacket>()
                var unresolvedActors = 0
                val journalRoot = File(context.noBackupFilesDir, "private-journal-v1")
                val configured = settings.assistants.map { it.id.toString() }.toSet()
                require(!Files.isSymbolicLink(journalRoot.toPath()))
                val actors = if (journalRoot.exists()) checkNotNull(journalRoot.listFiles()) else emptyArray()
                for ((index, actor) in actors.sortedBy { it.name }.withIndex()) {
                    scope.checkpoint()
                    if (!actor.isDirectory || Files.isSymbolicLink(actor.toPath()) ||
                        actor.name !in configured || actor.name !in authorisedActorIds) {
                        blockers += "PRIVATE_JOURNAL_UNRESOLVED"
                        unresolvedActors++
                        continue
                    }
                    val material = ByteArray(32).also(java.security.SecureRandom()::nextBytes)
                    val secret = try {
                        java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(material).toCharArray()
                    } finally { material.fill(0) }
                    stagedSecrets += secret
                    val file = File(stage, "journal-$index.airevault")
                    val count = FileOutputStream(file).use { output ->
                        JournalPack.write(DeviceJournal.open(context,
                            VaultBrainBinding(Uuid.parse(actor.name), Uuid.random(), "local", "device")),
                            secret, output, actor = actor.name, generation = scope.generation,
                            checkpoint = { captureCancellation.ensureActive() }).also { output.fd.sync() }
                    }
                    packets += JournalPacket(actor.name, file, MigrationMailSealCodec.fileDigest(file), count, secret)
                }
                scope.checkpoint()
                DraftParts(hash, attachments, historical, workspace, packets, blockers, unresolvedActors)
            }
            val parts = captured.value
            val blockers = parts.blockers.toMutableList()
            if (!captured.proof.localInputs.scopeComplete) blockers += "DECLARED_LOCAL_INPUTS_INCOMPLETE"
            if (!captured.proof.allWritersProven) blockers += "GLOBAL_WRITERS_NOT_PROVEN"
            if (captured.proof.localInputs.unclaimedLocalFiles > 0) blockers += "UNCLAIMED_LOCAL_SOURCES_REQUIRE_NATIVE_RECIPES"
            Capture(context, stage, snapshot, parts.snapshotHash, captured.proof, parts.attachments,
                parts.historical, parts.workspace, parts.packets, metadata, blockers, parts.unresolvedActors)
        } catch (failure: Throwable) {
            metadata.values.forEach { it.fill(0) }
            stagedSecrets.forEach { it.fill('\u0000') }
            stage.deleteRecursively()
            throw failure
        }
    }

    private data class DraftParts(
        val snapshotHash: String,
        val attachments: List<MigrationLegacyFileDraft.CapturedFile>,
        val historical: MigrationHistoricalSnapshotDraft.Capture,
        val workspace: MigrationWorkspaceDraft.Captured,
        val packets: List<JournalPacket>,
        val blockers: List<String>,
        val unresolvedActors: Int,
    )
}
