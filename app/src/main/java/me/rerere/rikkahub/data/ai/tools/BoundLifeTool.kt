package me.rerere.rikkahub.data.ai.tools

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.*
import me.rerere.rikkahub.data.gifts.DelayedBoxArchiveParser
import me.rerere.rikkahub.data.gifts.HistoricalLetters
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

internal class NativeFile(
    val file: SourceInspection,
    val description: LifeDescription,
    val history: HistoricalJsonBatch? = null,
)

internal fun nativeFile(file: SourceInspection, assistant: Assistant, target: String? = null, manifest: ByteArray? = null): NativeFile {
    val raw = file.bytes.decodeToString(throwOnInvalidSequence = true)
    val pending = NativeFile(file, LifeDescription(UNCLASSIFIED))
    if (raw.isBlank()) return pending
    if (file.path.endsWith(".json", true)) {
        val json = runCatching { parseHistoricalJson(raw, assistant) }.getOrNull() ?: return pending
        return NativeFile(file, LifeDescription(HISTORY_JSON), json)
    }
    val parsedKind = classifyLife(file.path, raw, file.frontmatter?.kind)
    val detected = if (letterManifest(file.path) != null) {
        val date = manifest?.let { monthlyUnlock(file.path, it) } ?: return pending
        parsedKind.copy(target = LifeMigrationTargets.MAILBOX, unlock = maxOf(date, parsedKind.unlock ?: 0L))
    } else parsedKind
    if (detected.invalidUnlock) return pending
    // A sealed source cannot be exposed early by rerouting it to an ordinary document.
    if (target != null && target !in setOf(DELAYED, LifeMigrationTargets.MAILBOX) &&
        (detected.unlock != null || detected.target in setOf(DELAYED, LifeMigrationTargets.MAILBOX))) return pending
    val desc = if (target == null || detected.target == DELAYED) detected else detected.copy(target = target)
    val batch = if (file.bindingId.startsWith("zip:")) file.bindingId else "github/${file.bindingId}"
    // Prefer the author's explicit identity. Plain letters have an independent
    // immutable identity from their collection, author, title and original timestamps.
    val external = file.frontmatter?.infosetId ?: when (desc.target) {
        LifeMigrationTargets.MAILBOX, LifeMigrationTargets.NOW -> historicalKey(
            desc.target, batch, listOf(desc.author, desc.title, desc.written, desc.unlock).joinToString("\u0000")
        )
        else -> file.path
    }
    val place = buildJsonObject {
        put("bindingId", file.bindingId)
        put("repository", file.sourceRepo)
        put("path", file.path)
        put("revision", file.revision)
        put("blob", file.blobSha)
        put("externalId", external)
    }.toString()
    val data = when (desc.target) {
        DELAYED -> {
            val row = DelayedBoxArchiveParser.parseBoundEntry(file.path, file.bytes) ?: return pending
            HistoricalJsonBatch(batch, letters = listOf(row.copy(
                unlockAt = boxUnlock(file.path, desc, row.unlockAt), writtenAt = desc.written ?: row.writtenAt,
            )))
        }
        LifeMigrationTargets.MAILBOX -> {
            val written = desc.written ?: return pending
            val unlock = desc.unlock ?: return pending
            val parsed = parseLifeMailboxSource(file.bytes, file.path, written, chosenDate = unlock)
            val row = HistoricalLetters.Letter(external, place, desc.author ?: if (letterManifest(file.path) != null || file.path.contains("未来信/")) "Aire" else return pending,
                desc.title ?: parsed.title, raw, written, unlock)
            HistoricalJsonBatch(batch, letters = HistoricalLetters(batch, listOf(row)).toLetters())
        }
        LifeMigrationTargets.NOW -> {
            val stamp = desc.written ?: return pending
            val author = desc.author?.takeIf { it == assistant.name || it == "Aire" } ?: return pending
            val post = DynamicPostEntity(
                id = historicalKey("historical-post", batch, external),
                authorId = assistant.id.toString(), authorLabel = author, body = raw,
                status = DynamicPostStatuses.PUBLISHED, publishedAt = stamp,
                sourceKind = "SOURCE_MIGRATION", sourceRef = place, originalText = raw,
                originalCreatedAt = stamp, createdAt = stamp, updatedAt = stamp,
            )
            HistoricalJsonBatch(batch, posts = listOf(post))
        }
        LifeMigrationTargets.READING, LifeMigrationTargets.NOTE,
        LifeMigrationTargets.LOTTERY, LifeMigrationTargets.REWARD -> null
        LifeMigrationTargets.ADULT -> if (file.bindingId.startsWith("zip:")) null else return pending
        else -> return pending
    }
    return NativeFile(file, desc, data)
}

