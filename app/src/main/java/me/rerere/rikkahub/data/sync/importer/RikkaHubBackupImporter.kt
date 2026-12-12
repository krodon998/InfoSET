package me.rerere.rikkahub.data.sync.importer

import android.content.Context
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withoutPartIds
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.guessMimeTypeFromFileName
import kotlin.uuid.Uuid

/**
 * Read-only importer for RikkaHub's full backup ZIP.
 *
 * Only the standalone chat database is consumed. settings.json is deliberately ignored so importing
 * history can never overwrite InfoSET providers, models, assistants or app preferences.
 */
object RikkaHubBackupImporter {
    private const val MAX_DATABASE_BYTES = 1024L * 1024 * 1024
    private const val MAX_ATTACHMENT_BYTES = 64L * 1024 * 1024
    private val DATABASE_NAMES = setOf("rikka_hub.db", "rikka_hub")

    fun extractDatabase(archive: File, target: File) {
        ZipFile(archive).use { zip ->
            val entry = zip.entries().asSequence().firstOrNull {
                !it.isDirectory && it.name.substringAfterLast('/') in DATABASE_NAMES
            } ?: error("RikkaHub 备份中未找到聊天数据库")
            require(entry.size < 0 || entry.size <= MAX_DATABASE_BYTES) { "RikkaHub 聊天数据库过大" }
            target.parentFile?.mkdirs()
            zip.getInputStream(entry).use { input ->
                target.outputStream().use { output ->
                    copyLimited(input, output, MAX_DATABASE_BYTES, "RikkaHub 聊天数据库过大")
                }
            }
        }
    }

    fun scan(context: Context, databaseFile: File): RikkaHubImportScan =
        openDatabase(context, databaseFile).use { db ->
            RikkaHubImportScan(
                windows = conversationRows(db).map { row ->
                    val messages = selectedMessages(db, row)
                    RikkaHubImportWindow(
                        sourceConversationId = row.id,
                        archiveWindowId = legacyWindowId(row, messages),
                        title = row.title,
                        messages = messages.size,
                        createdAtEpochMillis = row.createAt,
                        updatedAtEpochMillis = row.updateAt,
                    )
                },
            )
        }

    suspend fun parse(
        context: Context,
        archiveFile: File,
        databaseFile: File,
        assistantId: Uuid,
        selectedConversationIds: Set<String>,
        attachmentResolver: ArchiveAttachmentResolver = ArchiveAttachmentResolver { _, _ -> null },
    ): RikkaHubImportBatch {
        require(selectedConversationIds.isNotEmpty()) { "请至少选择一个 RikkaHub 窗口" }
        val scan = scan(context, databaseFile)
        val selected = scan.windows.associateBy { it.sourceConversationId }
            .filterKeys { it in selectedConversationIds }
        var missingAttachments = 0
        val operationId = UUID.randomUUID().toString()
        val importedAt = System.currentTimeMillis()
        val conversations = mutableListOf<me.rerere.rikkahub.data.model.Conversation>()
        ZipFile(archiveFile).use { zip ->
            val assets = ZipAssetIndex(zip)
            val db = openDatabase(context, databaseFile)
            try {
                for (row in conversationRows(db)) {
                    currentCoroutineContext().ensureActive()
                    val preview = selected[row.id] ?: continue
                    val messages = selectedMessages(db, row)
                    if (messages.isEmpty()) continue
                    val rows = mutableListOf<ArchiveInputMessage>()
                    messages.forEachIndexed { index, source ->
                        val restored = restoreParts(
                            zip = zip,
                            assets = assets,
                            sourceConversationId = row.id,
                            sourceMessageId = source.message.id.toString(),
                            parts = source.message.parts,
                            resolver = attachmentResolver,
                        )
                        missingAttachments += restored.missing
                        val sequence = index + 1L
                        val occurredAt = source.message.createdAt
                            .toInstant(TimeZone.currentSystemDefault())
                            .toEpochMilliseconds()
                        rows += ArchiveInputMessage(
                            sequence = sequence,
                            role = source.message.role.name.lowercase(Locale.ROOT),
                            content = restored.parts.filterIsInstance<UIMessagePart.Text>()
                                .joinToString("\n\n") { it.text },
                            sourceMessageId = sequence.toString(),
                            occurredAt = occurredAt,
                            timePrecision = "EXACT",
                            sourceTime = source.message.createdAt.toString(),
                            parentId = rows.lastOrNull()?.sourceMessageId,
                            model = source.message.modelSnapshot?.displayName
                                ?: source.message.modelSnapshot?.modelId,
                            metadata = buildJsonObject {
                                put("rikkahubConversationId", row.id)
                                put("rikkahubNodeId", source.nodeId)
                                put("rikkahubMessageId", source.message.id.toString())
                            },
                            attachmentRefs = restored.refs,
                            toolRefs = restored.parts.filterIsInstance<UIMessagePart.Tool>()
                                .map { it.toolCallId.ifBlank { it.toolName } },
                            parts = restored.parts.withoutPartIds(),
                        )
                    }
                    if (rows.isNotEmpty()) {
                        conversations += archiveInputWindow(
                            assistantId = assistantId,
                            source = "rikkahub",
                            window = preview.archiveWindowId,
                            title = row.title,
                            rows = rows,
                            operationId = operationId,
                            importedAt = importedAt,
                        )
                    }
                }
            } finally {
                db.close()
            }
        }
        return RikkaHubImportBatch(scan, conversations, missingAttachments)
    }

