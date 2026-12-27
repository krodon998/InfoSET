package me.rerere.rikkahub.ui.hooks

import android.net.Uri
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.rikkahub.data.repository.sourceRefOrNull
import kotlin.uuid.Uuid

/**
 * Owned by one input, on the main thread. A double tap shares the in-flight save. A different
 * message can be handed to the journal immediately, even while Android is still saving the first.
 */
internal class InputReceipts<T> {
    private val pending = mutableListOf<T>()

    fun submit(scope: CoroutineScope, draft: T, send: () -> Deferred<Boolean>, saved: () -> Unit) {
        if (draft in pending) return
        val receipt = send()
        pending.add(draft)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (receipt.await()) saved()
            } finally {
                pending.remove(draft)
            }
        }
    }
}

class ChatInputState {
    private data class Draft(val parts: List<UIMessagePart>, val references: List<UIMessageAnnotation>)
    private val receipts = InputReceipts<Draft>()

    internal fun submitInput(scope: CoroutineScope, send: () -> Deferred<Boolean>) {
        if (isEditing() || isEmpty()) return
        val draft = Draft(getContents(), outgoingAnnotations())
        receipts.submit(scope, draft, send) {
            if (!isEditing() && draft.parts == getContents() && draft.references == outgoingAnnotations()) {
                clearInput()
            }
        }
    }

    val textContent = TextFieldState()
    internal var composerFocused = false
    internal var resumeTypingOnAttach = false
    var messageContent by mutableStateOf(listOf<UIMessagePart>())
    var editingMessage by mutableStateOf<Uuid?>(null)
    var replyReference by mutableStateOf<UIMessageAnnotation.ReplyReference?>(null)

    var momentIds by mutableStateOf(emptyList<String>())
        private set

    var letterShares by mutableStateOf(emptyMap<String, String>())
        private set

    var objectShares by mutableStateOf(emptyList<UIMessageAnnotation.ChatObjectReference>())
        private set

    fun attachObject(reference: UIMessageAnnotation.ChatObjectReference) {
        if (reference.sourceRefOrNull() != null && reference !in objectShares) {
            objectShares = objectShares + reference
        }
    }

    fun removeObject(reference: UIMessageAnnotation.ChatObjectReference) {
        objectShares = objectShares - reference
    }

    fun attachLetter(id: String, text: String) {
        if (id.isNotBlank() && text.isNotBlank()) letterShares = letterShares + (id to "信件")
    }

    fun removeLetter(id: String) {
        letterShares = letterShares - id
    }

    fun attachMoment(id: String) {
        if (id.isNotBlank() && id !in momentIds) momentIds = momentIds + id
    }

    fun removeMoment(id: String) {
        momentIds = momentIds - id
    }

    fun outgoingAnnotations(): List<UIMessageAnnotation> = buildList {
        replyReference?.let { add(it) }
        if (!isEditing()) {
            momentIds.forEach { add(UIMessageAnnotation.MomentReference(it)) }
            letterShares.keys.forEach { add(UIMessageAnnotation.LetterReference(it)) }
            addAll(objectShares)
        }
    }

    /** 编辑中的消息允许改思考内容时不为 null，见 [setContents] */
    var editingReasoning by mutableStateOf<TextFieldState?>(null)
        private set
    private var editingParts: List<UIMessagePart>? = null
    private var editingAttachmentUrls: Set<String> = emptySet()
    private var inlineParts: List<UIMessagePart> = emptyList()

    fun clearInput() {
        // A share received while editing is for the next new turn, never the old message.
        if (!isEditing()) {
            momentIds = emptyList()
            letterShares = emptyMap()
            objectShares = emptyList()
        }
        textContent.setTextAndPlaceCursorAtEnd("")
        messageContent = emptyList()
        editingMessage = null
        replyReference = null
        editingReasoning = null
        editingParts = null
        editingAttachmentUrls = emptySet()
        inlineParts = emptyList()
    }

    fun isEditing() = editingMessage != null

