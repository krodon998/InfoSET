@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package me.rerere.rikkahub.data.sync.importer

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeToSequence
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ArchiveTimePrecision
import me.rerere.ai.ui.ModelSnapshot
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withStablePartIds
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.guessMimeTypeFromFileName
import java.io.FilterInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlin.math.roundToLong
import kotlin.time.Instant as KotlinInstant
import kotlin.uuid.Uuid

/** Streams official ChatGPT data-export conversation JSON files directly from the selected ZIP. */
object ChatGptExportImporter : ConversationArchiveImporter {
    override val sourceId: String = "chatgpt"

    private const val CONVERSATIONS_FILE = "conversations.json"
    private val NUMBERED_CONVERSATIONS_FILE = Regex("""conversations[-_](\d+)\.json""")
    private const val MAX_CONVERSATIONS_JSON = 768L * 1024 * 1024
    private const val MAX_ATTACHMENT_BYTES = 256L * 1024 * 1024

    override fun scan(file: java.io.File): ArchiveImportScan = scanWindows(file).asArchiveImportScan()

    fun scanWindows(file: java.io.File): ChatGptImportScan {
        val windows = mutableListOf<ChatGptImportWindow>()
        visitConversations(file) { raw ->
            val conversationId = raw.sourceConversationId()
            val title = raw.string("title")?.takeIf(String::isNotBlank) ?: "ChatGPT"
            var messages = 0
            var withoutExactTime = 0
            val attachmentKeys = linkedSetOf<String>()
            val mapping = raw.obj("mapping") ?: JsonObject(emptyMap())
            mapping.forEach { (nodeId, nodeElement) ->
                val message = (nodeElement as? JsonObject)?.obj("message") ?: return@forEach
                messages++
                if (message.sourceTime("create_time").precision != ArchiveTimePrecision.EXACT) {
                    withoutExactTime++
                }
                collectAttachmentRefs(conversationId, nodeId, message).forEach { attachmentKeys += it.sourceKey }
            }
            windows += ChatGptImportWindow(
                sourceConversationId = conversationId,
                title = title,
                messages = messages,
                attachments = attachmentKeys.size,
                messagesWithoutExactTimestamp = withoutExactTime,
                createdAt = raw.sourceTime("create_time").raw,
                updatedAt = raw.sourceTime("update_time").raw,
            )
        }
        return ChatGptImportScan(windows)
    }

    override suspend fun parse(
        file: java.io.File,
        assistantId: Uuid,
        attachmentResolver: ArchiveAttachmentResolver,
    ): ArchiveImportBatch = parse(file, assistantId, null, attachmentResolver)

    suspend fun parse(
        file: java.io.File,
        assistantId: Uuid,
        selectedConversationIds: Set<String>?,
        attachmentResolver: ArchiveAttachmentResolver,
    ): ArchiveImportBatch {
        if (selectedConversationIds != null) {
            require(selectedConversationIds.isNotEmpty()) { "请至少选择一个 ChatGPT 窗口" }
        }
        val fullScan = scanWindows(file)
        val selectedScan = fullScan.selected(selectedConversationIds)
        val conversations = ArrayList<Conversation>(selectedScan.conversations)
        var missingAttachments = 0
        ZipFile(file).use { zip ->
            val index = ZipEntryIndex(zip)
            visitConversations(zip) { raw ->
                currentCoroutineContext().ensureActive()
                val sourceConversationId = raw.sourceConversationId()
                if (selectedConversationIds != null && sourceConversationId !in selectedConversationIds) {
                    return@visitConversations
                }
                val parsed = parseConversation(
                    raw = raw,
                    assistantId = assistantId,
                    zip = zip,
                    entryIndex = index,
                    attachmentResolver = attachmentResolver,
                    onMissingAttachment = { missingAttachments++ },
                )
                if (parsed.messageNodes.isNotEmpty()) conversations += parsed
            }
        }
        return ArchiveImportBatch(selectedScan.asArchiveImportScan(), conversations, missingAttachments)
    }

