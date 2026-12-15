package me.rerere.rikkahub.data.ai.tools

import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import me.rerere.workspace.WorkspaceLayout
import me.rerere.workspace.WorkspaceStorageArea

@Serializable
internal data class WorkspaceTextSnapshot(
    val path: String,
    val text: String?,
)

@Serializable
internal data class WorkspaceTextBatchReceipt(
    val workspaceId: String,
    val before: List<WorkspaceTextSnapshot>,
    val after: List<WorkspaceTextSnapshot>? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

internal fun workspaceTextBatchTool(
    workspaceId: String,
    layout: WorkspaceLayout,
    repository: WorkspaceRepository,
    directory: File,
    needsApproval: (String) -> Boolean,
) = Tool(
    name = "workspace_text_batch",
    description = """
        Apply or rollback one batch of text-file changes in the bound workspace.
        Supported operations are write, edit, move and delete. Every affected path must be a UTF-8 text file or absent;
        directories and binary files are intentionally excluded. Apply stores an encrypted before/after snapshot and
        returns one receipt. Rollback refuses to overwrite files changed after the batch.
    """.trimIndent().replace("\n", " "),
    needsApproval = { input ->
        val obj = input.jsonObject
        obj["action"]?.jsonPrimitive?.content == "rollback" ||
            needsApproval("workspace_text_batch") ||
            obj["operations"]?.jsonArray?.any {
                it.jsonObject["action"]?.jsonPrimitive?.content in setOf("move", "delete")
            } == true
    },
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("enum", JsonArray(listOf("apply", "rollback", "inspect").map(::JsonPrimitive)))
                })
                put("receipt", buildJsonObject { put("type", "string") })
                put("operations", buildJsonObject {
                    put("type", "array")
                    put("items", buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {
                            put("action", buildJsonObject {
                                put("type", "string")
                                put("enum", JsonArray(listOf("write", "edit", "move", "delete").map(::JsonPrimitive)))
                            })
                            for (key in listOf("path", "source", "destination", "text", "old_text", "new_text")) {
                                put(key, buildJsonObject { put("type", "string") })
                            }
                            put("overwrite", buildJsonObject { put("type", "boolean") })
                            put("replace_all", buildJsonObject { put("type", "boolean") })
                        })
                        put("required", JsonArray(listOf("action").map(::JsonPrimitive)))
                    })
                })
            },
            required = listOf("action"),
        )
    },
    execute = { raw ->
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        val store = EncryptedSnapshotStore(directory, WorkspaceTextBatchReceipt.serializer())

        fun relative(absolute: String): String {
            val normalized = absolute.replace('\\', '/').trimEnd('/')
            val root = layout.workspaceDir.trimEnd('/')
            require(normalized == root || normalized.startsWith("$root/")) {
                "Path must stay inside workspace files area: ${layout.workspaceDir}"
            }
            return normalized.removePrefix(root).trimStart('/')
        }

        suspend fun state(path: String): WorkspaceTextSnapshot {
            val relative = relative(path)
            val parent = relative.substringBeforeLast('/', "")
            val name = relative.substringAfterLast('/')
            // Snapshot capture must be exact. Treating an unreadable directory as "file absent"
            // could make rollback delete a file that existed before the batch.
            val entry = repository.listFiles(workspaceId, WorkspaceStorageArea.FILES, parent)
                .firstOrNull {
                    it.path.trimStart('/') == relative ||
                        (it.name == name && parent == it.path.trimStart('/').substringBeforeLast('/', ""))
                }
            if (entry == null) return WorkspaceTextSnapshot(path, null)
            require(!entry.isDirectory) { "Text batch does not support directories: $path" }
            val text = repository.readText(workspaceId, relative)
            require('\u0000' !in text) { "Text batch does not support binary files: $path" }
            return WorkspaceTextSnapshot(path, text)
        }

        suspend fun capture(paths: Collection<String>): List<WorkspaceTextSnapshot> {
            val result = mutableListOf<WorkspaceTextSnapshot>()
            for (path in paths.distinct().sorted()) result += state(path)
            return result
        }

        suspend fun restore(states: List<WorkspaceTextSnapshot>) {
            for (snapshot in states.asReversed()) {
                val relative = relative(snapshot.path)
                if (snapshot.text == null) {
                    repository.deleteFile(workspaceId, WorkspaceStorageArea.FILES, relative, recursive = false)
                } else {
                    repository.writeText(workspaceId, relative, snapshot.text, overwrite = true)
                }
            }
        }

        suspend fun currentMatches(states: List<WorkspaceTextSnapshot>): Boolean {
            for (snapshot in states) if (state(snapshot.path) != snapshot) return false
            return true
        }

        fun affected(op: JsonObject): List<String> = when (op.getValue("action").jsonPrimitive.content) {
            "write", "edit", "delete" -> listOf(op.getValue("path").jsonPrimitive.content)
            "move" -> listOf(
                op.getValue("source").jsonPrimitive.content,
                op.getValue("destination").jsonPrimitive.content,
            )
            else -> error("Unsupported workspace batch operation")
        }

        suspend fun applyOperation(op: JsonObject) {
            when (op.getValue("action").jsonPrimitive.content) {
                "write" -> {
                    val path = op.getValue("path").jsonPrimitive.content
                    repository.writeText(
                        workspaceId,
                        relative(path),
                        op.getValue("text").jsonPrimitive.content,
                        op["overwrite"]?.jsonPrimitive?.booleanOrNull ?: true,
                    )
                }
                "edit" -> {
                    val path = op.getValue("path").jsonPrimitive.content
                    val old = op.getValue("old_text").jsonPrimitive.content
                    val replacement = op.getValue("new_text").jsonPrimitive.content
                    require(old.isNotEmpty()) { "old_text must not be empty" }
                    val current = repository.readText(workspaceId, relative(path))
                    val count = current.windowed(old.length, 1, partialWindows = false).count { it == old }
                    require(count > 0) { "old_text not found: $path" }
                    val replaceAll = op["replace_all"]?.jsonPrimitive?.booleanOrNull ?: false
                    require(replaceAll || count == 1) { "old_text occurs $count times; set replace_all=true or use a more specific match" }
                    val updated = if (replaceAll) current.replace(old, replacement) else current.replaceFirst(old, replacement)
                    repository.writeText(workspaceId, relative(path), updated, overwrite = true)
                }
                "move" -> {
                    val source = op.getValue("source").jsonPrimitive.content
                    val destination = op.getValue("destination").jsonPrimitive.content
                    repository.moveFile(
                        workspaceId,
                        WorkspaceStorageArea.FILES,
                        relative(source),
                        relative(destination),
                        op["overwrite"]?.jsonPrimitive?.booleanOrNull ?: false,
                    )
                }
                "delete" -> {
                    val path = op.getValue("path").jsonPrimitive.content
                    check(repository.deleteFile(workspaceId, WorkspaceStorageArea.FILES, relative(path), recursive = false)) {
                        "File not found: $path"
                    }
                }
            }
        }

        val result = when (action) {
            "apply" -> {
                val operations = args.getValue("operations").jsonArray.map { it.jsonObject }
                require(operations.isNotEmpty()) { "operations must not be empty" }
                val paths = operations.flatMap(::affected)
                val before = capture(paths)
                val id = UUID.randomUUID()
                store.write(id, WorkspaceTextBatchReceipt(workspaceId, before))
                try {
                    for (operation in operations) applyOperation(operation)
                    val after = capture(paths)
                    store.write(id, WorkspaceTextBatchReceipt(workspaceId, before, after))
                    buildJsonObject {
                        put("receipt", id.toString())
                        put("operations", operations.size)
                        put("paths", JsonArray(paths.distinct().map(::JsonPrimitive)))
                    }
                } catch (failure: Throwable) {
                    try {
                        restore(before)
                    } catch (_: Throwable) {
                        // Keep the encrypted before-snapshot if automatic restoration also fails.
                        throw failure
                    }
                    store.discard(id)
                    throw failure
                }
            }

            "inspect" -> {
                val id = UUID.fromString(args.getValue("receipt").jsonPrimitive.content)
                val receipt = store.read(id)
                require(receipt.workspaceId == workspaceId) { "Receipt belongs to another workspace" }
                buildJsonObject {
                    put("receipt", id.toString())
                    put("complete", receipt.after != null)
                    put("paths", JsonArray(receipt.before.map { JsonPrimitive(it.path) }))
                }
            }

            "rollback" -> {
                val id = UUID.fromString(args.getValue("receipt").jsonPrimitive.content)
                val receipt = store.read(id)
                require(receipt.workspaceId == workspaceId) { "Receipt belongs to another workspace" }
                val after = requireNotNull(receipt.after) { "Batch did not finish; no safe after-state is available" }
                val alreadyRestored = currentMatches(receipt.before)
                if (!alreadyRestored) {
                    check(currentMatches(after)) { "Workspace files changed after this batch" }
                    restore(receipt.before)
                }
                buildJsonObject {
                    put("receipt", id.toString())
                    put("restored", if (alreadyRestored) 0 else receipt.before.size)
                }
            }

            else -> error("Unsupported workspace batch action")
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)
