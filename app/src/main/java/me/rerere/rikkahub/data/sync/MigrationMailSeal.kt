package me.rerere.rikkahub.data.sync

import android.content.Context
import android.database.Cursor
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.db.entity.MailboxLetterLifecycle
import me.rerere.rikkahub.data.db.entity.mailboxAuthorId
import me.rerere.rikkahub.data.db.entity.mailboxEnvelope
import me.rerere.rikkahub.data.db.entity.mailboxRecipientId
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest

internal enum class MigrationMailSealBlocker {
    SNAPSHOT_UNVERIFIABLE,
    UNKNOWN_LETTER_AUTHORITY,
    INVALID_OPEN_STATE,
    UNLINKED_SOURCE,
    AMBIGUOUS_SOURCE,
    SOURCE_VERSION_MISSING,
    SOURCE_VERSION_CORRUPT,
    DUPLICATE_SOURCE_BYTES,
    UNKNOWN_SOURCE_STATE,
    DESTINATION_PAIRING_REQUIRED,
    CROSS_DOMAIN_COPY_REVIEW_REQUIRED,
}

/** Sanitized diagnostic only: no exception message, SQL, path, row ID, payload or cause. */
internal enum class MigrationMailSnapshotFailureStage {
    PRIVATE_STAGE_PATH, SQLITE_SIDECAR, SQLITE_OPEN, SCHEMA_VERSION,
    LETTER_ROWS, REGISTRY_ROWS, VERSION_ROWS, STATE_ROWS, EDGE_ROWS, PLAN_OR_CONTENT_READ,
}

internal data class MigrationMailSealInspection(
    val sealedLetters: Int,
    val protectedLetters: Int,
    val sealedSources: Int,
    val sourceVersions: Int,
    val tombstoneRecords: Int,
    val blockedReasons: Set<MigrationMailSealBlocker>,
    val requiresDestinationPairing: Boolean,
    /** No ordinary converter-readable DB should leave the old app unless this is true.
     * A paired partition does not by itself prove all non-mail copies have been removed. */
    val safeForOrdinarySnapshot: Boolean,
    val snapshotFailureStage: MigrationMailSnapshotFailureStage? = null,
)

internal data class MigrationMailSealReceipt(
    val sealedLetters: Int,
    val protectedLetters: Int,
    val sealedSources: Int,
    val sourceVersions: Int,
    val tombstoneRecords: Int,
    val protectedGroups: Int,
    val ciphertextByteCount: Long,
    val ciphertextSha256: String,
    val safeForOrdinarySnapshot: Boolean = false,
    val blockedReasons: Set<MigrationMailSealBlocker> =
        setOf(MigrationMailSealBlocker.CROSS_DOMAIN_COPY_REVIEW_REQUIRED),
)

/**
 * Old-side mailbox preflight operates only on detached cache snapshots. All mailbox rows
 * (including opened mail) are kept out of the ordinary converter-readable database, because
 * the same authority rule/alias can still matter after migration. The existing database,
 * source links, drafts, openedAt and tombstones are never changed by this implementation.
 *
 * Known source records must link uniquely and match their version bytes before encoding.
 * Content from FTS, tool outputs, imported files, other-domain user text and independently
 * copied sources requires a separate byte/provenance coverage review. Thus this phase
 * never marks an ordinary snapshot with mailbox material safe, even after encrypting the
 * known partition. A partial package may contain only an opaque, authenticated partition,
 * NOT the original SQLite file. No fallback to a user-readable ZIP password.
 */
internal object MigrationMailSeal {
    internal const val SOURCE_SCHEMA = 64 // actual 1252 released Room schema, not historical schema-export files
    private const val MAIL_APP = "infoset.mailbox"
    private const val MAIL_TYPE = "letter"
    private const val TARGET_PREFIX = "$MAIL_APP/$MAIL_TYPE/"
    private const val SOURCE_APP = "infoset.source"
    private const val SOURCE_TYPE = "document"
    private const val NATIVE_IMPORT_PREFIX = "source-mailbox:"
    private const val USER = "user:self"
    private const val MAX_CELL = 64 * 1024 * 1024
    private val legacySources = setOf("ai", "delayed_box", "monthly_life_letters", "historical_letter", "import")

