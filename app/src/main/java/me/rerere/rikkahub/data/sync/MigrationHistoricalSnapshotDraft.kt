package me.rerere.rikkahub.data.sync

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.ai.*
import me.rerere.rikkahub.data.ai.tools.*
import me.rerere.rikkahub.data.archive.ArchiveRollbackSnapshot
import me.rerere.rikkahub.data.archive.RemovedWindow
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.runtime.MemorySpending
import me.rerere.rikkahub.data.runtime.RuntimePersistedState
import me.rerere.rikkahub.data.vault.PrivateSourceRefs
import me.rerere.rikkahub.service.CacheKeepAliveConsent
import me.rerere.rikkahub.service.CompressionLease
import me.rerere.rikkahub.service.DeliveryLedger

/**
 * Old-side evidence draft only; not an import format or a product repository.
 * Call within the write fence and emit exclusively into the authenticated
 * destination-sealed draft. No decoded content is written to disk; no old
 * state is resumed, granted, or placed into a new live store.
 */
internal object MigrationHistoricalSnapshotDraft {
    const val FORMAT = "OLD-HISTORY-DRAFT-1"
    const val DISPOSITION = "NOT_ACTIVATABLE"
    private const val LIMIT = 32 * 1024 * 1024
    private const val MAX_ENCRYPTED = 48 * 1024 * 1024
    private const val MAX_DEPTH = 128
    private const val MAX_RECORDS = 100_000
    private val strict = Json { ignoreUnknownKeys = false; encodeDefaults = true }

    // The corresponding source classes are private. These are exact old-wire
    // validators only (not native app models); keep the original JSON after validation.
    @Serializable private data class RemovedAttachmentIndex(
        val key: String, val owner: String, val window: String, val digest: String, val urls: List<String>,
    )
    @Serializable private data class FileCommit(
        val actor: String, val binding: String, val account: Long, val repository: String,
        val prefix: String, val branch: String, val before: String, val after: String,
        val step: String = "apply", val pr: Int? = null, val base: String? = null,
    )
    @Serializable private data class OfficialReviews(val rows: List<WindowReview> = emptyList())
    @Serializable private data class FixedActions(val plans: Map<String, ScheduledLocalAction> = emptyMap())

    internal enum class SourceForm { COMMITTED, LEGACY_BAK_ONLY }
    internal enum class Blocker {
        UNKNOWN_PATH, LINK_OR_NONREGULAR, INTERRUPTED_ATOMIC_WRITE, CONFLICTING_ATOMIC_FILES,
        TOO_LARGE, KEY_MISSING, AUTHENTICATION_FAILED, MALFORMED_SOURCE, UNSUPPORTED_SCHEMA,
        RECORD_LIMIT, UNREADABLE_ROOT,
    }
    internal data class Report(
        val sourceCount: Int,
        val recognizedCount: Int,
        val verifiedCount: Int,
        val backupOnlyCount: Int,
        val domainCounts: Map<String, Int>,
        val blockers: Map<Blocker, Int>,
    ) { val complete: Boolean get() = blockers.isEmpty() && sourceCount == verifiedCount }

    internal class Capture internal constructor(
        val report: Report,
        private val records: List<Record>,
        private val generation: String,
        private val decrypt: (String) -> ByteArray,
    ) {
        /** Closures hold only ciphertext paths, never plaintext or the old key. */
        fun groups(generation: String, checkpoint: () -> Unit = {}): List<(DataOutputStream) -> Unit> {
            require(report.complete && generation == this.generation)
            UUID.fromString(generation).also { require(it.toString() == generation) }
            return records.map { record ->
                { out ->
                    checkpoint()
                    val facts = readFacts(record, decrypt, checkpoint)
                    val encoded = facts.toString().toByteArray(Charsets.UTF_8)
                    try {
                        require(encoded.size <= LIMIT)
                        out.writeUTF(FORMAT)
                        out.writeUTF(DISPOSITION)
                        out.writeUTF(generation)
                        out.writeUTF(record.spec.domain)
                        out.writeUTF(record.logicalId)
                        out.writeUTF(record.form.name)
                        out.writeUTF(record.sha256)
                        out.writeInt(encoded.size)
                        out.write(encoded)
                    } finally { encoded.fill(0) }
                }
            }
        }
    }

