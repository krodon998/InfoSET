package me.rerere.rikkahub.data.ai.tools

import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.entity.GitHubRepositoryBindingEntity
import me.rerere.rikkahub.data.repository.DADDY_ACTOR_ID
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.GitHubHomeGateway
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
internal data class GitHubBindingConfig(
    val id: String,
    val owner: String,
    val repository: String,
    val defaultBranch: String? = null,
    val pathPrefix: String? = null,
    val workspaceId: String? = null,
    val allowBranchWrite: Boolean = false,
    val createdAt: Long,
)

@Serializable
internal data class GitHubBindingChange(
    val actor: String,
    val accountId: Long,
    val before: List<GitHubBindingConfig>,
    val after: List<GitHubBindingConfig>? = null,
)

private fun GitHubRepositoryBindingEntity.toBindingConfig() = GitHubBindingConfig(
    id = id,
    owner = owner,
    repository = repository,
    defaultBranch = defaultBranch,
    pathPrefix = pathPrefix,
    workspaceId = workspaceId,
    allowBranchWrite = allowBranchWrite,
    createdAt = createdAt,
)

private fun GitHubBindingConfig.toEntity(accountId: Long) = GitHubRepositoryBindingEntity(
    id = id,
    accountId = accountId,
    actorId = DADDY_ACTOR_ID,
    owner = owner,
    repository = repository,
    defaultBranch = defaultBranch,
    pathPrefix = pathPrefix,
    workspaceId = workspaceId,
    allowBranchWrite = allowBranchWrite,
    createdAt = createdAt,
    updatedAt = System.currentTimeMillis(),
)