    private data class Authority(val author: String?, val recipient: String?, val legacySource: String?)
    private data class Letter(
        val id: String, val source: String, val ref: String?, val unlockAt: Long,
        val openedAt: Long?, val authority: Authority, val restricted: Boolean,
    )

    private data class Source(
        val id: String, val targetKind: String, val target: String?, val version: Int,
        val hash: String, val state: String, val conflict: String?,
    )

    private data class Version(
        val id: String, val version: Int, val hash: String, val targetKind: String,
        val declaredBytes: Long, val actualBytes: Long,
    )
    private data class State(val app: String, val type: String, val id: String, val state: String)
    private data class Edge(
        val id: String, val ownerApp: String, val ownerType: String, val ownerId: String,
        val sourceApp: String, val sourceType: String, val sourceId: String,
    )

    private data class Plan(
        val letters: List<Letter>,
        val sourceIds: Set<String>,
        val versions: List<Version>,
        val states: List<State>,
        val edges: List<Edge>,
        val sourceToLetter: Map<String, String>,
        val blockers: Set<MigrationMailSealBlocker>,
    ) {
        fun inspection(): MigrationMailSealInspection {
            val hasMaterial = letters.isNotEmpty() || sourceIds.isNotEmpty() || versions.isNotEmpty() ||
                states.isNotEmpty() || edges.isNotEmpty()
            return MigrationMailSealInspection(
                sealedLetters = letters.count { it.restricted },
                protectedLetters = letters.size,
                sealedSources = sourceIds.size,
                sourceVersions = versions.size,
                tombstoneRecords = states.size,
                blockedReasons = blockers + if (hasMaterial) setOf(
                    MigrationMailSealBlocker.DESTINATION_PAIRING_REQUIRED,
                    MigrationMailSealBlocker.CROSS_DOMAIN_COPY_REVIEW_REQUIRED,
                ) else emptySet(),
                requiresDestinationPairing = hasMaterial,
                safeForOrdinarySnapshot = !hasMaterial && blockers.isEmpty(),
            )
        }
    }

    private class SnapshotFailure(val stage: MigrationMailSnapshotFailureStage) : IllegalStateException(stage.name)
    private inline fun <T> stage(reason: MigrationMailSnapshotFailureStage, block: () -> T): T = try {
        block()
    } catch (failure: SnapshotFailure) {
        throw failure
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        throw SnapshotFailure(reason)
    }

    fun analyze(context: Context, snapshot: File): MigrationMailSealInspection = try {
        withSnapshot(context, snapshot) { plan(it, System.currentTimeMillis()).inspection() }
    } catch (failure: Exception) {
        // Do not propagate SQLite errors/queries containing protected identifiers to UI/logs.
        MigrationMailSealInspection(
            0, 0, 0, 0, 0, setOf(MigrationMailSealBlocker.SNAPSHOT_UNVERIFIABLE),
            requiresDestinationPairing = false,
            safeForOrdinarySnapshot = false,
            snapshotFailureStage = (failure as? SnapshotFailure)?.stage ?: MigrationMailSnapshotFailureStage.PLAN_OR_CONTENT_READ,
        )
    }

