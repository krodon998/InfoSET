package me.rerere.rikkahub.data.sync

import android.content.Context
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import android.system.Os
import kotlinx.serialization.json.*
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.UUID

/** Old-install evidence, NOT a new workspace or permission import format.
 * No SSH, external mounts, credentials or active shell commands are consulted.
 * All file and reference metadata, including unclassified output bytes, must be
 * emitted ONLY in the authenticated recipient envelope with no runtime grants. */
internal object MigrationWorkspaceDraft {
    const val FORMAT = "OLD-WORKSPACE-DRAFT-1"
    private const val MAX_JSON = 16 * 1024 * 1024
    private const val MAX_ENTRIES = 50_000
    private const val MAX_DEPTH = 128
    private const val MAX_VALUE = 16 * 1024 * 1024
    enum class Domain { WORKSPACE_FILES, TOOL_OUTPUTS, TOOL_OUTPUTS_RETAINED }
    data class Stamp(val device: Long, val inode: Long, val links: Long, val mode: Int, val millis: Long)
    data class Problem(val code: String, val subject: String)
    data class Workspace(val id: String, val root: String, val name: String, val type: String,
        val status: String, val created: Long, val updated: Long, val accessed: Long?,
        val compatibility: Boolean, val mounts: String, val approvalOverrides: String)
    data class Indexed(val id: Long, val path: String, val name: String, val mime: String,
        val size: Long, val created: Long, val updated: Long)
    data class Reference(val filename: String, val conversation: String, val assistant: String,
        val node: String, val message: String, val call: String, val part: Int, val output: Int,
        val declaredChars: Long, val preview: String)
    data class Entry(val domain: Domain, val ownerWorkspaceId: String?, val path: String,
        val directory: Boolean, val stamp: Stamp, val indexed: Indexed?, val file: File?,
        val size: Long, val sha: String?, val disposition: String)
    data class Captured(val workspaces: List<Workspace>, val entries: List<Entry>,
        val references: List<Reference>, val blockers: List<Problem>) {
        val reasonCounts: Map<String, Int> get() = blockers.groupingBy { it.code }.eachCount()
    }
    data class TreeEntry(val path: String, val source: File, val directory: Boolean, val stamp: Stamp)
    data class Tree(val entries: List<TreeEntry>, val blockers: List<Problem>)

    internal fun validRoot(name: String) = name.matches(Regex("[A-Za-z0-9._-]+")) && name != "." && name != ".."
    internal fun validRelative(path: String) = path.isNotEmpty() && '\\' !in path &&
        path.split('/').none { it.isEmpty() || it == "." || it == ".." || '\u0000' in it }
    internal fun validOutput(name: String) = name.endsWith(".txt") && runCatching {
        UUID.fromString(name.removeSuffix(".txt")).toString() == name.removeSuffix(".txt")
    }.getOrDefault(false)

    private fun stamp(file: File): Stamp = Os.lstat(file.absolutePath).let {
        Stamp(it.st_dev, it.st_ino, it.st_nlink, it.st_mode, Files.getLastModifiedTime(file.toPath(), NOFOLLOW_LINKS).toMillis())
    }

    /** Mount points in this process, including same-device bind mounts. An
     * unreadable mount table is not evidence of absence; no traversal then. */
    internal fun mountPaths(lines: Sequence<String>): Set<Path> = lines.map { line ->
        val columns = line.split(' ')
        require(columns.size >= 6 && " - " in line) { "MIGRATION_MOUNT_TABLE_INVALID" }
        val path = Regex("\\\\([0-7]{3})").replace(columns[4]) { m -> m.groupValues[1].toInt(8).toChar().toString() }
        File(path).toPath().toAbsolutePath().normalize()
    }.toSet().also { require(it.isNotEmpty()) { "MIGRATION_MOUNT_TABLE_EMPTY" } }

