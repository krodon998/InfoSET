package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.MemoryReferenceIndex
import org.junit.Assert.*
import org.junit.Test

class DriftDisclosureTest {
    private fun atom(id: String, text: String) =
        MemoryAtom(id, "library", text, createdAt = 1, updatedAt = 1)

    @Test fun chatPrimaryAndSupplementaryProofsCannotBeReplacedWhileNativeRowsStayIndependent() = kotlinx.coroutines.runBlocking {
        val native = atom("native", "星空手写原子")
        val stored = atom("old", "不能外发的摘录").copy(sourceKind = "CHAT", sourceRef = "win#msg")
        val mixed = atom("import", "外部混合摘录").copy(sourceKind = "FILE", sourceRef = "file")
        val all = listOf(native, stored, mixed)
        val gate = DriftOriginals()
        val links = mapOf(mixed.id to setOf("CHAT" to "win#msg"))
        assertEquals(listOf(native, stored), gate.filter(all, links) { _, _ -> mapOf(stored.id to "old-hash") })
        assertEquals(listOf(native), gate.filter(all, links) { _, _ -> mapOf(stored.id to "edited-hash") })
        assertEquals(listOf(native), gate.filter(all, links) { _, _ -> emptyMap() })
    }

    @Test fun manualProofIsMandatoryForPrimaryAndSupplementaryEdges() = kotlinx.coroutines.runBlocking {
        val valid = atom("valid-manual", "真实本地手写").copy(sourceKind = "MANUAL", sourceRef = "valid-manual")
        val forged = atom("forged-manual", "仅伪造手写类别").copy(sourceKind = "MANUAL", sourceRef = "forged-manual")
        val mixed = atom("mixed-manual", "混合来源").copy(sourceKind = "FILE", sourceRef = "file")
        val native = atom("native-only", "独立原子")
        val rows = listOf(valid, forged, mixed, native)
        val edges = mapOf(mixed.id to setOf("MANUAL" to "forged-manual"))
        val gate = DriftOriginals()
        var calls = 0
        assertEquals(listOf(valid, native), gate.filter(rows, edges) { supplied, _ ->
            calls++
            assertEquals(setOf(valid.id, forged.id, mixed.id), supplied.map { it.id }.toSet())
            mapOf(valid.id to "verified")
        })
        assertEquals(1, calls)
        assertEquals(listOf(native), gate.filter(rows, edges) { _, _ -> emptyMap() })
    }

    @Test fun emptyModelTextOrMentioningIdsDoesNotClaimDisposition() {
        val ids = setOf("a", "b", "c")
        assertEquals(emptySet<String>(), driftDispositions(ids, emptySet(), "我看完了 a b c"))
        assertEquals(setOf("a", "b"), driftDispositions(ids, setOf("a", "other"),
            """{"kept":[{"id":"b","reason":"no_match"},{"id":"c","reason":"anything"}]}"""))
    }

    @Test fun staleCandidatesNeverPassLiveGateForIndexOrOversizeFallback() {
        for (size in listOf(5000, 5001)) {
            val edited = atom("edited", "一起看蓝色星空的旧约定").copy(pinned = true)
            val deleted = atom("deleted", "一起看红色星空的旧约定").copy(pinned = true)
            val revoked = atom("revoked", "一起看白色星空的旧约定").copy(pinned = true)
            val valid = atom("valid", "一起看绿色星空的有效约定").copy(pinned = true)
            val archived = atom("archived", "一起看紫色星空的旧约定").copy(pinned = true, sourceRef = "archive#item")
            val rows = listOf(edited, deleted, revoked, valid, archived) + List(size - 5) { atom("filler-$it", "乙") }
            val index = MemoryReferenceIndex(rows, emptyMap(), emptySet())
            val frozen = index.referenceAtoms("一起看星空的约定")
            assertEquals(setOf("edited", "deleted", "revoked", "valid", "archived"), frozen.map { it.id }.toSet())
            val current = listOf(edited.copy(statement = "已改写", updatedAt = 1), revoked, valid, archived)
            val safe = unchangedDisclosureRows(frozen, current, "library", setOf("revoked"),
                RecallIntent("", setOf("archive")))
            assertEquals(listOf(valid), safe)
            // A subsequent outbound step reads the live rows again: a second revocation cannot
            // keep the background text in the conversation sent to the provider.
            assertTrue(unchangedDisclosureRows(safe, listOf(valid.copy(state = MemoryAtomState.TOMBSTONED)),
                "library", emptySet(), RecallIntent("")).isEmpty())
        }
    }

    @Test fun matchingTextAndIdentityCannotBypassScopeOrMetadataChange() {
        val row = atom("a", "星空绘画").copy(topic = "观测")
        assertTrue(unchangedDisclosureRows(listOf(row), listOf(row.copy(topic = "改写主题")),
            "library", emptySet(), RecallIntent("")).isEmpty())
        assertTrue(unchangedDisclosureRows(listOf(row), listOf(row), "other-library", emptySet(), RecallIntent("")).isEmpty())
        assertTrue(unchangedDisclosureRows(listOf(row), listOf(row), "library", setOf("a"), RecallIntent("")).isEmpty())
        assertEquals(listOf(row), unchangedDisclosureRows(listOf(row), listOf(row), "library", emptySet(), RecallIntent("")))
    }

