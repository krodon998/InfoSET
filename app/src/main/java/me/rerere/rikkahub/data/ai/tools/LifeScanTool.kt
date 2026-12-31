package me.rerere.rikkahub.data.ai.tools

import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

internal class LetterIndexReader(
    private val access: LifeImportAccess, private val binding: String,
    private val revision: String, private val tree: Map<String, String>,
) {
    private val cache = mutableMapOf<String, ByteArray>()
    suspend fun lookup(path: String): ByteArray? {
        val manifest = letterManifest(path) ?: return null
        val expected = tree[manifest] ?: return null
        cache[manifest]?.let { return it }
        val file = access.readFileBytes(binding, manifest, revision)
        check(expected == file.sha && file.bytes.size <= 262144 && matchesGitBlob(file.sha, file.bytes))
        cache[manifest] = file.bytes
        return file.bytes
    }
}

internal fun inspectLifeFile(
    assistant: Assistant, binding: String, repo: String, ref: String, path: String, blob: String, bytes: ByteArray, manifest: ByteArray? = null,
): NativeFile {
    val file = SourceInspection(binding, repo, ref, path, blob, sourceSha256(bytes), bytes.size.toLong(),
        sourceKindForPath(path), parseSourceFrontmatter(bytes), bytes)
    return if (file.sourceKind in setOf("text", "markdown") || path.endsWith(".json", true)) {
        nativeFile(file, assistant, manifest = manifest)
    } else NativeFile(file, LifeDescription(UNCLASSIFIED))
}

private fun LifeScan.report(status: String, next: String, issue: String? = null) = buildJsonObject {
    put("operationId", operationId)
    put("status", status)
    put("stage", if (ready) "prepared" else if (cancelled) "stopped" else "preflight")
    put("revision", revision)
    put("completed", items.size)
    put("total", paths.size)
    put("needsForeground", false)
    put("next", next)
    if (issue != null) put("reason", issue)
    if (status == "scanned") put("scanHash", scanHash)
    put("files", buildJsonArray {
        for (item in items) add(buildJsonObject { put("path", item.path); put("target", item.target) })
        if (issue != null && items.size < paths.size) add(buildJsonObject {
            put("path", paths[items.size])
            put("reason", issue)
        })
    })
}