    /** No following links, hard-link aliases, external or bind mount crossing,
     * unbounded trees, or paths that cannot be represented unambiguously. */
    internal fun inventory(root: File, base: File, mounts: Set<Path>,
        identify: (File) -> Stamp): Tree {
        val output = mutableListOf<TreeEntry>()
        val problems = mutableListOf<Problem>()
        val basePath = base.toPath().toAbsolutePath().normalize()
        val rootPath = root.toPath().toAbsolutePath().normalize()
        require(rootPath.startsWith(basePath) && rootPath != basePath)
        fun fail(code: String, at: String) { problems += Problem(code, at) }
        fun contained(path: Path): Boolean {
            if (mounts.any { it != basePath && it.startsWith(basePath) && path.startsWith(it) }) return false
            var p = path
            while (p != basePath) {
                if (Files.isSymbolicLink(p)) return false
                p = p.parent ?: return false
            }
            return true
        }
        if (!contained(rootPath)) return Tree(emptyList(), listOf(Problem("ALIAS_OR_MOUNT", "")))
        if (!Files.exists(rootPath, NOFOLLOW_LINKS)) return Tree(emptyList(), listOf(Problem("MISSING_ROOT", "")))
        val baseline = try { identify(base) } catch (_: Exception) {
            return Tree(emptyList(), listOf(Problem("ROOT_IDENTITY_UNAVAILABLE", "")))
        }
        val seen = mutableSetOf<Pair<Long, Long>>()
        var visited = 0
        fun walk(file: File, relative: String, depth: Int) {
            if (++visited > MAX_ENTRIES || depth > MAX_DEPTH) throw IllegalStateException("MIGRATION_WORKSPACE_INVENTORY_LIMIT")
            val path = file.toPath().toAbsolutePath().normalize()
            if (!contained(path)) { fail("ALIAS_OR_MOUNT", relative); return }
            if (relative.isNotEmpty() && !validRelative(relative)) { fail("UNREPRESENTABLE_PATH", relative); return }
            val info = try { identify(file) } catch (_: Exception) { fail("FILE_IDENTITY_UNAVAILABLE", relative); return }
            if (info.device != baseline.device) { fail("ALIAS_OR_MOUNT", relative); return }
            if (Files.isRegularFile(path, NOFOLLOW_LINKS) && info.links != 1L) { fail("SPECIAL_OR_HARDLINK", relative); return }
            if (!seen.add(info.device to info.inode)) { fail("ALIAS_OR_MOUNT", relative); return }
            if (Files.isDirectory(path, NOFOLLOW_LINKS)) {
                if (relative.isNotEmpty()) output += TreeEntry(relative, file, true, info)
                val children = file.listFiles() ?: run { fail("DIRECTORY_UNREADABLE", relative); return }
                children.sortedBy { it.name }.forEach { child -> walk(child, if (relative.isEmpty()) child.name else "$relative/${child.name}", depth + 1) }
            } else if (Files.isRegularFile(path, NOFOLLOW_LINKS) && info.links == 1L && relative.isNotEmpty()) {
                output += TreeEntry(relative, file, false, info)
            } else fail("SPECIAL_OR_HARDLINK", relative)
        }
        walk(root, "", 0)
        return Tree(output, problems)
    }

    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
    private val marker = Regex("""\[Tool output truncated: ([0-9]+) characters total]\nFull output saved to: /tool_outputs/([^\n]+)\nUse shell to read: `cat /tool_outputs/([^\n]+)`\nUse shell to search: `grep "pattern" /tool_outputs/([^\n]+)`\n\n""")
    /** Only a structured local tool output with the exact writer's marker can
     * associate a file. Even this is a historical association, not permission. */
    internal fun scanReferences(json: String, conversation: String, assistant: String, node: String): List<Reference> {
        // ConversationRepository.encodeMessageNodePayload writes the current
        // {messages,reactions} envelope; old archives stored an array directly.
        // Inspect exact JSON rather than round-tripping typed objects (which
        // could assign defaults or silently discard future structured fields).
        val messages = when (val payload = Json.parseToJsonElement(json)) {
            is JsonArray -> payload
            is JsonObject -> {
                require(payload["reactions"] == null || payload["reactions"] is JsonArray) { "MIGRATION_NODE_FORMAT" }
                payload["messages"] as? JsonArray ?: error("MIGRATION_NODE_FORMAT")
            }
            else -> error("MIGRATION_NODE_FORMAT")
        }
        return buildList {
            for (messageElement in messages) {
                val message = messageElement as? JsonObject ?: error("MIGRATION_MESSAGE_FORMAT")
                val messageId = message.text("id") ?: error("MIGRATION_MESSAGE_ID")
                val parts = message["parts"] as? JsonArray ?: error("MIGRATION_MESSAGE_PARTS")
                for ((pi, partElement) in parts.withIndex()) {
                    val part = partElement as? JsonObject ?: error("MIGRATION_PART_FORMAT")
                    if (part.text("type") != "tool") continue
                    val call = part.text("toolCallId") ?: error("MIGRATION_TOOL_ID")
                    val outputs = when (val value = part["output"]) {
                        null -> JsonArray(emptyList())
                        is JsonArray -> value
                        else -> error("MIGRATION_TOOL_OUTPUT_FORMAT")
                    }
                    for ((oi, out) in outputs.withIndex()) {
                        val obj = out as? JsonObject ?: continue
                        if (obj.text("type") != "text") continue
                        val value = obj.text("text") ?: continue
                        val match = marker.find(value)?.takeIf { it.range.first == 0 } ?: continue
                        val n = match.groupValues[2]
                        if (!validOutput(n) || match.groupValues[3] != n || match.groupValues[4] != n) continue
                        val declared = match.groupValues[1].toLongOrNull()?.takeIf { it > 32 * 1024 } ?: continue
                        val preview = value.substring(match.range.last + 1)
                        if (preview.length !in 1..4096) continue
                        add(Reference(n, conversation, assistant, node, messageId, call, pi, oi, declared, preview))
                    }
                }
            }
        }
    }