    internal data class Record internal constructor(
        val spec: Spec,
        val logicalId: String,
        val form: SourceForm,
        val staged: File,
        val sha256: String,
    )

    internal class Spec internal constructor(
        val domain: String,
        val root: String,
        val dirs: List<String> = emptyList(),
        val encrypted: Boolean = true,
        val gzip: Boolean = false,
        val fixedFile: String? = null,
        val receipt: Boolean = false,
        val validator: (JsonObject) -> Unit,
        val project: (JsonObject) -> JsonObject = { it },
    )

    private fun <T> spec(domain: String, root: String, serializer: KSerializer<T>,
        dirs: List<String> = emptyList(), gzip: Boolean = false, fixedFile: String? = null,
        encrypted: Boolean = true, project: (JsonObject) -> JsonObject = { it },
    ) = Spec(domain, root, dirs, encrypted, gzip, fixedFile, false,
        { json -> strict.decodeFromJsonElement(serializer, json); Unit }, project)

    private fun objWithout(obj: JsonObject, vararg names: String) = JsonObject(obj - names.toSet())
    private fun historicalCacheConsent(obj: JsonObject): JsonObject {
        val hadReservation = obj["reservation"]?.let { it != JsonNull } ?: false
        val oldEnabled = obj["enabled"] ?: JsonPrimitive(true)
        return JsonObject(objWithout(obj, "reservation", "binding", "enabled", "continuous") +
            mapOf("oldConsentEnabled" to oldEnabled, "unresolvedReservation" to JsonPrimitive(hadReservation),
                "activation" to JsonPrimitive("REAUTH_REQUIRED"), "continuousWasEnabled" to (obj["continuous"] ?: JsonPrimitive(false))))
    }
    private fun historicalGrantBook(obj: JsonObject): JsonObject = buildJsonObject {
        // GrantBook.keys are an active device-local approval set, not historical permission.
        put("audit", obj["audit"] ?: JsonArray(emptyList()))
        put("discardedActiveGrantCount", JsonPrimitive((obj["keys"] as? JsonArray)?.size ?: 0))
        put("activation", JsonPrimitive("REAUTH_REQUIRED"))
    }
    private fun historicalFixedActions(obj: JsonObject): JsonObject {
        val plans = (obj["plans"] as? JsonObject) ?: JsonObject(emptyMap())
        return buildJsonObject {
            put("historicalPlans", JsonObject(plans.mapValues { (_, planValue) ->
                val plan = planValue.jsonObject
                val grant = plan["mcpRead"] as? JsonObject
                val safe = objWithout(plan, "mcpRead")
                // Omit binding and arguments, which would be a live replay recipe.
                if (grant == null) safe else JsonObject(safe + ("oldMcpTarget" to objWithout(grant, "binding", "arguments")))
            }))
            put("activation", JsonPrimitive("REAUTH_REQUIRED"))
        }
    }
    private fun safeSettingsRevision(obj: JsonObject): JsonObject {
        val known = setOf(
            "app.enableAutoTitle", "app.enableSuggestion", "app.enableAutoCompress",
            "app.autoCompressThreshold", "app.autoCompressTokenThreshold", "app.translateTargetLanguage",
            "assistant.name", "assistant.systemPrompt", "assistant.messageTemplate", "assistant.useAssistantAvatar",
            "assistant.temperature", "assistant.topP", "assistant.contextMessageLimit",
            "assistant.contextTokenBudgetOverride", "assistant.contextRecallTokenBudget",
            "assistant.contextMinimumRecentTurns", "assistant.streamOutput", "assistant.enableMemory",
            "assistant.useGlobalMemory", "assistant.autoConsolidateMemory", "assistant.enableRecentChatsReference",
            "assistant.reasoningLevel", "assistant.maxTokens", "assistant.enableWebSearch",
            "assistant.useGradientBackground", "assistant.backgroundOpacity", "assistant.enableTimeReminder",
            "assistant.timeReminderIntervalMinutes", "assistant.allowConversationSystemPrompt",
            "assistant.modeInjectionIds", "assistant.lorebookIds",
        )
        for (key in listOf("before", "after")) {
            val values = obj.getValue(key).jsonObject
            require(values.keys.all { it in known })
            require(values.values.all { v -> v is JsonPrimitive || v is JsonArray && v.all { it is JsonPrimitive } })
        }
        return obj
    }
    private fun noReplay(obj: JsonObject): JsonObject = buildJsonObject {
        put("historicalRecord", obj)
        put("activation", "NO_REPLAY")
    }
    private fun historicalAtomCursor(obj: JsonObject) = noReplay(JsonObject(
        objWithout(obj, "confirmedResendBasis") + ("hadResendAcknowledgement" to
            JsonPrimitive(obj["confirmedResendBasis"]?.let { it != JsonNull } == true))
    ))
    private fun historicalOfficialReviews(obj: JsonObject) = buildJsonObject {
        put("historicalRows", JsonArray((obj["rows"] as? JsonArray ?: JsonArray(emptyList())).map {
            objWithout(it.jsonObject, "access", "configuration")
        }))
        put("activation", "REAUTH_REQUIRED")
    }
    private fun historicalRuntime(obj: JsonObject): JsonObject = buildJsonObject {
        val tasks = (obj["tasks"] as? JsonArray) ?: JsonArray(emptyList())
        put("historicalTasks", JsonArray(tasks.map { v ->
            val task = v.jsonObject
            val active = listOf("activeToolLease", "resumeClaimId").any { task[it]?.let { x -> x != JsonNull } == true }
            JsonObject(objWithout(task, "activeToolLease", "resumeClaimId", "toolAutoRetryAllowed") +
                ("interruptedClaim" to JsonPrimitive(active)))
        }))
        put("attempts", obj["attempts"] ?: JsonArray(emptyList()))
        put("tools", obj["tools"] ?: JsonArray(emptyList()))
        put("activation", JsonPrimitive("NO_REPLAY"))
    }