    private data class ConversationRow(
        val id: String,
        val title: String,
        val createAt: Long,
        val updateAt: Long,
        val nodes: String,
    )

    private data class SelectedMessage(val nodeId: String, val message: UIMessage)

    private fun conversationRows(db: SQLiteDatabase): List<ConversationRow> {
        require(hasTable(db, "ConversationEntity")) { "RikkaHub 备份缺少会话表" }
        val nodesExpression = if (hasColumn(db, "ConversationEntity", "nodes")) "nodes" else "'' AS nodes"
        val rows = mutableListOf<ConversationRow>()
        db.rawQuery(
            "SELECT id, title, create_at, update_at, $nodesExpression FROM ConversationEntity ORDER BY update_at DESC",
            emptyArray<String>(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows += ConversationRow(
                    id = cursor.getString(0),
                    title = cursor.getString(1).orEmpty().ifBlank { "RikkaHub" },
                    createAt = cursor.getLong(2),
                    updateAt = cursor.getLong(3),
                    nodes = cursor.getString(4).orEmpty(),
                )
            }
        }
        return rows
    }

    private fun selectedMessages(db: SQLiteDatabase, row: ConversationRow): List<SelectedMessage> {
        val result = mutableListOf<SelectedMessage>()
        if (hasTable(db, "message_node")) {
            db.rawQuery(
                "SELECT id, messages, select_index FROM message_node WHERE conversation_id = ? ORDER BY node_index",
                arrayOf(row.id),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val nodeId = cursor.getString(0)
                    val messages = JsonInstant.decodeFromString<List<UIMessage>>(cursor.getString(1))
                    val selected = messages.getOrNull(cursor.getInt(2)) ?: messages.firstOrNull()
                    if (selected != null && selected.isArchiveChatMessage()) result += SelectedMessage(nodeId, selected)
                }
            }
        }
        if (result.isNotEmpty() || row.nodes.isBlank()) return result
        val legacy = JsonInstant.decodeFromString<List<MessageNode>>(row.nodes)
        return legacy.mapNotNull { node ->
            node.messages.getOrNull(node.selectIndex)?.takeIf { it.isArchiveChatMessage() }
                ?.let { SelectedMessage(node.id.toString(), it) }
        }
    }

    private fun UIMessage.isArchiveChatMessage(): Boolean =
        !isNoticeOnly && (role == MessageRole.USER || role == MessageRole.ASSISTANT)

    private fun legacyWindowId(row: ConversationRow, messages: List<SelectedMessage>): String {
        val first = messages.firstOrNull()?.message
            ?: return archiveSha256("rikkahub:${row.id}".toByteArray(Charsets.UTF_8))
        val role = first.role.name.lowercase(Locale.ROOT)
        val body = first.parts.filterIsInstance<UIMessagePart.Text>()
            .joinToString("\n") { it.text }
            .trim('\n')
        val identity = listOf(row.title, role, "", body)
            .joinToString("") { "${it.length}:$it" }
        return archiveSha256(identity.toByteArray(Charsets.UTF_8))
    }

    private suspend fun restoreParts(
        zip: ZipFile,
        assets: ZipAssetIndex,
        sourceConversationId: String,
        sourceMessageId: String,
        parts: List<UIMessagePart>,
        resolver: ArchiveAttachmentResolver,
    ): RestoredParts {
        var missing = 0
        val refs = mutableListOf<String>()

        suspend fun restore(part: UIMessagePart, path: String): UIMessagePart {
            val media = when (part) {
                is UIMessagePart.Image -> MediaPart(part.url, fileNameFromUrl(part.url, "image"), true, part.metadata)
                is UIMessagePart.Document -> MediaPart(part.url, part.fileName, false, part.metadata, part.mime)
                is UIMessagePart.Video -> MediaPart(part.url, fileNameFromUrl(part.url, "video"), false, part.metadata)
                is UIMessagePart.Audio -> MediaPart(part.url, fileNameFromUrl(part.url, "audio"), false, part.metadata)
                else -> null
            }
            if (media != null && !media.url.startsWith("data:")) {
                val key = "rikkahub:$sourceConversationId:$sourceMessageId:$path"
                refs += key
                val entry = assets.resolve(media.fileName, media.url)
                val mime = media.mime ?: guessMimeTypeFromFileName(media.fileName)
                val newUrl = entry?.let {
                    resolver.resolve(
                        ArchiveAttachmentDescriptor(
                            sourceKey = key,
                            archivePath = it.name,
                            fileName = media.fileName,
                            mimeType = mime,
                            isImage = media.isImage,
                        )
                    ) { zip.readBytesLimited(it, MAX_ATTACHMENT_BYTES) }
                }
                val state = if (newUrl.isNullOrBlank()) "missing" else "restored"
                if (state == "missing") missing++
                val metadata = archiveAttachmentMetadata(media.metadata, key, state, entry?.name)
                return when (part) {
                    is UIMessagePart.Image -> part.copy(url = newUrl ?: part.url, metadata = metadata)
                    is UIMessagePart.Document -> part.copy(url = newUrl ?: part.url, metadata = metadata)
                    is UIMessagePart.Video -> part.copy(url = newUrl ?: part.url, metadata = metadata)
                    is UIMessagePart.Audio -> part.copy(url = newUrl ?: part.url, metadata = metadata)
                    else -> part
                }
            }
            return if (part is UIMessagePart.Tool) {
                part.copy(output = part.output.mapIndexed { index, output ->
                    restore(output, "$path.output.$index")
                })
            } else {
                part
            }
        }

        val restored = parts.mapIndexed { index, part -> restore(part, index.toString()) }
        return RestoredParts(restored, refs, missing)
    }

    private fun archiveAttachmentMetadata(
        existing: JsonObject?,
        key: String,
        state: String,
        archivePath: String?,
    ): JsonObject = buildJsonObject {
        existing?.forEach { (name, value) -> put(name, value) }
        put("archive_source", "rikkahub")
        put("archive_attachment_key", key)
        put("archive_restoration_state", state)
        archivePath?.let { put("archive_path", it) }
    }

    private data class MediaPart(
        val url: String,
        val fileName: String,
        val isImage: Boolean,
        val metadata: JsonObject?,
        val mime: String? = null,
    )

    private data class RestoredParts(
        val parts: List<UIMessagePart>,
        val refs: List<String>,
        val missing: Int,
    )

    private class ZipAssetIndex(zip: ZipFile) {
        private val entries = zip.entries().asSequence().filter {
            !it.isDirectory && isSafePath(it.name) &&
                it.name.substringAfterLast('/') !in DATABASE_NAMES &&
                it.name.substringAfterLast('/') != "settings.json"
        }.toList()
        private val exact = entries.associateBy { it.name.removePrefix("/") }
        private val byBaseName = entries.groupBy { it.name.substringAfterLast('/') }

        fun resolve(fileName: String, url: String): ZipEntry? {
            val candidates = listOf(fileName, fileNameFromUrl(url, "")).filter(String::isNotBlank).distinct()
            candidates.forEach { candidate ->
                exact["upload/$candidate"]?.let { return it }
                exact[candidate]?.let { return it }
                byBaseName[candidate]?.singleOrNull()?.let { return it }
            }
            return null
        }
    }

    private fun fileNameFromUrl(url: String, fallback: String): String {
        val raw = url.substringBefore('?').substringBefore('#').substringAfterLast('/').ifBlank { fallback }
        return runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8.name()) }.getOrDefault(raw)
    }

    private fun hasTable(db: SQLiteDatabase, name: String): Boolean =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND lower(name)=lower(?) LIMIT 1",
            arrayOf(name),
        ).use { it.moveToFirst() }

    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean =
        db.rawQuery("PRAGMA table_info($table)", emptyArray<String>()).use { cursor ->
            var found = false
            while (cursor.moveToNext()) {
                if (cursor.getString(1).equals(column, ignoreCase = true)) {
                    found = true
                    break
                }
            }
            found
        }

    private fun openDatabase(context: Context, file: File): SQLiteDatabase {
        require(file.isFile && file.length() > 0L) { "RikkaHub 聊天数据库为空" }
        val configuration = SQLiteConfiguration.configure(
            context,
            SQLiteDatabaseConfiguration(file.absolutePath, SQLiteDatabase.OPEN_READONLY),
        )
        return SQLiteDatabase.openDatabase(configuration, null) {
            error("RikkaHub 聊天数据库损坏")
        }
    }

    private fun ZipFile.readBytesLimited(entry: ZipEntry, limit: Long): ByteArray {
        require(isSafePath(entry.name)) { "RikkaHub 备份包含不安全路径" }
        require(entry.size < 0 || entry.size <= limit) { "RikkaHub 附件过大：${entry.name}" }
        return getInputStream(entry).use { input ->
            val output = ByteArrayOutputStream()
            copyLimited(input, output, limit, "RikkaHub 附件过大：${entry.name}")
            output.toByteArray()
        }
    }

    private fun copyLimited(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        limit: Long,
        error: String,
    ) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit) { error }
            output.write(buffer, 0, count)
        }
    }

    private fun isSafePath(path: String): Boolean =
        path.isNotBlank() && !path.startsWith('/') && !path.startsWith('\\') &&
            path.replace('\\', '/').split('/').none { it == ".." }
}

data class RikkaHubImportWindow(
    val sourceConversationId: String,
    val archiveWindowId: String,
    val title: String,
    val messages: Int,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
)

data class RikkaHubImportScan(
    val windows: List<RikkaHubImportWindow>,
) {
    val conversations: Int get() = windows.size
    val messages: Int get() = windows.sumOf(RikkaHubImportWindow::messages)
}

data class RikkaHubImportBatch(
    val scan: RikkaHubImportScan,
    val conversations: List<me.rerere.rikkahub.data.model.Conversation>,
    val missingAttachments: Int,
)