    /**
     * Bounded direct-copy and typed-reference inventory for the outer logical exporter.
     * Only already detached cache payloads under this snapshot's staging tree are eligible.
     * The report never approves ordinary payload or exposes individual source content/IDs.
     */
    fun inspectCopies(
        context: Context,
        snapshot: File,
        detachedFiles: List<File> = emptyList(),
    ): MigrationMailCopyReport = try {
        requireCacheFile(context, snapshot, mustExist = true)
        val stageRoot = requireNotNull(snapshot.canonicalFile.parentFile)
        require(detachedFiles.size <= 10_000)
        val files = detachedFiles.map { candidate ->
            requireCacheFile(context, candidate, mustExist = true)
            candidate.canonicalFile.also { file ->
                require(file.path.startsWith(stageRoot.path + File.separator) &&
                    file != snapshot.canonicalFile)
            }
        }
        require(files.distinct().size == files.size)
        withSnapshot(context, snapshot) { db ->
            val plan = plan(db, System.currentTimeMillis())
            MigrationMailCopyInventory.inspect(db, plan.letters.mapTo(linkedSetOf()) { it.id },
                plan.sourceIds, files, plan.blockers.isEmpty())
        }
    } catch (failure: Exception) {
        MigrationMailCopyReport(
            0, 0, 0, emptyList(),
            setOf(MigrationMailCopyLimit.SNAPSHOT_UNVERIFIABLE,
                MigrationMailCopyLimit.FILE_INVENTORY_NOT_PROVEN_COMPLETE,
                MigrationMailCopyLimit.CROSS_DOMAIN_AUTHORITY_NOT_PROVEN),
            snapshotFailureStage = (failure as? SnapshotFailure)?.stage ?: MigrationMailSnapshotFailureStage.PRIVATE_STAGE_PATH,
        )
    }

    /**
     * Create the known opaque partition in the cache after authenticated pairing. Reads a
     * detached immutable DB only, validates source bytes, and checks snapshot hash before
     * and after. It is deliberately not a cross-domain redaction proof: the outer exporter
     * must not release its raw DB or unverified file copies.
     */
    suspend fun prepare(
        context: Context,
        snapshot: File,
        out: File,
        recipient: VerifiedMigrationMailRecipient,
    ): MigrationMailSealReceipt = withContext(Dispatchers.IO) {
        requireCacheFile(context, out, mustExist = false)
        requireCacheFile(context, snapshot, mustExist = true)
        require(!out.exists() && out.canonicalFile != snapshot.canonicalFile)
        val initial = MigrationMailSealCodec.fileDigest(snapshot)
        try {
            withSnapshot(context, snapshot) { db ->
                val plan = plan(db, System.currentTimeMillis())
                check(plan.blockers.isEmpty()) { "Mailbox migration has unresolved linkage or authority" }
                val inspection = plan.inspection()
                check(inspection.requiresDestinationPairing) { "No mailbox partition is needed" }
                verifyVersionBytes(db, plan.versions)
                val grouping = plan.letters.groupBy { it.authority }.entries.sortedBy { (_, letters) ->
                    letters.minOf { it.id }
                }
                val groups = grouping.map { (authority, letters) ->
                    val ids = letters.mapTo(sortedSetOf()) { it.id }
                    val sources = plan.sourceToLetter.filterValues(ids::contains).keys.toSortedSet()
                    val states = plan.states.filter { (it.app == MAIL_APP && it.id in ids) ||
                        (it.app == SOURCE_APP && it.id in sources) }
                    // References themselves contain identity only; the sealed copy is also
                    // retained as exact evidence. Duplicate IDs must be reconciled exactly.
                    val edges = plan.edges.filter { edgeInGroup(it, ids, sources) }
                    val writer: (DataOutputStream) -> Unit = { target ->
                        writeGroup(db, target, authority, ids, sources, states, edges)
                    }
                    writer
                }.toMutableList()
                val knownLetters = plan.letters.mapTo(hashSetOf()) { it.id }
                val orphanSources = plan.sourceToLetter.filterValues { it !in knownLetters }.keys.toSortedSet()
                val orphanStates = plan.states.filter { (it.app == MAIL_APP && it.id !in knownLetters) ||
                    (it.app == SOURCE_APP && it.id in orphanSources) }
                val orphanMailIds = orphanStates.filter { it.app == MAIL_APP }.mapTo(hashSetOf()) { it.id }
                val orphanEdges = plan.edges.filter { edge ->
                    (edge.ownerApp == MAIL_APP && edge.ownerId !in knownLetters) ||
                        (edge.sourceApp == MAIL_APP && edge.sourceId !in knownLetters) ||
                        edgeInGroup(edge, orphanMailIds, orphanSources)
                }
                if (orphanSources.isNotEmpty() || orphanStates.isNotEmpty() || orphanEdges.isNotEmpty()) {
                    groups += { output ->
                        // Missing bodies remain missing. Their original actor is not re-created;
                        // this authority is evidence-only and no actor is allowed to open it.
                        writeGroup(db, output, Authority(null, null, "tombstones-only"),
                            emptySet(), orphanSources, orphanStates, orphanEdges)
                    }
                }
                check(groups.isNotEmpty())
                val binding = recipient.claim(context)
                val receipt = MigrationMailSealCodec.write(out, binding, recipient.key, recipient.originSigning, groups)
                recipient.checkTrusted(context)
                check(MigrationMailSealCodec.fileDigest(snapshot) == initial) { "Mailbox snapshot changed during export" }
                MigrationMailSealReceipt(
                    inspection.sealedLetters, inspection.protectedLetters, inspection.sealedSources,
                    inspection.sourceVersions, inspection.tombstoneRecords,
                    receipt.groups, receipt.byteCount, receipt.sha256,
                )
            }
        } catch (e: CancellationException) {
            check(!out.exists() || out.delete()) { "Could not clear cancelled sealed export" }
            throw e
        } catch (_: Exception) {
            check(!out.exists() || out.delete()) { "Could not clear failed sealed export" }
            throw IllegalStateException("Mailbox migration partition was not completed")
        }
    }