    private fun fixedId(seed: String) = UUID.nameUUIDFromBytes(seed.toByteArray()).toString() + ".snapshot"
    private val specs by lazy {
        listOf(
            spec("M312.private-source-links", "vault-source-links", PrivateSourceRefs.serializer()),
            Spec("M313.device-write-receipt", "local-vault-write-receipts-v1", receipt = true, validator = {}),
            spec("M314.removed-window", "removed-windows", RemovedWindow.serializer(), gzip = true),
            spec("M314.removal-index", "removed-windows", RemovedAttachmentIndex.serializer(), listOf("attachments")),
            spec("M315.archive-rollback", "archive-rollback", ArchiveRollbackSnapshot.serializer()),
            spec("M316.delivery-ledger", "chat-outbox-v1", DeliveryLedger.serializer(), project = ::noReplay),
            spec("M317.compression-lease", "compression-leases-v1", CompressionLease.serializer(), project = ::noReplay),
            spec("M318.runtime-facts", "runtime", RuntimePersistedState.serializer(), fixedFile = "runtime-state.json",
                encrypted = false, project = ::historicalRuntime),
            spec("M319.cache-keepalive", "cache-keepalive-consent-v1", CacheKeepAliveConsent.serializer(), project = ::historicalCacheConsent),
            spec("M320.grant-audit", "grants", GrantBook.serializer(), fixedFile = fixedId("tool-grants-v1"), project = ::historicalGrantBook),
            spec("M321.memory-spending", "memory-meter", MemorySpending.serializer(), gzip = true, fixedFile = fixedId("memory-spending-v1")),
            spec("M322.atom-cursor-history", "atom-queue", AtomCursor.serializer(), project = ::historicalAtomCursor),
            spec("M323.review-progress", "galaxy-reviews", ReviewProgress.serializer(), gzip = true, project = ::noReplay),
            spec("M323.review-origin", "galaxy-reviews", ReviewOriginReceipts.serializer(), listOf("origins"), gzip = true),
            spec("M323.review-completed", "galaxy-reviews", ReviewIndex.serializer(), listOf("completed"), gzip = true),
            spec("M323.review-history-index", "galaxy-reviews", ReviewRunArchive.serializer(), listOf("history-index"), gzip = true),
            spec("M323.review-history", "galaxy-reviews", ReviewProgress.serializer(), listOf("history", "*"), gzip = true, project = ::noReplay),
            spec("M323.review-disposition", "galaxy-reviews", ReviewNoChangeDisposition.serializer(), listOf("dispositions", "*"), gzip = true),
            spec("M324.ledger-cursor", "memory-ledger-cursors", LedgerCursor.serializer()),
            spec("M324.ledger-dispatch", "memory-ledger-cursors", LedgerDispatchReceipt.serializer(), listOf("dispatch"), project = ::noReplay),
            spec("M326.official-review", "official-reviews", OfficialReviews.serializer(), fixedFile = fixedId("official-background-review-v1"), project = ::historicalOfficialReviews),
            spec("M327.fixed-action-history", "fixed-local-actions", FixedActions.serializer(), fixedFile = fixedId("fixed-local-actions-v1"),
                project = ::historicalFixedActions),
            spec("M336.atom-revision", "atom-revisions", AtomEditSnapshot.serializer()),
            spec("M337.galaxy-transfer", "galaxy-transfers", LegacyGalaxyTransferChange.serializer()),
            spec("M338.atom-merge", "atom-merges", AtomMergeSnapshot.serializer()),
            spec("M339.segment-revision", "segment-revisions", SegmentEdit.serializer()),
            spec("M339.segment-group", "segment-revisions", SegmentGroupSnapshot.serializer(), listOf("groups")),
            spec("M340.graph-edge-revision", "graph-edge-revisions", EdgeChange.serializer()),
            spec("M341.safe-settings-revision", "safe-settings-revisions", SafeSettingsChange.serializer(), listOf("*"), project = ::safeSettingsRevision),
            spec("M342.github-binding-revision", "github-binding-revisions", GitHubBindingChange.serializer(), listOf("*")),
            spec("M343.github-file-revision", "github-file-revisions", FileCommit.serializer()),
            spec("M344.now-revision", "now-revisions", NowBatchChange.serializer(), listOf("*"), gzip = true),
            spec("M345.favorite-revision", "favorite-revisions", FavoriteChange.serializer(), listOf("*")),
            spec("M346.task-revision", "task-revisions", TaskBatchChange.serializer(), listOf("*")),
            spec("M347.activity-policy-revision", "activity-policy-revisions", ActivityPolicyChange.serializer(), listOf("*")),
            spec("M348.project-revision", "project-revisions", ProjectChange.serializer()),
            spec("M348.project-batch", "project-revisions", ProjectBatchChange.serializer(), listOf("batch")),
            spec("M349.routing-revision", "routing-revisions", RoutingChange.serializer()),
            spec("M350.workspace-text-revision", "workspace-text-batches", WorkspaceTextBatchReceipt.serializer(), listOf("*")),
        )
    }

