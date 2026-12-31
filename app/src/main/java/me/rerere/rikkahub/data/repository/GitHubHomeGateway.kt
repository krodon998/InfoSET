package me.rerere.rikkahub.data.repository

import me.rerere.ai.core.ToolTiming
import me.rerere.ai.core.timedToolStage
import android.util.Base64
import kotlinx.coroutines.flow.first
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.common.http.await
import me.rerere.rikkahub.data.ai.account.GitHubAccountManager
import me.rerere.rikkahub.data.db.entity.GitHubRepositoryBindingEntity
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.workspace.WorkspaceCommandResult
import me.rerere.workspace.WorkspaceFileEntry
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlin.system.measureTimeMillis

@Serializable
data class GitHubRepositorySnapshot(
    @SerialName("full_name") val fullName: String,
    @SerialName("default_branch") val defaultBranch: String,
    val private: Boolean,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
private data class GitHubContentResponse(
    val type: String,
    val path: String,
    val sha: String,
    val content: String? = null,
    val encoding: String? = null,
)

@Serializable
private data class GitHubBlobResponse(
    val sha: String,
    val content: String,
    val encoding: String,
)

internal class GitHubHttpFailure(val status: Int) : IllegalStateException("GitHub HTTP $status")
internal class GitHubTextUnavailable : IllegalStateException("GitHub file is not readable UTF-8 text")

data class GitHubTextFile(
    val path: String,
    val sha: String,
    val text: String,
)

data class GitHubBinaryFile(
    val path: String,
    val sha: String,
    val bytes: ByteArray,
)

/**
 * Token-confined GitHub bridge for repositories explicitly added to Daddy's home.
 * Credentials are read only while building an Authorization header and are never returned,
 * persisted to Room, written to Activity Journal, or placed in an error message.
 */
class GitHubHomeGateway(
    private val httpClient: OkHttpClient,
    private val accountManager: GitHubAccountManager,
    private val homeRepository: DaddyHomeRepository,
    private val workspaceRepository: WorkspaceRepository,
) {
    fun currentAccountId(): Long = accountManager.requireCredential().accountId

    suspend fun bindingsForCurrentAccount(): List<GitHubRepositoryBindingEntity> {
        val accountId = currentAccountId()
        return homeRepository.observeRepositoryBindings().first()
            .filter { it.accountId == accountId }
            .sortedWith(compareBy<GitHubRepositoryBindingEntity> { it.owner }.thenBy { it.repository })
    }

    suspend fun readableArchiveBindings(): List<GitHubRepositoryBindingEntity> {
        val accountId = accountManager.requireCredential().accountId
        return homeRepository.observeRepositoryBindings().first().filter { binding ->
            binding.accountId == accountId &&
                homeRepository.hasCapability(DaddyCapability.GITHUB_REPOSITORY_READ, binding.scope)
        }
    }

    suspend fun memoryBinding(): GitHubRepositoryBindingEntity {
        val account = accountManager.requireCredential()
        return requireNotNull(homeRepository.findRepositoryBinding(account.accountId, "krodon998", "Aire-memory")) {
            "请在星核绑定当前 GitHub 账号的 krodon998/Aire-memory 仓库"
        }
    }

    suspend fun listSyncFiles(bindingId: String, directory: String, revision: String): Map<String, String> =
        listBoundTree(bindingId, directory, revision).filter {
            it.getValue("mode").jsonPrimitive.content in
                setOf("100644", "100755")
        }
            .associate { it.getValue("path").jsonPrimitive.content to it.getValue("sha").jsonPrimitive.content }

    private suspend fun listBoundTree(bindingId: String, directory: String, revision: String): List<JsonObject> {
        val binding = requireBinding(bindingId)
        val path = if (directory.isEmpty()) {
            binding.pathPrefix.orEmpty().trim(
                '/'
            )
        } else {
            binding.controlledPath(directory)
        }
        val capability = DaddyCapability.GITHUB_REPOSITORY_READ
        suspend fun read(endpoint: String): JsonObject {
            homeRepository.requireCapability(capability, binding.scope)
            return auditedRequest(
                "GITHUB_DIRECTORY_READ",
                capability,
                binding,
                "GET",
                "${apiUrl(binding)}/git/$endpoint",
                targetSuffix = path
            ) { JsonInstant.parseToJsonElement(it).jsonObject }
        }
        var sha = read("commits/${encode(revision)}").getValue("tree").jsonObject.getValue("sha").jsonPrimitive.content
        suspend fun tree(treeSha: String, recursive: Boolean): JsonObject =
            read("trees/${encode(treeSha)}" + if (recursive) "?recursive=1" else "")
        fun completeRows(result: JsonObject): List<JsonObject> {
            check(result["truncated"]?.jsonPrimitive?.booleanOrNull != true) { "GitHub 未返回完整单层目录，无法安全枚举" }
            return result.getValue("tree").jsonArray.map { it.jsonObject }
        }
        for (segment in path.split('/').filter(String::isNotEmpty)) {
            val row =
                completeRows(tree(sha, false)).firstOrNull { it.getValue("path").jsonPrimitive.content == segment }
                    ?: return emptyList()
            check(row.getValue("type").jsonPrimitive.content == "tree") { "同步目录被文件占用" }
            sha = row.getValue("sha").jsonPrimitive.content
        }
        val recursive = tree(sha, true)
        if (recursive["truncated"]?.jsonPrimitive?.booleanOrNull != true) return completeRows(recursive)
        // The recursive endpoint has size/count caps. Walk complete individual trees instead;
        // never treat a truncated prefix as a complete snapshot (especially before batch writes).
        val pending = ArrayDeque<Pair<String, String>>()
        pending.add("" to sha)
        val output = mutableListOf<JsonObject>()
        while (pending.isNotEmpty()) {
            val (prefix, treeSha) = pending.removeFirst()
            for (row in completeRows(tree(treeSha, false))) {
                val relative = prefix + row.getValue("path").jsonPrimitive.content
                output += JsonObject(row + ("path" to kotlinx.serialization.json.JsonPrimitive(relative)))
                if (row.getValue("type").jsonPrimitive.content == "tree") {
                    pending.add("$relative/" to row.getValue("sha").jsonPrimitive.content)
                }
            }
        }
        return output
    }

    internal suspend fun listBranches(bindingId: String, page: Int): kotlinx.serialization.json.JsonArray {
        require(page >= 1)
        val binding = requireBinding(bindingId)
        val capability = DaddyCapability.GITHUB_REPOSITORY_READ
        homeRepository.requireCapability(capability, binding.scope)
        return auditedRequest(
            "GITHUB_BRANCH_LIST",
            capability,
            binding,
            "GET",
            "${apiUrl(binding)}/branches?per_page=100&page=$page"
        ) {
            JsonInstant.parseToJsonElement(it).jsonArray
        }
    }

    // Request only the path's commit history. Return revision and date, never an entire
    // commit message or patch that could expose paths outside a binding's controlled prefix.
    internal suspend fun fileHistory(
        bindingId: String,
        path: String,
        revision: String,
        page: Int,
    ): kotlinx.serialization.json.JsonArray {
        require(page >= 1)
        val binding = requireBinding(bindingId)
        val capability = DaddyCapability.GITHUB_REPOSITORY_READ
        homeRepository.requireCapability(capability, binding.scope)
        val controlled = binding.controlledPath(path)
        return auditedRequest(
            "GITHUB_FILE_HISTORY",
            capability,
            binding,
            "GET",
            "${apiUrl(binding)}/commits?sha=${encode(revision)}&path=${encode(controlled)}&per_page=50&page=$page",
            targetSuffix = controlled
        ) { JsonInstant.parseToJsonElement(it).jsonArray }
    }

    suspend fun resolveRevision(bindingId: String, branch: String): String {
        val binding = requireBinding(bindingId)
        homeRepository.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, binding.scope)
        return auditedRequest(
            "GITHUB_REVISION_READ",
            DaddyCapability.GITHUB_REPOSITORY_READ,
            binding,
            "GET",
            "${apiUrl(binding)}/commits/${encode(branch)}"
        ) { body ->
            JsonInstant.parseToJsonElement(body).jsonObject.getValue("sha").toString().trim('"')
        }
    }

    suspend fun inspectRepository(bindingId: String): GitHubRepositorySnapshot {
        val binding = requireBinding(bindingId)
        val scope = binding.scope
        homeRepository.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, scope)
        return auditedRequest(
            action = "GITHUB_REPOSITORY_INSPECT",
            capability = DaddyCapability.GITHUB_REPOSITORY_READ,
            binding = binding,
            method = "GET",
            url = apiUrl(binding),
        ) { body -> JsonInstant.decodeFromString(GitHubRepositorySnapshot.serializer(), body) }
            .also { snapshot ->
                homeRepository.updateRepositoryBinding(binding.copy(defaultBranch = snapshot.defaultBranch))
            }
    }

    suspend fun readFileBytes(
        bindingId: String,
        path: String,
        ref: String? = null,
    ): GitHubBinaryFile {
        val binding = requireBinding(bindingId)
        val scope = binding.scope
        homeRepository.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, scope)
        val controlledPath = binding.controlledPath(path)
        val query = ref?.takeIf(String::isNotBlank)?.let { "?ref=" + encode(it) }.orEmpty()
        val content = auditedRequest(
            action = "GITHUB_FILE_READ_BYTES",
            capability = DaddyCapability.GITHUB_REPOSITORY_READ,
            binding = binding,
            method = "GET",
            url = apiUrl(binding) + "/contents/" + encodePath(controlledPath) + query,
            targetSuffix = controlledPath,
        ) { body -> JsonInstant.decodeFromString(GitHubContentResponse.serializer(), body) }
        check(content.type == "file") { "GitHub source is not a regular file" }

        fun decode(value: String, encoding: String): ByteArray {
            check(encoding == "base64") { "GitHub blob encoding is unsupported" }
            return try {
                Base64.decode(value.replace("\n", ""), Base64.DEFAULT)
            } catch (_: IllegalArgumentException) {
                throw IllegalStateException("GitHub blob is not valid base64")
            }
        }

        val bytes = if (content.encoding == "base64" && content.content != null) {
            decode(content.content, content.encoding)
        } else {
            val blob = auditedRequest(
                action = "GITHUB_BLOB_READ_BYTES",
                capability = DaddyCapability.GITHUB_REPOSITORY_READ,
                binding = binding,
                method = "GET",
                url = apiUrl(binding) + "/git/blobs/" + encode(content.sha),
                targetSuffix = controlledPath,
            ) { body -> JsonInstant.decodeFromString(GitHubBlobResponse.serializer(), body) }
            check(blob.sha == content.sha) { "GitHub blob identity changed during read" }
            decode(blob.content, blob.encoding)
        }
        return GitHubBinaryFile(content.path, content.sha, bytes)
    }

    suspend fun readTextFile(
        bindingId: String,
        path: String,
        ref: String? = null,
    ): GitHubTextFile {
        val binding = requireBinding(bindingId)
        val scope = binding.scope
        homeRepository.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, scope)
        val controlledPath = binding.controlledPath(path)
        val query = ref?.takeIf(String::isNotBlank)?.let { "?ref=${encode(it)}" }.orEmpty()
        return auditedRequest(
            action = "GITHUB_FILE_READ",
            capability = DaddyCapability.GITHUB_REPOSITORY_READ,
            binding = binding,
            method = "GET",
            url = "${apiUrl(binding)}/contents/${encodePath(controlledPath)}$query",
            targetSuffix = controlledPath,
        ) { body ->
            val content = JsonInstant.decodeFromString(GitHubContentResponse.serializer(), body)
            if (content.type != "file" || content.encoding != "base64" || content.content == null) {
                throw GitHubTextUnavailable()
            }
            val decoded = try {
                val bytes = Base64.decode(content.content.replace("\n", ""), Base64.DEFAULT)
                Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            } catch (_: java.nio.charset.CharacterCodingException) {
                throw GitHubTextUnavailable()
            } catch (_: IllegalArgumentException) {
                throw GitHubTextUnavailable()
            }
            GitHubTextFile(content.path, content.sha, decoded)
        }
    }

    suspend fun writeTextFile(
        bindingId: String,
        path: String,
        content: String,
        message: String,
        branch: String,
        currentSha: String? = null,
    ): String {
        val binding = requireBinding(bindingId)
        val scope = binding.scope
        val directMain = branch == binding.defaultBranch || branch == "main"
        val capability = if (directMain) {
            DaddyCapability.GITHUB_DIRECT_MAIN
        } else {
            DaddyCapability.GITHUB_REPOSITORY_WRITE
        }
        homeRepository.requireCapability(capability, scope)
        homeRepository.requireCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
        check(directMain || binding.allowBranchWrite) { "Branch writes are disabled for $scope" }
        val controlledPath = binding.controlledPath(path)
        val body = buildJsonObject {
            put("message", message)
            put("content", Base64.encodeToString(content.toByteArray(), Base64.NO_WRAP))
            put("branch", branch)
            currentSha?.let { put("sha", it) }
        }
        var responseSha = ""
        var failure: Throwable? = null
        val activity = homeRepository.startActivity(
            category = ActivityCategory.WORK,
            title = "写入 GitHub 功能分支",
            summary = "准备写入 $scope/$controlledPath",
            executionSource = "GITHUB_HOME_GATEWAY",
            toolNamesJson = "[\"github.contents.write\"]",
            relatedKind = "GITHUB_REPOSITORY",
            relatedRef = scope,
        )
        val waiting = measureTimeMillis {
            try {
                responseSha = auditedRequest(
                    action = "GITHUB_FILE_WRITE",
                    capability = capability,
                    binding = binding,
                    method = "PUT",
                    url = "${apiUrl(binding)}/contents/${encodePath(controlledPath)}",
                    requestBody = JsonInstant.encodeToString(JsonObject.serializer(), body),
                    targetSuffix = controlledPath,
                ) { responseBody ->
                    val json = JsonInstant.parseToJsonElement(responseBody).jsonObject
                    json["commit"]?.jsonObject?.get("sha")?.toString()?.trim('"').orEmpty()
                }
            } catch (error: Throwable) {
                failure = error
            }
        }
        homeRepository.finishActivity(
            id = activity.id,
            summary = failure?.let { "写入失败：${it.message}" } ?: "已提交 $scope/$controlledPath",
            result = if (failure == null) ActivityResult.SUCCEEDED else ActivityResult.FAILED,
            activeDurationMs = 0,
            waitingDurationMs = waiting,
            failureReason = failure?.message,
            outputRefsJson = responseSha.takeIf(String::isNotBlank)?.let { "[\"commit:$it\"]" },
        )
        failure?.let { throw it }
        return responseSha
    }

    internal suspend fun branchStep(
        id: String,
        branch: String,
        expected: String,
        action: String,
        title: String?,
        number: Int?,
        baseRevision: String?,
        undo: Boolean,
    ): JsonObject {
        val binding = requireBinding(id)
        check(binding.allowBranchWrite)
        pinnedRevision(expected)
        val base = inspectRepository(id).defaultBranch
        requireTemporaryBranch(branch, base)
        val active = requireBinding(id)
        check(active == binding.copy(defaultBranch = base))
        suspend fun request(endpoint: String, method: String = "GET", payload: JsonObject? = null): JsonObject {
            val capability = if (method ==
                "GET") {
                DaddyCapability.GITHUB_REPOSITORY_READ
            } else {
                DaddyCapability.GITHUB_REPOSITORY_WRITE
            }
            homeRepository.requireCapability(capability, active.scope)
            check(requireBinding(id) == active)
            return auditedRequest(
                "GITHUB_${action.uppercase()}",
                capability,
                active,
                method,
                "${apiUrl(active)}/$endpoint",
                payload?.toString(),
                branch
            ) {
                if (it.isBlank()) buildJsonObject {} else JsonInstant.parseToJsonElement(it).jsonObject
            }
        }
        fun JsonObject.field(key: String) = getValue(key).jsonPrimitive.content
        suspend fun head(name: String) =
            request("git/ref/heads/${encodePath(name)}").getValue("object").jsonObject.field("sha")
        suspend fun create(name: String, sha: String) {
            requireTemporaryBranch(name, base)
            val ref = request("git/refs", "POST", buildJsonObject {
                put("ref", "refs/heads/$name")
                put("sha", sha)
            })
            check(ref.getValue("object").jsonObject.field("sha") == sha)
        }
        var resultBranch = branch
        var commit = expected
        var pr = number
        var parent = baseRevision
        when {
            action == "merge_pr" && undo -> {
                // Revert on a new branch only. Never rewind the base or erase later changes.
                check(head(base) == expected)
                val parents = request("git/commits/$expected").getValue("parents").jsonArray
                check(parents.size == 2 && parents.first().jsonObject.field("sha") == parent)
                val tree = request(
                    "git/commits/${pinnedRevision(requireNotNull(parent))}"
                ).getValue("tree").jsonObject.field("sha")
                resultBranch = "aire/revert-${java.util.UUID.randomUUID()}"
                commit = request("git/commits", "POST", buildJsonObject {
                    put("tree", tree)
                    put("parents", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(expected)) })
                    put("message", "Revert PR #$pr for review")
                }).field("sha")
                create(resultBranch, commit)
            }
            (action == "create_branch" && !undo) || (action == "delete_branch" && undo) -> {
                check(resolveRevision(id, expected) == expected)
                create(branch, expected)
            }
            action == "delete_branch" || (action == "create_branch" && undo) -> {
                check(head(branch) == expected) { "临时分支已移动" }
                request("git/refs/heads/${encodePath(branch)}", "DELETE")
            }
            action == "create_pr" && !undo -> {
                check(head(branch) == expected)
                parent = head(base)
                val created = request("pulls", "POST", buildJsonObject {
                    put("head", branch)
                    put("base", base)
                    put("title", requireNotNull(title).also { require(it.isNotBlank()) })
                })
                pr = created.field("number").toInt()
                commit = created.getValue("head").jsonObject.field("sha")
            }
            else -> {
                require(action == "merge_pr" || (action == "create_pr" && undo))
                val path = "pulls/${requireNotNull(number).also { require(it > 0) }}"
                val pull = request(path)
                val source = pull.getValue("head").jsonObject
                val target = pull.getValue("base").jsonObject
                check(pull.field("state") == "open" && source.field("ref") == branch && source.field("sha") == expected)
                check(source.getValue("repo").jsonObject.field("full_name").equals(active.scope, true))
                check(target.field("ref") == base)
                if (undo) {
                    request(path, "PATCH", buildJsonObject { put("state", "closed") })
                } else {
                    check(target.field("sha") == parent && head(base) == parent) { "基线已变，请重新审阅" }
                    // Only merge changes in the authorized subtree, including both ends of renames.
                    active.pathPrefix?.trim('/')?.takeIf { it.isNotBlank() }?.let { prefix ->
                        val count = pull.field("changed_files").toInt()
                        require(count in 1..100)
                        val delta = request("compare/$parent...$expected").getValue("files").jsonArray
                        check(delta.size == count && delta.all { item ->
                            val file = item.jsonObject
                            file.field("filename").startsWith("$prefix/") &&
                                ("previous_filename" !in file || file.field("previous_filename").startsWith("$prefix/"))
                        })
                    }
                    val merged = request("$path/merge", "PUT", buildJsonObject {
                        put("sha", expected)
                        put("merge_method", "merge")
                    })
                    check(merged["merged"]?.jsonPrimitive?.booleanOrNull == true)
                    commit = merged.field("sha")
                    resultBranch = base
                }
            }
        }
        return buildJsonObject {
            put("branch", resultBranch)
            put("commit", commit)
            put("revision", commit)
            pr?.let { put("pr", it) }
            parent?.let { put("baseRevision", it) }
        }
    }

    internal suspend fun editFiles(
        bindingId: String,
        branch: String,
        expected: String,
        message: String,
        changes: List<GitFileChange>,
        restoreCommit: String? = null,
        beforePublish: (String) -> Unit,
    ): String {
        val binding = requireBinding(bindingId)
        require(
            branch.isNotBlank() && !branch.startsWith('/') &&
                branch.split('/').none { it.isBlank() || it in setOf(".", "..") }
        )
        require(message.isNotBlank() && expected.matches(Regex("[0-9a-fA-F]{40}")))
        val direct = branch in setOf(binding.defaultBranch, "main", "master")
        val capability = if (direct) DaddyCapability.GITHUB_DIRECT_MAIN else DaddyCapability.GITHUB_REPOSITORY_WRITE
        check(direct || binding.allowBranchWrite) { "仓库绑定关闭了分支写入" }
        suspend fun request(path: String, method: String = "GET", payload: JsonObject? = null): JsonObject {
            homeRepository.requireCapability(if (method ==
                "GET") {
                DaddyCapability.GITHUB_REPOSITORY_READ
            } else {
                capability
            }, binding.scope)
            return auditedRequest(
                "GITHUB_FILE_BATCH",
                if (method ==
                    "GET") {
                    DaddyCapability.GITHUB_REPOSITORY_READ
                } else {
                    capability
                },
                binding,
                method,
                "${apiUrl(binding)}/git/$path",
                payload?.toString(),
                branch
            ) { JsonInstant.parseToJsonElement(it).jsonObject }
        }
        fun JsonObject.sha() = getValue("sha").jsonPrimitive.content
        val head = request("ref/heads/${encodePath(branch)}").getValue("object").jsonObject.sha()
        check(head == expected) { "分支已变化，请重新检查" }
        val base = request("commits/$head")
        val baseTree = base.getValue("tree").jsonObject.sha()
        val tree = if (restoreCommit != null) {
            check(base.getValue("parents").jsonArray.single().jsonObject.sha() == restoreCommit)
            request("commits/${encode(restoreCommit)}").getValue("tree").jsonObject.sha()
        } else {
            val entries = listBoundTree(bindingId, "", head)
            val edited = planGitFileChanges(entries, changes, binding.pathPrefix.orEmpty())
            request("trees", "POST", buildJsonObject {
                put("base_tree", baseTree)
                put("tree", edited)
            }).sha()
        }
        if (baseTree == tree) return head
        val next = request("commits", "POST", buildJsonObject {
            put("tree", tree)
            put("message", message)
            put("parents", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(head)) })
        }).sha()
        check(requireBinding(bindingId) == binding) { "仓库绑定已变化" }
        beforePublish(next)
        request("refs/heads/${encodePath(branch)}", "PATCH", buildJsonObject {
            put("sha", next)
            put("force", false)
        })
        return next
    }

    suspend fun copyTextFileToWorkspace(
        bindingId: String,
        remotePath: String,
        destinationPath: String,
    ): WorkspaceFileEntry {
        val binding = requireBinding(bindingId)
        val scope = binding.scope
        val workspaceId = requireNotNull(binding.workspaceId) { "This repository is not linked to a workspace" }
        homeRepository.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, scope)
        homeRepository.requireCapability(DaddyCapability.CODE_WORKSPACE_WRITE)
        homeRepository.requireCapability(DaddyCapability.TOOL_EXECUTE)
        homeRepository.requireCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
        val activity = homeRepository.startActivity(
            category = ActivityCategory.WORK,
            title = "搬运 GitHub 文件到工作区",
            summary = "$scope/$remotePath → workspace:$destinationPath",
            executionSource = "GITHUB_HOME_GATEWAY",
            toolNamesJson = "[\"github.contents.read\",\"workspace.write_text\"]",
            relatedKind = "GITHUB_REPOSITORY",
            relatedRef = scope,
        )
        val started = System.currentTimeMillis()
        return try {
            val remote = readTextFile(bindingId, remotePath)
            val output = workspaceRepository.writeText(workspaceId, destinationPath, remote.text, overwrite = true)
            val elapsed = System.currentTimeMillis() - started
            homeRepository.finishActivity(
                id = activity.id,
                result = ActivityResult.SUCCEEDED,
                activeDurationMs = 0,
                waitingDurationMs = elapsed,
                summary = "已搬运 ${remote.path} 到 ${output.path}",
                outputRefsJson = "[\"workspace:${output.path}\",\"github:${remote.sha}\"]",
            )
            homeRepository.recordAudit(
                action = "GITHUB_FILE_COPY_TO_WORKSPACE",
                capability = DaddyCapability.CODE_WORKSPACE_WRITE,
                sourceRef = "$scope/${remote.path}@${remote.sha}",
                targetRef = "workspace:$workspaceId/${output.path}",
                result = "SUCCEEDED",
                executionSource = "GITHUB_HOME_GATEWAY",
            )
            output
        } catch (error: Throwable) {
            val elapsed = System.currentTimeMillis() - started
            homeRepository.finishActivity(
                id = activity.id,
                result = ActivityResult.FAILED,
                activeDurationMs = 0,
                waitingDurationMs = elapsed,
                summary = "搬运失败",
                failureReason = error.message,
            )
            throw error
        }
    }

    suspend fun runWorkspaceCommand(
        bindingId: String,
        command: String,
        cwd: String = "",
    ): WorkspaceCommandResult {
        val binding = requireBinding(bindingId)
        val scope = binding.scope
        val workspaceId = requireNotNull(binding.workspaceId) { "This repository is not linked to a workspace" }
        homeRepository.requireCapability(DaddyCapability.TOOL_EXECUTE)
        homeRepository.requireCapability(DaddyCapability.CODE_WORKSPACE_WRITE)
        homeRepository.requireCapability(DaddyCapability.BUILD_AND_PR, scope)
        homeRepository.requireCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
        val activity = homeRepository.startActivity(
            category = ActivityCategory.WORK,
            title = "调试受控工作区",
            summary = "在 $scope 的工作区运行命令",
            executionSource = "CONTROLLED_WORKSPACE",
            toolNamesJson = "[\"workspace.execute_command\"]",
            relatedKind = "GITHUB_REPOSITORY",
            relatedRef = scope,
        )
        val started = System.currentTimeMillis()
        return try {
            val result = workspaceRepository.executeCommand(workspaceId, command, cwd)
            val elapsed = System.currentTimeMillis() - started
            val status = if (result.exitCode == 0 &&
                !result.timedOut) {
                ActivityResult.SUCCEEDED
            } else {
                ActivityResult.FAILED
            }
            homeRepository.finishActivity(
                id = activity.id,
                result = status,
                activeDurationMs = 0,
                waitingDurationMs = elapsed,
                summary = "命令结束：exit ${result.exitCode}",
                failureReason = result.stderr.takeIf { status == ActivityResult.FAILED }?.take(500),
                outputRefsJson = "[\"workspace-command:${activity.id}\"]",
            )
            homeRepository.recordAudit(
                action = "WORKSPACE_COMMAND",
                capability = DaddyCapability.TOOL_EXECUTE,
                sourceRef = "workspace:$workspaceId",
                targetRef = scope,
                result = status.name,
                detail = "exit=${result.exitCode}; timedOut=${result.timedOut}",
                executionSource = "CONTROLLED_WORKSPACE",
            )
            result
        } catch (error: Throwable) {
            val elapsed = System.currentTimeMillis() - started
            homeRepository.finishActivity(
                id = activity.id,
                result = ActivityResult.FAILED,
                activeDurationMs = 0,
                waitingDurationMs = elapsed,
                summary = "命令执行失败",
                failureReason = error.message,
            )
            throw error
        }
    }

    private suspend fun requireBinding(bindingId: String): GitHubRepositoryBindingEntity =
        requireNotNull(homeRepository.getRepositoryBinding(bindingId)) { "Repository is not bound to Daddy's home" }

    private suspend fun <T> auditedRequest(
        action: String,
        capability: DaddyCapability,
        binding: GitHubRepositoryBindingEntity,
        method: String,
        url: String,
        requestBody: String? = null,
        targetSuffix: String? = null,
        decode: (String) -> T,
    ): T {
        val credential = accountManager.requireCredential()
        check(credential.accountId == binding.accountId) { "GitHub 账号与仓库绑定不一致" }
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "${credential.tokenType} ${credential.accessToken}")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "InfoSET")
            .apply {
                when (method) {
                    "GET" -> get()
                    "DELETE" -> delete()
                    "POST" -> post(requireNotNull(requestBody).toRequestBody(JSON_MEDIA_TYPE))
                    "PATCH" -> patch(requireNotNull(requestBody).toRequestBody(JSON_MEDIA_TYPE))
                    "PUT" -> put(requireNotNull(requestBody).toRequestBody(JSON_MEDIA_TYPE))
                    else -> error("Unsupported GitHub method")
                }
            }
            .build()
        val target = buildString {
            append(binding.scope)
            targetSuffix?.let { append('/').append(it) }
        }
        return try {
            val body = timedToolStage(ToolTiming.Stage.NETWORK) {
                httpClient.newCall(request).await().use { response ->
                    if (!response.isSuccessful) throw GitHubHttpFailure(response.code)
                    response.body.string()
                }
            }
            val result = decode(body)
            homeRepository.recordAudit(
                action = action,
                capability = capability,
                sourceRef = "github-account:${credential.accountId}",
                targetRef = target,
                result = "SUCCEEDED",
                executionSource = "GITHUB_HOME_GATEWAY",
            )
            result
        } catch (error: Throwable) {
            homeRepository.recordAudit(
                action = action,
                capability = capability,
                sourceRef = "github-account:${credential.accountId}",
                targetRef = target,
                result = "FAILED",
                detail = error.message,
                executionSource = "GITHUB_HOME_GATEWAY",
            )
            throw error
        }
    }

    private fun apiUrl(binding: GitHubRepositoryBindingEntity): String =
        "https://api.github.com/repos/${encode(binding.owner)}/${encode(binding.repository)}"

    private fun encode(value: String): String = URLEncoder.encode(
        value,
        StandardCharsets.UTF_8.name()
    ).replace("+", "%20")

    private fun encodePath(value: String): String = value.split('/').joinToString("/") { encode(it) }

    private val GitHubRepositoryBindingEntity.scope: String get() = "$owner/$repository"

    private fun GitHubRepositoryBindingEntity.controlledPath(requested: String): String {
        val normalized = requested.trim().trim('/').also {
            require(it.isNotEmpty()) { "GitHub path is empty" }
            require(it.split('/').all { segment -> segment.isNotBlank() && segment !in setOf(".", "..", ".git") }) {
                "GitHub path escapes the controlled prefix"
            }
        }
        return pathPrefix?.let { "$it/$normalized" } ?: normalized
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
