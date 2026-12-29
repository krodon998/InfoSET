package me.rerere.rikkahub.data.sync

import android.content.Context
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import me.rerere.rikkahub.data.vault.DeviceJournal
import me.rerere.rikkahub.data.vault.JournalPack
import me.rerere.rikkahub.data.vault.VaultBrainBinding
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.UUID
import kotlin.uuid.Uuid

internal data class MigrationPreparationResult(val archive: File, val blockers: Int)

/** No model/network calls; no settings, DB, journal or disposition writes. A
 * preparation package carries safe logical fragments and opaque private packs,
 * never a silently incomplete whole-home backup. Unknown roots are accounted
 * for but not treated as transferable content. */
internal class MigrationPreparationCollector(
    private val context: Context,
    private val database: AppDatabase,
    private val settingsStore: SettingsStore,
    private val json: Json,
    private val recoveryCode: String,
) {
    private data class StagedPart(val domain: String, val file: File, val hash: String, val opaque: Boolean)
    private data class Staged(
        val version: Int,
        val inventory: MutableList<MigrationSourceInventory>,
        val blockers: MutableList<String>,
        val parts: MutableList<StagedPart>,
    )

    suspend fun create(privatePass: CharArray, progress: (String) -> Unit = {}): MigrationPreparationResult =
        withContext(Dispatchers.IO) {
            val recoveryChars = recoveryCode.toCharArray()
            try {
                require(privatePass.size >= 12 && !privatePass.contentEquals(recoveryChars)) {
                    "私密分区必须使用不同于全家备份恢复码的独立口令"
                }
            } finally { recoveryChars.fill('\u0000') }
            val staging = Files.createTempDirectory(context.cacheDir.toPath(), "migration-preflight-").toFile()
            val archive = File.createTempFile("migration-preparation-", ".zip", context.cacheDir)
            val cancellation = currentCoroutineContext()
            try {
                progress("检查家中正在运行的任务")
                val captured = MigrationWriteFence.withFrozenSnapshot(context, database, settingsStore,
                    onProgress = { frame -> progress(progressText(frame)) }
                ) { scope ->
                    val captureCancellation = currentCoroutineContext()
                    val snapshot = File(staging, "inventory.db")
                    progress("盘点数据库")
                    // Reserved SQLite writer lives on the dedicated fence thread. Read
                    // on a separate read-only connection, not Room's writer pool.
                    scope.stageDatabaseSnapshot(snapshot)
                    val (version, tableInventory) = databaseInventory(snapshot)
                    val inspection = MigrationMailSeal.analyze(context, snapshot)
                    val copyReport = MigrationMailSeal.inspectCopies(context, snapshot)
                    scope.checkpoint()
                    val inventory = tableInventory.toMutableList()
                    val blockers = mutableListOf(
                        "NATIVE_RESTORE_CONTRACT_NOT_VERIFIED",
                        "GLOBAL_CUTOFF_NOT_VERIFIED",
                        "EXTERNAL_SOURCE_CUTOFF_NOT_VERIFIED",
                        "CROSS_DOMAIN_REFERENCES_AND_HISTORICAL_REVISIONS_NOT_VERIFIED",
                        "HISTORICAL_TASK_NO_REPLAY_NOT_VERIFIED",
                    )
                    val parts = mutableListOf<StagedPart>()
                    inventory += MigrationSourceInventory("mailbox/protected-partition",
                        if (inspection.safeForOrdinarySnapshot) MigrationCaptureState.ABSENT else MigrationCaptureState.BLOCKED,
                        inspection.protectedLetters.toLong(),
                        reason = inspection.blockedReasons.sortedBy { it.name }.joinToString(",").ifBlank { null })
                    if (!inspection.safeForOrdinarySnapshot) {
                        blockers += "SEALED_MAIL_AND_SOURCE_PARTITION_NOT_VERIFIED"
                        // The preparation action is not a paired destination transfer.
                        // Do not publish unclassified settings or preferences as ordinary
                        // content when protected provenance could be present elsewhere.
                        blockers += "TRUSTED_DESTINATION_NATIVE_PROJECTION_REQUIRED"
                    }
                    val settings = settingsStore.awaitLoaded()
                    val (oldLaunchCount, oldDataVersion) = settingsStore.migrationOriginMetadata()
                    val prefs = MigrationPreferenceFacts.capture(context)
                    inventory += prefs.inventory.map { source ->
                        if (!inspection.safeForOrdinarySnapshot && source.state == MigrationCaptureState.CAPTURED)
                            source.copy(state = MigrationCaptureState.INVENTORIED_ONLY,
                                reason = "DESTINATION_ONLY_PROJECTION_REQUIRED")
                        else source
                    }
                    inventory += inventoryRoots(context.filesDir, "files", publicRoots, scope)
                    inventory += inventoryRoots(context.noBackupFilesDir, "independent", independentRoots, scope)
                    inventory += inventoryRoots(File(context.dataDir, "shared_prefs"), "shared-preferences-files", emptySet())
                    inventory += MigrationSourceInventory("provider-credentials", MigrationCaptureState.REAUTH_REQUIRED, 0,
                        reason = "DEVICE_BOUND_AUTHORITY_NOT_TRANSFERRED")
                    inventory += MigrationSourceInventory("external-unique-objects", MigrationCaptureState.BLOCKED, 0,
                        reason = "REMOTE_NOT_QUERIED_DURING_OFFLINE_CAPTURE")
                    fun stageJson(domain: String, payload: JsonElement) {
                        val file = File(staging, "fragment-${parts.size}.json")
                        FileOutputStream(file).use { stream ->
                            stream.write(payload.toString().toByteArray(Charsets.UTF_8))
                            stream.fd.sync()
                        }
                        parts += StagedPart(domain, file, MigrationMailSealCodec.fileDigest(file), false)
                    }
                    // Counts-only evidence, never authority to publish data; direct
                    // matches cannot prove all transformed/semantic copies.
                    stageJson("mailbox/copy-inventory", buildJsonObject {
                        put("protectedPayloadSignatures", copyReport.protectedPayloadSignatures)
                        put("derivedTablesToOmitAndRebuild", copyReport.derivedTablesToOmitAndRebuild)
                        put("inspectedFileCount", copyReport.inspectedFileCount)
                        put("ordinaryPayloadAuthorised", false)
                        put("limits", JsonArray(copyReport.limits.sortedBy { it.name }.map { JsonPrimitive(it.name) }))
                        put("surfaces", buildJsonArray {
                            for (surface in copyReport.surfaces) add(buildJsonObject {
                                put("surface", surface.surface.name)
                                put("tablesOrFiles", surface.tablesOrFiles)
                                put("rowsOrFiles", surface.rowsOrFiles)
                                put("examinedPayloadCells", surface.examinedPayloadCells)
                                put("examinedBytes", surface.examinedBytes)
                                put("exactProtectedCellMatches", surface.exactProtectedCellMatches)
                                put("containingProtectedTextMatches", surface.containingProtectedTextMatches)
                                put("protectedReferenceMentions", surface.protectedReferenceMentions)
                                put("unclassifiedPayloadCells", surface.unclassifiedPayloadCells)
                            })
                        })
                    })
                    progress("保存配置与墓碑")
                    val completeSettingsJson = Json(json) { encodeDefaults = true }
                    val projected = migrationSettings(completeSettingsJson.encodeToJsonElement(settings).jsonObject)
                    if (inspection.safeForOrdinarySnapshot) {
                        stageJson("settings/portable", projected)
                        stageJson("settings/origin-metadata", buildJsonObject {
                            put("launchCount", oldLaunchCount)
                            put("sourceDataVersion", oldDataVersion?.let(::JsonPrimitive) ?: JsonNull)
                            put("historicalWebServerEnabled", settings.webServerEnabled)
                            put("activeAuthority", false)
                        })
                        stageJson("preferences/historical-only", prefs.facts)
                    }
                    inventory += MigrationSourceInventory("settings/portable",
                        if (inspection.safeForOrdinarySnapshot) MigrationCaptureState.CAPTURED else MigrationCaptureState.INVENTORIED_ONLY,
                        projected.size.toLong(),
                        reason = if (inspection.safeForOrdinarySnapshot) null else "DESTINATION_ONLY_PROJECTION_REQUIRED")
                    inventory += MigrationSourceInventory("settings/origin-metadata",
                        if (inspection.safeForOrdinarySnapshot) MigrationCaptureState.CAPTURED else MigrationCaptureState.INVENTORIED_ONLY,
                        3, reason = if (inspection.safeForOrdinarySnapshot) null else "DESTINATION_ONLY_PROJECTION_REQUIRED")
                    progress("封装各主体私密日记")
                    val privateRoot = File(context.noBackupFilesDir, "private-journal-v1")
                    val configured = settings.assistants.map { it.id.toString() }.toSet()
                    require(!Files.isSymbolicLink(privateRoot.toPath()))
                    val actorDirs = if (privateRoot.exists()) checkNotNull(privateRoot.listFiles()) else emptyArray()
                    var privateCount = 0L
                    var privateBytes = 0L
                    var privateBlocked = false
                    for ((index, actorDir) in actorDirs.filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) }
                        .sortedBy { it.name }.withIndex()) {
                        scope.checkpoint()
                        val actor = actorDir.name
                        if (actor !in configured) {
                            privateBlocked = true
                            continue
                        }
                        val packet = File(staging, "journal-$index.airevault")
                        val count = FileOutputStream(packet).use { output ->
                            JournalPack.write(
                                DeviceJournal.open(context, VaultBrainBinding(Uuid.parse(actor), Uuid.random(), "local", "device")),
                                privatePass, output, diaryOnly = false, actor = actor, generation = scope.generation,
                                checkpoint = { captureCancellation.ensureActive() },
                            ).also { output.fd.sync() }
                        }
                        parts += StagedPart("journals/actor-$index", packet, MigrationMailSealCodec.fileDigest(packet), true)
                        privateCount += count
                        privateBytes += packet.length()
                    }
                    if (actorDirs.any { Files.isSymbolicLink(it.toPath()) || !it.isDirectory }) privateBlocked = true
                    inventory += MigrationSourceInventory("private-journal/portable", when {
                        privateBlocked -> MigrationCaptureState.BLOCKED
                        privateCount == 0L -> MigrationCaptureState.ABSENT
                        else -> MigrationCaptureState.OPAQUE
                    }, privateCount, privateBytes, reason = if (privateBlocked) "UNKNOWN_ACTOR_OR_ENTRY" else null)
                    if (privateBlocked) blockers += "PRIVATE_JOURNAL_UNKNOWN_ACTOR_OR_ENTRY"
                    if (prefs.inventory.any { it.state == MigrationCaptureState.BLOCKED }) blockers += "UNCLASSIFIED_PREFERENCES"
                    if (inventory.any { it.state == MigrationCaptureState.INVENTORIED_ONLY ||
                        it.state == MigrationCaptureState.BLOCKED }) blockers += "SOURCE_CONTENT_NEEDS_DOMAIN_SPECIFIC_CAPTURE"
                    // This detached DB was used for inventory only. Never publish
                    // its raw bytes, regardless of mailbox classification.
                    // Fence still needs this exact snapshot to hash-verify it
                    // during final local-input coverage validation.
                    scope.checkpoint()
                    Staged(version, inventory, blockers, parts)
                }
                val proof = captured.proof
                val stage = captured.value
                check(File(staging, "inventory.db").delete())
                if (!proof.localInputs.scopeComplete) stage.blockers += "DECLARED_LOCAL_INPUTS_INCOMPLETE"
                // Fence has safely released. Only immutable cache fragments are
                // read in the potentially long archive compression and save path.
                progress("核对准备包内容")
                // Outer archive and already staged immutable files coexist.
                // Reserve space conservatively before writing; later provider
                // errors still fail read-back validation rather than claim success.
                val expectedArchive = stage.parts.fold(0L) { total, part -> Math.addExact(total, part.file.length()) }
                val reserve = Math.addExact(expectedArchive, expectedArchive / 20 + 32L * 1024 * 1024)
                if (context.cacheDir.usableSpace < reserve) throw MigrationFenceException("MIGRATION_ARCHIVE_SPACE_INSUFFICIENT")
                MigrationPartWriter(ProtectedBackupArchive.output(archive, recoveryCode)).use { writer ->
                    for ((index, part) in stage.parts.withIndex()) {
                        progress("封装已核对资料 ${index + 1}/${stage.parts.size}")
                        val receipt = writer.part(part.domain, part.file.inputStream(), part.opaque) {
                            cancellation.ensureActive()
                        }
                        check(receipt.sha256 == part.hash) { "准备包暂存内容变化" }
                        check(part.file.delete())
                    }
                    // Count-only proof needs no disclosure of old task ids or raw
                    // receipts; the engine must never interpret this as a replay list.
                    writer.part("cutoff/count-only", json.encodeToString(MigrationCutoffReceipt(
                        proof.generation, proof.startedAt, proof.validatedAt, proof.monitoredPaths,
                        proof.stagedFiles, proof.dispositions.size, proof.dispositions.count { it.needsManualReconciliation },
                        proof.allWritersProven, proof.limitations, proof.localInputs,
                    )).toByteArray(Charsets.UTF_8).inputStream()) { cancellation.ensureActive() }
                    progress("写入准备包清单")
                    writer.finish { parts ->
                        json.encodeToString(MigrationPreparationManifest(
                            generation = proof.generation, capturedAt = proof.startedAt,
                            databaseSchema = stage.version, inventory = stage.inventory,
                            parts = parts, blockers = stage.blockers.distinct(),
                        )).toByteArray(Charsets.UTF_8)
                    }
                }
                FileOutputStream(archive, true).use { it.fd.sync() }
                MigrationPreparationResult(archive, stage.blockers.distinct().size)
            } catch (failure: Throwable) {
                archive.delete()
                throw failure
            } finally {
                staging.deleteRecursively()
            }
        }

    private fun progressText(frame: MigrationFenceProgress): String {
        fun mib(bytes: Long) = (bytes / (1024L * 1024)).toString() + " MiB"
        val description = when (frame.phase) {
            "ESTIMATE" -> "估算本地资料"
            "HASH_BEFORE" -> "核对迁出前的资料"
            "STAGE_DATABASE" -> "拍摄数据库快照"
            "STAGE_RAW" -> "暂存资料"
            "HASH_AFTER" -> "确认期间资料未变"
            "VERIFY_STAGED" -> "复核已暂存资料"
            "VALIDATED_LOCAL" -> "本地切点已核对"
            else -> "核对本地资料"
        }
        val size = frame.estimatedSourceBytes?.let { "，预计 ${mib(it)}" }.orEmpty()
        return "$description · ${mib(frame.bytesProcessed)}$size · 剩余 ${mib(frame.stagingFreeBytes)}"
    }

    private fun databaseInventory(snapshot: File): Pair<Int, List<MigrationSourceInventory>> {
        val configuration = SQLiteConfiguration.configure(context,
            SQLiteDatabaseConfiguration(snapshot.absolutePath, SQLiteDatabase.OPEN_READONLY))
        return SQLiteDatabase.openDatabase(configuration, null) { error("Migration snapshot unreadable") }.use { db ->
            val schema = db.query("PRAGMA user_version").use { check(it.moveToFirst()); it.getInt(0) }
            val discovered = db.query("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name").use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            val rows = expectedTables.sorted().map { table ->
                val exists = table in discovered
                val count = if (!exists) 0L else db.query("SELECT count(*) FROM `$table`").use {
                    check(it.moveToFirst()); it.getLong(0)
                }
                MigrationSourceInventory("room/$table", if (exists) MigrationCaptureState.INVENTORIED_ONLY
                    else MigrationCaptureState.BLOCKED, count, reason = if (exists) "DETACHED_INVENTORY_NOT_PAYLOAD" else "MISSING_TABLE")
            }.toMutableList()
            val unknown = discovered - expectedTables - derivedTables
            if (unknown.isNotEmpty()) rows += MigrationSourceInventory("room/unclassified", MigrationCaptureState.BLOCKED,
                unknown.size.toLong(), reason = "UNCLASSIFIED_TABLES")
            schema to rows
        }
    }

    private suspend fun inventoryRoots(root: File, domain: String, recognized: Set<String>,
        scope: MigrationWriteFence.Scope? = null): List<MigrationSourceInventory> {
        if (!root.exists()) return emptyList()
        require(!Files.isSymbolicLink(root.toPath()) && root.isDirectory)
        val coroutine = currentCoroutineContext()
        return checkNotNull(root.listFiles()).filterNot { domain == "independent" && it.name == "migration-write-fence" }.sortedBy { it.name }.mapIndexed { i, top ->
            currentCoroutineContext().ensureActive()
            val label = top.name.takeIf { it in recognized } ?: "unclassified-$i"
            var count = 0L
            var bytes = 0L
            var unsafe = false
            val expectedRaw = mutableListOf<File>()
            val declare = scope != null && top.name in recognized &&
                (domain == "files" || (domain == "independent" && top.name in historicalRawRoots))
            // Never follow symlinks. Count unknown storage without exporting its
            // paths, filenames, contents, secrets or transient execution tickets.
            Files.walkFileTree(top.toPath(), object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes):
                    java.nio.file.FileVisitResult {
                    coroutine.ensureActive()
                    if (attrs.isSymbolicLink || !attrs.isRegularFile) unsafe = true else {
                        count++; bytes = Math.addExact(bytes, attrs.size())
                        if (declare) expectedRaw += file.toFile()
                    }
                    return java.nio.file.FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: java.nio.file.Path, exc: java.io.IOException):
                    java.nio.file.FileVisitResult {
                    unsafe = true
                    return java.nio.file.FileVisitResult.CONTINUE
                }
            })
            if (scope != null) for (file in expectedRaw) scope.declareRawInput(file)
            MigrationSourceInventory("$domain/$label", if (unsafe) MigrationCaptureState.BLOCKED
                else MigrationCaptureState.INVENTORIED_ONLY, count, bytes,
                if (unsafe) "UNREADABLE_OR_NONREGULAR" else "SOURCE_REQUIRES_EXPLICIT_DOMAIN_CAPTURE")
        }
    }

    companion object {
        internal fun migrationSettings(fields: JsonObject): JsonObject {
            val portable = BackupSettingsProjection.export(fields).toMutableMap()
            portable.remove("vaultModelPin")
            // Old unlock proof cannot become the new device's authority.
            portable["infoOsSettings"]?.let { value ->
                val os = value as? JsonObject ?: return@let
                portable["infoOsSettings"] = JsonObject(os - setOf("passcodeSalt", "passcodeHash", "fingerprintEnabled"))
            }
            return JsonObject(portable)
        }

        internal val publicRoots = setOf("upload", "moment_images", "moment_videos", "avatars", "wallpapers",
            "stickers", "skills", "builtin_skills", "fonts", "media_creation", "images", "generated-speech",
            "workspaces", "tool_outputs", "memory-universe", "models_dev", "simple_dict")
        internal val independentRoots = setOf("private-journal-v1", "vault-source-links", "local-vault-write-receipts-v1",
            "removed-windows", "archive-rollback", "chat-outbox-v1", "compression-leases-v1", "runtime",
            "cache-keepalive-consent-v1", "grants", "memory-meter", "atom-queue", "galaxy-reviews",
            "memory-ledger-cursors", "semantic-recall", "official-reviews", "fixed-local-actions",
            "wake-notes", "wake-note-projections", "historical-imports", "migration-plans", "migration-cursors",
            "domain-snapshots", "pre-migration", "backup-restore", "provider-accounts", "github-account",
            "infoset-backup-key.enc", "atom-revisions", "galaxy-transfers", "atom-merges", "segment-revisions",
            "graph-edge-revisions", "safe-settings-revisions", "github-binding-revisions", "github-file-revisions",
            "now-revisions", "favorite-revisions", "task-revisions", "activity-policy-revisions", "project-revisions",
            "routing-revisions", "workspace-text-batches")
        // Explicit known raw historical stores, never live executable replay.
        // Devices' secret/auth/keystore files and private journal ciphertext
        // have separate encrypted/re-authentication contracts.
        internal val historicalRawRoots = independentRoots - setOf("private-journal-v1", "provider-accounts",
            "github-account", "infoset-backup-key.enc", "grants", "backup-restore", "cache-keepalive-consent-v1",
            "local-vault-write-receipts-v1", "vault-source-links")
        internal val derivedTables = setOf("room_master_table", "android_metadata", "sqlite_sequence",
            "message_fts", "message_fts_rowid", "message_fts_pending_vault_v1", "message_fts_data",
            "message_fts_idx", "message_fts_content", "message_fts_docsize", "message_fts_config")
        // Frozen Room v64 catalog from the signed 1252 source and its audit matrix.
        internal val expectedTables = setOf(
            "ConversationEntity", "memory_file", "memory_consolidation", "GenMediaEntity",
            "message_node", "managed_files", "favorites", "workspaces",
            "conversation_folder", "media_creation_session", "media_creation_node", "media_creation_record",
            "translation_history", "usage_record", "mailbox_letters", "memory_atom",
            "memory_galaxy", "memory_galaxy_membership", "memory_galaxy_alias", "memory_galaxy_lineage",
            "memory_galaxy_change", "memory_galaxy_proposal", "memory_universe_event", "memory_recall_trace",
            "memory_recall_candidate", "actor_capability_grant", "actor_audit_event", "github_repository_binding",
            "activity_journal", "shared_state_event", "aire_event_inbox", "aire_event_rule",
            "todo_task", "diary_segment", "calendar_event", "todo_transition",
            "dynamic_post", "dynamic_post_object", "dynamic_post_interaction", "object_reference_edge",
            "object_source_state", "source_object_registry", "source_document_version", "source_import_receipt",
            "reading_item", "reading_series", "reading_series_member", "reading_group",
            "reading_group_membership", "reading_progress", "reading_annotation", "reading_comment",
            "reading_preference", "life_random_pool", "life_random_pool_member", "life_random_draw",
            "cross_app_operation", "cross_app_operation_attempt", "cross_app_confirmation", "cross_app_operation_result",
            "home_maintenance_incident", "navigation_origin", "reminder_schedule", "scheduler_checkpoint",
            "scheduler_dependency", "reminder_delivery_event", "habitat_room_layout", "habitat_room_object",
            "habitat_room_placement", "habitat_room_object_link",
        )
    }
}