    private fun requireCacheFile(context: Context, file: File, mustExist: Boolean) {
        val root = context.cacheDir.canonicalFile
        // The original/live app database must never become input or output here.
        val safe = file.canonicalFile
        require(safe.path.startsWith(root.path + File.separator) &&
            safe.parentFile?.isDirectory == true && (!mustExist || safe.isFile))
        require(safe != context.getDatabasePath(SQLiteConfiguration.DATABASE_NAME).canonicalFile)
    }

    private fun <T> withSnapshot(context: Context, file: File, action: (SQLiteDatabase) -> T): T {
        stage(MigrationMailSnapshotFailureStage.PRIVATE_STAGE_PATH) {
            requireCacheFile(context, file, mustExist = true)
        }
        stage(MigrationMailSnapshotFailureStage.SQLITE_SIDECAR) {
            require(listOf("-wal", "-shm", "-journal").none { File(file.path + it).exists() })
        }
        val db = stage(MigrationMailSnapshotFailureStage.SQLITE_OPEN) {
            val configuration = SQLiteConfiguration.configure(context,
                SQLiteDatabaseConfiguration(file.absolutePath, SQLiteDatabase.OPEN_READONLY))
            SQLiteDatabase.openDatabase(configuration, null) { error("Mailbox migration snapshot corrupt") }
        }
        return db.use {
            stage(MigrationMailSnapshotFailureStage.SCHEMA_VERSION) {
                db.query("PRAGMA user_version").use { cursor ->
                    check(cursor.moveToFirst() && cursor.getInt(0) == SOURCE_SCHEMA && !cursor.moveToNext())
                }
            }
            stage(MigrationMailSnapshotFailureStage.PLAN_OR_CONTENT_READ) { action(db) }
        }
    }

