package me.rerere.rikkahub.data.ai.tools

import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
private data class FileCommitReceipt(val actor: String, val binding: String, val account: Long, val repository: String,
                                     val prefix: String, val branch: String, val before: String, val after: String)

internal fun githubFilesTool(actor: String, github: GitHubHomeGateway, home: DaddyHomeRepository, directory: File) = Tool(
    name = "github_project_files",
    description = "整理已绑定 GitHub 仓库。列出和查找文件、读内容、按 blob 找改名文件或重复项、批量改写移动删除。Use list to get a revision. Apply one atomic set of put/delete/move changes against that revision. Rollback checks that the branch still matches the receipt. All paths are relative to the binding.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("apply", "rollback") },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type","string"); put("enum", JsonArray(listOf("list","read","duplicates","apply","rollback").map(::JsonPrimitive))) })
        for (key in listOf("bindingId","branch","revision","path","query","after","blob","receipt","message"))
            put(key, buildJsonObject { put("type","string") })
        put("changes", buildJsonObject { put("type","array"); put("items", buildJsonObject {
            put("type","object"); put("properties", buildJsonObject {
                for (key in listOf("action","path","destination","text")) put(key, buildJsonObject { put("type","string") })
            }); put("required", JsonArray(listOf("action","path").map(::JsonPrimitive)))
        }) })
    }, listOf("action","bindingId")) },
    execute = { raw -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        fun arg(key: String) = args[key]?.jsonPrimitive?.content
        val binding = requireNotNull(home.getRepositoryBinding(requireNotNull(arg("bindingId"))))
        val repository = "${binding.owner}/${binding.repository}"
        val branch = arg("branch") ?: binding.defaultBranch ?: "main"
        val action = arg("action")
        val rev = arg("revision") ?: github.resolveRevision(binding.id, branch)
        val receipts = EncryptedSnapshotStore(directory, FileCommitReceipt.serializer())
        val result = buildJsonObject {
            put("repository", repository); put("branch",branch); put("revision",rev)
            when (action) {
                "list","duplicates" -> {
                    val entries = github.listSyncFiles(binding.id, "", rev)
                    val duplicates = if (action == "duplicates") entries.values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys else null
                    val page = entries.entries.filter { (path, sha) -> path > arg("after").orEmpty() &&
                        path.contains(arg("query").orEmpty(), true) && (arg("blob") == null || sha == arg("blob")) &&
                        (duplicates == null || sha in duplicates) }.sortedBy { it.key }.take(101)
                    put("files", buildJsonArray { page.take(100).forEach { (path,sha) ->
                        add(buildJsonObject { put("path",path); put("blob",sha) })
                    } })
                    if (page.size > 100) put("next",page[99].key)
                }
                "read" -> {
                    val file = github.readTextFile(binding.id, requireNotNull(arg("path")), rev)
                    put("blob",file.sha); put("text",file.text)
                }
                "apply","rollback" -> {
                    val id = UUID.randomUUID()
                    val undo = if (action == "rollback") receipts.read(UUID.fromString(requireNotNull(arg("receipt")))).also {
                        check(it.binding == binding.id && it.account == binding.accountId && it.repository == repository &&
                            it.prefix == binding.pathPrefix.orEmpty() && it.branch == branch && it.actor == actor)
                    } else null
                    val before = undo?.after ?: requireNotNull(arg("revision")) { "请先读取分支版本" }
                    val changes = if (undo != null) emptyList() else Json.decodeFromJsonElement<List<GitFileChange>>(args.getValue("changes"))
                    val updated = github.editFiles(binding.id, branch, before, requireNotNull(arg("message")), changes, undo?.before) { next ->
                        val revision = FileCommitReceipt(actor, binding.id, binding.accountId, repository, binding.pathPrefix.orEmpty(), branch, before, next)
                        receipts.write(id, revision)
                        check(receipts.read(id) == revision)
                    }
                    put("commit", updated)
                    if (updated != before) put("receipt", id.toString())
                }
                else -> error("Unknown GitHub file action")
            }
        }
        listOf(UIMessagePart.Text(result.toString()))
    } },
)