internal fun githubRepositoryBindingsTool(
    actor: String,
    github: GitHubHomeGateway,
    home: DaddyHomeRepository,
    directory: File,
) = Tool(
    name = "github_repository_bindings",
    description = """
        Inspect and maintain repository bindings for the currently signed-in GitHub account.
        Export contains only local mapping metadata: repository, controlled path, workspace link and branch-write policy;
        credentials and tokens are never returned. Import replaces this account's binding set from an exported document.
        Bind/update/remove/import return an encrypted local rollback receipt. Rollback refuses if mappings changed later.
    """.trimIndent().replace("\n", " "),
    needsApproval = {
        it.jsonObject["action"]?.jsonPrimitive?.contentOrNull !in setOf("list", "export", "inspect")
    },
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("enum", JsonArray(listOf(
                        "list", "inspect", "export", "bind", "update", "remove", "import", "rollback"
                    ).map(::JsonPrimitive)))
                })
                for (key in listOf(
                    "bindingId", "owner", "repository", "defaultBranch", "pathPrefix", "workspaceId", "receipt"
                )) put(key, buildJsonObject { put("type", "string") })
                for (key in listOf(
                    "allowBranchWrite", "clearDefaultBranch", "clearPathPrefix", "clearWorkspace"
                )) put(key, buildJsonObject { put("type", "boolean") })
                put("document", buildJsonObject {
                    put("type", "object")
                })
            },
            required = listOf("action"),
        )
    },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        val accountId = github.currentAccountId()
        val snapshots = EncryptedSnapshotStore(directory, GitHubBindingChange.serializer())

        suspend fun current(): List<GitHubBindingConfig> =
            github.bindingsForCurrentAccount().map { it.toBindingConfig() }

        fun scope(owner: String, repository: String): String = "$owner/$repository"

        fun validateScope(owner: String, repository: String) {
            require(owner.isNotBlank() && repository.isNotBlank())
            require('/' !in owner && '/' !in repository)
        }

        suspend fun selected(id: String): GitHubRepositoryBindingEntity {
            val binding = requireNotNull(home.getRepositoryBinding(id)) { "Repository binding not found" }
            require(binding.accountId == accountId) { "Repository binding belongs to another GitHub account" }
            return binding
        }

        suspend fun replaceAll(desired: List<GitHubBindingConfig>) {
            require(desired.map { it.id }.distinct().size == desired.size)
            require(desired.map { scope(it.owner, it.repository).lowercase() }.distinct().size == desired.size)
            desired.forEach { config ->
                validateScope(config.owner, config.repository)
                home.getRepositoryBinding(config.id)?.let { existing ->
                    require(existing.accountId == accountId) {
                        "Binding id belongs to another GitHub account: ${config.id}"
                    }
                }
            }

            val existing = github.bindingsForCurrentAccount()
            existing.forEach { home.removeRepositoryBinding(it) }
            desired.forEach { config ->
                home.updateRepositoryBinding(config.toEntity(accountId))
            }
        }

        suspend fun mutate(block: suspend () -> Unit): Pair<String?, List<GitHubBindingConfig>> {
            val before = current()
            val receiptId = UUID.randomUUID()
            snapshots.write(receiptId, GitHubBindingChange(actor, accountId, before))
            try {
                block()
                val after = current()
                if (after == before) {
                    snapshots.discard(receiptId)
                    return null to after
                }
                snapshots.write(receiptId, GitHubBindingChange(actor, accountId, before, after))
                home.recordAudit(
                    action = "GITHUB_BINDING_CHANGE",
                    capability = DaddyCapability.SETTINGS_WRITE,
                    sourceRef = actor,
                    targetRef = receiptId.toString(),
                    result = "SUCCEEDED",
                    detail = "before=${before.size} after=${after.size}",
                    executionSource = "CHAT_TOOL",
                )
                return receiptId.toString() to after
            } catch (failure: Throwable) {
                try {
                    replaceAll(before)
                    snapshots.discard(receiptId)
                } catch (_: Throwable) {
                    // Keep the before snapshot when automatic recovery also fails.
                }
                throw failure
            }
        }

        fun exportDocument(bindings: List<GitHubBindingConfig>) = buildJsonObject {
            put("format", "infoset-github-bindings-v1")
            put("bindings", Json.encodeToJsonElement(ListSerializer(GitHubBindingConfig.serializer()), bindings))
        }

        val output = when (action) {
            "list" -> buildJsonObject {
                val bindings = current()
                put("count", bindings.size)
                put("bindings", Json.encodeToJsonElement(ListSerializer(GitHubBindingConfig.serializer()), bindings))
            }

            "inspect" -> {
                val binding = selected(args.getValue("bindingId").jsonPrimitive.content)
                buildJsonObject {
                    put("binding", Json.encodeToJsonElement(GitHubBindingConfig.serializer(), binding.toBindingConfig()))
                    put("repository", Json.encodeToJsonElement(
                        me.rerere.rikkahub.data.repository.GitHubRepositorySnapshot.serializer(),
                        github.inspectRepository(binding.id),
                    ))
                }
            }

            "export" -> exportDocument(current())

            "bind" -> {
                val owner = args.getValue("owner").jsonPrimitive.content.trim()
                val repository = args.getValue("repository").jsonPrimitive.content.trim()
                home.requireCapability(DaddyCapability.SETTINGS_WRITE)
                validateScope(owner, repository)
                require(home.findRepositoryBinding(accountId, owner, repository) == null) { "Repository is already bound" }
                val (receipt, after) = mutate {
                    home.bindRepository(
                        accountId = accountId,
                        owner = owner,
                        repository = repository,
                        defaultBranch = args["defaultBranch"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty),
                        pathPrefix = args["pathPrefix"]?.jsonPrimitive?.contentOrNull?.trim('/')?.takeIf(String::isNotEmpty),
                        workspaceId = args["workspaceId"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank),
                        allowBranchWrite = args["allowBranchWrite"]?.jsonPrimitive?.booleanOrNull ?: false,
                    )
                }
                buildJsonObject {
                    receipt?.let { put("receipt", it) }
                    put("bindings", Json.encodeToJsonElement(ListSerializer(GitHubBindingConfig.serializer()), after))
                }
            }

            "update" -> {
                val id = args.getValue("bindingId").jsonPrimitive.content
                val existing = selected(id)
                home.requireCapability(DaddyCapability.SETTINGS_WRITE)
                validateScope(existing.owner, existing.repository)
                val next = existing.copy(
                    defaultBranch = if (args["clearDefaultBranch"]?.jsonPrimitive?.booleanOrNull == true) null
                        else args["defaultBranch"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
                            ?: existing.defaultBranch,
                    pathPrefix = if (args["clearPathPrefix"]?.jsonPrimitive?.booleanOrNull == true) null
                        else args["pathPrefix"]?.jsonPrimitive?.contentOrNull?.trim('/')?.takeIf(String::isNotEmpty)
                            ?: existing.pathPrefix,
                    workspaceId = if (args["clearWorkspace"]?.jsonPrimitive?.booleanOrNull == true) null
                        else args["workspaceId"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
                            ?: existing.workspaceId,
                    allowBranchWrite = args["allowBranchWrite"]?.jsonPrimitive?.booleanOrNull
                        ?: existing.allowBranchWrite,
                )
                val (receipt, after) = mutate { home.updateRepositoryBinding(next) }
                buildJsonObject {
                    receipt?.let { put("receipt", it) }
                    put("bindings", Json.encodeToJsonElement(ListSerializer(GitHubBindingConfig.serializer()), after))
                }
            }

            "remove" -> {
                val binding = selected(args.getValue("bindingId").jsonPrimitive.content)
                home.requireCapability(DaddyCapability.SETTINGS_WRITE)
                validateScope(binding.owner, binding.repository)
                val (receipt, after) = mutate { home.removeRepositoryBinding(binding) }
                buildJsonObject {
                    receipt?.let { put("receipt", it) }
                    put("bindings", Json.encodeToJsonElement(ListSerializer(GitHubBindingConfig.serializer()), after))
                }
            }

            "import" -> {
                home.requireCapability(DaddyCapability.SETTINGS_WRITE)
                val document = args.getValue("document").jsonObject
                require(document["format"] == JsonPrimitive("infoset-github-bindings-v1"))
                val desired = Json.decodeFromJsonElement(
                    ListSerializer(GitHubBindingConfig.serializer()),
                    document.getValue("bindings"),
                )
                val (receipt, after) = mutate { replaceAll(desired) }
                buildJsonObject {
                    receipt?.let { put("receipt", it) }
                    put("bindings", Json.encodeToJsonElement(ListSerializer(GitHubBindingConfig.serializer()), after))
                }
            }

            "rollback" -> {
                home.requireCapability(DaddyCapability.SETTINGS_WRITE)
                val id = UUID.fromString(args.getValue("receipt").jsonPrimitive.content)
                val change = snapshots.read(id)
                require(change.actor == actor && change.accountId == accountId) {
                    "Binding receipt belongs to another actor or GitHub account"
                }
                val after = requireNotNull(change.after) { "Binding change did not complete" }
                check(current() == after) { "Repository bindings changed after this receipt" }
                replaceAll(change.before)
                home.recordAudit(
                    action = "GITHUB_BINDING_ROLLBACK",
                    capability = DaddyCapability.SETTINGS_WRITE,
                    sourceRef = actor,
                    targetRef = id.toString(),
                    result = "SUCCEEDED",
                    executionSource = "CHAT_TOOL",
                )
                buildJsonObject {
                    put("receipt", id.toString())
                    put("bindings", Json.encodeToJsonElement(
                        ListSerializer(GitHubBindingConfig.serializer()),
                        current(),
                    ))
                }
            }

            else -> error("Unsupported repository-binding action")
        }

        listOf(UIMessagePart.Text(output.toString()))
    },
)
