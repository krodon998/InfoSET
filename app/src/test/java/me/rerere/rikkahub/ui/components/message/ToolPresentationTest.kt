package me.rerere.rikkahub.ui.components.message

import kotlin.time.Clock
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Test

class ToolPresentationTest {
    private val tool = UIMessagePart.Tool("id", "search_web", "{}")

    private fun receipt(s: String) = tool.copy(output = listOf(UIMessagePart.Text(s)))

    @Test
    fun skillLineUsesOnlyTheName() {
        val part = tool.copy(toolName = "use_skill", input = """{"name":"example","path":"private"}""")
        assertEquals("use_skill → example", part.displayName())
    }

    @Test
    fun readinessAndApprovalDoNotPretendToBeExecuting() {
        assertEquals(ToolPhase.Preparing, tool.toolLine(true).phase)
        assertEquals(ToolPhase.Unfinished, tool.toolLine(false).phase)
        val running = tool.copy(startedAt = Clock.System.now())
        assertEquals(ToolPhase.Running, running.toolLine(true).phase)
        assertEquals(ToolPhase.Unfinished, running.toolLine(false).phase)
        assertEquals(
            ToolPhase.Pending,
            tool.copy(approvalState = ToolApprovalState.Pending).toolLine(true).phase,
        )
        assertEquals(
            ToolPhase.Denied,
            receipt("""{"error":"denied"}""")
                .copy(approvalState = ToolApprovalState.Denied())
                .toolLine(true)
                .phase,
        )
    }

    @Test
    fun aReceiptMayDescribeFailureOrAnUnknownOutcome() {
        listOf(
                """{"error":"provider exception"}""",
                """{"error":{"code":"OTHER"}}""",
                """{"isError":true}""",
                """{"ok":false}""",
                """{"success":false}""",
                """{"status":"failed"}""",
                """{"exitCode":1}""",
                """{"timedOut":true}""",
            )
            .forEach { assertEquals(ToolPhase.Failed, receipt(it).toolLine(true).phase) }
        assertEquals(
            "参数有误",
            receipt("""{"status":"error","code":"INVALID_ARGUMENT"}""").toolLine(false).status,
        )
        assertEquals(ToolPhase.NeedsReview, receipt("""{"status":"stale"}""").toolLine(false).phase)
        assertEquals(
            ToolPhase.CancelRequested,
            receipt("""{"status":"cancel_requested","error":"busy"}""").toolLine(false).phase,
        )
        assertEquals(
            ToolPhase.Cancelled,
            receipt("""{"status":"cancelled"}""").toolLine(false).phase,
        )
    }

    @Test
    fun interruptedAndUncertainReceiptsDoNotClaimKnownSuccessOrFailure() {
        val uncertain = receipt("""{"outcome":"unknown","error":"offline","next":"verify_before_retry"}""")
        assertEquals(ToolPhase.NeedsReview, uncertain.toolLine(false).phase)
        assertEquals("结果待核对", uncertain.toolLine(false).status)
        assertEquals(ToolPhase.Unfinished, receipt("""{"status":"interrupted_before_dispatch"}""").toolLine(false).phase)
    }

    @Test
    fun migrationReceiptShowsOnlyVerifiedCountsAndRescanInstructions() {
        fun line(body: String) = receipt(body).copy(
            toolName = DIRECTORY,
            input = """{"action":"execute","tool_name":"historical_import_github","arguments":{"action":"import","path":"sealed"}}""",
        ).toolLine(false)
        val done = line("""{"status":"committed","total":12,"verified":12,"inserted":1,"existing":11,"failed":0,"path":"sealed"}""")
        assertEquals("迁入并核验", done.name)
        assertEquals("新增 1 · 已有 11", done.status)
        assertFalse(done.toString().contains("sealed"))
        assertEquals(ToolPhase.NeedsReview, line("""{"status":"committed","total":12,"verified":2,"failed":0}""").phase)
        assertEquals("需重新预检", line("""{"status":"rescan_required","error":"sealed"}""").status)
        assertEquals(ToolPhase.Failed, line("""{"status":"verification_failed"}""").phase)
    }