    private fun reply(text: String = "", reason: String? = "stop", vararg calls: me.rerere.ai.ui.UIMessagePart.Tool) =
        me.rerere.ai.provider.TextGenerationResult("fixture", "fake",
            me.rerere.ai.ui.UIMessage(role = me.rerere.ai.core.MessageRole.ASSISTANT,
                parts = listOf(me.rerere.ai.ui.UIMessagePart.Text(text)) + calls), finishReason = reason)

    private fun call(id: String, args: String) = me.rerere.ai.ui.UIMessagePart.Tool(
        toolCallId = id, toolName = "memory_galaxy_assign", input = args, output = emptyList())

    @Test fun mixedNativeCallsKeepIndependentValidResultsWithoutInventingMissingIds() {
        val good = call("good", """{"atom_ids":["a","unknown"],"galaxy_ids":["g"],"mode":"add"}""")
        val bad = call("bad", """{"atom_ids":["b"],""")
        val valid = call("valid", """{"atom_id":"c","galaxy_ids":["g"]}""")
        val response = reply("", "tool_calls", good, bad, valid)
        val result = inspectDriftReply(response, 4096, setOf("a","b","c"), setOf("g"))
        assertEquals(2, result.response.message.getTools().size)
        assertTrue(result.response.message.getTools().none { it.input.contains("unknown") })
        assertNull(result.forLocalDispatch().terminal) // the valid siblings are still dispatched
        assertTrue(result.diagnostic!!.contains("1 条格式无效"))
        assertTrue(result.diagnostic.contains("1 条超出范围"))
        assertTrue(result.kept.isEmpty())
    }

    @Test fun strictTextEnvelopeAndKeptDoNotRequireAnotherProviderRequest() {
        val result = inspectDriftReply(reply("""{"assignments":[{"atom_ids":["a"],"galaxy_ids":["g"],"mode":"add"},{"atom_ids":["b"],"galaxy_ids":["private"]}],"kept":[{"id":"c","reason":"no_match"},{"id":"d","reason":"invented"}]}"""),
            4096, setOf("a","b","c","d","e"), setOf("g"))
        assertEquals(setOf("c"), result.kept)
        assertEquals(1, result.response.message.getTools().size)
        assertNotNull(result.diagnostic)
        assertTrue(result.response.message.getTools().single().input.contains("a"))
        assertFalse(result.response.message.getTools().single().input.contains("private"))
    }

    @Test fun explicitRefusalAndTruncationAreNeverSalvagedEvenWithValidNativeCall() {
        val proposal = call("good", """{"atom_ids":["a"],"galaxy_ids":["g"]}""")
        for ((reason, diagnostic) in listOf("refusal" to "明确拒绝", "incomplete:content_filter" to "明确拒绝",
            "MAX_TOKENS" to "长度上限", "incomplete:max_output_tokens" to "长度上限", "aborted" to "未完成")) {
            val stop = inspectDriftReply(reply("",reason,proposal), 4096,setOf("a"),setOf("g")).forLocalDispatch()
            assertNotNull(reason, stop.terminal)
            assertTrue(reason, stop.terminal!!.reason.contains(diagnostic))
            assertFalse(reason, stop.terminal.confirmedCap) // no reported usage: not eligible for retry
            assertTrue(reason, stop.response.message.getTools().isEmpty())
            assertTrue(reason, stop.kept.isEmpty())
            assertTrue(reason, stop.response.message.toText().contains(diagnostic))
        }
    }

    @Test fun onlyConfirmedLengthReceiptCanRequestSmallerPageNotRefusal() {
        val usage = me.rerere.ai.core.TokenUsage(promptTokens = 500, completionTokens = 4096, totalTokens = 4596)
        val proposal = call("good", """{"atom_ids":["a"],"galaxy_ids":["g"]}""")
        val cutoff = inspectDriftReply(reply("partial", "length", proposal).copy(usage = usage), 4096, setOf("a"), setOf("g"))
        assertTrue(cutoff.terminal!!.confirmedCap)
        assertTrue(cutoff.response.message.getTools().isEmpty())
        assertTrue(cutoff.response.message.toText().contains("4096"))
        assertFalse(cutoff.response.message.toText().contains("partial"))
        assertEquals(usage, cutoff.response.usage)
        val providerDefault = inspectDriftReply(reply("partial", "length", proposal).copy(usage = usage), null, setOf("a"), setOf("g"))
        assertTrue(providerDefault.terminal!!.confirmedCap)
        assertTrue(providerDefault.response.message.getTools().isEmpty())
        val smallerProviderCap = inspectDriftReply(reply("partial", "length", proposal).copy(usage = usage), 16_384, setOf("a"), setOf("g"))
        assertTrue(smallerProviderCap.terminal!!.confirmedCap)
        val refused = inspectDriftReply(reply("partial", "refusal", proposal).copy(usage = usage), 4096, setOf("a"), setOf("g"))
        assertFalse(refused.terminal!!.confirmedCap)
        assertTrue(refused.response.message.getTools().isEmpty())
    }