    private suspend fun parseConversation(
        raw: JsonObject,
        assistantId: Uuid,
        zip: ZipFile,
        entryIndex: ZipEntryIndex,
        attachmentResolver: ArchiveAttachmentResolver,
        onMissingAttachment: () -> Unit,
    ): Conversation {
        val sourceConversationId = raw.sourceConversationId()
        val title = raw.string("title")?.takeIf(String::isNotBlank) ?: "ChatGPT"
        val mapping = raw.obj("mapping") ?: JsonObject(emptyMap())
        val nodes = mapping.mapValues { (nodeId, value) ->
            val node = value as? JsonObject ?: JsonObject(emptyMap())
            SourceNode(
                id = node.string("id") ?: nodeId,
                parentId = node.string("parent"),
                childIds = node.array("children").orEmpty().mapNotNull { it.text },
                message = node.obj("message"),
            )
        }
        validateAcyclic(nodes)
        val depthMemo = mutableMapOf<String, Int>()
        fun depth(id: String, visiting: MutableSet<String> = mutableSetOf()): Int {
            depthMemo[id]?.let { return it }
            check(visiting.add(id)) { "ChatGPT conversation contains a parent cycle: $sourceConversationId" }
            val parent = nodes[id]?.parentId
            val value = if (parent == null || parent !in nodes) 0 else depth(parent, visiting) + 1
            visiting.remove(id)
            depthMemo[id] = value
            return value
        }
        val branchMemo = mutableMapOf<String, Set<String>>()
        fun branches(id: String, visiting: MutableSet<String> = mutableSetOf()): Set<String> {
            branchMemo[id]?.let { return it }
            check(visiting.add(id)) { "ChatGPT conversation contains a child cycle: $sourceConversationId" }
            val children = nodes[id]?.childIds.orEmpty().filter(nodes::containsKey)
            val value = if (children.isEmpty()) setOf(id) else children.flatMapTo(linkedSetOf()) { branches(it, visiting) }
            visiting.remove(id)
            branchMemo[id] = value
            return value
        }
        val currentPath = buildCurrentPath(nodes, raw.string("current_node"))
        val sourceOrder = nodes.keys.withIndex().associate { it.value to it.index.toLong() }
        val parsedByDepth = linkedMapOf<Int, MutableList<Pair<String, UIMessage>>>()
        for ((nodeId, node) in nodes) {
            currentCoroutineContext().ensureActive()
            val message = node.message ?: continue
            val order = sourceOrder.getValue(nodeId)
            parseMessage(
                sourceConversationId = sourceConversationId,
                title = title,
                node = node,
                raw = message,
                sourceOrder = order,
                branchIds = branches(nodeId).toList(),
                selectedBranch = nodeId in currentPath,
                zip = zip,
                entryIndex = entryIndex,
                attachmentResolver = attachmentResolver,
                onMissingAttachment = onMissingAttachment,
            )?.let { parsedByDepth.getOrPut(depth(nodeId)) { mutableListOf() } += nodeId to it }
        }
        val nativeNodes = parsedByDepth.entries.sortedBy { it.key }.map { (depth, messages) ->
            val selected = messages.indexOfFirst { it.first in currentPath }.takeIf { it >= 0 } ?: 0
            MessageNode(
                id = stableUuid("chatgpt:conversation:$sourceConversationId:depth:$depth"),
                messages = messages.map { it.second },
                selectIndex = selected,
            )
        }
        val createTime = raw.sourceTime("create_time")
        val updateTime = raw.sourceTime("update_time")
        val fallbackTime = nativeNodes.asSequence().flatMap { it.messages.asSequence() }
            .mapNotNull { message -> message.archiveOrigin()?.sourceTimeEpochMillis }
            .minOrNull()
        return Conversation(
            id = stableUuid("chatgpt:conversation:$sourceConversationId"),
            assistantId = assistantId,
            title = title,
            messageNodes = nativeNodes,
            createAt = Instant.ofEpochMilli(createTime.epochMillis ?: fallbackTime ?: 0L),
            updateAt = Instant.ofEpochMilli(updateTime.epochMillis ?: createTime.epochMillis ?: fallbackTime ?: 0L),
        )
    }