    private fun plan(db: SQLiteDatabase, now: Long): Plan {
        val blockers = linkedSetOf<MigrationMailSealBlocker>()
        val letters = stage(MigrationMailSnapshotFailureStage.LETTER_ROWS) { db.query("SELECT id,source,source_ref,unlock_at,opened_at,written_at FROM mailbox_letters").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val source = cursor.getString(1)
                    val ref = cursor.stringOrNull(2)
                    val unlock = cursor.getLong(3)
                    val opened = if (cursor.isNull(4)) null else cursor.getLong(4)
                    val entity = MailboxLetterEntity(cursor.getString(0), "", null, null, "", null,
                        unlock, cursor.getLong(5), opened, source, ref)
                    val author = entity.mailboxAuthorId()
                    val recipient = entity.mailboxRecipientId()
                    val envelope = entity.mailboxEnvelope()
                    val legacy = if (source in legacySources && envelope == null) source else null
                    val validAuthority = when (source) {
                        "mailbox_draft" -> envelope?.lifecycle == MailboxLetterLifecycle.DRAFT &&
                            !author.isNullOrBlank() && !recipient.isNullOrBlank() && author != recipient
                        "user_sent" -> author == USER && !recipient.isNullOrBlank() && recipient != USER
                        "assistant_sent" -> !author.isNullOrBlank() && author != USER && recipient == USER
                        in legacySources -> recipient == USER && author != USER
                        else -> false
                    }
                    val jsonRef = parseRef(ref)
                    val declaredSender = jsonRef?.get("senderId")?.let {
                        runCatching { it.jsonPrimitive.contentOrNull }.getOrNull()
                    }
                    val declaredAuthor = jsonRef?.get("authorId")?.let {
                        runCatching { it.jsonPrimitive.contentOrNull }.getOrNull()
                    }
                    val declaredRecipient = jsonRef?.get("recipientId")?.let {
                        runCatching { it.jsonPrimitive.contentOrNull }.getOrNull()
                    }
                    val authorityConflict =
                        (jsonRef?.containsKey("mailboxEnvelope") == true && envelope == null) ||
                            (source != "mailbox_draft" && envelope?.lifecycle == MailboxLetterLifecycle.DRAFT) ||
                            (declaredSender != null && declaredSender != author) ||
                            (declaredAuthor != null && declaredAuthor != author) ||
                            (declaredRecipient != null && declaredRecipient != recipient)
                    if (!validAuthority || authorityConflict || entity.id.isBlank() || entity.id.length > 512)
                        blockers += MigrationMailSealBlocker.UNKNOWN_LETTER_AUTHORITY
                    if (opened != null && (opened !in unlock..now || source == "mailbox_draft"))
                        blockers += MigrationMailSealBlocker.INVALID_OPEN_STATE
                    add(Letter(entity.id, source, ref, unlock, opened, Authority(author, recipient, legacy),
                        opened == null || unlock > now || source == "mailbox_draft"))
                }
            }
        }
        }
        val letterById = letters.associateBy { it.id }
        check(letterById.size == letters.size)
        val allSources = stage(MigrationMailSnapshotFailureStage.REGISTRY_ROWS) { db.query("""SELECT object_id,target_kind,target_ref,document_version,content_sha256,state,conflict_state
            FROM source_object_registry""".trimIndent()).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(Source(cursor.getString(0), cursor.getString(1), cursor.stringOrNull(2),
                    cursor.getInt(3), cursor.getString(4), cursor.getString(5), cursor.stringOrNull(6)))
            }
        }
        }
        val allVersions = stage(MigrationMailSnapshotFailureStage.VERSION_ROWS) { db.query("""SELECT object_id,document_version,content_sha256,target_kind,byte_count,length(bytes)
            FROM source_document_version""".trimIndent()).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(Version(cursor.getString(0), cursor.getInt(1), cursor.getString(2),
                    cursor.getString(3), cursor.getLong(4), if (cursor.isNull(5)) -1 else cursor.getLong(5)))
            }
        }
        }
        val allStates = stage(MigrationMailSnapshotFailureStage.STATE_ROWS) { db.query("SELECT source_app_id,source_object_type,source_object_id,state FROM object_source_state").use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(State(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3)))
            }
        }
        }
        val allEdges = stage(MigrationMailSnapshotFailureStage.EDGE_ROWS) { db.query("""SELECT id,owner_app_id,owner_object_type,owner_object_id,
            source_app_id,source_object_type,source_object_id FROM object_reference_edge""".trimIndent()).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(Edge(cursor.getString(0), cursor.getString(1), cursor.getString(2),
                    cursor.getString(3), cursor.getString(4), cursor.getString(5), cursor.getString(6)))
            }
        }
        }
        val sourcesById = allSources.associateBy { it.id }
        check(sourcesById.size == allSources.size)
        val mailSources = allSources.filter {
            it.targetKind == "mailbox" || it.target?.startsWith(TARGET_PREFIX) == true
        }.mapTo(linkedSetOf()) { it.id }
        mailSources += allVersions.filter { it.targetKind == "mailbox" }.map { it.id }
        val sourceToLetter = linkedMapOf<String, String>()
        val absentMailTombstones = allStates.filter { it.app == MAIL_APP && it.type == MAIL_TYPE &&
            it.state in setOf("DELETED", "UNRESTORED") && it.id !in letterById }.mapTo(hashSetOf()) { it.id }
        fun link(sourceId: String, letterId: String) {
            mailSources += sourceId
            val previous = sourceToLetter.putIfAbsent(sourceId, letterId)
            if (previous != null && previous != letterId) blockers += MigrationMailSealBlocker.AMBIGUOUS_SOURCE
            if (letterId !in letterById && letterId !in absentMailTombstones)
                blockers += MigrationMailSealBlocker.UNLINKED_SOURCE
        }
        for (source in allSources.filter { it.id in mailSources }) {
            val target = source.target
            if (source.targetKind != "mailbox" || target?.startsWith(TARGET_PREFIX) != true ||
                source.state !in setOf("IMPORTED", "MOVED", "UPDATE_AVAILABLE", "SOURCE_UNAVAILABLE") ||
                source.conflict != null) {
                blockers += MigrationMailSealBlocker.UNLINKED_SOURCE
            } else {
                link(source.id, requireNotNull(target).removePrefix(TARGET_PREFIX))
            }
        }
        // Explicit canonical source identifiers are never stripped/reinterpreted from an unrelated native ID.
        for (letter in letters.filter { it.source == "import" || it.id.startsWith(NATIVE_IMPORT_PREFIX) }) {
            val ref = parseRef(letter.ref)
            val objectId = ref?.get("sourceObjectId")?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            if (objectId.isNullOrBlank() || letter.id != NATIVE_IMPORT_PREFIX + objectId ||
                letter.source != "import" || sourceToLetter[objectId] != letter.id) {
                blockers += MigrationMailSealBlocker.UNLINKED_SOURCE
                if (!objectId.isNullOrBlank()) mailSources += objectId
                continue
            }
            val source = sourcesById[objectId]
            val version = ref?.get("documentVersion")?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
            val hash = ref?.get("contentHash")?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            val retained = allVersions.singleOrNull { it.id == objectId && it.version == version && it.hash == hash }
            if (source == null || version != source.version || retained == null ||
                (source.state in setOf("IMPORTED", "MOVED") && hash != source.hash)) {
                blockers += MigrationMailSealBlocker.AMBIGUOUS_SOURCE
            }
        }
        for (edge in allEdges.filter { it.ownerApp == MAIL_APP && it.ownerType == MAIL_TYPE &&
            it.sourceApp == SOURCE_APP && it.sourceType == SOURCE_TYPE }) {
            mailSources += edge.sourceId
            if (sourceToLetter[edge.sourceId] != edge.ownerId) {
                blockers += MigrationMailSealBlocker.AMBIGUOUS_SOURCE
            }
        }
        // Multiple unrelated registry identities cannot silently become aliases of one letter.
        if (sourceToLetter.values.groupingBy { it }.eachCount().values.any { it > 1 })
            blockers += MigrationMailSealBlocker.AMBIGUOUS_SOURCE
        val versions = allVersions.filter { it.id in mailSources }
        val versionsBySource = versions.groupBy { it.id }
        for (id in mailSources) {
            val source = sourcesById[id]
            val history = versionsBySource[id].orEmpty()
            if (source == null || sourceToLetter[id] == null)
                blockers += MigrationMailSealBlocker.UNLINKED_SOURCE
            val pinned = source?.let { row -> history.singleOrNull { it.version == row.version } }
            val targetLetter = sourceToLetter[id]?.let(letterById::get)
            val remoteMayDiffer = source?.state in setOf("UPDATE_AVAILABLE", "SOURCE_UNAVAILABLE")
            val nativeRef = targetLetter?.ref?.let(::parseRef)
            val nativePin = nativeRef?.get("contentHash")?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            val nativeVersion = nativeRef?.get("documentVersion")?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
            val pinVerified = source != null && pinned != null && source.version > 0 &&
                (pinned.hash == source.hash || (remoteMayDiffer &&
                    ((nativePin == pinned.hash && nativeVersion == pinned.version) ||
                        (targetLetter == null && sourceToLetter[id] in absentMailTombstones))))
            if (!pinVerified) blockers += MigrationMailSealBlocker.SOURCE_VERSION_MISSING
            if (history.map { it.version }.distinct().size != history.size ||
                history.any { it.declaredBytes < 0 || it.declaredBytes != it.actualBytes ||
                    it.actualBytes > MAX_CELL || !it.hash.matches(Regex("[0-9a-fA-F]{64}")) })
                blockers += MigrationMailSealBlocker.SOURCE_VERSION_CORRUPT
        }
        // The frozen local version, not a remotely advertised blob, is authoritative.
        // Verify physical bytes even in metadata-only readiness analysis; report only an enum.
        if (MigrationMailSealBlocker.SOURCE_VERSION_CORRUPT !in blockers &&
            runCatching { verifyVersionBytes(db, versions) }.isFailure)
            blockers += MigrationMailSealBlocker.SOURCE_VERSION_CORRUPT
        val mailHashes = versions.mapTo(hashSetOf()) { it.hash.lowercase() }
        if (allVersions.any { it.id !in mailSources && it.hash.lowercase() in mailHashes })
            blockers += MigrationMailSealBlocker.DUPLICATE_SOURCE_BYTES

        val states = allStates.filter { (it.app == MAIL_APP && it.type == MAIL_TYPE) ||
            (it.app == SOURCE_APP && it.type == SOURCE_TYPE && it.id in mailSources) }
        if (states.any { it.state !in setOf("DELETED", "UNRESTORED") })
            blockers += MigrationMailSealBlocker.UNKNOWN_SOURCE_STATE
        // A live letter and a tombstone claiming that exact native identity cannot be
        // resolved by migration heuristics. Preserve the old source, block activation.
        if (states.any { it.app == MAIL_APP && it.id in letterById })
            blockers += MigrationMailSealBlocker.AMBIGUOUS_SOURCE
        val edges = allEdges.filter {
            (it.ownerApp == MAIL_APP && it.ownerType == MAIL_TYPE) ||
                (it.sourceApp == MAIL_APP && it.sourceType == MAIL_TYPE) ||
                (it.ownerApp == SOURCE_APP && it.ownerType == SOURCE_TYPE && it.ownerId in mailSources) ||
                (it.sourceApp == SOURCE_APP && it.sourceType == SOURCE_TYPE && it.sourceId in mailSources)
        }
        return Plan(letters, mailSources, versions, states, edges, sourceToLetter, blockers)
    }

    private fun parseRef(text: String?): JsonObject? = runCatching {
        Json.parseToJsonElement(text.orEmpty()).jsonObject
    }.getOrNull()

    private fun edgeInGroup(edge: Edge, letters: Set<String>, sources: Set<String>) =
        (edge.ownerApp == MAIL_APP && edge.ownerType == MAIL_TYPE && edge.ownerId in letters) ||
            (edge.sourceApp == MAIL_APP && edge.sourceType == MAIL_TYPE && edge.sourceId in letters) ||
            (edge.ownerApp == SOURCE_APP && edge.ownerType == SOURCE_TYPE && edge.ownerId in sources) ||
            (edge.sourceApp == SOURCE_APP && edge.sourceType == SOURCE_TYPE && edge.sourceId in sources)

    private fun verifyVersionBytes(db: SQLiteDatabase, versions: List<Version>) {
        for (version in versions) {
            db.query("SELECT bytes FROM source_document_version WHERE object_id=? AND document_version=?",
                arrayOf<Any?>(version.id, version.version)).use { cursor ->
                check(cursor.moveToFirst())
                val bytes = cursor.getBlob(0)
                try {
                    check(bytes.size.toLong() == version.declaredBytes)
                    val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
                        "%02x".format(it.toInt() and 0xff)
                    }
                    check(actual.equals(version.hash, true) && !cursor.moveToNext())
                } finally {
                    bytes.fill(0)
                }
            }
        }
    }

    private fun writeGroup(
        db: SQLiteDatabase, output: DataOutputStream, authority: Authority, letters: Set<String>,
        sources: Set<String>, states: List<State>, edges: List<Edge>,
    ) {
        // Framing uses type/length-delimited values, preserves NULL vs empty and exact bytes.
        // Authority identifiers stay inside the encryption, not in filenames or headers.
        output.writeUTF("MAIL-ROWS-V1")
        output.writeNullableText(authority.author)
        output.writeNullableText(authority.recipient)
        output.writeNullableText(authority.legacySource)
        output.writeInt(letters.size)
        letters.sorted().forEach { id ->
            writeRows(db, output, "mailbox_letters", "id=?", arrayOf(id))
        }
        output.writeInt(sources.size)
        sources.sorted().forEach { id ->
            writeRows(db, output, "source_object_registry", "object_id=?", arrayOf(id))
            writeRows(db, output, "source_document_version", "object_id=?", arrayOf(id))
            writeRows(db, output, "source_import_receipt", "object_id=?", arrayOf(id))
        }
        output.writeInt(states.size)
        states.sortedWith(compareBy<State> { it.app }.thenBy { it.type }.thenBy { it.id }).forEach { state ->
            writeRows(db, output, "object_source_state",
                "source_app_id=? AND source_object_type=? AND source_object_id=?",
                arrayOf(state.app, state.type, state.id))
        }
        output.writeInt(edges.size)
        edges.sortedBy { it.id }.forEach { edge ->
            writeRows(db, output, "object_reference_edge", "id=?", arrayOf(edge.id))
        }
    }

    // Tables and key predicates come only from the fixed calls above, never source content.
    private fun writeRows(
        db: SQLiteDatabase, output: DataOutputStream, table: String, where: String, args: Array<String>,
    ) {
        db.query("SELECT * FROM $table WHERE $where", args).use { cursor ->
            output.writeUTF(table)
            output.writeInt(cursor.columnCount)
            cursor.columnNames.forEach(output::writeUTF)
            output.writeInt(cursor.count)
            while (cursor.moveToNext()) {
                for (i in 0 until cursor.columnCount) {
                    when (val type = cursor.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> output.writeByte(type)
                        Cursor.FIELD_TYPE_INTEGER -> {
                            output.writeByte(type)
                            output.writeLong(cursor.getLong(i))
                        }
                        Cursor.FIELD_TYPE_FLOAT -> {
                            output.writeByte(type)
                            output.writeDouble(cursor.getDouble(i))
                        }
                        Cursor.FIELD_TYPE_STRING -> {
                            output.writeByte(type)
                            output.writeBounded(cursor.getString(i).toByteArray(Charsets.UTF_8))
                        }
                        Cursor.FIELD_TYPE_BLOB -> {
                            output.writeByte(type)
                            val bytes = cursor.getBlob(i)
                            try { output.writeBounded(bytes) } finally { bytes.fill(0) }
                        }
                        else -> error("Unsupported mailbox row cell")
                    }
                }
            }
        }
    }

    private fun Cursor.stringOrNull(i: Int) = if (isNull(i)) null else getString(i)
    private fun DataOutputStream.writeNullableText(value: String?) {
        writeBoolean(value != null)
        if (value != null) writeBounded(value.toByteArray(Charsets.UTF_8))
    }

    private fun DataOutputStream.writeBounded(bytes: ByteArray) {
        require(bytes.size <= MAX_CELL)
        writeInt(bytes.size)
        write(bytes)
    }
}