    /** Known directory shape must match exactly. '*' is one canonical UUID path component. */
    private fun uuid(value: String) = runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)
    private fun identify(root: String, path: List<String>): Spec? {
        val name = path.lastOrNull() ?: return null
        val base = name.removeSuffix(".bak")
        return specs.singleOrNull { s ->
            s.root == root && (s.encrypted || !name.endsWith(".bak")) && s.dirs.size == path.size - 1 &&
                s.dirs.zip(path.dropLast(1)).all { (pattern, v) -> if (pattern == "*") uuid(v) else pattern == v } &&
                when {
                    s.fixedFile != null -> base == s.fixedFile
                    s.receipt -> uuid(base)
                    else -> base.endsWith(".snapshot") && uuid(base.removeSuffix(".snapshot"))
                }
        }
    }

    private class ReadFailure(val blocker: Blocker) : IllegalStateException(blocker.name)

    /**
     * The fence declares every regular source in scoped roots, including unknown
     * files (never copy unknown payloads). A single unresolved file means no groups.
     * Caller owns staging cleanup after fence proof / sealed write.
     */
    suspend fun capture(scope: MigrationWriteFence.Scope, noBackupRoot: File, privateStaging: File): Capture =
        withContext(Dispatchers.IO) {
            captureWith(scope.generation, noBackupRoot, privateStaging,
                checkpoint = { scope.checkpoint() },
                declare = { scope.declareRawInput(it) },
                stage = { source, target -> scope.stageFile(source, target) },
                decrypt = ::decryptExistingKey)
        }

    // Test seam uses synthetic roots/ciphers; production exclusively calls capture() above.
    internal suspend fun captureWith(
        generation: String, noBackupRoot: File, privateStaging: File,
        checkpoint: suspend () -> Unit,
        declare: suspend (File) -> Unit,
        stage: suspend (File, File) -> Unit,
        decrypt: (String) -> ByteArray,
    ): Capture {
        require(privateStaging.isDirectory && !Files.isSymbolicLink(privateStaging.toPath()))
        require(uuid(generation))
        val blockers = linkedMapOf<Blocker, Int>()
        fun block(b: Blocker) { blockers[b] = (blockers[b] ?: 0) + 1 }
        val records = mutableListOf<Record>()
        val domainCounts = specs.associate { it.domain to 0 }.toMutableMap()
        var sourceCount = 0
        var recognizedCount = 0
        var backupOnlyCount = 0
        // No symlink traversal, no unchecked File.walk*, no accidental omission.
        data class Entry(val file: File, val root: String, val path: List<String>)
        for (rootName in specs.map { it.root }.distinct().sorted()) {
            checkpoint()
            val root = File(noBackupRoot, rootName)
            if (!Files.exists(root.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue
            if (Files.isSymbolicLink(root.toPath()) || !root.isDirectory) {
                block(Blocker.LINK_OR_NONREGULAR); continue
            }
            val pending = java.util.ArrayDeque<Entry>()
            pending += Entry(root, rootName, emptyList())
            val files = mutableListOf<Entry>()
            while (pending.isNotEmpty()) {
                checkpoint()
                val current = pending.removeFirst()
                if (Files.isSymbolicLink(current.file.toPath())) {
                    block(Blocker.LINK_OR_NONREGULAR); continue
                }
                if (current.file.isDirectory) {
                    if (current.path.size > 2) { block(Blocker.UNKNOWN_PATH); continue }
                    if (current.path.isNotEmpty() && specs.none { s ->
                            s.root == rootName && s.dirs.size >= current.path.size &&
                                s.dirs.take(current.path.size).zip(current.path).all { (p, v) -> if (p == "*") uuid(v) else p == v }
                        }) { block(Blocker.UNKNOWN_PATH); continue }
                    val list = current.file.listFiles()
                    if (list == null) { block(Blocker.UNREADABLE_ROOT); continue }
                    list.sortedBy { it.name }.forEach { child -> pending += Entry(child, rootName, current.path + child.name) }
                } else if (current.file.isFile) {
                    sourceCount++
                    if (sourceCount > MAX_RECORDS) throw IllegalStateException(Blocker.RECORD_LIMIT.name)
                    declare(current.file)
                    files += current
                } else block(Blocker.LINK_OR_NONREGULAR)
            }
            val groups = files.groupBy { entry ->
                entry.path.dropLast(1) + entry.path.last().removeSuffix(".bak").removeSuffix(".new")
            }
            for ((_, siblings) in groups) {
                checkpoint()
                if (siblings.any { it.file.name.endsWith(".new") || it.file.name.endsWith(".tmp") }) {
                    block(Blocker.INTERRUPTED_ATOMIC_WRITE); continue
                }
                if (siblings.size != 1) { block(Blocker.CONFLICTING_ATOMIC_FILES); continue }
                val e = siblings.single()
                val s = identify(e.root, e.path)
                if (s == null) { block(Blocker.UNKNOWN_PATH); continue }
                recognizedCount++
                if (e.file.length() > (if (s.encrypted) MAX_ENCRYPTED else LIMIT)) { block(Blocker.TOO_LARGE); continue }
                val form = if (e.file.name.endsWith(".bak")) SourceForm.LEGACY_BAK_ONLY else SourceForm.COMMITTED
                if (form == SourceForm.LEGACY_BAK_ONLY) backupOnlyCount++
                val target = File(privateStaging, "history-${sourceCount}-${recognizedCount}-${UUID.randomUUID()}.source")
                // Do not catch fence failures (including races): the entire capture must abort.
                stage(e.file, target)
                val hash = sha256(target)
                // Fixed route components already identify the domain; retain only dynamic identity components.
                val logical = s.dirs.zip(e.path.dropLast(1))
                    .filter { (pattern, _) -> pattern == "*" }.map { (_, value) -> value }
                    .joinToString("/").let { prefix ->
                    val n = e.path.last().removeSuffix(".bak").removeSuffix(".snapshot")
                    if (prefix.isEmpty()) n else "$prefix/$n"
                }
                val record = Record(s, logical, form, target, hash)
                try {
                    readFacts(record, decrypt) {}
                    records += record
                    domainCounts[s.domain] = (domainCounts[s.domain] ?: 0) + 1
                } catch (e: CancellationException) { throw e }
                catch (e: ReadFailure) { block(e.blocker) }
                catch (_: Exception) { block(Blocker.MALFORMED_SOURCE) }
            }
        }
        val report = Report(sourceCount, recognizedCount, records.size, backupOnlyCount, domainCounts.toMap(), blockers.toMap())
        return Capture(report, records.toList(), generation, decrypt)
    }

    private fun readFacts(record: Record, decrypt: (String) -> ByteArray, checkpoint: () -> Unit): JsonObject {
        checkpoint()
        val spec = record.spec
        require(record.staged.isFile && !Files.isSymbolicLink(record.staged.toPath()))
        val raw = record.staged.inputStream().use { readBounded(it, if (spec.encrypted) MAX_ENCRYPTED else LIMIT) }
        val actual = digest(raw)
        if (actual != record.sha256) { raw.fill(0); throw ReadFailure(Blocker.AUTHENTICATION_FAILED) }
        val clear = try {
            if (spec.encrypted) {
                val encoded = decodeUtf8(raw)
                try { decrypt(encoded) }
                catch (e: ReadFailure) { throw e }
                catch (_: Exception) { throw ReadFailure(Blocker.AUTHENTICATION_FAILED) }
            } else raw.copyOf()
        } finally { raw.fill(0) }
        try {
            if (clear.size > LIMIT) throw ReadFailure(Blocker.TOO_LARGE)
            val text = decodeUtf8(clear)
            if (spec.receipt) {
                val p = text.split('|')
                if (p.size != 4 || p[0] != record.logicalId ||
                    !p[1].matches(Regex("(journal|handoff|intent)/(true|false)")) ||
                    (p[2].isNotEmpty() && !uuid(p[2])) || p[3].toLongOrNull() == null)
                    throw ReadFailure(Blocker.MALFORMED_SOURCE)
                val time = p[3].toLong()
                if (time < 0 || (p[2].isEmpty() && time != 0L) || (p[2].isNotEmpty() && time == 0L))
                    throw ReadFailure(Blocker.MALFORMED_SOURCE)
                return buildJsonObject {
                    put("requestId", p[0]); put("operation", p[1]); put("time", time)
                    put("ref", if (p[2].isEmpty()) JsonNull else JsonPrimitive(p[2]))
                    put("dispatchDisposition", if (p[2].isEmpty()) "UNKNOWN_DO_NOT_REPLAY" else "COMMITTED_HISTORICAL")
                }
            }
            val body = if (text.startsWith("gzip1:")) {
                if (!spec.gzip) throw ReadFailure(Blocker.UNSUPPORTED_SCHEMA)
                val compressed = Base64.getDecoder().decode(text.removePrefix("gzip1:"))
                try { GZIPInputStream(compressed.inputStream()).use { stream ->
                    val decoded = readBounded(stream, LIMIT)
                    try { decodeUtf8(decoded) } finally { decoded.fill(0) }
                } } finally { compressed.fill(0) }
            } else text
            checkJsonDepth(body)
            val json = try {
                strict.parseToJsonElement(body) as? JsonObject ?: throw ReadFailure(Blocker.MALFORMED_SOURCE)
            } catch (e: ReadFailure) { throw e }
            catch (_: Exception) { throw ReadFailure(Blocker.MALFORMED_SOURCE) }
            // Old source ignores unknown keys. Migration does not: unknown fields
            // remain explicit blockers rather than silently dropped or reinterpreted.
            try { spec.validator(json) }
            catch (_: Exception) { throw ReadFailure(Blocker.UNSUPPORTED_SCHEMA) }
            checkpoint()
            return spec.project(json)
        } finally { clear.fill(0) }
    }

    private fun checkJsonDepth(s: String) {
        var depth = 0; var quoted = false; var escaped = false
        for (ch in s) {
            if (quoted) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') quoted = false
            } else when (ch) {
                '"' -> quoted = true
                '{', '[' -> { depth++; if (depth > MAX_DEPTH) throw ReadFailure(Blocker.TOO_LARGE) }
                '}', ']' -> { depth--; if (depth < 0) throw ReadFailure(Blocker.MALFORMED_SOURCE) }
            }
        }
        if (quoted || depth != 0) throw ReadFailure(Blocker.MALFORMED_SOURCE)
    }

    private fun readBounded(input: InputStream, limit: Int): ByteArray {
        val buffer = ByteArray(64 * 1024)
        val out = object : ByteArrayOutputStream() { fun wipe() { buf.fill(0) } }
        try {
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n > limit - out.size()) throw ReadFailure(Blocker.TOO_LARGE)
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        } finally { buffer.fill(0); out.wipe() }
    }
    private fun decodeUtf8(value: ByteArray): String = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(value)).toString()

    private fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

    private fun sha256(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(64 * 1024)
            try {
                while (true) { val n = stream.read(buffer); if (n < 0) break; hash.update(buffer, 0, n) }
            } finally { buffer.fill(0) }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Exact released SecretCipher v1 AES-GCM reader, intentionally not
     * SecretCipher.decrypt(): that helper creates a new key when alias is absent.
     * Migration must never generate or replace old device authority on read.
     */
    private fun decryptExistingKey(value: String): ByteArray {
        if (!value.startsWith("v1:")) throw ReadFailure(Blocker.UNSUPPORTED_SCHEMA)
        val packed = try { Base64.getDecoder().decode(value.removePrefix("v1:")) }
        catch (_: IllegalArgumentException) { throw ReadFailure(Blocker.MALFORMED_SOURCE) }
        try {
            if (packed.size < 12 + 16) throw ReadFailure(Blocker.MALFORMED_SOURCE)
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val key = ks.getKey("rikkahub_secret_cipher", null) as? SecretKey ?: throw ReadFailure(Blocker.KEY_MISSING)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, packed, 0, 12))
            return try { cipher.doFinal(packed, 12, packed.size - 12) }
            catch (_: Exception) { throw ReadFailure(Blocker.AUTHENTICATION_FAILED) }
        } finally { packed.fill(0) }
    }
}