    private suspend fun parseMessage(
        sourceConversationId: String,
        title: String,
        node: SourceNode,
        raw: JsonObject,
        sourceOrder: Long,
        branchIds: List<String>,
        selectedBranch: Boolean,
        zip: ZipFile,
        entryIndex: ZipEntryIndex,
        attachmentResolver: ArchiveAttachmentResolver,
        onMissingAttachment: () -> Unit,
    ): UIMessage? {
        val author = raw.obj("author")
        val role = when (author?.string("role")?.lowercase(Locale.ROOT)) {
            "user" -> MessageRole.USER
            "assistant" -> MessageRole.ASSISTANT
            "tool" -> MessageRole.TOOL
            else -> MessageRole.SYSTEM
        }
        val sourceMessageId = raw.string("id") ?: "node:${node.id}"
        val created = raw.sourceTime("create_time")
        val updated = raw.sourceTime("update_time")
        val metadata = raw.obj("metadata")
        val model = metadata?.string("model_slug")
            ?: metadata?.string("default_model_slug")
            ?: author?.string("name")
        val parts = mutableListOf<UIMessagePart>()
        val content = raw.obj("content")
        content?.array("parts").orEmpty().forEach { part ->
            when (part) {
                is JsonPrimitive -> part.contentOrNull?.takeIf(String::isNotBlank)?.let {
                    parts += UIMessagePart.Text(it)
                }
                is JsonObject -> {
                    val text = part.string("text") ?: part.string("content")
                    text?.takeIf(String::isNotBlank)?.let { parts += UIMessagePart.Text(it) }
                }
                else -> Unit
            }
        }
        if (parts.isEmpty()) {
            content?.string("text")?.takeIf(String::isNotBlank)?.let { parts += UIMessagePart.Text(it) }
        }
        val refs = collectAttachmentRefs(sourceConversationId, node.id, raw)
        for (ref in refs) {
            currentCoroutineContext().ensureActive()
            val entry = entryIndex.resolve(ref)
            val descriptor = ArchiveAttachmentDescriptor(
                sourceKey = ref.sourceKey,
                archivePath = entry?.name,
                fileName = ref.fileName,
                mimeType = ref.mimeType,
                isImage = ref.isImage,
            )
            val url = if (entry == null) null else attachmentResolver.resolve(descriptor) {
                zip.readBytes(entry, MAX_ATTACHMENT_BYTES)
            }
            val state = if (url.isNullOrBlank()) "missing" else "restored"
            if (state == "missing") onMissingAttachment()
            val attachmentMetadata = buildJsonObject {
                put("archive_source", "chatgpt")
                put("archive_attachment_key", ref.sourceKey)
                put("archive_restoration_state", state)
                ref.assetPointer?.let { put("asset_pointer", it) }
                entry?.name?.let { put("archive_path", it) }
            }
            val resolvedUrl = url ?: "infoset-missing://chatgpt/${sha256(ref.sourceKey).take(24)}"
            if (ref.isImage) {
                parts += UIMessagePart.Image(resolvedUrl, metadata = attachmentMetadata)
            } else {
                parts += UIMessagePart.Document(
                    url = resolvedUrl,
                    fileName = ref.fileName,
                    mime = ref.mimeType,
                    metadata = attachmentMetadata,
                )
            }
        }
        if (parts.isEmpty()) {
            parts += UIMessagePart.Text(
                text = "",
                metadata = buildJsonObject { put("archive_empty_source_message", true) },
            )
        }
        val combinedMetadata = buildJsonObject {
            metadata?.let { put("message", it) }
            author?.obj("metadata")?.let { put("author", it) }
            raw.string("recipient")?.let { put("recipient", it) }
            content?.string("content_type")?.let { put("content_type", it) }
        }.takeIf { it.isNotEmpty() }
        val origin = UIMessageAnnotation.ArchiveOrigin(
            source = "chatgpt",
            sourceConversationId = sourceConversationId,
            sourceConversationTitle = title,
            sourceNodeId = node.id,
            sourceMessageId = sourceMessageId,
            sourceParentNodeId = node.parentId,
            sourceChildNodeIds = node.childIds,
            sourceBranchIds = branchIds,
            selectedBranch = selectedBranch,
            sourceOrder = sourceOrder,
            sourceTime = created.raw,
            sourceTimeEpochMillis = created.epochMillis,
            sourceTimePrecision = created.precision,
            sourceUpdateTime = updated.raw,
            model = model,
            frontend = "ChatGPT",
            metadata = combinedMetadata,
        )
        val localTime = created.asLocalDateTime()
        return UIMessage(
            id = stableUuid("chatgpt:conversation:$sourceConversationId:message:$sourceMessageId"),
            role = role,
            parts = parts,
            annotations = listOf(origin),
            createdAt = localTime,
            modelSnapshot = model?.let { ModelSnapshot(modelId = it, displayName = it) },
        ).withStablePartIds()
    }