    fun setMessageText(text: String) {
        textContent.setTextAndPlaceCursorAtEnd(text)
    }

    // 追加到已有文本之后；已有内容且不以换行结尾时自动补一个换行
    fun appendText(content: String) {
        val current = textContent.text.toString()
        val text = when {
            current.isBlank() -> content
            current.endsWith('\n') -> current + content
            else -> current + "\n" + content
        }
        textContent.setTextAndPlaceCursorAtEnd(text)
    }

    fun setContents(contents: List<UIMessagePart>) {
        val texts = contents.filterIsInstance<UIMessagePart.Text>()
        val text = texts.joinToString(MULTI_TEXT_EDIT_SEPARATOR) { it.text }
        textContent.setTextAndPlaceCursorAtEnd(text)
        val reasoning = contents.editableReasoningOrNull()
        editingReasoning = reasoning?.let { TextFieldState(it.reasoning) }
        messageContent = contents.filter { it !is UIMessagePart.Text && (reasoning == null || it !is UIMessagePart.Reasoning) }
        editingParts = contents
        editingAttachmentUrls = contents.mapNotNull { it.attachmentUrlOrNull() }.toSet()
        inlineParts = emptyList()
    }

    fun getContents(): List<UIMessagePart> = typedContents()

    private fun typedContents(): List<UIMessagePart> {
        val text = textContent.text.toString()
        if (isEditing()) {
            val originalParts = editingParts
            if (originalParts != null) {
                val editedTextIndices = originalParts.indices.filter { originalParts[it] is UIMessagePart.Text }
                val editedTexts = if (editedTextIndices.size > 1) {
                    splitBubbleText(text).map { UIMessagePart.Text(it) }
                } else {
                    listOfNotNull(text.takeIf(String::isNotBlank)?.let { UIMessagePart.Text(it) })
                }
                val remainingAttachments = messageContent.toMutableList()
                val merged = mutableListOf<UIMessagePart>()
                var insertedTexts = false

                originalParts.forEachIndexed { index, part ->
                    when {
                        part is UIMessagePart.Text -> {
                            if (!insertedTexts) {
                                merged.addAll(editedTexts)
                                insertedTexts = true
                            }
                        }

                        part is UIMessagePart.Reasoning && editingReasoning != null -> {
                            val reasoning = editingReasoning!!.text.toString()
                            if (reasoning.isNotBlank()) {
                                merged.add(part.copy(reasoning = reasoning))
                            }
                        }

                        else -> {
                            val currentIndex = remainingAttachments.indexOf(part)
                            if (currentIndex >= 0) {
                                merged.add(remainingAttachments.removeAt(currentIndex))
                            }
                        }
                    }
                }
                if (editedTextIndices.isEmpty() && text.isNotBlank()) {
                    merged.add(0, UIMessagePart.Text(text))
                }
                // Newly added attachments are appended in insertion order.
                merged.addAll(remainingAttachments)
                return merged
            }
            return if (text.isBlank()) messageContent else listOf(UIMessagePart.Text(text)) + messageContent
        }
        if ((momentIds.isNotEmpty() || letterShares.isNotEmpty() || objectShares.isNotEmpty()) && text.replace(INLINE_PART_MARKER, "").isBlank() && messageContent.isEmpty()) {
            // The inbox rejects empty turns. A short caption keeps a reference-only turn valid
            // without persisting a second copy of the source post.
            return listOf(UIMessagePart.Text(when {
                objectShares.isNotEmpty() -> "分享引用"
                letterShares.isNotEmpty() -> "分享信件"
                else -> "分享此刻"
            }))
        }
        if (inlineParts.isNotEmpty()) {
            val availableInlineParts = inlineParts.filter { it in messageContent }
            val remainingAttachments = messageContent.toMutableList().apply { removeAll(availableInlineParts) }
            val segments = text.split(INLINE_PART_MARKER)
            return buildList {
                segments.forEachIndexed { index, segment ->
                    if (segment.isNotBlank()) add(UIMessagePart.Text(segment))
                    availableInlineParts.getOrNull(index)?.let(::add)
                }
                addAll(remainingAttachments)
            }
        }
        return if (text.isBlank()) messageContent else listOf(UIMessagePart.Text(text)) + messageContent
    }