internal class LifeImportAccess(
    val readableArchiveBindings: suspend () -> List<GitHubRepositoryBindingEntity>,
    val resolveRevision: suspend (String, String) -> String,
    val listSyncFiles: suspend (String, String, String) -> Map<String, String>,
    val readFileBytes: suspend (String, String, String) -> GitHubBinaryFile,
)

internal fun boundLifeTool(
    assistant: Assistant, db: AppDatabase, github: GitHubHomeGateway, home: DaddyHomeRepository,
    history: HistoricalImportService, reading: ReadingRepository, scheduler: RecoverySchedulerRepository,
): Tool = boundLifeTool(assistant, db, LifeImportAccess(
    github::readableArchiveBindings, github::resolveRevision, github::listSyncFiles,
    { binding, path, ref -> github.readFileBytes(binding, path, ref) },
), home, history, reading, scheduler)

internal fun boundLifeTool(
    assistant: Assistant, db: AppDatabase, github: LifeImportAccess, home: DaddyHomeRepository,
    history: HistoricalImportService, reading: ReadingRepository, scheduler: RecoverySchedulerRepository,
) = Tool(
    name = "infoset_life_import",
    description = "生活内容原生迁入。discover 列绑定，带 bindingId、query、after 分页发现并识别。scan 传 bindingId、稳定 requestId、paths 预检 1–64 个文件，每次至多 8 个。pending 时用 bindingId 和 operationId 调 resume；status 查看，cancel 取消。scanned 后 import 传 bindingId、operationId、revision、scanHash，一次批准原子写入，重试保留原键。verify / rollback 传 operationId。查重复信先 letter_preview 传 bindingId 与 objectId 或单个 path，返回原信及新件可执行动作。letter_undo / letter_restore 传 bindingId、objectId、expectedRevision、稳定 requestId，只撤销或恢复自己迁入的新件并自动读回。旧批次查找返回 searching 时用 bindingId 和 operationId 调 letter_resume 续查、letter_status 查看、letter_cancel 取消。信、延时盒、动态、小说、章节、纸条与抽奖按真实类型路由，不传正文。待接入格式不写入。十二封月信清单用 historical_import_github。",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("import", "rollback", "letter_undo", "letter_restore") },
    parameters = { InputSchema.Obj(buildJsonObject {
        putJsonObject("action") {
            put("type", "string")
            put("enum", JsonArray(listOf("discover", "scan", "status", "resume", "cancel", "import", "verify", "rollback", "letter_preview", "letter_undo", "letter_restore", "letter_resume", "letter_status", "letter_cancel").map(::JsonPrimitive)))
        }
        for (k in listOf("bindingId", "revision", "query", "after", "scanHash", "operationId", "path", "objectId", "expectedRevision", "requestId")) {
            putJsonObject(k) { put("type", "string") }
        }
        putJsonObject("paths") {
            put("type", "array")
            putJsonObject("items") { put("type", "string") }
        }
    }, listOf("action")) },
    execute = { raw -> withContext(Dispatchers.IO) {
        val args = raw.jsonObject
        val actor = assistant.id.toString()
        fun arg(k: String) = args[k]?.jsonPrimitive?.contentOrNull
        fun output(json: JsonObject) = listOf(UIMessagePart.Text(json.toString()))
        val action = arg("action")
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        try {
            if (action != null && action in setOf("letter_preview", "letter_undo", "letter_restore", "letter_resume", "letter_status", "letter_cancel")) {
                val binding = github.readableArchiveBindings().singleOrNull { it.id == arg("bindingId") }
                    ?: return@withContext output(handIssue("NOT_AVAILABLE", "请先在星核核对当前仓库绑定与读取授权。"))
                val repo = "${binding.owner}/${binding.repository}"
                home.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, repo)
                val tree = if (binding.pathPrefix.isNullOrBlank()) null else github.listSyncFiles(
                    binding.id, "", github.resolveRevision(binding.id, binding.defaultBranch ?: "main")
                )
                val id = if (action in setOf("letter_resume", "letter_status", "letter_cancel")) {
                    arg("operationId")?.let { db.daddyHomeDao().letterOperation(actor, it) }
                        ?.takeIf { it.action == "letter_lookup" }?.targetRef
                } else arg("objectId") ?: if (action == "letter_preview" && arg("path") != null) {
                    val found = db.mailboxLetterDao().historicalLocations("github/" + binding.id)
                        .filter { row -> GitLetterKey.parse(row.sourceRef)?.let { key ->
                            key.path == arg("path") && key.repo == repo && (tree == null || tree[key.path] == key.blob)
                        } == true }
                    found.singleOrNull()?.id
                } else null
                if (id == null) return@withContext output(handIssue("AMBIGUOUS", "指定唯一迁入信件的 objectId 或准确来源路径。"))
                home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                home.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, repo)
                val answer = history.letterHand.operate(actor, binding.id, repo, id, action,
                    arg("expectedRevision"), arg("requestId"), tree, arg("operationId"))
                return@withContext output(if (answer["status"]?.jsonPrimitive?.content == "changed")
                    answer.withSchedule(scheduler) else answer)
            }
            if (action == "verify" || action == "rollback") {
                val id = requireNotNull(arg("operationId"))
                val receipt = history.verifyLife(actor, id)
                if (action == "verify") return@withContext output(receipt)
                history.rollback(actor, id)
                return@withContext output(history.verifyLife(actor, id).withSchedule(scheduler))
            }
            if (action != null && action in setOf("scan", "status", "resume", "cancel", "import")) {
                val result = runLifeScan(args, action, assistant, db, github, home, history, reading, scheduler)
                return@withContext output(JsonObject(result + ("bindingId" to JsonPrimitive(arg("bindingId")))))
            }
            require(action == "discover")
            val bindings = github.readableArchiveBindings()
            if (arg("bindingId") == null) return@withContext output(buildJsonObject {
                put("bindings", JsonArray(bindings.map {
                    buildJsonObject { put("bindingId", it.id); put("repository", "${it.owner}/${it.repository}") }
                }))
            })
            val binding = bindings.single { it.id == arg("bindingId") }
            val repo = "${binding.owner}/${binding.repository}"
            val branch = binding.defaultBranch ?: "main"
            val ref = github.resolveRevision(binding.id, branch)
            require(arg("revision") == null || arg("revision") == ref)
            val tree = github.listSyncFiles(binding.id, "", ref)
            val dates = LetterIndexReader(github, binding.id, ref, tree)
            val found = tree.keys.filter { path ->
                !lifeIndex(path) &&
                path > arg("after").orEmpty() && path.contains(arg("query").orEmpty(), ignoreCase = true) &&
                    path.substringAfterLast('.').lowercase() in setOf("json", "txt", "text", "md", "markdown")
            }.sorted()
            val paths = found.take(12)
            var total = 0L
            val issues = mutableMapOf<String, String>()
            val files = paths.mapNotNull { path ->
                try {
                    val data = github.readFileBytes(binding.id, path, ref)
                    val issue = lifeReadIssue(total, data.bytes.size.toLong(),
                        data.sha == tree[path] && matchesGitBlob(data.sha, data.bytes))
                    if (issue != null) {
                        issues[path] = issue
                        return@mapNotNull null
                    }
                    total += data.bytes.size
                    val item = inspectLifeFile(assistant, binding.id, repo, ref, path, data.sha, data.bytes, dates.lookup(path))
                    if (item.description.target == UNCLASSIFIED) {
                        issues[path] = "请核对类型、作者、写作时间与开启时间，或改用对应的专用导入"
                    }
                    item
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (denied: SecurityException) {
                    throw denied
                } catch (_: Exception) {
                    issues[path] = "无法读取或解析，请核对绑定、版本和编码"
                    null
                }
            }
            output(buildJsonObject {
                put("status", "discovered")
                put("revision", ref)
                put("bindingId", binding.id)
                if (found.size > paths.size) put("after", paths.last())
                val byPath = files.associateBy { it.file.path }
                put("files", JsonArray(paths.map { path ->
                    buildJsonObject {
                        put("path", path)
                        put("target", byPath[path]?.description?.target ?: UNCLASSIFIED)
                        issues[path]?.let { put("reason", it) }
                    }
                }))
            })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            output(buildJsonObject {
                put("status", "not_verified")
                put("reason", "请核对绑定、权限、来源版本、对象冲突和后续使用记录。勿重复提交，已有回执请先核验。")
            })
        }
    } },
)