    private fun visitConversations(file: java.io.File, block: suspend (JsonObject) -> Unit) {
        kotlinx.coroutines.runBlocking {
            ZipFile(file).use { zip -> visitConversations(zip, block) }
        }
    }

    private suspend fun visitConversations(zip: ZipFile, block: suspend (JsonObject) -> Unit) {
        val safeEntries = zip.entries().asSequence()
            .filter { !it.isDirectory && isSafePath(it.name) }
            .toList()
        val exact = safeEntries.filter { it.name.substringAfterLast('/') == CONVERSATIONS_FILE }
            .sortedWith(compareBy<ZipEntry>({ it.name.count { char -> char == '/' } }, { it.name }))
        val numbered = safeEntries.mapNotNull { entry ->
            val baseName = entry.name.substringAfterLast('/')
            val part = NUMBERED_CONVERSATIONS_FILE.matchEntire(baseName)
                ?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: return@mapNotNull null
            part to entry
        }.sortedWith(compareBy<Pair<Int, ZipEntry>>({ it.first }, { it.second.name }))
            .map { it.second }

        // OpenAI exports use one conversations.json for smaller accounts and split numbered
        // files (conversations-000.json, conversations-001.json, …) for larger accounts.
        // Prefer the single canonical file when present so an unusual archive containing both
        // forms cannot duplicate every conversation.
        val entries = exact.firstOrNull()?.let(::listOf) ?: numbered
        if (entries.isEmpty()) {
            error("ChatGPT 导出中未找到 conversations.json 或 conversations-000.json 等对话文件")
        }

        for (entry in entries) {
            currentCoroutineContext().ensureActive()
            require(entry.size < 0 || entry.size <= MAX_CONVERSATIONS_JSON) {
                "ChatGPT 对话文件过大: ${entry.name}"
            }
            zip.getInputStream(entry).use { rawInput ->
                val input = LimitedInputStream(rawInput, MAX_CONVERSATIONS_JSON)
                JsonInstant.decodeToSequence<JsonObject>(input, DecodeSequenceMode.ARRAY_WRAPPED).forEach { conversation ->
                    currentCoroutineContext().ensureActive()
                    block(conversation)
                }
            }
        }
    }

    private fun collectAttachmentRefs(
        conversationId: String,
        nodeId: String,
        message: JsonObject,
    ): List<AttachmentRef> {
        val refs = linkedMapOf<String, AttachmentRef>()
        fun add(id: String?, name: String?, mime: String?, pointer: String?, imageHint: Boolean) {
            val normalizedId = id?.substringAfter("://")?.takeIf(String::isNotBlank)
                ?: pointer?.substringAfter("://")?.takeIf(String::isNotBlank)
                ?: name?.takeIf(String::isNotBlank)
                ?: return
            val fileName = name?.takeIf(String::isNotBlank) ?: normalizedId.substringAfterLast('/')
            val mimeType = mime?.takeIf(String::isNotBlank) ?: guessMimeTypeFromFileName(fileName)
            val sourceKey = "chatgpt:$conversationId:$normalizedId"
            refs.putIfAbsent(
                sourceKey,
                AttachmentRef(
                    sourceKey = sourceKey,
                    candidates = listOfNotNull(normalizedId, fileName, pointer?.substringAfter("://")),
                    fileName = fileName,
                    mimeType = mimeType,
                    isImage = imageHint || mimeType.startsWith("image/"),
                    assetPointer = pointer,
                )
            )
        }
        message.obj("metadata")?.array("attachments").orEmpty().filterIsInstance<JsonObject>().forEach { item ->
            add(
                id = item.string("id") ?: item.string("file_id"),
                name = item.string("name") ?: item.string("file_name"),
                mime = item.string("mime_type") ?: item.string("mimeType"),
                pointer = item.string("asset_pointer"),
                imageHint = item.string("mime_type")?.startsWith("image/") == true,
            )
        }
        message.obj("content")?.array("parts").orEmpty().filterIsInstance<JsonObject>().forEachIndexed { index, part ->
            val pointer = part.string("asset_pointer") ?: part.string("image_asset_pointer")
            if (pointer != null || part.string("content_type") in ATTACHMENT_CONTENT_TYPES) {
                add(
                    id = part.string("file_id") ?: pointer ?: "node-$nodeId-part-$index",
                    name = part.string("name") ?: part.string("file_name"),
                    mime = part.string("mime_type"),
                    pointer = pointer,
                    imageHint = part.string("content_type")?.contains("image", ignoreCase = true) == true,
                )
            }
        }
        return refs.values.toList()
    }

