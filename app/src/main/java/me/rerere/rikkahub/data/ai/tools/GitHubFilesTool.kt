package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import java.io.File
import java.util.UUID

@Serializable
private data class FileCommitReceipt(
    val actor: String,
    val binding: String,
    val account: Long,
    val repository: String,
    val prefix: String,
    val branch: String,
    val before: String,
    val after: String,
    val step: String = "apply",
    val pr: Int? = null,
    val base: String? = null
)

internal fun githubFilesTool(actor: String, github: GitHubHomeGateway, home: DaddyHomeRepository, directory: File) = Tool(
    name = "github_project_files",
    description = "整理已绑定 GitHub 仓库。List branches, revision-pinned file paths, search filenames or text, read a file or line range, inspect path history, compare snapshots for additions/modifications/removals and unique exact-blob rename candidates. Search pages use next even if no hits. Use the same revision for subsequent pages and reads. Apply atomic put/delete/move changes against that revision; rollback checks the branch receipt. All paths relative to binding. No direct main. create_branch (aire/name + revision SHA), apply, create_pr (message as title), merge_pr (pr, revision, baseRevision), delete_branch (creation receipt + current revision). undo_branch_step takes receipt, branch and revision; merge reversal prepares a new review branch.",
    needsApproval = {
        it.jsonObject["action"]?.jsonPrimitive?.content in (branchOperations + setOf(
            "apply",
            "rollback"
        ))
    },
    parameters = {
        InputSchema.Obj(buildJsonObject {
            put("action", buildJsonObject {
                put("type", "string")
                put("enum", JsonArray((listOf("branches", "list", "search", "read", "history", "compare", "duplicates", "apply", "rollback") +
                    branchOperations).map(::JsonPrimitive)))
            })
            for (key in listOf("bindingId", "branch", "revision", "path", "query", "pathQuery", "after", "blob", "baseRevision", "receipt", "message")) {
                put(key, buildJsonObject { put("type", "string") })
            }
            for (key in listOf(
                "pr",
                "page",
                "startLine",
                "endLine"
            )) {
                put(key, buildJsonObject { put("type", "integer") })
            }
            put("limit", buildJsonObject {
                put("type", "integer")
                put("minimum", 1)
                put("maximum", 100)
                put("description", "list, duplicates and compare page size. Default 12. Continue with revision and next as after.")
            })
            put("changes", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        for (key in listOf(
                            "action",
                            "path",
                            "destination",
                            "text"
                        )) {
                            put(key, buildJsonObject { put("type", "string") })
                        }
                    })
                    put("required", JsonArray(listOf("action", "path").map(::JsonPrimitive)))
                })
            })
        }, listOf("action", "bindingId"))
    },
    execute = { raw ->
        withContext(Dispatchers.IO) {
            home.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val args = raw.jsonObject
            fun arg(key: String) = args[key]?.jsonPrimitive?.content
            val binding = requireNotNull(home.getRepositoryBinding(requireNotNull(arg("bindingId"))))
            val repository = "${binding.owner}/${binding.repository}"
            val branch = arg("branch") ?: binding.defaultBranch ?: "main"
            val action = requireNotNull(arg("action"))
            val rev = if (action == "branches" ||
                action in branchOperations) {
                null
            } else {
                github.resolveRevision(binding.id, arg("revision") ?: branch)
            }
            val receipts = EncryptedSnapshotStore(directory, FileCommitReceipt.serializer())
            val result = buildJsonObject {
                put("repository", repository)
                put("branch", branch)
                rev?.let { put("revision", it) }
                fun revision() = requireNotNull(rev)
                val limit = args["limit"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 100) ?: 12
                fun page() = (args["page"]?.jsonPrimitive?.int ?: 1).also { require(it >= 1) }
                when (action) {
                    "branches" -> {
                        val rows = github.listBranches(binding.id, page())
                        put("branches", buildJsonArray {
                            rows.forEach { value ->
                                val row = value.jsonObject
                                add(buildJsonObject {
                                    put("name", row.getValue("name"))
                                    put("revision", row.getValue("commit").jsonObject.getValue("sha"))
                                })
                            }
                        })
                        if (rows.size == 100) put("nextPage", page() + 1)
                    }
                    "search" -> {
                        val query = requireNotNull(arg("query")).also { require(it.isNotBlank()) }
                        val entries = github.listSyncFiles(binding.id, "", revision())
                        val scan = githubScanPage(entries.keys, arg("after").orEmpty(), arg("pathQuery").orEmpty(), 20)
                        val hits = mutableListOf<JsonObject>()
                        val unreadable = mutableListOf<String>()
                        for (path in scan.paths) {
                            val nameMatch = path.contains(query, ignoreCase = true)
                            val bodyMatch = try {
                                github.readTextFile(
                                    binding.id,
                                    path,
                                    revision()
                                ).text.contains(query, ignoreCase = true)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: GitHubHttpFailure) {
                                if (failure.status !in setOf(404, 422)) throw failure
                                unreadable += path
                                false
                            } catch (failure: GitHubTextUnavailable) {
                                unreadable += path
                                false
                            }
                            if (nameMatch || bodyMatch) {
                                hits += buildJsonObject {
                                    put("path", path)
                                    put("blob", entries.getValue(path))
                                    put("pathMatch", nameMatch)
                                    put("bodyMatch", bodyMatch)
                                }
                            }
                        }
                        put("files", JsonArray(hits))
                        put("scanned", scan.paths.size)
                        put("unreadable", JsonArray(unreadable.map(::JsonPrimitive)))
                        scan.next?.let { put("next", it) }
                    }
                    "history" -> {
                        val rows = github.fileHistory(binding.id, requireNotNull(arg("path")), revision(), page())
                        put("commits", buildJsonArray {
                            rows.forEach { value ->
                                val row = value.jsonObject
                                add(buildJsonObject {
                                    put("revision", row.getValue("sha"))
                                    row["commit"]?.jsonObject?.get(
                                        "committer"
                                    )?.jsonObject?.get("date")?.let { put("date", it) }
                                })
                            }
                        })
                        if (rows.size == 50) put("nextPage", page() + 1)
                    }
                    "compare" -> {
                        val before = github.resolveRevision(binding.id, requireNotNull(arg("baseRevision")))
                        val changes = githubTreeDelta(
                            github.listSyncFiles(binding.id, "", before),
                            github.listSyncFiles(binding.id, "", revision())
                        )
                        val rows = changes.filter {
                            it.path > arg("after").orEmpty() &&
                                (it.path.contains(arg("query").orEmpty(), true) ||
                                    it.previousPath?.contains(arg("query").orEmpty(), true) == true)
                        }.take(limit + 1)
                        put("baseRevision", before)
                        put("changes", buildJsonArray {
                            rows.take(limit).forEach { row ->
                                add(buildJsonObject {
                                    put("kind", row.kind)
                                    put("path", row.path)
                                    row.previousPath?.let { put("previousPath", it) }
                                    row.beforeBlob?.let { put("beforeBlob", it) }
                                    row.afterBlob?.let { put("afterBlob", it) }
                                })
                            }
                        })
                        if (rows.size > limit) put("next", rows[limit - 1].path)
                    }
                    "list", "duplicates" -> {
                        val entries = github.listSyncFiles(binding.id, "", revision())
                        val duplicates = if (action ==
                            "duplicates") {
                            entries.values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
                        } else {
                            null
                        }
                        val blob = arg("blob")
                        val candidates = if (blob == null && duplicates == null) {
                            entries.keys
                        } else {
                            entries.entries.filter { (_, sha) ->
                                (blob == null || sha == blob) && (duplicates == null || sha in duplicates)
                            }.map { it.key }
                        }
                        val page = githubScanPage(candidates, arg("after").orEmpty(), arg("query").orEmpty(), limit)
                        put("files", buildJsonArray {
                            page.paths.forEach { path ->
                                add(buildJsonObject {
                                    put("path", path)
                                    put("blob", entries.getValue(path))
                                })
                            }
                        })
                        page.next?.let { put("next", it) }
                    }
                    "read" -> {
                        val file = github.readTextFile(binding.id, requireNotNull(arg("path")), revision())
                        arg("blob")?.let { require(it == file.sha) { "File fingerprint changed" } }
                        val start = args["startLine"]?.jsonPrimitive?.int
                        val end = args["endLine"]?.jsonPrimitive?.int
                        put("blob", file.sha)
                        if (start == null && end == null) {
                            put("text", file.text)
                        } else {
                            val lines = file.text.lines()
                            val first = start ?: 1
                            val last = end ?: lines.size
                            require(first in 1..lines.size && last in first..lines.size)
                            put("text", lines.subList(first - 1, last).joinToString("\n"))
                            put("startLine", first)
                            put("endLine", last)
                            put("totalLines", lines.size)
                        }
                    }
                    in branchOperations -> {
                        val reversing = action == "undo_branch_step"
                        val prior = if (reversing || action == "delete_branch") {
                            receipts.read(UUID.fromString(requireNotNull(arg("receipt")))).also {
                                check(
                                    it.binding == binding.id && it.account == binding.accountId &&
                                        it.repository == repository &&
                                        it.prefix == binding.pathPrefix.orEmpty() && it.branch == branch &&
                                        it.actor == actor
                                )
                                if (!reversing) require(it.step == "create_branch")
                            }
                        } else {
                            null
                        }
                        val step = if (reversing) requireNotNull(prior).step else action
                        val expected = pinnedRevision(requireNotNull(arg("revision")))
                        if (reversing) {
                            require(prior?.after == expected && step in branchOperations && step != "undo_branch_step")
                        }
                        val result = github.branchStep(
                            binding.id,
                            branch,
                            expected,
                            step,
                            arg("message"),
                            if (reversing) prior?.pr else args["pr"]?.jsonPrimitive?.int,
                            if (reversing) prior?.base else arg("baseRevision"),
                            reversing
                        )
                        result.forEach { (key, value) -> put(key, value) }
                        val id = UUID.randomUUID()
                        val record =
                            FileCommitReceipt(actor, binding.id, binding.accountId, repository, binding.pathPrefix.orEmpty(),
                                branch, expected, result.getValue("commit").jsonPrimitive.content, action,
                                result["pr"]?.jsonPrimitive?.int, result["baseRevision"]?.jsonPrimitive?.content)
                        receipts.write(id, record)
                        check(receipts.read(id) == record)
                        put("receipt", id.toString())
                        put("workBranch", branch)
                    }
                    "apply", "rollback" -> {
                        validateWorkBranch(branch, github.inspectRepository(binding.id).defaultBranch)
                        val id = UUID.randomUUID()
                        val undo = if (action ==
                            "rollback") {
                            receipts.read(UUID.fromString(requireNotNull(arg("receipt")))).also {
                                check(
                                    it.binding == binding.id && it.account == binding.accountId &&
                                        it.repository == repository &&
                                        it.prefix == binding.pathPrefix.orEmpty() && it.branch == branch &&
                                        it.actor == actor &&
                                        it.step == "apply"
                                )
                            }
                        } else {
                            null
                        }
                        val before = undo?.after ?: requireNotNull(arg("revision")) { "请先读取分支版本" }
                        val changes = if (undo !=
                            null) {
                            emptyList()
                        } else {
                            Json.decodeFromJsonElement<List<GitFileChange>>(args.getValue("changes"))
                        }
                        val updated = github.editFiles(
                            binding.id,
                            branch,
                            before,
                            requireNotNull(arg("message")),
                            changes,
                            undo?.before
                        ) { next ->
                            val revision =
                                FileCommitReceipt(
                                    actor,
                                    binding.id,
                                    binding.accountId,
                                    repository,
                                    binding.pathPrefix.orEmpty(),
                                    branch,
                                    before,
                                    next
                                )
                            receipts.write(id, revision)
                            check(receipts.read(id) == revision)
                        }
                        put("commit", updated)
                        put("revision", updated)
                        if (updated != before) put("receipt", id.toString())
                    }
                    else -> error("Unknown GitHub file action")
                }
            }
            listOf(UIMessagePart.Text(result.toString()))
        }
    },
)