    /** Builds one user turn containing one text part per non-empty blank-line-delimited segment. */
    fun getSplitContents(): List<UIMessagePart> =
        (splitBubbleText(textContent.text.toString()).map { UIMessagePart.Text(it) } + messageContent).ifEmpty { getContents() }

    fun isEmpty(): Boolean {
        return (isEditing() || (momentIds.isEmpty() && letterShares.isEmpty() && objectShares.isEmpty())) &&
            textContent.text.toString().replace(INLINE_PART_MARKER, "").isBlank() && messageContent.isEmpty()
    }

    /** Inserts a rich part at the current text cursor while keeping a plain TextFieldState. */
    fun insertInlinePart(part: UIMessagePart) {
        val insertionIndex = textContent.text
            .take(textContent.selection.min)
            .count { it == INLINE_PART_MARKER.single() }
        textContent.edit {
            replace(selection.min, selection.max, INLINE_PART_MARKER)
        }
        inlineParts = inlineParts.toMutableList().apply {
            add(insertionIndex.coerceIn(0, size), part)
        }
        messageContent = messageContent + part
    }

    fun addImages(uris: List<Uri>) {
        val newMessage = messageContent.toMutableList()
        uris.forEach { uri ->
            newMessage.add(UIMessagePart.Image(uri.toString()))
        }
        messageContent = newMessage
    }

    fun addVideos(uris: List<Uri>) {
        val newMessage = messageContent.toMutableList()
        uris.forEach { uri ->
            newMessage.add(UIMessagePart.Video(uri.toString()))
        }
        messageContent = newMessage
    }

    fun addAudios(uris: List<Uri>) {
        val newMessage = messageContent.toMutableList()
        uris.forEach { uri ->
            newMessage.add(UIMessagePart.Audio(uri.toString()))
        }
        messageContent = newMessage
    }

    fun addFiles(uris: List<UIMessagePart.Document>) {
        val newMessage = messageContent.toMutableList()
        uris.forEach {
            newMessage.add(it)
        }
        messageContent = newMessage
    }

    /**
     * 仅删除当前输入组件临时新增的本地文件。
     * 编辑历史消息时，原有附件不在这里删除，由会话层统一做差异清理。
     */
    fun shouldDeleteFileOnRemove(part: UIMessagePart): Boolean {
        val url = part.attachmentUrlOrNull() ?: return false
        if (!url.startsWith("file:")) return false
        return !isEditing() || url !in editingAttachmentUrls
    }

    /**
     * 只有一段思考加正文的消息才允许改思考内容。
     * 带 metadata 的思考（Claude/Gemini 签名、OpenAI 加密内容等）回传时要和原文对得上，改了会失效或被拒，不允许编辑。
     */
    private fun List<UIMessagePart>.editableReasoningOrNull(): UIMessagePart.Reasoning? {
        if (!all { it is UIMessagePart.Text || it is UIMessagePart.Reasoning }) return null
        val reasoning = filterIsInstance<UIMessagePart.Reasoning>().singleOrNull() ?: return null
        return reasoning.takeIf { it.metadata.isNullOrEmpty() }
    }

    private fun UIMessagePart.attachmentUrlOrNull(): String? {
        return when (this) {
            is UIMessagePart.Image -> this.url
            is UIMessagePart.Video -> this.url
            is UIMessagePart.Audio -> this.url
            is UIMessagePart.Document -> this.url
            else -> null
        }
    }
}

private const val MULTI_TEXT_EDIT_SEPARATOR = "\n\n"
private const val INLINE_PART_MARKER = "\u2063"
private val BLANK_LINE = Regex("\\r?\\n[\\t ]*\\r?\\n+")

internal fun splitBubbleText(text: String): List<String> = text
    .split(BLANK_LINE)
    .map(String::trim)
    .filter(String::isNotEmpty)
