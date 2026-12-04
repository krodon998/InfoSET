package me.rerere.rikkahub.data.ai.tools

import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.WorkspaceFileDigest
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import me.rerere.workspace.WorkspaceLayout
import me.rerere.workspace.WorkspaceStorageArea

@Serializable
internal data class WorkspaceInventory(
    val workspaceId: String,
    val root: String,
    val builtAt: Long,
    val entries: List<WorkspaceInventoryEntry>,
)

@Serializable
internal data class WorkspaceInventoryEntry(
    val path: String,
    val sizeBytes: Long,
    val updatedAt: Long,
    val sha256: String,
)

private fun WorkspaceFileDigest.toInventoryEntry() = WorkspaceInventoryEntry(
    path = path,
    sizeBytes = sizeBytes,
    updatedAt = updatedAt,
    sha256 = sha256,
)

internal data class WorkspaceInventoryMove(
    val from: String,
    val to: String,
    val sha256: String,
)

internal data class WorkspaceInventoryDelta(
    val added: List<WorkspaceInventoryEntry>,
    val removed: List<WorkspaceInventoryEntry>,
    val changed: List<WorkspaceInventoryEntry>,
    val movedOrRenamed: List<WorkspaceInventoryMove>,
    val unchanged: Int,
)

internal fun compareWorkspaceInventories(
    before: WorkspaceInventory,
    after: WorkspaceInventory,
): WorkspaceInventoryDelta {
    require(before.workspaceId == after.workspaceId && before.root == after.root) {
        "Inventory scope differs"
    }
    val oldByPath = before.entries.associateBy { it.path }
    val newByPath = after.entries.associateBy { it.path }
    val removed = before.entries.filter { it.path !in newByPath }
    val added = after.entries.filter { it.path !in oldByPath }
    val changed = after.entries.filter { entry ->
        oldByPath[entry.path]?.let {
            it.sha256 != entry.sha256 || it.sizeBytes != entry.sizeBytes
        } == true
    }
    val unchanged = after.entries.count { entry ->
        oldByPath[entry.path]?.let {
            it.sha256 == entry.sha256 && it.sizeBytes == entry.sizeBytes
        } == true
    }
    val removedByHash = removed.groupBy { it.sha256 to it.sizeBytes }
    val addedByHash = added.groupBy { it.sha256 to it.sizeBytes }
    val moved = buildList {
        for ((key, olds) in removedByHash) {
            val news = addedByHash[key].orEmpty()
            if (olds.size == 1 && news.size == 1) {
                add(WorkspaceInventoryMove(olds.single().path, news.single().path, key.first))
            }
        }
    }
    return WorkspaceInventoryDelta(added, removed, changed, moved, unchanged)
}


