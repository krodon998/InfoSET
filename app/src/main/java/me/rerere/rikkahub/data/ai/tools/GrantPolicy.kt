package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class GrantTarget(val tool: String, val action: String, val scope: String) {
    /** Only display gets an abbreviated digest. Equality always includes the full scope. */
    val label: String
        get() =
            when {
                tool == "historical_import_github" && scope.startsWith(MONTHLY_PIN) ->
                    runCatching {
                            val pin =
                                Json.parseToJsonElement(scope.removePrefix(MONTHLY_PIN)).jsonObject
                            fun field(key: String) = pin.getValue(key).jsonPrimitive.content
                            "仅这批生活信 · " +
                                field("repository") +
                                " / " +
                                field("branch") +
                                "\n" +
                                field("path") +
                                "\n绑定 " +
                                field("bindingId") +
                                " · 版本 " +
                                field("revision").take(10) +
                                " · 批次 " +
                                field("scanHash").take(12)
                        }
                        .getOrDefault(scope)
                tool == "github_project_files" && scope.startsWith("github:") ->
                    runCatching {
                            val fields =
                                Json.parseToJsonElement(scope.removePrefix("github:")).jsonObject
                            val names =
                                mapOf(
                                    "bindingId" to "绑定",
                                    "branch" to "分支",
                                    "revision" to "版本",
                                    "baseRevision" to "对照",
                                    "path" to "文件",
                                    "pathQuery" to "路径过滤",
                                    "query" to "查询",
                                    "blob" to "对象",
                                )
                            fields.entries.joinToString(" · ") { (k, v) ->
                                "${names[k] ?: k} ${v.jsonPrimitive.content}"
                            }
                        }
                        .getOrDefault(scope)
                tool == "github_project_files" && scope.startsWith("binding:") -> "旧版授权已停用 · $scope"
                tool == "infoset_source_migration" && scope.startsWith("source:") ->
                    runCatching {
                            val fields =
                                Json.parseToJsonElement(scope.removePrefix("source:"))
                                    .jsonArray
                                    .map { it.jsonPrimitive.content }
                            if (fields.size != 5) "旧版授权已停用 · $scope"
                            else
                                "绑定 ${fields[0]} · ${fields[1]}" +
                                    listOf("版本", "文件", "内容")
                                        .zip(fields.drop(2))
                                        .filter { it.second.isNotEmpty() }
                                        .joinToString("") { (name, value) ->
                                            " · $name ${value.take(12)}"
                                        }
                        }
                        .getOrDefault(scope)
                tool == NowToolNames.POST && scope == "own_text_post" -> "仅以当前助手身份在此刻发布新文字动态"
                tool == "memory_review" && scope.startsWith("galaxy:") -> "星系账本 · " + scope.removePrefix("galaxy:")
                scope == "library" -> "当前记忆库"
                scope == "own_archive" -> "当前助手可访问的对话"
                else -> scope
            }
}

private const val MONTHLY_PIN = "monthly-v1:"
private val pinFields =
    listOf("bindingId", "repository", "branch", "revision", "path", "blob", "scanHash")
private val gitId = Regex("[0-9a-f]{40}|[0-9a-f]{64}")
private val digest = Regex("[0-9a-f]{64}")

