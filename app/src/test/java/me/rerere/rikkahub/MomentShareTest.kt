package me.rerere.rikkahub

import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.transformers.projectMomentReferences
import me.rerere.rikkahub.data.db.dao.ChatMomentPreview
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.data.repository.ChatReferenceKind
import me.rerere.rikkahub.data.repository.sharedLetterIds
import me.rerere.ai.ui.MessageLifecycleState
import me.rerere.ai.ui.withLifecycleState
import me.rerere.rikkahub.ui.pages.chat.ChatBranchDrafts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class MomentShareTest {
    private val home = Screen.SoftwareHome
    private val main = Screen.Chat("primary", unifiedTimeline = true)
    private val moment = Screen.SoftwareMoment("p1", "moment")

    @Test
    fun fromFeedKeepsTheMainChatAndReturnsToHome() {
        val shell = mutableListOf<NavKey>(home, Screen.SetMoments, moment)
        val chat = mutableListOf<NavKey>(home, main, Screen.Setting)
        focusMomentChat(shell, shell, chat, "primary")
        assertEquals(listOf(home), shell)
        assertEquals(2, chat.size)
        assertSame(main, chat.last())
    }

    @Test
    fun repeatedShareFromAChatQuoteNeverNestsAnotherChat() {
        val shell = mutableListOf<NavKey>(home)
        val chat = mutableListOf<NavKey>(home, main)
        repeat(3) {
            chat.add(Screen.SoftwareMoment("p1", "chat"))
            focusMomentChat(shell, chat, chat, "primary")
            assertEquals(listOf(home, main), chat)
        }
    }

    @Test
    fun coldEntryDifferentOwnerAndDeepLinksAllUseTheValidatedStartRoute() {
        listOf(
            Screen.SetChatStart, main.copy(id = "other-owner"), main.copy(messageId = "old"),
            main.copy(text = "base64"), Screen.Chat("archive"),
        ).forEach { prior ->
            val shell = mutableListOf<NavKey>(home, moment)
            val chat = mutableListOf<NavKey>(home, prior)
            focusMomentChat(shell, shell, chat, "primary")
            assertEquals(listOf(home), shell)
            assertEquals(listOf(home, Screen.SetChatStart), chat)
        }
    }

    @Test
    fun bindingAndRemovingSharesPreservesTextAttachmentsAndExistingReply() {
        val input = ChatInputState()
        input.setMessageText("还没写完")
        input.messageContent = listOf(UIMessagePart.Image("file:///one.jpg"))
        val reply = UIMessageAnnotation.ReplyReference(
            targetMessageId = Uuid.random(),
            targetRole = MessageRole.ASSISTANT,
            speakerSnapshot = "Aire",
            previewSnapshot = "原回复",
        )
        input.replyReference = reply
        val draft = input.getContents()
        listOf("p1", "p1", " ", "p2").forEach(input::attachMoment)
        assertEquals(draft, input.getContents())
        assertEquals(
            listOf(reply, UIMessageAnnotation.MomentReference("p1"), UIMessageAnnotation.MomentReference("p2")),
            input.outgoingAnnotations(),
        )
        input.removeMoment("p1")
        assertEquals(listOf("p2"), input.momentIds)
        assertEquals(draft, input.getContents())
        assertSame(reply, input.replyReference)
        input.clearInput()
        assertTrue(input.isEmpty())
        assertTrue(input.outgoingAnnotations().isEmpty())
    }

    @Test
    fun replacingBranchKeepsItsOwnDraftAndNeverCopiesItIntoThePrimaryChat() {
        val drafts = ChatBranchDrafts()
        val branch = Uuid.random()
        val primary = Uuid.random()
        val input = drafts.enter(branch, ChatInputState())
        input.setMessageText("支线草稿")
        drafts.keepDisplacedDraft(branch.toString())
        val target = drafts.enter(primary, ChatInputState())
        assertTrue(target.isEmpty())
        target.attachMoment("p1")
        assertSame(input, drafts.enter(branch, ChatInputState()))
        assertEquals("支线草稿", input.textContent.text.toString())
        assertTrue(input.momentIds.isEmpty())
    }

    @Test
    fun shareDuringEditWaitsForTheNextNewTurn() {
        val input = ChatInputState()
        input.editingMessage = Uuid.random()
        input.setContents(listOf(UIMessagePart.Text("原文")))
        input.attachMoment("p1")
        assertTrue(input.outgoingAnnotations().isEmpty())
        assertEquals(listOf(UIMessagePart.Text("原文")), input.getContents())
        input.clearInput()
        assertFalse(input.isEmpty())
        assertEquals(listOf(UIMessagePart.Text("分享此刻")), input.getContents())
        assertEquals(listOf(UIMessageAnnotation.MomentReference("p1")), input.outgoingAnnotations())
        input.removeMoment("p1")
        assertTrue(input.isEmpty())
    }

    private fun share(role: MessageRole = MessageRole.USER) = UIMessage(
        role = role,
        parts = listOf(UIMessagePart.Text("看看这条")),
        annotations = listOf(UIMessageAnnotation.MomentReference("p1")),
    )

    @Test
    fun projectionIsTemporaryDeduplicatedAndLimitedToUserShares() = runBlocking {
        val sent = share()
        val assistant = share(MessageRole.ASSISTANT)
        var calls = 0
        val synthetic = sent.copy(isSynthetic = true, developerInstruction = true)
        val projected = projectMomentReferences(listOf(sent, sent, synthetic, assistant)) {
            assertEquals("p1", it)
            calls++
            ChatMomentPreview("AVAILABLE", "引用正文")
        }
        assertEquals(1, calls)
        assertEquals(1, sent.parts.size)
        assertSame(assistant, projected.last())
        assertSame(synthetic, projected[2])
        val quote = (projected.first().parts.first() as UIMessagePart.Text).text
        assertTrue("infoset.now/post/p1" in quote)
        assertTrue("正文未附上" in quote)
        assertFalse("引用正文" in quote)
        assertEquals(sent.parts.single(), projected.first().parts.last())
    }

    @Test
    fun unavailablePostsAndLookupFailuresNeverReuseOldBody() = runBlocking {
        val history = listOf(share())
        for (status in listOf("AVAILABLE", "RESTRICTED", "DELETED", "UNAVAILABLE", "ERROR")) {
            val projected = projectMomentReferences(history) {
                if (status == "ERROR") error("read failed")
                ChatMomentPreview(status, "私密内容")
            }
            val quote = (projected.single().parts.first() as UIMessagePart.Text).text
            assertFalse("私密内容" in quote)
            assertEquals(status == "AVAILABLE", "infoset.now/post/p1" in quote)
            if (status == "DELETED") assertTrue("动态已删除" in quote)
        }
    }

    @Test fun objectAddressingRejectsCrossDomainReadsAndKeepsOpaqueIds() {
        for (kind in ChatReferenceKind.entries) {
            val id = "source-mailbox:11111111-1111-1111-1111-111111111111"
            assertEquals(id, kind.id(kind.prefix + id))
            assertEquals(id, kind.id(id))
            assertTrue(runCatching { kind.id(kind.prefix) }.isFailure)
            for (other in ChatReferenceKind.entries - kind) {
                assertTrue(runCatching { kind.id(other.prefix + id) }.isFailure)
            }
        }
    }

    @Test fun relatedReadersAcceptOnlyTheirOwnFullObjectsAndKeepNestedIds() {
        assertEquals("task/1", ChatReferenceKind.TASK.id("infoset.todo/task/task/1"))
        assertEquals("event:2", ChatReferenceKind.EVENT.id("infoset.calendar/event/event:2"))
        assertEquals("doc/3", ChatReferenceKind.SOURCE.id("infoset.source/document/doc/3"))
        assertTrue(runCatching { ChatReferenceKind.LETTER.id("infoset.mailbox/letter/infoset.todo/task/1") }.isFailure)
    }

    @Test fun aPastedIdOrInactiveMessageCannotGrantLetterAccess() {
        val input = ChatInputState()
        input.attachLetter("source-mailbox:fixture", "do not copy this")
        val sent = share().copy(annotations = input.outgoingAnnotations(), contextSegmentId = "one")
        assertEquals(setOf("source-mailbox:fixture"), listOf(sent).sharedLetterIds())
        val text = UIMessage.user("infoset.mailbox/letter/source-mailbox:fixture")
        val rejected = listOf(text, sent.copy(role = MessageRole.ASSISTANT), sent.copy(isSynthetic = true),
            sent.copy(developerInstruction = true), sent.withLifecycleState(MessageLifecycleState.HIDDEN),
            sent.withLifecycleState(MessageLifecycleState.DELETED))
        assertTrue(rejected.sharedLetterIds().isEmpty())
        assertTrue(listOf(sent, text.copy(isContextCheckpoint = true)).sharedLetterIds().isEmpty())
        assertTrue(listOf(sent, text.copy(contextSegmentId = "two")).sharedLetterIds().isEmpty())
    }

    @Test fun lettersProjectStablePointersWithoutContentsOrPostLookup() = runBlocking {
        val sent = share().copy(annotations = listOf(
            UIMessageAnnotation.LetterReference("letter-123"),
            UIMessageAnnotation.LetterReference("letter-123"),
        ))
        val projected = projectMomentReferences(listOf(sent)) { error("not a post") }.single()
        assertEquals(2, projected.parts.size)
        val pointer = (projected.parts.first() as UIMessagePart.Text).text
        assertTrue("infoset.mailbox/letter/letter-123" in pointer)
        assertTrue("mailbox_open_letter" in pointer && "letter_id" in pointer)
        assertTrue("正文未附上" in pointer)
        assertEquals(sent.parts.single(), projected.parts.last())
    }

    @Test fun bookAndSharedDiaryPersistOnlyStableReferencesAndRespectRevocation() = runBlocking {
        val book = UIMessageAnnotation.ChatObjectReference("reading_item", "reading:fixture", 2)
        val diary = UIMessageAnnotation.ChatObjectReference("shared_diary", "11111111-1111-1111-1111-111111111111")
        val malformed = UIMessageAnnotation.ChatObjectReference("private_vault", "private-fixture")
        val draft = ChatInputState()
        draft.setMessageText("还没写完")
        draft.attachObject(book)
        draft.attachObject(book)
        draft.attachObject(diary)
        assertEquals(listOf(book, diary), draft.outgoingAnnotations())
        assertEquals(listOf(UIMessagePart.Text("还没写完")), draft.getContents())
        val sent = share().copy(annotations = draft.outgoingAnnotations() + malformed)
        var lookups = 0
        val projected = projectMomentReferences(listOf(sent, sent, sent.copy(isSynthetic = true)),
            resolveSharedObject = {
                lookups++
                it == book
            }) { error("not a post") }
        assertEquals(2, lookups) // one authorized lookup per valid source, even with repeated history
        val text = projected.first().toText()
        assertTrue("infoset.reading/item/reading:fixture" in text)
        assertTrue("document_version=2" in text)
        assertFalse(diary.objectId in text || malformed.objectId in text)
        assertTrue("正文未附上" in text)
        assertEquals(sent.parts, projected.last().parts)
        assertEquals(1, sent.parts.size)
        draft.removeObject(book)
        assertEquals(listOf(diary), draft.outgoingAnnotations())
        draft.clearInput()
        assertTrue(draft.isEmpty())
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNeverSwallowed() {
        runBlocking { projectMomentReferences(listOf(share())) { throw CancellationException() } }
    }
}
