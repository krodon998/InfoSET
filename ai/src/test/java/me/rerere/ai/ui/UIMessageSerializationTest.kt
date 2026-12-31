package me.rerere.ai.ui

import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.TokenUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class UIMessageSerializationTest {
    @Test
    fun inlineValuesSurviveMigrationButStayOutOfModelHistoryAndTombstones() {
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text("old answer")))
        val old = Json.encodeToString(message)
        assertFalse("inlineUiState" in old)
        val migrated = Json.decodeFromString<UIMessage>(old).withStablePartIds()
        assertTrue(migrated.inlineUiState.isEmpty())
        assertEquals(message.partIdAt(0), migrated.partIdAt(0))
        val edited = migrated.copy(inlineUiState = mapOf("part:surface" to """{"note":"unsent-entry"}"""))
        val reopened = Json.decodeFromString<UIMessage>(Json.encodeToString(edited))
        assertEquals(edited.inlineUiState, reopened.inlineUiState)
        val corrected = reopened.withDirectCorrection(listOf(UIMessagePart.Text("revised answer")))
        assertEquals(migrated.parts, corrected.asModelHistoryVersion().parts)
        assertFalse("unsent-entry" in Json.encodeToString(corrected.asModelHistoryVersion()))
        assertFalse("unsent-entry" in Json.encodeToString(corrected.asPermanentDeleteTombstone()))
    }

    @Test
    fun timingIsOptionalAndResumesWithoutAddingAnApprovalMessage() {
        val sample = UIMessage.assistant("text")
        val legacy = Json.encodeToString(sample)
        assertFalse("turnTiming" in legacy)
        assertNull(Json.decodeFromString<UIMessage>(legacy).turnTiming)
        val measured = sample.copy(turnTiming = TurnTiming(compileUs = 250, awaitingSinceMs = 6000))
        assertEquals(measured, Json.decodeFromString<UIMessage>(Json.encodeToString(measured)))
        assertEquals(sample.parts, measured.parts)
    }


    @Test
    fun `derived views never change stored assistant text part identities or message count`() {
        val raw = "甲\r\n\r\n乙\r\n<message_break/>\r\n丙"
        val message = UIMessage.assistant(raw).withStablePartIds()
        val original = Json.encodeToString(listOf(message))
        for (mode in AssistantMessageBreakMode.entries) {
            message.derivedMessageSegments(mode)
            message.derivedMessageSegments(mode, streaming = true)
            assertEquals(original, Json.encodeToString(listOf(message)))
            val saved = Json.decodeFromString<List<UIMessage>>(original).single()
            assertEquals(message.id, saved.id)
            assertEquals(message.partIdAt(0), saved.partIdAt(0))
            assertEquals(raw, saved.toText())
        }
    }

    @Test
    fun `synthetic marker is not serialized`() {
        val message = UIMessage.user("internal").copy(isSynthetic = true)

        val encoded = Json.encodeToString(message)
        val decoded = Json.decodeFromString<UIMessage>(encoded)

        assertTrue(message.isSynthetic)
        assertFalse(encoded.contains("isSynthetic"))
        assertFalse(decoded.isSynthetic)
    }

    @Test
    fun `context checkpoint marker survives serialization`() {
        val message = UIMessage.user("summary").copy(isContextCheckpoint = true)

        val decoded = Json.decodeFromString<UIMessage>(Json.encodeToString(message))

        assertTrue(decoded.isContextCheckpoint)
    }

    @Test
    fun `messages stored before checkpoints existed decode as ordinary messages`() {
        val legacy = """{"id":"00000000-0000-0000-0000-000000000001","role":"user","parts":[]}"""

        assertFalse(Json.decodeFromString<UIMessage>(legacy).isContextCheckpoint)
    }

    @Test
    fun `model snapshot survives serialization`() {
        val modelId = Uuid.random()
        val message = UIMessage.assistant("hi").copy(
            modelId = modelId,
            modelSnapshot = ModelSnapshot(modelId = "gpt-test", displayName = "GPT Test"),
        )

        val shown = Json.decodeFromString<UIMessage>(Json.encodeToString(message)).snapshotModel()

        assertEquals(modelId, shown?.id)
        assertEquals("gpt-test", shown?.modelId)
        assertEquals("GPT Test", shown?.displayName)
    }

    @Test
    fun `messages stored before model snapshots existed decode without one`() {
        val legacy = """{"role":"assistant","parts":[],"modelId":"00000000-0000-0000-0000-000000000001"}"""

        assertNull(Json.decodeFromString<UIMessage>(legacy).snapshotModel())
    }

    @Test
    fun `provider model call evidence survives serialization and legacy messages default empty`() {
        val evidence = ModelCallEvidence(
            providerId = "provider-1",
            providerName = "ChatGPT OAuth",
            configuredModel = "gpt-5.6-sol",
            requestedModel = "gpt-5.6-sol",
            actualModel = "gpt-5.6-sol",
            actualModelEvidenceSource = "response.model",
            attemptId = "attempt-1",
            responseId = "resp-1",
            usage = TokenUsage(promptTokens = 3, completionTokens = 2),
            timestampEpochMillis = 1_796_300_000_000,
            providerEvidence = mapOf("response.model" to "gpt-5.6-sol"),
        )
        val restored = Json.decodeFromString<UIMessage>(
            Json.encodeToString(UIMessage.assistant("done").copy(modelCalls = listOf(evidence)))
        )
        val legacy = Json.decodeFromString<UIMessage>("""{"role":"assistant","parts":[]}""")

        assertEquals(evidence, restored.modelCalls.single())
        assertTrue(legacy.modelCalls.isEmpty())
    }

    @Test
    fun `shared moment persists only its reference`() {
        val ref: UIMessageAnnotation = UIMessageAnnotation.MomentReference("p1")
        val encoded = Json.encodeToString(ref)
        assertEquals("""{"type":"moment_reference","postId":"p1"}""", encoded)
        assertEquals(ref, Json.decodeFromString<UIMessageAnnotation>(encoded))
    }

    @Test
    fun `shared book and diary persist coordinates only`() {
        val refs: List<UIMessageAnnotation> = listOf(
            UIMessageAnnotation.ChatObjectReference("reading_item", "reading:fixture", 3),
            UIMessageAnnotation.ChatObjectReference("shared_diary", "11111111-1111-1111-1111-111111111111"),
        )
        val encoded = Json.encodeToString(refs)
        assertEquals("""[{"type":"chat_object_reference","kind":"reading_item","objectId":"reading:fixture","documentVersion":3},{"type":"chat_object_reference","kind":"shared_diary","objectId":"11111111-1111-1111-1111-111111111111"}]""", encoded)
        assertEquals(refs, Json.decodeFromString<List<UIMessageAnnotation>>(encoded))
    }

    @Test
    fun `reply reference and split parts survive serialization`() {
        val targetPartId = Uuid.random()
        val reference = UIMessageAnnotation.ReplyReference(
            targetMessageId = Uuid.random(),
            targetPartId = targetPartId,
            targetPartIndex = 1,
            targetRole = MessageRole.ASSISTANT,
            speakerSnapshot = "Aire",
            previewSnapshot = "第二个气泡",
        )
        val message = UIMessage(
            role = MessageRole.USER,
            parts = listOf(
                UIMessagePart.Text("第一句"),
                UIMessagePart.Text("第二句"),
                UIMessagePart.Text("第三句"),
            ),
            annotations = listOf(reference),
        )

        val restored = Json.decodeFromString<UIMessage>(Json.encodeToString(message))

        assertEquals(message.parts, restored.parts)
        assertEquals(listOf(reference), restored.annotations)
        assertEquals(
            targetPartId,
            restored.annotations.filterIsInstance<UIMessageAnnotation.ReplyReference>().single().targetPartId
        )
    }

    @Test
    fun `reply reference serializes structured field names and reads legacy names`() {
        val messageId = Uuid.random()
        val reference = UIMessageAnnotation.ReplyReference(
            targetMessageId = messageId,
            targetSegmentIndex = 1,
            scope = ReplyScope.SELECTION,
            targetRole = MessageRole.ASSISTANT,
            speakerSnapshot = "Aire",
            previewSnapshot = "第二段",
        )

        val encoded = Json.encodeToString<UIMessageAnnotation>(reference)
        assertTrue(encoded.contains("\"message_id\":\"$messageId\""))
        assertTrue(encoded.contains("\"scope\":\"selection\""))
        assertTrue(encoded.contains("\"excerpt\":\"第二段\""))

        val legacy = """{"type":"reply_reference","targetMessageId":"$messageId","targetRole":"assistant","speakerSnapshot":"Aire","previewSnapshot":"旧摘要"}"""
        val decoded = Json.decodeFromString<UIMessageAnnotation>(legacy) as UIMessageAnnotation.ReplyReference
        assertEquals(messageId, decoded.targetMessageId)
        assertEquals("旧摘要", decoded.previewSnapshot)
        assertEquals(ReplyScope.WHOLE, decoded.effectiveScope)
    }

    @Test
    fun `part identities survive serialization including nested tool output`() {
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("answer"),
                UIMessagePart.Tool(
                    toolCallId = "call-1",
                    toolName = "test",
                    input = "{}",
                    output = listOf(UIMessagePart.Text("result")),
                ),
            ),
        ).withStablePartIds()

        val restored = Json.decodeFromString<UIMessage>(Json.encodeToString(message))

        assertNotNull(restored.parts[0].partId)
        assertEquals(message.parts[0].partId, restored.parts[0].partId)
        assertEquals(
            (message.parts[1] as UIMessagePart.Tool).output.single().partId,
            (restored.parts[1] as UIMessagePart.Tool).output.single().partId,
        )
    }

    @Test
    fun `direct correction history survives serialization`() {
        val original = UIMessage.user("before").withStablePartIds()
        val corrected = original.withDirectCorrection(listOf(UIMessagePart.Text("after")), revisedAtEpochMillis = 123L)

        val restored = Json.decodeFromString<UIMessage>(Json.encodeToString(corrected))

        assertEquals("after", restored.toText())
        assertEquals("before", restored.asModelHistoryVersion().toText())
        assertEquals(original.id, restored.id)
        assertEquals(123L, restored.messageRevision?.revisedAtEpochMillis)
    }

    @Test
    fun `legacy parts receive deterministic identities before migrated save`() {
        val messageId = Uuid.parse("00000000-0000-0000-0000-000000000123")
        val legacy = UIMessage(
            id = messageId,
            role = MessageRole.USER,
            parts = listOf(UIMessagePart.Text("legacy"), UIMessagePart.Image("file:///legacy.png")),
        )

        val first = legacy.withStablePartIds()
        val second = Json.decodeFromString<UIMessage>(Json.encodeToString(legacy)).withStablePartIds()

        assertEquals(first.parts.map { it.partId }, second.parts.map { it.partId })
        assertNotNull(first.partIdAt(0))
        assertNotEquals(first.partIdAt(0), first.partIdAt(1))
    }
}