    @Test
    fun summaryDoesNotEchoRawResultsOrUserArguments() {
        val data =
            receipt("""{"items":[{"text":"secret"},{"text":"another"}],"error":null}""")
                .copy(input = """{"query":"secret"}""")
        assertEquals("2 条结果", data.toolLine(false).status)
        assertFalse(data.toolLine(false).toString().contains("secret"))
        assertEquals(ToolPhase.Returned, receipt("opaque text").toolLine(false).phase)
        assertEquals(
            ToolPhase.Succeeded,
            receipt("""{"success":true,"error":false}""").toolLine(false).phase,
        )
        assertFalse(receipt("""{"error":"secret"}""").toolLine(false).toString().contains("secret"))
    }

    @Test
    fun protectedAndPartialEnvelopesStaySealed() {
        for (input in
            listOf(
                """{"action":"execute","tool_name":"infoset_vault_read","arguments":{"value":"secret"}}""",
                """{"action":"execute",""",
            )) {
            val hidden = tool.copy(toolName = DIRECTORY, input = input)
            assertSame(hidden, hidden.forToolDisplay())
            assertFalse(ThinkingStep.ToolStep(hidden).canFoldTool())
            assertFalse(hidden.toolLine(true).toString().contains("secret"))
        }
    }

    @Test
    fun directoryProjectionKeepsOriginalApprovalIdentity() {
        val pending =
            tool.copy(
                toolName = DIRECTORY,
                input =
                    """{"action":"execute","tool_name":"mailbox_write_letter","arguments":{"body":"secret"}}""",
                approvalState = ToolApprovalState.Pending,
            )
        val display = pending.forToolDisplay()
        assertEquals("mailbox_write_letter", display.toolName)
        assertEquals(pending.toolCallId, display.toolCallId)
        assertEquals(DIRECTORY, pending.toolName)
        assertFalse(ThinkingStep.ToolStep(pending).canFoldTool())
        assertFalse(pending.toolLine(true).toString().contains("secret"))
        val read =
            pending.copy(
                input =
                    """{"action":"execute","tool_name":"infoset_reading","arguments":{"action":"read_section"}}"""
            )
        assertEquals("阅读章节", read.displayName())
    }

    @Test
    fun groupedCallsPreferLiveWorkAndKeepFailuresInView() {
        val failure = ToolLine("a", ToolPhase.Failed)
        val active = ToolLine("b", ToolPhase.Running)
        val done = ToolLine("c", ToolPhase.Returned)
        assertEquals(ToolGroup(1, 3, 1), toolGroup(listOf(failure, active, done)))
        assertEquals(ToolGroup(0, 2, 1), toolGroup(listOf(failure, done)))
        assertNull(toolGroup(listOf(done, ToolLine("d", ToolPhase.Pending))))
        assertNull(toolGroup(listOf(done)))
    }

    @Test
    fun questionsAndBusinessCardsRemainVisible() {
        for (name in
            listOf(
                "ask_user",
                "infoset_questionnaire_present",
                "infoset_now_post",
                "infoset_now_interact",
            )) {
            assertFalse(ThinkingStep.ToolStep(tool.copy(toolName = name)).canFoldTool())
        }
        assertFalse(ThinkingStep.NoticeStep(UIMessagePart.Notice("a", "b")).canFoldTool())
        assertTrue(ThinkingStep.ToolStep(tool).canFoldTool())
    }

    @Test
    fun providerFailureAndInterruptedHistoryAreNotSuccess() {
        val server = UIMessagePart.ServerTool("id", "search_web", status = ServerToolStatus.FAILED)
        assertEquals(ToolPhase.Failed, server.toolLine(true).phase)
        assertEquals(
            ToolPhase.Unfinished,
            server.copy(status = ServerToolStatus.IN_PROGRESS).toolLine(false).phase,
        )
        assertEquals(
            ToolPhase.Running,
            server.copy(status = ServerToolStatus.IN_PROGRESS).toolLine(true).phase,
        )
        assertEquals(
            ToolPhase.Succeeded,
            server.copy(status = ServerToolStatus.COMPLETED).toolLine(true).phase,
        )
    }
}