    @Test fun emptyMalformedAndOmittedResultsHaveDistinctSafeOutcomes() {
        val empty = inspectDriftReply(reply(),4096,setOf("a"),setOf("g"))
        assertTrue(empty.diagnostic!!.contains("空内容"))
        val stop = empty.forLocalDispatch()
        assertNotNull(stop.terminal)
        assertTrue(stop.terminal!!.reason.contains("空内容"))
        assertTrue(stop.response.message.getTools().isEmpty())
        assertTrue(stop.kept.isEmpty())
        assertFalse(driftFailureMessage(java.io.IOException("synthetic transport failure")).contains("空内容"))
        val malformed = inspectDriftReply(reply("""{"kept":[ private-sample"""),4096,setOf("a"),setOf("g"))
        assertTrue(malformed.diagnostic!!.contains("格式无效"))
        assertFalse(malformed.diagnostic.contains("private-sample"))
        val omitted = inspectDriftReply(reply("""{"kept":[]}"""),4096,setOf("a"),setOf("g"))
        assertNull(omitted.diagnostic)
        assertTrue(omitted.kept.isEmpty())
    }

    @Test fun compactAliasesMapOnlyCurrentAuthorizedPageAndKeepAllThreeRetentionCodes() {
        val atomIds = listOf("private-uuid-1","private-uuid-2","private-uuid-3","private-uuid-4","private-uuid-5")
        val galaxyIds = listOf("target-red","target-blue")
        val result = inspectDriftReply(reply("""{"a":[[1,2,1],[2,2,1],[3,0],[4,-1],[5,-2]]}"""),
            4096, atomIds.toSet(), galaxyIds.toSet(), atomIds, galaxyIds)
        assertNull(result.diagnostic)
        assertEquals(atomIds.drop(2).toSet(), result.kept)
        val calls = result.response.message.getTools()
        assertEquals(1, calls.size)
        val args = kotlinx.serialization.json.Json.parseToJsonElement(calls.single().input).let {
            it as kotlinx.serialization.json.JsonObject
        }
        assertEquals("""["private-uuid-1","private-uuid-2"]""", args["atom_ids"].toString())
        assertEquals("""["target-blue","target-red"]""", args["galaxy_ids"].toString())
    }

    @Test fun compactRejectsDuplicateAndOutsideOrdinalsAndCannotInventOmittedDispositions() {
        val atomIds = listOf("a","b","c","d","e","f","g")
        val galaxyIds = listOf("x","y")
        val result = inspectDriftReply(reply("""{"a":[[1,1],[1,-1],[2,3],[3,0,1],[4,2],[5,-1],[0,1],[8,1],["6",1]]}"""),
            4096, atomIds.toSet(), galaxyIds.toSet(), atomIds, galaxyIds)
        assertEquals(setOf("e"), result.kept)
        assertEquals(1, result.response.message.getTools().size)
        assertTrue(result.response.message.getTools().single().input.contains("""["d"]"""))
        assertNotNull(result.diagnostic)
        val wrongPage = inspectDriftReply(reply("""{"a":[[1,1]]}"""),4096,
            setOf("a"),setOf("x"),listOf("different"),listOf("x"))
        assertTrue(wrongPage.response.message.getTools().isEmpty())
        assertNotNull(wrongPage.diagnostic)
        val omitted = inspectDriftReply(reply("""{"a":[[1,0]]}"""),4096,
            setOf("a","b"),setOf("x"),listOf("a","b"),listOf("x"))
        assertEquals(setOf("a"), omitted.kept)
        assertTrue(omitted.response.message.getTools().isEmpty())
    }

    @Test fun synthetic323PageRepliesRemainBoundedAndReportOnlyActualDispositions() {
        val ids = (1..323).map { "atom-$it" }
        val plans = planDriftBatches(ids, DriftBatchLimits.fromModels(listOf(32_768 to 2048), 3000)) {
            DriftAtomDemand(220, 140, 96)
        }
        assertEquals(323, plans.atomCount)
        assertEquals(0, plans.blockedPages)
        assertTrue(plans.pages.size > 1)
        var calls = 0
        val received = mutableSetOf<String>()
        for (page in plans.pages) {
            calls++
            val json = page.rows.joinToString(",", prefix = """{"kept":[""", postfix = "]}") { """{"id":"$it","reason":"no_match"}""" }
            val result = inspectDriftReply(reply(json),2048,page.rows.toSet(),setOf("g"))
            assertNull(result.diagnostic)
            assertEquals(page.rows.toSet(), result.kept)
            received += result.kept
        }
        assertEquals(ids.toSet(), received)
        assertEquals(plans.pages.size, calls)
    }
}
