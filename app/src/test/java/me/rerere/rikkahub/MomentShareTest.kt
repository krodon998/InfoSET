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
        assertTrue("引用正文" in quote)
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
            assertEquals(status == "AVAILABLE", "私密内容" in quote)
            if (status == "DELETED") assertTrue("动态已删除" in quote)
        }
    }

    @Test fun lettersProjectStablePointersWithoutContentsOrPostLookup() = runBlocking {
        val sent = share().copy(annotations = listOf(
            UIMessageAnnotation.LetterReference("letter-123"),
            UIMessageAnnotation.LetterReference("letter-123"),
        ))
        val projected = projectMomentReferences(listOf(sent)) { error("not a post") }.single()
        assertEquals(2, projected.parts.size)
        val pointer = (projected.parts.first() as UIMessagePart.Text).text
        assertTrue("letter-123" in pointer)
        assertTrue("正文未附上" in pointer)
        assertEquals(sent.parts.single(), projected.parts.last())
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNeverSwallowed() {
        runBlocking { projectMomentReferences(listOf(share())) { throw CancellationException() } }
    }
}