internal suspend fun runLifeScan(
    args: JsonObject, action: String, assistant: Assistant, db: AppDatabase, github: LifeImportAccess,
    home: DaddyHomeRepository, history: HistoricalImportService, reading: ReadingRepository,
    scheduler: RecoverySchedulerRepository,
): JsonObject {
    fun arg(key: String) = args[key]?.jsonPrimitive?.contentOrNull
    val actor = assistant.id.toString()
    val binding = github.readableArchiveBindings().singleOrNull { it.id == arg("bindingId") }
        ?: return handIssue("NOT_AVAILABLE", "请核对当前账号、绑定和读取授权。")
    val repo = "${binding.owner}/${binding.repository}"
    val branch = binding.defaultBranch ?: "main"
    val scope = handDigest(binding.id, binding.accountId.toString(), repo, binding.pathPrefix.orEmpty(), branch)
    suspend fun authorized(): Boolean {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, repo)
        return binding in github.readableArchiveBindings()
    }
    if (!authorized()) return handIssue("NOT_AVAILABLE", "仓库授权已变化，请重新选择来源。")
    val paths = args["paths"]?.jsonArray?.map { it.jsonPrimitive.content }?.sorted()
    val revision = arg("revision") ?: if (action == "scan") github.resolveRevision(binding.id, branch) else null
    val request = arg("requestId")
    val supplied = arg("operationId")
    val key = when {
        request != null -> LifeScan.id(actor, request)
        supplied != null -> supplied
        paths != null && revision != null -> LifeScan.id(actor, handDigest(scope, revision, *paths.toTypedArray()))
        else -> return handIssue("NEEDS_PREVIEW", "先 scan，续查传原 bindingId 与 operationId。")
    }
    val id = UUID.fromString(key)
    val conflict = handIssue("CONFLICT", "来源范围、请求键或版本不一致。请用新 requestId 重新预检。")
    if (id.toString() != key || (supplied != null && supplied != key)) return conflict
    val store = history.lifeScans
    if (action == "scan") store.expireAbandoned(System.currentTimeMillis())
    val lock = store.lock(id)
    if (!lock.tryLock()) return buildJsonObject {
        put("status", "busy")
        put("operationId", key)
        put("next", "已有操作进行中，请稍后用 status 查看。")
    }
    try {
        val prior = store.load(id)
        if (prior == null && (action != "scan" || paths == null || revision == null || supplied != null)) {
            return handIssue("NEEDS_PREVIEW", "无有效预检，请先 scan 并保留返回的 operationId。")
        }
        var scan = prior ?: LifeScan(actor, scope, requireNotNull(revision), requireNotNull(paths), key, System.currentTimeMillis())
        if (scan.actor != actor || scan.scope != scope || (paths != null && paths != scan.paths) ||
            (revision != null && revision != scan.revision)) return conflict
        if (action == "import" && (revision != scan.revision || arg("scanHash") != scan.scanHash)) return conflict
        history.committedScan(scan)?.let {
            store.clear(scan)
            return JsonObject(it + ("scanId" to JsonPrimitive(key)) + ("replayed" to JsonPrimitive(true)))
        }
        if (action == "cancel" || scan.cancelled || scan.expired(System.currentTimeMillis())) {
            val stopped = scan.copy(cancelled = true)
            store.save(stopped)
            store.clear(stopped)
            return stopped.report("cancelled", "预检已取消或过期，没有写入。重新预检请换新 requestId。")
        }
        if (action == "import" && !scan.ready) return handIssue("NEEDS_PREVIEW", "继续预检至 scanned 再提交。")
        fun report() = if (scan.ready) scan.report("scanned", "确认落点后用 import 提交本次预检。")
            else scan.report("pending", "用 bindingId 与 operationId 调 resume，也可 status 或 cancel。")
        if (action == "status" || (action == "scan" && prior != null)) return report()
        if (prior == null) store.save(scan)
        try {
            if (github.resolveRevision(binding.id, branch) != scan.revision) return conflict
            val tree = github.listSyncFiles(binding.id, "", scan.revision)
            val dates = LetterIndexReader(github, binding.id, scan.revision, tree)
            if (scan.paths.any { it !in tree }) return conflict
            if (action == "import") {
                val files = scan.items.mapIndexed { index, item ->
                    check(tree[item.path] == item.blob)
                    val bytes = store.read(scan, index)
                    check(matchesGitBlob(item.blob, bytes))
                    inspectLifeFile(assistant, binding.id, repo, scan.revision, item.path, item.blob, bytes, dates.lookup(item.path))
                        .also { check(it.description.target == item.target) }
                }
                if (!authorized() || github.resolveRevision(binding.id, branch) != scan.revision) return conflict
                val receipt = history.commitScan(scan) {
                    applyLifeFiles(actor, files, tree, scan.scanHash, db, reading, history)
                }
                store.clear(scan)
                return JsonObject(receipt + ("scanId" to JsonPrimitive(key))).withSchedule(scheduler)
            }
            check(action == "scan" || action == "resume")
            for (path in scan.next) {
                val data = github.readFileBytes(binding.id, path, scan.revision)
                val size = data.bytes.size.toLong()
                val issue = lifeReadIssue(scan.items.sumOf { it.size }, size,
                    data.sha == tree[path] && matchesGitBlob(data.sha, data.bytes))
                if (issue != null) return scan.report("pending_surface", "请取消本批，核对文件或拆批预检。", issue)
                val item = inspectLifeFile(assistant, binding.id, repo, scan.revision, path, data.sha, data.bytes, dates.lookup(path))
                if (item.description.target == UNCLASSIFIED) {
                    return scan.report("pending_surface", "请核对类型、作者和开启时间，取消后重新预检。", "无法确定落点")
                }
                scan = store.append(scan, LifeScanItem(path, data.sha, item.file.contentSha256,
                    size, item.description.target), data.bytes)
            }
            if (!authorized()) return conflict
            return report()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            return handIssue("NOT_AVAILABLE", "请恢复原绑定读取授权后再续接。")
        } catch (_: Exception) {
            return scan.report("interrupted", "先查 status。预检用 resume 继续，写入请核验回执后再用原请求重试。")
        }
    } finally {
        lock.unlock()
    }
}