private fun JsonObject.scopeField(key: String): String? =
    (this[key] as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.takeIf { it.isNotBlank() && it.length <= 4096 && it.none { c -> c.isISOControl() } }

private fun String.relativePath() =
    '\\' !in this && split('/').none { it.isEmpty() || it == "." || it == ".." }

/**
 * A scanHash forces the monthly-only route in the importer. It rechecks the account, binding
 * prefix, actor, manifest, all bodies and live revision before committing. A source label alone
 * cannot make a generic JSON import reusable.
 */
private fun JsonObject.monthlyScope(): String? {
    val pin = pinFields.associateWith { key -> scopeField(key) ?: return null }
    val path = pin.getValue("path")
    if (!path.relativePath() || path.substringAfterLast('/') != "manifest.json") return null
    val repository = pin.getValue("repository")
    if (!repository.relativePath() || repository.count { it == '/' } != 1) return null
    if (
        !gitId.matches(pin.getValue("revision")) ||
            !gitId.matches(pin.getValue("blob")) ||
            !digest.matches(pin.getValue("scanHash"))
    )
        return null
    if ("source" in this && scopeField("source") != "monthly_life_letters") return null
    return MONTHLY_PIN + JsonObject(pin.mapValues { JsonPrimitive(it.value) })
}

@Serializable
internal data class GrantKey(
    val actor: String,
    val project: String?,
    val library: String,
    val target: GrantTarget,
    val session: String? = null,
)

internal val confirmEveryTime =
    setOf(
        "delete",
        "purge",
        "send",
        "publish",
        "pay",
        "payment",
        "transfer",
        "remove",
        "destroy",
        "wipe",
        "restore",
        "rollback",
        "undo",
        "revoke",
    )

internal fun grantTarget(name: String, raw: JsonElement): GrantTarget? =
    runCatching {
            val args = raw.jsonObject
            fun field(key: String) = args.scopeField(key)
            if (name == "infoset_tool_directory") {
                val target = field("tool_name") ?: return null
                if (field("action") != "execute" || target == name) return null
                // Match toolDirectoryTool.selected for zero-argument tools. Explicit null is never
                // an object.
                return grantTarget(target, args["arguments"] ?: JsonObject(emptyMap()))
            }
            val action = field("action")
            // Only this native text-only creation can be delegated. Keep publish_pending,
            // attachments, arbitrary actors and all other publish operations one-shot.
            if (name == NowToolNames.POST && action == "publish" &&
                args.keys == setOf("action", "body") &&
                (args["body"] as? JsonPrimitive)?.let { it.isString && it.content.isNotBlank() } == true
            ) return GrantTarget(name, action, "own_text_post")
            if (danger(name, raw) || ("action" in args && action == null)) return null
            val op =
                when (name) {
                    "historical_import_github" -> action?.takeIf { it == "import" }
                    "infoset_source_migration" ->
                        action?.takeIf { it in setOf("register_object", "import_document") }
                    "memory_atom_write" -> action?.takeIf { it in setOf("create", "update") }
                    "memory_atom_provenance" -> action?.takeIf { it in setOf("read", "edit") }
                    "memory_atom_batch" -> if (args.keys == setOf("patches")) "update" else null
                    "memory_atom_commit" -> if (action == "commit") "commit" else null
                    "memory_review" -> action?.takeIf {
                        when (it) {
                            "status", "decide" -> args.keys == setOf("action")
                            "ledger" -> args.keys == setOf("action", "galaxy_id") && !field("galaxy_id").isNullOrBlank()
                            else -> false
                        }
                    }
                    "memory_ledger" -> action?.takeIf { args.keys == setOf("action") && it in setOf("status", "refresh") }
                    "memory_graph_projection" -> if (action == null) "project" else null
                    "memory_atom_revision" ->
                        if (
                            action == null && args["restore"]?.jsonPrimitive?.booleanOrNull != true
                        ) {
                            "read"
                        } else {
                            null
                        }
                    "memory_atom_read",
                    "memory_atom_find",
                    "conversation_read",
                    "memory_atom_receipt" ->
                        if (action == null) {
                            "read"
                        } else {
                            null
                        }
                    "memory_recall",
                    "memory_vector_recall" -> if (action == null) "recall" else null
                    "conversation_search",
                    "recent_chats" -> if (action == null) "search" else null
                    "github_project_files" ->
                        action?.takeIf {
                            it in
                                setOf(
                                    "branches",
                                    "list",
                                    "search",
                                    "read",
                                    "history",
                                    "compare",
                                    "duplicates",
                                )
                        }
                    else -> null
                } ?: return null
            val scope =
                when (name) {
                    "historical_import_github" -> args.monthlyScope() ?: return null
                    "infoset_source_migration" -> {
                        val binding = field("binding_id") ?: return null
                        val path = field("path")?.takeIf { it.relativePath() } ?: return null
                        if (
                            "object_id" in args ||
                                "target_kind" in args && field("target_kind") != "document"
                        )
                            return null
                        // Include all supplied version constraints. Never let a pinned grant cover
                        // another revision.
                        val coordinates =
                            listOf("revision", "expected_blob", "expected_sha256").map { key ->
                                if (key in args) field(key) ?: return null else ""
                            }
                        "source:" +
                            JsonArray((listOf(binding, path) + coordinates).map(::JsonPrimitive))
                    }
                    "conversation_read" ->
                        "conversation:" +
                            (field("conversation_id")?.takeIf { it.isNotBlank() } ?: return null)
                    "conversation_search",
                    "recent_chats" -> "own_archive"
                    "github_project_files" -> {
                        val binding = field("bindingId") ?: return null
                        if (op in setOf("read", "history") && field("path")?.relativePath() != true)
                            return null
                        // Paginate freely within the same query. A different file or branch is a
                        // new scope.
                        val coordinates =
                            listOf(
                                    "branch",
                                    "revision",
                                    "baseRevision",
                                    "path",
                                    "pathQuery",
                                    "query",
                                    "blob",
                                )
                                .filter { it in args }
                                .associateWith { JsonPrimitive(field(it) ?: return null) }
                        "github:" +
                            JsonObject(mapOf("bindingId" to JsonPrimitive(binding)) + coordinates)
                    }
                    "memory_review" -> if (op == "ledger") "galaxy:" + field("galaxy_id") else "library"
                    "memory_atom_provenance" ->
                        if ("scope" in args) field("scope") ?: return null else "library"
                    else -> "library"
                }
            GrantTarget(name, op, scope)
        }
        .getOrNull()

internal fun danger(name: String, raw: JsonElement): Boolean =
    runCatching {
            val args = raw.jsonObject
            val action = args["action"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().lowercase()
            if (name == "infoset_tool_directory" && action == "execute") {
                val target = args.scopeField("tool_name") ?: return true
                return target == name || danger(target, args["arguments"] ?: JsonObject(emptyMap()))
            }
            if (name == "infoset_vault_intent" && action == "batch") {
                return args.scopeField("operation") in setOf("undo", "restore")
            }
            // Closing a single diary page removes the reader's access. The diary still
            // checks the caller, author, private visibility and exact version under its lock.
            if (name == "infoset_diary" && args.scopeField("action") == "revoke" &&
                args.keys == setOf("action", "segmentId", "version")) {
                val id = args.scopeField("segmentId") ?: return true
                val version = args["version"] as? JsonPrimitive ?: return true
                return !java.util.UUID.fromString(id).toString().equals(id, ignoreCase = true) ||
                    version.isString || (version.longOrNull ?: 0L) <= 0L
            }
            if (
                name == "memory_atom_commit" &&
                    action == "commit" &&
                    args["rows"]?.jsonArray?.any {
                        it.jsonObject.scopeField("action") !in setOf("create", "update", "merge")
                    } == true
            )
                return true
            if (
                name == "memory_atom_batch" &&
                    args["patches"]?.jsonArray?.any { "action" in it.jsonObject } == true
            )
                return true
            (name == "memory_atom_provenance" && action == "edit" && "remove" in raw.jsonObject) ||
                (name == "memory_atom_revision" &&
                    raw.jsonObject["restore"]?.jsonPrimitive?.booleanOrNull == true) ||
                listOf(action, name.lowercase()).any { value ->
                    value.split('_', '-', '.').any { it in confirmEveryTime }
                }
        }
        .getOrDefault(true)