internal fun workspaceInventoryTool(
    workspaceId: String,
    layout: WorkspaceLayout,
    repository: WorkspaceRepository,
    directory: File,
) = Tool(
    name = "workspace_inventory",
    description = """
        Build and inspect a derived SHA-256 inventory of the bound workspace files area.
        rebuild recursively hashes files and may compare with previousIndexId to report added, removed, changed,
        moved/renamed and unchanged paths. compare hashes two current files. resolve finds current/indexed candidates
        by content hash after a path move. duplicates groups same-content files. The inventory is derived state in
        no-backup storage; rebuilding it never edits workspace files.
    """.trimIndent().replace("\n", " "),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("enum", JsonArray(listOf(
                        "rebuild", "inspect", "compare", "resolve", "duplicates"
                    ).map(::JsonPrimitive)))
                })
                for (key in listOf(
                    "indexId", "previousIndexId", "path", "pathA", "pathB", "sha256", "after"
                )) put(key, buildJsonObject { put("type", "string") })
                put("sizeBytes", buildJsonObject { put("type", "integer") })
                put("limit", buildJsonObject {
                    put("type", "integer")
                    put("minimum", 1)
                    put("maximum", 5000)
                })
            },
            required = listOf("action"),
        )
    },
    execute = { raw ->
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        val store = EncryptedSnapshotStore(directory, WorkspaceInventory.serializer())

        fun relative(absolute: String?): String {
            if (absolute.isNullOrBlank()) return ""
            val normalized = absolute.replace('\\', '/').trim().trimEnd('/')
            val root = layout.workspaceDir.trimEnd('/')
            require(normalized == root || normalized.startsWith("$root/")) {
                "Path must stay inside workspace files area: ${layout.workspaceDir}"
            }
            return normalized.removePrefix(root).trimStart('/')
        }

        fun absolute(relative: String): String =
            layout.absolutePath(WorkspaceStorageArea.FILES, relative)

        fun entryJson(entry: WorkspaceInventoryEntry) = buildJsonObject {
            put("path", absolute(entry.path))
            put("sizeBytes", entry.sizeBytes)
            put("updatedAt", entry.updatedAt)
            put("sha256", entry.sha256)
        }

        fun fingerprint(entries: List<WorkspaceInventoryEntry>): String {
            val digest = MessageDigest.getInstance("SHA-256")
            entries.sortedBy { it.path }.forEach { entry ->
                digest.update(entry.path.toByteArray(Charsets.UTF_8))
                digest.update(0.toByte())
                digest.update(entry.sizeBytes.toString().toByteArray())
                digest.update(0.toByte())
                digest.update(entry.sha256.toByteArray())
                digest.update(0.toByte())
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        suspend fun build(root: String, limit: Int): Pair<WorkspaceInventory, Int> {
            val files = repository.inventoryFiles(workspaceId, root, limit)
            val entries = mutableListOf<WorkspaceInventoryEntry>()
            var skipped = 0
            for (file in files) {
                try {
                    entries += repository.digestFile(workspaceId, file.path).toInventoryEntry()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    skipped++
                }
            }
            return WorkspaceInventory(
                workspaceId = workspaceId,
                root = root,
                builtAt = System.currentTimeMillis(),
                entries = entries.sortedBy { it.path },
            ) to skipped
        }

        fun requireIndex(rawId: String): WorkspaceInventory {
            val index = store.read(UUID.fromString(rawId))
            require(index.workspaceId == workspaceId) { "Inventory belongs to another workspace" }
            return index
        }

        fun changes(before: WorkspaceInventory, after: WorkspaceInventory): JsonObject {
            val delta = compareWorkspaceInventories(before, after)
            return buildJsonObject {
                put("added", buildJsonArray { delta.added.forEach { add(entryJson(it)) } })
                put("removed", buildJsonArray { delta.removed.forEach { add(entryJson(it)) } })
                put("changed", buildJsonArray { delta.changed.forEach { add(entryJson(it)) } })
                put("movedOrRenamed", buildJsonArray {
                    delta.movedOrRenamed.forEach { move ->
                        add(buildJsonObject {
                            put("from", absolute(move.from))
                            put("to", absolute(move.to))
                            put("sha256", move.sha256)
                        })
                    }
                })
                put("unchanged", delta.unchanged)
            }
        }

        val result = when (action) {
            "rebuild" -> {
                val root = relative(args["path"]?.jsonPrimitive?.contentOrNull)
                val limit = args["limit"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 5000) ?: 2000
                val previous = args["previousIndexId"]?.jsonPrimitive?.contentOrNull?.let(::requireIndex)
                if (previous != null) require(previous.root == root) { "Inventory roots differ" }
                val (inventory, skipped) = build(root, limit)
                val id = UUID.randomUUID()
                store.write(id, inventory)
                buildJsonObject {
                    put("indexId", id.toString())
                    put("root", absolute(root))
                    put("count", inventory.entries.size)
                    put("skipped", skipped)
                    put("fingerprint", fingerprint(inventory.entries))
                    previous?.let { put("changeSet", changes(it, inventory)) }
                }
            }

            "inspect" -> {
                val inventory = requireIndex(args.getValue("indexId").jsonPrimitive.content)
                val after = args["after"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val limit = args["limit"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 500) ?: 100
                val page = inventory.entries.filter { it.path > relative(after.takeIf(String::isNotBlank)) }.take(limit + 1)
                buildJsonObject {
                    put("root", absolute(inventory.root))
                    put("builtAt", inventory.builtAt)
                    put("count", inventory.entries.size)
                    put("fingerprint", fingerprint(inventory.entries))
                    put("entries", buildJsonArray { page.take(limit).forEach { add(entryJson(it)) } })
                    if (page.size > limit) put("next", absolute(page[limit - 1].path))
                }
            }

            "compare" -> {
                val a = repository.digestFile(workspaceId, relative(args.getValue("pathA").jsonPrimitive.content))
                    .toInventoryEntry()
                val b = repository.digestFile(workspaceId, relative(args.getValue("pathB").jsonPrimitive.content))
                    .toInventoryEntry()
                buildJsonObject {
                    put("a", entryJson(a))
                    put("b", entryJson(b))
                    put("sameContent", a.sha256 == b.sha256 && a.sizeBytes == b.sizeBytes)
                }
            }

            "resolve" -> {
                val hash = args.getValue("sha256").jsonPrimitive.content.lowercase()
                require(hash.matches(Regex("[0-9a-f]{64}"))) { "sha256 must be 64 hex characters" }
                val size = args["sizeBytes"]?.jsonPrimitive?.longOrNull
                val inventory = args["indexId"]?.jsonPrimitive?.contentOrNull?.let(::requireIndex) ?: run {
                    val root = relative(args["path"]?.jsonPrimitive?.contentOrNull)
                    build(root, args["limit"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 5000) ?: 2000).first
                }
                val matches = inventory.entries.filter {
                    it.sha256 == hash && (size == null || it.sizeBytes == size)
                }
                buildJsonObject {
                    put("sha256", hash)
                    put("candidates", buildJsonArray { matches.forEach { add(entryJson(it)) } })
                }
            }

            "duplicates" -> {
                val inventory = requireIndex(args.getValue("indexId").jsonPrimitive.content)
                val groups = inventory.entries.groupBy { it.sha256 to it.sizeBytes }
                    .filterValues { it.size > 1 }
                    .values
                    .sortedByDescending { it.size }
                buildJsonObject {
                    put("groups", buildJsonArray {
                        groups.forEach { group ->
                            add(buildJsonObject {
                                put("sha256", group.first().sha256)
                                put("sizeBytes", group.first().sizeBytes)
                                put("paths", JsonArray(group.map { JsonPrimitive(absolute(it.path)) }))
                            })
                        }
                    })
                }
            }

            else -> error("Unsupported workspace inventory action")
        }

        listOf(UIMessagePart.Text(result.toString()))
    },
)