    private fun validateAcyclic(nodes: Map<String, SourceNode>) {
        val state = mutableMapOf<String, Int>()
        fun visit(id: String) {
            when (state[id]) {
                1 -> error("ChatGPT conversation contains a cycle")
                2 -> return
            }
            state[id] = 1
            nodes[id]?.childIds.orEmpty().filter(nodes::containsKey).forEach(::visit)
            state[id] = 2
        }
        nodes.keys.forEach(::visit)
    }

    private fun buildCurrentPath(nodes: Map<String, SourceNode>, currentNode: String?): Set<String> {
        val result = linkedSetOf<String>()
        var id = currentNode
        while (id != null && result.add(id)) id = nodes[id]?.parentId
        return result
    }

    private fun JsonObject.sourceTime(key: String): SourceTime {
        val value = this[key] ?: return SourceTime(null, null, ArchiveTimePrecision.UNKNOWN)
        if (value is JsonNull) return SourceTime(null, null, ArchiveTimePrecision.UNKNOWN)
        val primitive = value as? JsonPrimitive ?: return SourceTime(value.toString(), null, ArchiveTimePrecision.UNKNOWN)
        primitive.doubleOrNull?.let { number ->
            val millis = if (kotlin.math.abs(number) < 100_000_000_000.0) {
                (number * 1000.0).roundToLong()
            } else {
                number.roundToLong()
            }
            return SourceTime(primitive.content, millis, ArchiveTimePrecision.EXACT)
        }
        val raw = primitive.contentOrNull ?: return SourceTime(null, null, ArchiveTimePrecision.UNKNOWN)
        if (DATE_REGEX.matches(raw)) {
            val date = runCatching { LocalDate.parse(raw) }.getOrNull()
            return SourceTime(raw, date?.atStartOfDayEpochMillis(), ArchiveTimePrecision.DATE)
        }
        val millis = runCatching { Instant.parse(raw).toEpochMilli() }.getOrElse {
            runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
        }
        return SourceTime(raw, millis, if (millis == null) ArchiveTimePrecision.UNKNOWN else ArchiveTimePrecision.EXACT)
    }

    private fun SourceTime.asLocalDateTime(): LocalDateTime = when (precision) {
        ArchiveTimePrecision.DATE -> raw?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?.let { LocalDateTime(it.year, it.monthNumber, it.dayOfMonth, 0, 0) }
            ?: UNKNOWN_LOCAL_TIME
        ArchiveTimePrecision.RANGE, ArchiveTimePrecision.WINDOW_ANCHOR, ArchiveTimePrecision.EXACT -> epochMillis?.let(KotlinInstant::fromEpochMilliseconds)
            ?.toLocalDateTime(TimeZone.currentSystemDefault()) ?: UNKNOWN_LOCAL_TIME
        ArchiveTimePrecision.UNKNOWN -> UNKNOWN_LOCAL_TIME
    }

    private fun LocalDate.atStartOfDayEpochMillis(): Long =
        Instant.parse(toString() + "T00:00:00Z").toEpochMilli()

    private fun UIMessage.archiveOrigin(): UIMessageAnnotation.ArchiveOrigin? =
        annotations.filterIsInstance<UIMessageAnnotation.ArchiveOrigin>().lastOrNull()

    private fun JsonObject.string(key: String): String? = this[key].text
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray
    private val JsonElement?.text: String?
        get() = (this as? JsonPrimitive)?.contentOrNull

    private fun stableUuid(value: String): Uuid =
        Uuid.parse(UUID.nameUUIDFromBytes(value.toByteArray()).toString())

    fun localConversationId(sourceConversationId: String): Uuid =
        stableUuid("chatgpt:conversation:$sourceConversationId")

    private fun deterministicKey(prefix: String, content: String): String = "$prefix:${sha256(content)}"