internal suspend fun applyLifeFiles(
    actor: String, files: List<NativeFile>, tree: Map<String, String>, hash: String,
    db: AppDatabase, reading: ReadingRepository, history: HistoricalImportService,
): JsonObject {
    require(files.isNotEmpty() && files.none { it.description.target == UNCLASSIFIED })
    val batches = files.mapNotNull { it.history }
    val posts = batches.flatMap { it.posts }
    val letters = batches.flatMap { it.letters }
    require(posts.distinctBy { it.id }.size == posts.size && letters.distinctBy { it.id }.size == letters.size)
    return db.withTransaction {
        val writer = NativeLifeWriter(db, reading, tree)
        for (item in files.filter { it.history == null }.sortedBy { it.description.order ?: Int.MAX_VALUE }) {
            writer.add(item.file, item.description)
        }
        val result = history.apply(actor, posts, letters, batches.flatMap { it.objects.toList() }.toMap(),
            batches.flatMap { it.comments }, life = writer.receipt(hash, files.size))
        history.verifyLife(actor, result.operationId)
    }
}

internal suspend fun JsonObject.withSchedule(scheduler: RecoverySchedulerRepository): JsonObject = try {
    scheduler.reconcile(RecoveryReconcileReason.APP_START)
    this
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    JsonObject(this + ("schedulePending" to JsonPrimitive(true)))
}
