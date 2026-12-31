package me.rerere.rikkahub.data.vault

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.safeVaultStatus
import me.rerere.ai.ui.AssistantMessageBreakMode
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.ui.components.message.MessageBubbleTarget
import me.rerere.rikkahub.ui.components.message.ToolPhase
import me.rerere.rikkahub.ui.components.message.toolLine
import me.rerere.rikkahub.ui.components.message.textForBubbleTarget
import me.rerere.rikkahub.web.dto.toDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class VaultMessageBoundaryTest {
    @Test
    fun appendReceiptsAndUntrustedFieldsAreSealedForChatExportAndBackup() {
        val ref = java.util.UUID.randomUUID()
        val receipt = me.rerere.ai.core.vaultWriteReceipt(ref, 1234)
        val tool = UIMessagePart.Tool(
            "append",
            "infoset_tool_directory",
            """{"action":"execute","tool_name":"infoset_vault_append","arguments":{"kind":"journal","body":"fixture-draft"}}""",
            listOf(UIMessagePart.Text(receipt)),
        )
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(tool), translation = "fixture-draft")
        for (safe in listOf(message.forOrdinaryChat(), message.forOrdinaryExport(), message.sealPrivateVaultParts())) {
            assertEquals("已写入", (safe.parts.single() as UIMessagePart.Text).text)
            assertFalse(safe.toString().contains("fixture-draft"))
            assertFalse(safe.toString().contains(ref.toString()))
        }
        val forged = tool.copy(
            output = listOf(UIMessagePart.Text(receipt.dropLast(1) + ""","body":"fixture-draft"}"""))
        )
        assertEquals("受保护的私密操作", safeVaultStatus(forged))
    }

    @Test fun protectedPartsLoseInputsAndResultsButKeepPartIdentity() {
        val id = Uuid.random()
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
            UIMessagePart.Tool(
                "call",
                "mcp__vault__read_decrypted_by_source_tag",
                "fixture-tag",
                listOf(UIMessagePart.Text("fixture-body")),
                partId = id
            )
        ))
        assertEquals(listOf(UIMessagePart.Text("受保护的私密操作", partId = id)), message.sealPrivateVaultParts().parts)
    }

    @Test fun onlyFixedOperationStatusCanSurvive() {
        val part = UIMessagePart.Tool(
            "fixture",
            "infoset_vault_append",
            "synthetic private argument",
            listOf(UIMessagePart.Text("已写入"))
        )
        assertEquals("已写入", safeVaultStatus(part))
        assertEquals("受保护的私密操作", safeVaultStatus(part.copy(output = listOf(UIMessagePart.Text("已写入 extra")))))
    }

    @Test fun failedMcpServerCallIsSealedBeforeWebSerializationAndNativeCopy() {
        val marker = "synthetic-private-failure"
        val raw =
            buildJsonObject {
                put("type", "mcp_call")
                put("name", "revise_entry_metadata")
                put("error", marker)
            }
        val part = UIMessagePart.ServerTool(
            "call",
            "mcp",
            JsonPrimitive(marker),
            JsonPrimitive(marker),
            ServerToolStatus.FAILED,
            metadata = buildJsonObject { put("server_tool_call", raw) },
            partId = Uuid.random()
        )
        val message =
            UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(UIMessagePart.Text("ordinary reply"), part),
                translation = marker,
                stepCount = 2
            )
        val visible = message.sealPrivateVaultParts()
        val target = MessageBubbleTarget(partIndex = 1)
        val segment = target.copy(segmentIndex = 1)
        for (mode in AssistantMessageBreakMode.entries) {
            assertEquals("受保护的私密操作", visible.textForBubbleTarget(target, mode, 3))
            assertEquals("受保护的私密操作", visible.textForBubbleTarget(segment, mode, 3))
            assertFalse(visible.textForBubbleTarget(MessageBubbleTarget(), mode, 3).contains(marker))
        }
        val dto = message.toDto()
        assertFalse(Json.encodeToString(dto).contains(marker))
        assertEquals(message.id.toString(), dto.id)
        assertEquals(2, dto.stepCount)
        assertEquals(part.partId, dto.parts[1].partId)
        assertEquals("ordinary reply", (dto.parts[0] as UIMessagePart.Text).text)
    }

    @Suppress("DEPRECATION")
    @Test
    fun legacyUnnamedResultAndNestedToolCannotExposePrivateOutput() {
        val secret = "synthetic-secret"
        val call = UIMessagePart.ToolCall("old", "archive_ciphertext", secret, ToolApprovalState.Denied(secret))
        val result = UIMessagePart.ToolResult("old", "", JsonPrimitive(secret), JsonPrimitive(secret))
        val orphan = UIMessage(role = MessageRole.TOOL, parts = listOf(result))
        assertFalse(Json.encodeToString(orphan.toDto()).contains(secret))
        val nested = UIMessagePart.Tool("outer", "ordinary_wrapper", secret, listOf(call, result))
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(call, result, nested))
        val visible = message.toDto()
        assertFalse(Json.encodeToString(visible).contains(secret))
        assertTrue(visible.parts.all { it is UIMessagePart.Text && it.text == "受保护的私密操作" })
    }

    @Test fun streamedMcpEnvelopeIsHiddenUntilOrdinaryFunctionIsIdentified() {
        val pending = UIMessagePart.ServerTool("call", "mcp", status = ServerToolStatus.IN_PROGRESS)
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(pending))
        assertTrue(message.toDto().parts.single() is UIMessagePart.Text)
        val ordinary = message.copy(
            parts = listOf(pending.copy(input = buildJsonObject { put("name", "get_weather") }))
        )
        assertSame(ordinary, ordinary.sealPrivateVaultParts())
    }

    @Test fun privateIntentAndItsAssociationDoNotEnterHistoryOrExport() {
        val ref = "ebb0da76-5b52-4eef-802f-7f181ad4b03c"
        val args = """{"action":"link","ref":"$ref","version":1,"taskId":"public-task-456"}"""
        val result = listOf(UIMessagePart.Text("""{"ref":"$ref","state":"DONE","body":"synthetic-private"}"""))
        val direct = UIMessagePart.Tool("intent-a", "infoset_vault_intent", args, result)
        val wrapped = UIMessagePart.Tool("intent-b", "infoset_tool_directory",
            """{"action":"execute","tool_name":"infoset_vault_intent","arguments":$args}""", result)
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(direct, wrapped))
        val text = Json.encodeToString(message.forOrdinaryExport()) + Json.encodeToString(message.toDto())
        for (value in listOf(ref, "public-task-456", "synthetic-private")) assertFalse(value in text)
        assertTrue(message.forOrdinaryExport().parts.all { it is UIMessagePart.Text })
    }

    @Test fun directoryVaultSearchAndMalformedEnvelopesAreSealedForExports() {
        val marker = "synthetic-private-ref"
        val search = UIMessagePart.Tool(
            "search",
            "infoset_tool_directory",
            """{"action":"execute","tool_name":"infoset_vault_search","arguments":{}}""",
            listOf(UIMessagePart.Text(marker))
        )
        val malformed = UIMessagePart.Tool(
            "partial",
            "infoset_tool_directory",
            """{"action":"execute","arguments":"$marker"""
        )
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(search, malformed))
        assertFalse(Json.encodeToString(message.forOrdinaryExport()).contains(marker))
        assertTrue(message.forOrdinaryExport().parts.all { it is UIMessagePart.Text })
        assertFalse(Json.encodeToString(message.toDto()).contains(marker))
    }

    @Test fun mailboxDraftAndDirectoryWrappedArgumentsNeverReachOrdinarySurfaces() {
        val secret = "synthetic-unsent-draft-body"
        val direct = UIMessagePart.Tool(
            "draft-direct",
            "mailbox_draft",
            """{"action":"create","body":"$secret","title":"private"}""",
            listOf(UIMessagePart.Text("""{"letterId":"draft-1","body":"$secret"}""")),
        )
        val directory = UIMessagePart.Tool(
            "draft-directory",
            "infoset_tool_directory",
            """{"action":"execute","tool_name":"mailbox_draft","arguments":{"action":"update","letterId":"draft-1","body":"$secret"}}""",
            listOf(UIMessagePart.Text("""{"status":"saved","body":"$secret"}""")),
        )
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(direct, directory))
        val ordinary = Json.encodeToString(message.forOrdinaryChat())
        val exported = Json.encodeToString(message.forOrdinaryExport())
        val dto = Json.encodeToString(message.toDto())
        assertFalse(ordinary.contains(secret))
        assertFalse(exported.contains(secret))
        assertFalse(dto.contains(secret))
        assertTrue(message.forOrdinaryChat().parts.all {
            it is UIMessagePart.Text && it.text == "未来信 · 请前往信箱查看"
        })
    }

    @Test fun mailboxDraftDiscoveryPathsArePrivateToo() {
        val marker = "private-draft-filename.md"
        val direct = UIMessagePart.Tool(
            "discover",
            "discover_history_sources",
            """{"domain":"mailbox_draft","query":"$marker"}""",
            listOf(UIMessagePart.Text("""{"path":"$marker"}""")),
        )
        val wrapped = UIMessagePart.Tool(
            "wrapped",
            "infoset_tool_directory",
            """{"action":"execute","tool_name":"workspace_historical_import","arguments":{"domain":"mailbox-draft","path":"$marker"}}""",
            listOf(UIMessagePart.Text("""{"title":"$marker"}""")),
        )
        val visible = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(direct, wrapped),
        ).forOrdinaryChat()
        assertFalse(Json.encodeToString(visible).contains(marker))
        assertTrue(visible.parts.all { it is UIMessagePart.Text })
    }


    @Test fun ordinarySecretaryReceiptKeepsOnlyVerifiedActionMetadata() {
        val marker = "synthetic-receipt-private-fields"
        val id = Uuid.random()
        val read = UIMessagePart.Tool("read", "infoset_tool_directory",
            """{"action":"delegate_read","question":"$marker","calls":[{"tool_name":"infoset_reading","arguments":{"action":"list_sections","item_id":"$marker"}}]}""",
            listOf(UIMessagePart.Text("""{"actor":"secretary","secretary_id":"$marker","summary":"$marker","summary_status":"returned","results":[{"tool_name":"infoset_reading","status":"returned","preview":"$marker"}]}""")),
            partId = id)
        val execute = UIMessagePart.Tool("execute", "infoset_tool_directory",
            """{"action":"delegate_execute","tool_name":"infoset_reading","arguments":{"action":"read_section","item_id":"$marker","document_version":1}}""",
            listOf(UIMessagePart.Text("""{"actor":"secretary","tool_name":"infoset_reading","status":"returned","preview":"$marker"}""")))
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(read, execute))
        for (view in listOf(message.forOrdinaryChat(), message.forOrdinaryExport(), message.forOrdinaryChat().forOrdinaryChat())) {
            assertFalse(Json.encodeToString(view).contains(marker))
            val receipts = view.parts.filterIsInstance<UIMessagePart.Tool>()
            assertEquals(2, receipts.size)
            assertEquals(id, receipts.first().partId)
            assertTrue(receipts.all { it.toolLine(false).phase == ToolPhase.Returned })
        }
        assertFalse(Json.encodeToString(message.toDto()).contains(marker))
        assertEquals(read, message.parts.first()) // presentation only
        // A nested receipt does not get the top-level UI projection exception.
        val nested = message.copy(parts = listOf(UIMessagePart.Tool("outer", "ordinary_wrapper", "{}", listOf(read))))
        assertFalse(Json.encodeToString(nested.forOrdinaryChat()).contains(marker))
        assertTrue(nested.forOrdinaryChat().parts.single() is UIMessagePart.Text)
    }

    @Test fun unknownMailboxPrivateAndNestedDelegatedTargetsKeepSealed() {
        val marker = "synthetic-private-delegate"
        val controls = listOf(
            """{"action":"delegate_read","calls":[{"tool_name":"mailbox_draft","arguments":{"action":"read","body":"$marker"}}]}""",
            """{"action":"delegate_execute","tool_name":"infoset_vault_read","arguments":{"body":"$marker"}}""",
            """{"action":"delegate_execute","tool_name":"mcp__unknown__read","arguments":{"query":"$marker"}}""",
            """{"action":"delegate_read","calls":[{"tool_name":"infoset_tool_directory","arguments":{"action":"execute","tool_name":"mailbox_draft","body":"$marker"}}]}""",
            """{"action":"delegate_read","calls":[{"tool_name":"infoset_tasks","arguments":{"action":"list","scope":"user","query":"$marker"}}]}""",
            """{"action":"delegate_read","question":"$marker"}"""
        )
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = controls.mapIndexed { i, input ->
            UIMessagePart.Tool("private-$i","infoset_tool_directory", input, listOf(UIMessagePart.Text(marker)))
        })
        assertTrue(message.forOrdinaryChat().parts.all { it is UIMessagePart.Text })
        assertFalse(Json.encodeToString(message.forOrdinaryExport()).contains(marker))
        assertFalse(Json.encodeToString(message.toDto()).contains(marker))
    }

    @Test fun malformedSecretaryResultCannotBecomeReturnedAndPendingApprovalIsNotRewritten() {
        val marker = "synthetic-exact-document-id"
        val input = """{"action":"delegate_execute","tool_name":"infoset_reading","arguments":{"action":"read_section","item_id":"$marker","document_version":7}}"""
        val pending = UIMessagePart.Tool("pending", "infoset_tool_directory", input, approvalState = ToolApprovalState.Pending)
        val pendingMessage = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(pending))
        assertEquals(input, (pendingMessage.forOrdinaryChat(keepPendingApproval = true).parts.single() as UIMessagePart.Tool).input)
        assertFalse(Json.encodeToString(pendingMessage.forOrdinaryExport()).contains(marker))
        val mismatched = pending.copy(approvalState = ToolApprovalState.Auto,
            output = listOf(UIMessagePart.Text("""{"actor":"secretary","tool_name":"unknown","status":"returned","preview":"$marker"}""")))
        val result = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(mismatched)).forOrdinaryChat()
        assertEquals(ToolPhase.NeedsReview, (result.parts.single() as UIMessagePart.Tool).toolLine(false).phase)
        assertFalse(Json.encodeToString(result).contains(marker))
    }

    @Test fun ordinaryToolAndTextRemainIntact() {
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
            UIMessagePart.Tool("call", "time", "{}"),
            UIMessagePart.Text("public")
        ))
        assertSame(message, message.sealPrivateVaultParts())
    }
}