    private fun JsonObject.sourceConversationId(): String = string("conversation_id") ?: string("id")
        ?: deterministicKey(
            "conversation",
            listOf(string("title"), this["create_time"]?.toString()).joinToString("\u0000"),
        )

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun isSafePath(path: String): Boolean {
        if (path.isBlank() || path.startsWith('/') || path.startsWith('\\')) return false
        return path.replace('\\', '/').split('/').none { it == ".." }
    }

    private fun ZipFile.readBytes(entry: ZipEntry, limit: Long): ByteArray {
        require(isSafePath(entry.name)) { "Unsafe ChatGPT export path: ${entry.name}" }
        require(entry.size < 0 || entry.size <= limit) { "ChatGPT attachment is too large: ${entry.name}" }
        return getInputStream(entry).use { LimitedInputStream(it, limit).readBytes() }
    }

    private data class SourceNode(
        val id: String,
        val parentId: String?,
        val childIds: List<String>,
        val message: JsonObject?,
    )

    private data class SourceTime(
        val raw: String?,
        val epochMillis: Long?,
        val precision: ArchiveTimePrecision,
    )

    private data class AttachmentRef(
        val sourceKey: String,
        val candidates: List<String>,
        val fileName: String,
        val mimeType: String,
        val isImage: Boolean,
        val assetPointer: String?,
    )

    private class ZipEntryIndex(zip: ZipFile) {
        private val entries = zip.entries().asSequence().filter { !it.isDirectory && isSafePath(it.name) }.toList()
        private val exact = entries.associateBy { it.name.removePrefix("/") }
        private val byBaseName = entries.groupBy { it.name.substringAfterLast('/') }

        fun resolve(ref: AttachmentRef): ZipEntry? {
            ref.candidates.forEach { candidate ->
                val normalized = candidate.substringAfter("://").removePrefix("/")
                exact[normalized]?.let { return it }
                byBaseName[normalized]?.firstOrNull()?.let { return it }
            }
            return ref.candidates.asSequence()
                .map { it.substringAfter("://").substringAfterLast('/') }
                .filter(String::isNotBlank)
                .flatMap { candidate -> entries.asSequence().filter { it.name.substringAfterLast('/').contains(candidate) } }
                .firstOrNull()
        }
    }

    private class LimitedInputStream(input: InputStream, private val limit: Long) : FilterInputStream(input) {
        private var count = 0L

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) account(1)
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = super.read(buffer, offset, length)
            if (read > 0) account(read.toLong())
            return read
        }

        private fun account(read: Long) {
            count += read
            require(count <= limit) { "ChatGPT export entry exceeds the allowed size" }
        }
    }

    private val ATTACHMENT_CONTENT_TYPES = setOf(
        "image_asset_pointer",
        "audio_asset_pointer",
        "file",
        "file_asset_pointer",
    )
    private val DATE_REGEX = Regex("\\d{4}-\\d{2}-\\d{2}")
    private val UNKNOWN_LOCAL_TIME = LocalDateTime(1970, 1, 1, 0, 0)
}

data class ChatGptImportWindow(
    val sourceConversationId: String,
    val title: String,
    val messages: Int,
    val attachments: Int,
    val messagesWithoutExactTimestamp: Int,
    val createdAt: String?,
    val updatedAt: String?,
)

data class ChatGptImportScan(
    val windows: List<ChatGptImportWindow>,
) {
    val conversations: Int get() = windows.size
    val messages: Int get() = windows.sumOf(ChatGptImportWindow::messages)
    val attachments: Int get() = windows.sumOf(ChatGptImportWindow::attachments)
    val messagesWithoutExactTimestamp: Int get() = windows.sumOf(ChatGptImportWindow::messagesWithoutExactTimestamp)
    val sourceConversationIds: List<String> get() = windows.map(ChatGptImportWindow::sourceConversationId)

    fun selected(ids: Set<String>?): ChatGptImportScan =
        if (ids == null) this else ChatGptImportScan(windows.filter { it.sourceConversationId in ids })

    fun asArchiveImportScan(): ArchiveImportScan = ArchiveImportScan(
        sourceId = ChatGptExportImporter.sourceId,
        conversations = conversations,
        messages = messages,
        attachments = attachments,
        messagesWithoutExactTimestamp = messagesWithoutExactTimestamp,
        sourceConversationIds = sourceConversationIds,
    )
}

