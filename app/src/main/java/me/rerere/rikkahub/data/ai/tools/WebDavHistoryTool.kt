package me.rerere.rikkahub.data.ai.tools

import io.ktor.client.HttpClient
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.sync.importer.archiveSha256
import me.rerere.rikkahub.data.sync.webdav.WebDavClient

internal fun webDavSourcePath(path: String): String {
    if (path.isEmpty()) return ""
    return path.split('/').joinToString("/") { segment ->
        require(segment.isNotEmpty() && segment !in setOf(".", "..") &&
            segment.none { it.isISOControl() || it == '\\' || it == '%' }) { "请选择绑定目录内的相对路径" }
        URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
    }
}

internal fun webDavHistoryTool(assistant: Assistant, store: SettingsStore, client: HttpClient,
                               home: DaddyHomeRepository, archive: ConversationRepository,
                               history: HistoricalImportService, scheduler: RecoverySchedulerRepository) = Tool(
    name = "webdav_historical_import",
    description = "从已有 WebDAV 或 NAS 授权目录发现历史聊天、动态、信件。从 list 根目录开始，目录用 path 继续浏览。Scan a JSON or RikkaHub Markdown source, then import using the scanned sha256. Paths are relative to the configured folder.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content == "import" },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type", "string"); put("enum", JsonArray(listOf("list","scan","import").map(::JsonPrimitive))) })
        for (key in listOf("path","after","sha256","timezone","locale")) put(key, buildJsonObject { put("type","string") })
    }, listOf("action")) },
    execute = { raw -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.REMOTE_SOURCE_READ)
        val config = store.awaitLoaded().webDavConfig
        require(config.url.isNotBlank()) { "尚未绑定 WebDAV" }
        val remote = WebDavClient(config, client)
        val args = raw.jsonObject
        fun arg(key: String) = args[key]?.jsonPrimitive?.content
        val action = arg("action")
        val path = arg("path").orEmpty()
        val encoded = webDavSourcePath(path)
        val result = if (action == "list") {
            val entries = remote.propfind(encoded, 1).getOrThrow().filter { entry ->
                val name = entry.displayName
                name.isNotEmpty() && '/' !in name && runCatching { webDavSourcePath(name) }.isSuccess &&
                    name > arg("after").orEmpty() && !(entry.isCollection && name == (path.ifEmpty { config.path }).substringAfterLast('/'))
            }.sortedBy { it.displayName }.take(51)
            buildJsonObject {
                put("entries", buildJsonArray { entries.take(50).forEach { row -> add(buildJsonObject {
                    put("path", listOf(path, row.displayName).filter(String::isNotEmpty).joinToString("/"))
                    put("directory", row.isCollection); put("bytes", row.contentLength)
                    put("modified", row.lastModified?.toString())
                }) } })
                if (entries.size > 50) put("next", entries[49].displayName)
            }
        } else {
            require(action in setOf("scan", "import") && path.isNotEmpty())
            val jsonFile = path.endsWith(".json", true)
            if (!jsonFile) home.requireCapability(DaddyCapability.ARCHIVE_READ)
            val bytes = remote.getStream(encoded).getOrThrow().use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(out.size() + count <= 32 * 1024 * 1024) { "来源超过 32 MiB" }
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            }
            if (jsonFile) {
                val sha = archiveSha256(bytes)
                val batch = parseHistoricalJson(bytes.decodeToString(throwOnInvalidSequence = true), assistant)
                buildJsonObject {
                    put("sha256", sha); put("inspection", batch.summary())
                    if (action == "import") {
                        require(arg("sha256") == sha) { "来源内容已变化，请重新扫描" }
                        home.requireCapability(DaddyCapability.REMOTE_SOURCE_READ)
                        put("receipt", batch.apply(assistant, history, scheduler))
                    }
                }
            } else importRikkaSource(bytes, path.substringAfterLast('/'), "webdav:$path", arg("timezone"), arg("locale"),
                action == "import", arg("sha256"), assistant, store, archive, home)
        }
        listOf(UIMessagePart.Text(result.toString()))
    } },
)