    internal fun previewMatches(file: File, ref: Reference): Boolean = runCatching {
        // Writer's Kotlin UTF-16 character preview. A cut surrogate may have
        // been replaced on disk, so fail closed on any disagreement.
        file.reader(Charsets.UTF_8).use { reader ->
            val prefix = CharArray(ref.preview.length)
            var i = 0
            while (i < prefix.size) { val n = reader.read(prefix, i, prefix.size - i); if (n < 0) return false; i += n }
            String(prefix) == ref.preview
        }
    }.getOrDefault(false)

    suspend fun stage(context: Context, scope: MigrationWriteFence.Scope, snapshot: File, privateStage: File): Captured {
        require(privateStage.isDirectory && !Files.isSymbolicLink(privateStage.toPath()) &&
            privateStage.canonicalFile.toPath().startsWith(context.cacheDir.canonicalFile.toPath()) &&
            snapshot.isFile && !Files.isSymbolicLink(snapshot.toPath()) &&
            snapshot.canonicalFile.toPath().startsWith(context.cacheDir.canonicalFile.toPath()))
        val problems = mutableListOf<Problem>()
        val workspaces = mutableListOf<Workspace>()
        val refs = mutableListOf<Reference>()
        val indices = mutableMapOf<String, Indexed>()
        scope.checkpoint()
        require(listOf("-wal", "-shm", "-journal").none { File(snapshot.path + it).exists() })
        val snapshotSha = MigrationMailSealCodec.fileDigest(snapshot)
        val configuration = SQLiteConfiguration.configure(context,
            SQLiteDatabaseConfiguration(snapshot.absolutePath, SQLiteDatabase.OPEN_READONLY))
        SQLiteDatabase.openDatabase(configuration, null) { error("MIGRATION_WORKSPACE_SNAPSHOT_UNREADABLE") }.use { db ->
            db.query("PRAGMA user_version").use { c -> check(c.moveToFirst() && c.getInt(0) == MigrationMailSeal.SOURCE_SCHEMA && !c.moveToNext()) }
            db.query("SELECT id,root,name,type,shell_status,created_at,updated_at,last_access_at,shell_compatibility_mode,storage_mounts,tool_approvals FROM workspaces ORDER BY id").use { c ->
                while (c.moveToNext()) {
                    scope.checkpoint(); require(workspaces.size < MAX_ENTRIES)
                    val w = Workspace(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5), c.getLong(6),
                        if (c.isNull(7)) null else c.getLong(7), c.getInt(8) != 0, c.getString(9), c.getString(10))
                    workspaces += w
                    if (w.mounts != "[]") problems += Problem("EXTERNAL_MOUNT_REGRANT_REQUIRED", w.id)
                }
            }
            db.query("SELECT id,relative_path,display_name,mime_type,size_bytes,created_at,updated_at FROM managed_files WHERE folder IN ('workspaces','tool_outputs') OR relative_path LIKE 'workspaces/%' OR relative_path LIKE 'tool_outputs/%' ORDER BY id").use { c ->
                while (c.moveToNext()) {
                    scope.checkpoint(); require(indices.size < MAX_ENTRIES)
                    val indexed = Indexed(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5), c.getLong(6))
                    check(indices.put(indexed.path, indexed) == null)
                }
            }
            // Bounded cursor: never pull oversized payloads into CursorWindow.
            db.query("SELECT n.id,n.conversation_id,c.assistant_id,CASE WHEN length(CAST(n.messages AS BLOB)) <= $MAX_JSON THEN n.messages ELSE NULL END FROM message_node n LEFT JOIN ConversationEntity c ON n.conversation_id=c.id ORDER BY n.id").use { c ->
                while (c.moveToNext()) {
                    scope.checkpoint()
                    if (c.isNull(2) || c.isNull(3)) { problems += Problem("NODE_REFERENCE_SCAN_UNAVAILABLE", c.getString(0)); continue }
                    val found = try { scanReferences(c.getString(3), c.getString(1), c.getString(2), c.getString(0)) }
                    catch (_: Exception) { problems += Problem("NODE_REFERENCE_SCAN_UNAVAILABLE", c.getString(0)); continue }
                    require(refs.size + found.size <= MAX_ENTRIES); refs += found
                }
            }
            db.query("SELECT id FROM ConversationEntity WHERE nodes IS NOT NULL AND trim(nodes) NOT IN ('','[]')").use { c ->
                while (c.moveToNext()) { scope.checkpoint(); problems += Problem("LEGACY_INLINE_NODE_SCAN_UNAVAILABLE", c.getString(0)) }
            }
        }
        check(MigrationMailSealCodec.fileDigest(snapshot) == snapshotSha) { "MIGRATION_WORKSPACE_SNAPSHOT_CHANGED" }
        val entries = mutableListOf<Entry>()
        val foundIndex = mutableSetOf<String>()
        val foundOutput = mutableSetOf<String>()
        val mountSet = try { File("/proc/self/mountinfo").useLines { mountPaths(it) } } catch (_: Exception) {
            problems += Problem("LOCAL_MOUNT_BOUNDARIES_UNAVAILABLE", "")
            return Captured(workspaces, emptyList(), refs, problems)
        }
        val base = context.filesDir.canonicalFile
        fun localBoundary(path: File): Boolean {
            val p = path.toPath().toAbsolutePath().normalize()
            val b = base.toPath()
            if (!p.startsWith(b) || mountSet.any { it != b && it.startsWith(b) && p.startsWith(it) }) return false
            var current = p
            while (current != b) {
                if (Files.isSymbolicLink(current)) return false
                current = current.parent ?: return false
            }
            return true
        }
        suspend fun capture(domain: Domain, workspace: Workspace?, actual: TreeEntry, disposition: String) {
            scope.checkpoint(); require(entries.size < MAX_ENTRIES)
            val indexPath = if (domain == Domain.TOOL_OUTPUTS_RETAINED) "tool_outputs/${actual.source.name}" else actual.source.relativeTo(base).invariantSeparatorsPath
            val index = indices[indexPath]
            if (index != null) foundIndex += indexPath
            if (actual.directory) {
                entries += Entry(domain, workspace?.id, actual.path, true, actual.stamp, index, null, 0, null, disposition); return
            }
            scope.declareRawInput(actual.source)
            val hash = scope.expectFile(actual.source)
            val target = File(privateStage, "workspace-${entries.size}.bin")
            scope.stageFile(actual.source, target)
            check(stamp(actual.source) == actual.stamp) { "MIGRATION_WORKSPACE_SOURCE_IDENTITY_CHANGED" }
            if (index != null && index.size != target.length()) problems += Problem("MANAGED_FILE_SIZE_MISMATCH", indexPath)
            val effective = if (domain != Domain.WORKSPACE_FILES && disposition == "REFERENCED_NO_RUNTIME_GRANT" &&
                refs.filter { it.filename == actual.source.name }.any { !previewMatches(target, it) }) {
                problems += Problem("OUTPUT_REFERENCE_MISMATCH", actual.path)
                "OPAQUE_QUARANTINE_NO_RUNTIME_GRANT"
            } else disposition
            entries += Entry(domain, workspace?.id, actual.path, false, actual.stamp, index, target, target.length(), hash, effective)
        }
        val workspaceBase = File(base, "workspaces")
        val declaredRoots = workspaces.map { it.root }.toSet()
        if (!localBoundary(workspaceBase)) problems += Problem("WORKSPACE_BASE_ALIAS", "")
        else workspaceBase.listFiles()?.filter { it.name !in declaredRoots }?.forEach { problems += Problem("ORPHAN_WORKSPACE_ROOT", it.name) }
        for (w in workspaces) {
            scope.checkpoint()
            if (w.type != "LOCAL") { problems += Problem("REMOTE_OR_UNKNOWN_WORKSPACE_NOT_READ", w.id); continue }
            if (!validRoot(w.root)) { problems += Problem("INVALID_WORKSPACE_ROOT", w.id); continue }
            val dir = File(workspaceBase, w.root)
            if (!localBoundary(dir)) { problems += Problem("WORKSPACE_ROOT_ALIAS_OR_MOUNT", w.id); continue }
            dir.listFiles()?.filter { it.name !in setOf("files", "linux", "tmp") }?.forEach {
                problems += Problem("UNKNOWN_WORKSPACE_PATH", "${w.id}/${it.name}")
            }
            val tree = inventory(File(dir, "files"), base, mountSet, ::stamp)
            tree.blockers.forEach { problems += it.copy(subject = "${w.id}/${it.subject}") }
            // Do not read or enumerate Linux rootfs content: without install
            // baseline it cannot be distinguished from unique user changes.
            for ((name, code) in listOf("linux" to "ROOTFS_CONTENT_UNCLASSIFIED", "tmp" to "TEMP_CONTENT_UNCLASSIFIED")) {
                val area = File(dir, name)
                if (!localBoundary(area) || Files.exists(area.toPath(), NOFOLLOW_LINKS) && area.list()?.isNotEmpty() != false)
                    problems += Problem(code, w.id)
            }
            for (entry in tree.entries) capture(Domain.WORKSPACE_FILES, w, entry, "NO_RUNTIME_GRANT")
        }
        val outputRoot = File(base, "tool_outputs")
        val referenceByName = refs.groupBy { it.filename }
        val outputCandidates = mutableListOf<Pair<Domain, TreeEntry>>()
        if (!localBoundary(outputRoot)) problems += Problem("OUTPUT_ROOT_ALIAS_OR_MOUNT", "")
        else if (Files.exists(outputRoot.toPath(), NOFOLLOW_LINKS)) {
            val tree = inventory(outputRoot, base, mountSet, ::stamp)
            problems += tree.blockers
            for (entry in tree.entries) {
                if (entry.directory || !validOutput(entry.path)) { problems += Problem("UNKNOWN_OUTPUT_PATH", entry.path); continue }
                outputCandidates += Domain.TOOL_OUTPUTS to entry
            }
        }
        val privateBase = context.noBackupFilesDir.canonicalFile
        val retainedRoot = File(privateBase, ToolOutputStartupRetention.RETAINED)
        if (Files.exists(retainedRoot.toPath(), NOFOLLOW_LINKS)) {
            val retained = inventory(retainedRoot, privateBase, mountSet, ::stamp)
            problems += retained.blockers
            for (e in retained.entries) {
                val components = e.path.split('/')
                val batch = components.first()
                val validBatch = runCatching { UUID.fromString(batch).toString() == batch }.getOrDefault(false)
                if (e.directory && components.size == 1 && validBatch) continue
                if (e.directory || components.size != 2 || !validBatch || !validOutput(components.last())) {
                    problems += Problem("UNKNOWN_RETAINED_OUTPUT_PATH", e.path); continue
                }
                outputCandidates += Domain.TOOL_OUTPUTS_RETAINED to e
            }
        }
        // A failed atomic withdrawal leaves the original directory untouched,
        // and both live writer and local bind point at a new private namespace.
        // Prior fallback sessions are never mounted again; preserve bytes with
        // the same no-grant reference reconciliation as retained batches.
        privateBase.listFiles()?.filter { it.name.startsWith(ToolOutputStartupRetention.FALLBACK_PREFIX) }?.sortedBy { it.name }?.forEach { fallback ->
            scope.checkpoint()
            val id = fallback.name.removePrefix(ToolOutputStartupRetention.FALLBACK_PREFIX)
            if (!runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)) {
                problems += Problem("UNKNOWN_OUTPUT_FALLBACK_ROOT", fallback.name)
            } else {
                problems += Problem("OUTPUT_STARTUP_CUSTODY_FALLBACK", id)
                val tree = inventory(fallback, privateBase, mountSet, ::stamp)
                problems += tree.blockers
                for (entry in tree.entries) {
                    if (entry.directory || !validOutput(entry.path)) { problems += Problem("UNKNOWN_OUTPUT_PATH", "fallback/$id/${entry.path}"); continue }
                    outputCandidates += Domain.TOOL_OUTPUTS_RETAINED to entry.copy(path = "fallback/$id/${entry.path}")
                }
            }
        }
        val multiplicity = outputCandidates.groupingBy { it.second.source.name }.eachCount()
        for ((domain, entry) in outputCandidates) {
            val name = entry.source.name
            foundOutput += name
            val known = referenceByName[name].orEmpty()
            val code = when {
                multiplicity.getValue(name) > 1 -> "OUTPUT_NAME_AMBIGUOUS"
                known.isEmpty() -> "OUTPUT_AUTHORITY_UNPROVEN"
                else -> null
            }
            val disposition = if (code == null) "REFERENCED_NO_RUNTIME_GRANT" else {
                problems += Problem(code, entry.path); "OPAQUE_QUARANTINE_NO_RUNTIME_GRANT"
            }
            capture(domain, null, entry, disposition)
        }
        (referenceByName.keys - foundOutput).sorted().forEach { problems += Problem("REFERENCED_OUTPUT_UNAVAILABLE", it) }
        (indices.keys - foundIndex).sorted().forEach { problems += Problem("MANAGED_FILE_SOURCE_UNAVAILABLE", it) }
        require(problems.size <= MAX_ENTRIES)
        scope.checkpoint()
        return Captured(workspaces, entries, refs, problems)
    }

    private fun DataOutputStream.field(value: String?) {
        if (value == null) { writeInt(-1); return }
        val bytes = value.toByteArray(Charsets.UTF_8); require(bytes.size <= MAX_VALUE)
        try { writeInt(bytes.size); write(bytes) } finally { bytes.fill(0) }
    }
    private fun DataOutputStream.header(generation: String, kind: String) { writeUTF(FORMAT); writeUTF(generation); writeUTF(kind) }
    fun groups(captured: Captured, generation: String, checkpoint: () -> Unit = {}): List<(DataOutputStream) -> Unit> = buildList {
        require(UUID.fromString(generation).toString() == generation)
        add { out -> checkpoint(); out.header(generation, "INVENTORY"); out.writeInt(captured.workspaces.size); out.writeInt(captured.entries.size); out.writeInt(captured.references.size); out.writeInt(captured.blockers.size) }
        for (w in captured.workspaces) add { out ->
            checkpoint(); out.header(generation, "WORKSPACE"); out.field(w.id); out.field(w.root); out.field(w.name); out.field(w.type); out.field(w.status)
            out.writeLong(w.created); out.writeLong(w.updated); out.writeLong(w.accessed ?: -1); out.writeBoolean(w.compatibility); out.field(w.mounts); out.field(w.approvalOverrides)
            out.writeUTF("HISTORICAL_METADATA_NOT_PERMISSION")
        }
        for (ref in captured.references) add { out ->
            checkpoint(); out.header(generation, "OUTPUT_REFERENCE"); out.field(ref.filename); out.field(ref.conversation); out.field(ref.assistant); out.field(ref.node); out.field(ref.message); out.field(ref.call)
            out.writeInt(ref.part); out.writeInt(ref.output); out.writeLong(ref.declaredChars); out.field(MigrationMailSealCodec.digest(ref.preview.toByteArray()).joinToString("") { "%02x".format(it) })
        }
        for (problem in captured.blockers) add { out -> checkpoint(); out.header(generation, "BLOCKER"); out.field(problem.code); out.field(problem.subject) }
        for (entry in captured.entries) {
            add { out ->
                checkpoint(); out.header(generation, "ENTRY"); out.field(entry.domain.name); out.field(entry.ownerWorkspaceId); out.field(entry.path); out.writeBoolean(entry.directory)
                out.writeInt(entry.stamp.mode); out.writeLong(entry.stamp.millis); out.field(entry.disposition); out.writeLong(entry.size); out.field(entry.sha)
                val index = entry.indexed; out.writeBoolean(index != null); if (index != null) { out.writeLong(index.id); out.field(index.name); out.field(index.mime); out.writeLong(index.size); out.writeLong(index.created); out.writeLong(index.updated) }
            }
            if (!entry.directory) {
                val src = MigrationLegacyFileDraft.CapturedFile("${entry.domain.name}:${entry.ownerWorkspaceId ?: ""}", entry.path, requireNotNull(entry.file), entry.size, requireNotNull(entry.sha))
                addAll(MigrationLegacyFileDraft.groups(listOf(src), generation, checkpoint))
            }
            require(size <= MigrationMailSealCodec.MAX_GROUPS)
        }
        require(size <= MigrationMailSealCodec.MAX_GROUPS)
    }
    fun verifyStaging(captured: Captured) = MigrationLegacyFileDraft.verifyStaging(captured.entries.filterNot { it.directory }.map {
        MigrationLegacyFileDraft.CapturedFile(it.domain.name, it.path, requireNotNull(it.file), it.size, requireNotNull(it.sha))
    })
}
