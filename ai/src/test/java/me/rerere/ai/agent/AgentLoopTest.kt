package me.rerere.ai.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.ai.core.ToolTiming
import me.rerere.ai.core.timedToolStage
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.ExecutionApproval
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.Tool
import me.rerere.ai.core.ToolApprovalRequiredException
import me.rerere.ai.core.ToolUnavailableException
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.provider.stream.onTransportClose
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.activeApprovalTools
import me.rerere.ai.ui.withToolLifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AgentLoopTest {
    @Test fun adjacentToolsRetainProviderDispatchBoundariesInBothPaths() = runTest {
        val read = tool("read") { ok() }
        provider.stream {
            toolCall("parallel-a", read.name); toolCall("parallel-b", read.name); finish()
        }
        provider.stream { toolCall("serial-c", read.name); finish() }
        provider.stream { text("done"); finish() }
        val streamed = runToEnd(request(tools = listOf(read))).finished().message.getTools()
        assertEquals(listOf("parallel-a", "parallel-a", "serial-c"), streamed.map { it.dispatchBatchId })
        fun call(id: String) = UIMessagePart.Tool(id, read.name, "{}")
        provider.result(UIMessage(role = MessageRole.ASSISTANT, parts = listOf(call("a"), call("b"))))
        provider.result(UIMessage(role = MessageRole.ASSISTANT, parts = listOf(call("c"))))
        provider.result(UIMessage.assistant("done"))
        val nonStreamed = runToEnd(request(tools = listOf(read), stream = false)).finished().message.getTools()
        assertEquals(listOf("a", "a", "c"), nonStreamed.map { it.dispatchBatchId })
        assertTrue(nonStreamed.all { it.isExecuted })
    }

    @Test fun directoryTimingCountsFirstResponseDiscoveryAndDispatchSeparately() = runTest {
        val timing = ToolTiming()
        val directory = tool("infoset_tool_directory") { args ->
            if (args.jsonObject["action"]?.jsonPrimitive?.content == "execute") {
                timedToolStage(ToolTiming.Stage.NETWORK) { ok() }
            } else ok()
        }
        provider.stream {
            toolCall("lookup", directory.name, """{"action":"search","query":"abc"}""")
            toolCall("apply", directory.name, """{"action":"execute","tool_name":"abc","arguments":{}}""")
            finish()
        }
        provider.stream { text("done"); finish() }
        withContext(timing) { runToEnd(request(tools = listOf(directory))) }
        val stats = timing.snapshot()
        assertEquals(2, stats.modelAttempts)
        assertEquals(1, stats.discoveries)
        assertEquals(1, stats.networkRequests)
        assertEquals(1, stats.executions)
        assertEquals(0, stats.approvalBatches)
    }

    @Test fun unchangedConversationReadsStopOnlyAfterThreeRepeatedBatches() = runTest {
        var reads = 0
        val read = tool("conversation_read") {
            reads++
            listOf(UIMessagePart.Text("""{"title":"fixture","total":1,"messages":[]}"""))
        }
        repeat(4) { i ->
            provider.stream {
                toolCall("read-$i", read.name, """{"conversation_id":"fixture","offset":0}""")
                finish()
            }
        }
        val finished = runToEnd(request(tools = listOf(read))).finished()
        assertEquals(4, reads) // live re-check for each call, never a cached permission
        assertEquals(4, provider.requests.size)
        assertEquals(AgentFinishReason.StepLimitReached, finished.reason)
        assertTrue(finished.message.parts.any { it is UIMessagePart.Notice && it.title == "重复读取已暂停" })
        assertTrue(finished.message.getTools().all { it.isExecuted })
    }

    @Test fun changedRangesAndWritesResetUnchangedReadProgress() = runTest {
        var reads = 0
        var writes = 0
        val read = tool("conversation_read") { reads++; listOf(UIMessagePart.Text("""{"title":"fixture","total":1,"messages":[]}""")) }
        val write = tool("write") { writes++; ok() }
        repeat(8) { i ->
            provider.stream {
                if (i == 3) toolCall("write-$i", write.name)
                else toolCall("read-$i", read.name, """{"conversation_id":"fixture","offset":${if (i < 3) 0 else 1}}""")
                finish()
            }
        }
        val finished = runToEnd(request(tools = listOf(read, write))).finished()
        assertEquals(7, reads)
        assertEquals(1, writes)
        assertEquals(8, provider.requests.size)
        assertEquals(AgentFinishReason.StepLimitReached, finished.reason)
    }

    private val model = Model(modelId = "test-model")
    private val provider = FakeProvider()

    @Test fun eofCannotCompleteAnOpenCallEvenIfItsCurrentArgumentsParse() = runTest {
        var checks = 0
        var runs = 0
        val read = tool("read") { runs++; ok() }.copy(needsApproval = { checks++; true })
        provider.stream {
            text("prefix")
            emit(StreamChunk.ToolCallStart("unfinished", read.name))
            emit(StreamChunk.ToolCallDelta("unfinished", inputDelta = "{}"))
            toolCall("complete", read.name)
            // EOF makes the decoder close any remaining visual blocks.
            listOf(StreamChunk.ToolCallEnd("unfinished"), StreamChunk.Finish())
                .onTransportClose().forEach { emit(it) }
        }
        val finished = runToEnd(request(tools = listOf(read))).finished()
        assertEquals(AgentFinishReason.AwaitingApproval(setOf("complete")), finished.reason)
        assertEquals(listOf("prefix"), finished.message.texts())
        assertEquals("interrupted_before_dispatch", finished.message.interruption)
        assertEquals(listOf("complete"), finished.message.activeApprovalTools().map { it.toolCallId })
        assertEquals(1, checks)
        assertEquals(0, runs)
    }

    @Test fun syntheticEndWithExplicitFinishReasonAndIntentionalDoneAreValid() = runTest {
        var calls = 0
        val read = tool("read") { calls++; ok() }
        provider.stream {
            emit(StreamChunk.ToolCallStart("a", read.name))
            emit(StreamChunk.ToolCallDelta("a", inputDelta = "{}"))
            listOf(StreamChunk.ToolCallEnd("a"), StreamChunk.Finish("tool_calls"))
                .onTransportClose().forEach { emit(it) }
        }
        provider.stream { toolCall("b", read.name); emit(StreamChunk.Finish()) }
        provider.stream { text("done"); finish() }
        val final = runToEnd(request(tools = listOf(read))).finished().message
        assertEquals(2, calls)
        assertNull(final.interruption)
        assertTrue(final.getTools().all { it.isExecuted })
    }

    @Test fun incompleteResponseDoesNotDispatchEvenAfterArgumentEnd() = runTest {
        var ran = false
        val read = tool("read") { ran = true; ok() }
        provider.stream {
            toolCall("a", read.name)
            emit(StreamChunk.Finish("incomplete:max_output_tokens"))
        }
        val result = runToEnd(request(tools = listOf(read))).finished().message
        assertFalse(ran)
        assertTrue(result.parts.isEmpty())
        assertEquals("interrupted_before_dispatch", result.interruption)
        assertEquals(1, provider.requests.size)
    }

    @Test fun missingResponseBoundaryAndLateDeltasAreNotDispatchable() = runTest {
        var ran = false
        val read = tool("read") { ran = true; ok() }
        provider.stream { toolCall("missing", read.name) }
        provider.stream {
            toolCall("late", read.name)
            emit(StreamChunk.ToolCallDelta("late", inputDelta = " "))
            finish()
        }
        repeat(2) {
            val result = runToEnd(request(tools = listOf(read))).finished().message
            assertTrue(result.parts.isEmpty())
            assertEquals("interrupted_before_dispatch", result.interruption)
        }
        assertFalse(ran)
    }

    @Test fun cancellingTheCollectorDuringAssemblyRecordsPreDispatchInterruption() = runTest {
        val building = CompletableDeferred<Unit>()
        val control = TurnControl("collector")
        val events = mutableListOf<AgentEvent>()
        provider.stream {
            emit(StreamChunk.ToolCallStart("id", "read"))
            emit(StreamChunk.ToolCallDelta("id", inputDelta = "{\"draft\":"))
            building.complete(Unit)
            awaitCancellation()
        }
        val job = launch { runAgent(request().copy(control = control), hooks).toList(events) }
        building.await()
        job.cancelAndJoin()
        assertEquals("interrupted_before_dispatch", control.interruption)
        assertFalse(events.toString().contains("draft"))
        assertTrue(events.filterIsInstance<AgentEvent.MessageUpdated>().all { it.message.getTools().isEmpty() })
    }

    @Test fun staleIdsAndMalformedProviderReceiptsCannotAlterExistingResults() = runTest {
        val previous = assistant(UIMessagePart.Tool("prior", "read", "{}", output = ok()))
        provider.stream {
            toolCall("prior", "read", """{"attempt":"overwrite"}""")
            emit(StreamChunk.ToolCallOutput("prior", "overwritten"))
            toolCall("broken", "read", "null")
            emit(StreamChunk.ToolCallOutput("broken", "result-on-invalid-input"))
            toolCall("valid", "read")
            finish()
        }
        provider.stream { text("done"); finish() }
        var count = 0
        val events = runToEnd(request(listOf(previous), listOf(tool("read") { count++; ok() })))
        val sent = provider.requests.last().messages.last()
        assertEquals(1, count)
        assertEquals(listOf("prior", "valid"), sent.getTools().map { it.toolCallId })
        assertEquals("{}", sent.tool("prior").input)
        assertEquals("ok", sent.tool("prior").outputText())
        assertFalse(events.toString().contains("overwrite"))
        assertFalse(events.toString().contains("result-on-invalid-input"))
    }

    @Test fun duplicateNonStreamingIdsDoNotReceiveEachOthersApprovals() = runTest {
        val tool = tool("read", needsApproval = true)
        provider.result(assistant(
            UIMessagePart.Tool("collision", tool.name, "{}"),
            UIMessagePart.Tool("collision", tool.name, "{}"),
            UIMessagePart.Tool("independent", tool.name, "{}"),
        ))
        val result = runToEnd(request(tools = listOf(tool), stream = false)).finished()
        assertEquals("interrupted_before_dispatch", result.message.interruption)
        assertEquals(AgentFinishReason.AwaitingApproval(setOf("independent")), result.reason)
        assertEquals(listOf("independent"), result.message.getTools().map { it.toolCallId })
    }

    @Test fun providerThatBuffersAStreamKeepsTheInterruptionWhenStreamingIsOff() = runTest {
        val empty = assistant()
        val assembly = ToolAssembly(empty)
        val handler = me.rerere.ai.ui.StreamChunkHandler(model)
        val chunks = listOf(
            StreamChunk.ToolCallStart("id", "read"),
            StreamChunk.ToolCallDelta("id", inputDelta = "{}"),
            StreamChunk.Finish(),
        )
        val message = chunks.filter(assembly::accept).fold(empty) { message, chunk ->
            handler.handle(listOf(message), chunk).single()
        }
        provider.result(assembly.seal(message, chunks.last() as StreamChunk.Finish))
        val final = runToEnd(request(stream = false)).finished().message
        assertEquals("interrupted_before_dispatch", final.interruption)
        assertTrue(final.parts.isEmpty())
        assertEquals(1, provider.requests.size)
    }

    @Test fun restoredMalformedStartedCallNeverBecomesAnEmptyRequest() = runTest {
        val marker = "partial-private-fixture"
        var runs = 0
        val read = tool("read") { runs++; ok() }
        val previous = assistant(
            UIMessagePart.Tool("bad", read.name, "{\"q\":\"$marker", startedAt = kotlin.time.Clock.System.now()),
            UIMessagePart.Tool("empty", read.name, "", startedAt = kotlin.time.Clock.System.now()),
            UIMessagePart.Tool("null", read.name, "null"),
            UIMessagePart.Tool("ok", read.name, "{}"),
        )
        provider.stream { text("done"); finish() }
        val events = runToEnd(request(listOf(previous), listOf(read)))
        assertEquals(1, runs)
        assertEquals(listOf("ok"), provider.requests.single().messages.last().getTools().map { it.toolCallId })
        assertFalse(events.toString().contains(marker))
        assertFalse(hooks.prepared.toString().contains(marker))
        assertEquals("interrupted_before_dispatch", events.finished().message.interruption)
    }

    @Test fun cancellationOfOneSdkOperationSettlesOnlyThatCall() = runTest {
        val calls = mutableListOf<String>()
        val tools = listOf(
            tool("before") { calls += "before"; ok() },
            tool("cancel") { calls += "cancel"; throw kotlinx.coroutines.CancellationException("SDK") },
            tool("after") { calls += "after"; ok() },
        )
        provider.stream { tools.forEach { toolCall(it.name, it.name) }; finish() }
        provider.stream { text("done"); finish() }
        val control = TurnControl("batch")
        val result = runToEnd(request(tools = tools).copy(control = control)).finished().message
        assertEquals(listOf("before", "cancel", "after"), calls)
        assertTrue(result.getTools().all { it.isExecuted && it.finishedAt != null && !it.isPending })
        assertEquals("ok", result.tool("before").outputText())
        assertEquals("ok", result.tool("after").outputText())
        assertEquals("""{"status":"cancel_requested"}""", result.tool("cancel").outputText())
        assertEquals(TurnPhase.COMPLETED, control.phase)
        val lifecycle = result.withToolLifecycle(kotlin.uuid.Uuid.random(), control.phase).toolLifecycle!!
        assertEquals(TurnPhase.CANCELLED, lifecycle.calls["cancel"])
        assertEquals(TurnPhase.COMPLETED, lifecycle.calls["after"])
        assertTrue(provider.requests.last().messages.last().getTools().all { it.isExecuted })
    }

    @Test fun unavailableWriteNeverReturnsToPendingOrBlocksSibling() = runTest {
        var submitted = 0
        val tools = listOf(
            tool("write", needsApproval = true) {
                submitted++
                throw ToolUnavailableException("mcp:a:write", "private diagnostic", autoRetryAllowed = true)
            },
            tool("read"),
        )
        val previous = assistant(
            UIMessagePart.Tool("a", "write", "{}", approvalState = ToolApprovalState.Approved),
            UIMessagePart.Tool("b", "read", "{}"),
        )
        provider.stream { text("check receipt"); finish() }
        val events = runToEnd(request(listOf(previous), tools).copy(runtimeTaskId = "one"))
        assertEquals(1, submitted)
        assertTrue(events.filterIsInstance<AgentEvent.MessageUpdated>().all { it.message.activeApprovalTools().isEmpty() })
        val final = events.finished()
        assertEquals(AgentFinishReason.Completed, final.reason)
        assertEquals("ok", final.message.tool("b").outputText())
        assertTrue(final.message.tool("a").outputText().contains("verify_before_retry"))
        assertFalse(provider.requests.toString().contains("private diagnostic"))
    }

    @Test fun isolatedRetryableReadMayWaitForRuntimeWithoutApproval() = runTest {
        val tool = tool("read") { throw ToolUnavailableException("mcp:a:read", "offline") }
            .copy(safeToRetryAfterUnavailable = true)
        val previous = assistant(UIMessagePart.Tool("one", "read", "{}"))
        val events = mutableListOf<AgentEvent>()
        val outcome = runCatching {
            runAgent(request(listOf(previous), listOf(tool)).copy(runtimeTaskId = "one"), hooks).toList(events)
        }
        assertTrue((outcome.exceptionOrNull() as? ToolUnavailableException)?.autoRetryAllowed == true)
        val retry = events.filterIsInstance<AgentEvent.MessageUpdated>().last().message.tool("one")
        assertNull(retry.startedAt)
        assertNull(retry.finishedAt)
        assertFalse(retry.isExecuted)
        assertEquals(ToolApprovalState.Auto, retry.approvalState)
        assertTrue(events.filterIsInstance<AgentEvent.MessageUpdated>().all { it.message.activeApprovalTools().isEmpty() })
        assertTrue(provider.requests.isEmpty())
    }

    @Test fun grantRemovedDuringSiblingStopsOnlyUnapprovedTarget() = runTest {
        var revoked = false
        val decisions = mutableListOf<Boolean>()
        val tools = listOf(
            tool("first") { revoked = true; ok() },
            tool("guarded") { decisions += currentCoroutineContext()[ExecutionApproval]!!.approved; ok() }
                .copy(needsApproval = { revoked }),
            tool("last") { decisions += currentCoroutineContext()[ExecutionApproval]!!.approved; ok() },
        )
        provider.stream { tools.forEach { toolCall(it.name, it.name) }; finish() }
        val pending = runToEnd(request(tools = tools)).finished()
        assertEquals(AgentFinishReason.AwaitingApproval(setOf("guarded")), pending.reason)
        assertNull(pending.message.tool("guarded").startedAt)
        assertTrue(decisions.isEmpty())
        provider.stream { text("done"); finish() }
        val approved = pending.message.withApproval("guarded", ToolApprovalState.Approved)
        val final = runToEnd(request(listOf(approved), tools)).finished()
        assertEquals(listOf(true, false), decisions)
        assertEquals(AgentFinishReason.Completed, final.reason)
        assertEquals(pending.message.id, final.message.id)
    }

    @Test fun dispatchGuardCanRequestOneVisibleDecisionWithoutRepromptLoop() = runTest {
        val tools = listOf(tool("write") { throw ToolApprovalRequiredException() })
        provider.stream { toolCall("call-1", "write"); finish() }
        val first = runToEnd(request(tools = tools)).finished()
        assertEquals(AgentFinishReason.AwaitingApproval(setOf("call-1")), first.reason)
        assertNull(first.message.tool("call-1").startedAt)
        assertEquals(listOf("call-1"), first.message.activeApprovalTools().map { it.toolCallId })
        provider.stream { text("denied"); finish() }
        val approved = first.message.withApproval("call-1", ToolApprovalState.Approved)
        val final = runToEnd(request(listOf(approved), tools)).finished()
        assertEquals(AgentFinishReason.Completed, final.reason)
        assertTrue(final.message.tool("call-1").outputText().contains("permission_denied"))
    }

    @Test fun policyFailureAndOversizeExceptionsAreCompactAndNeverAuthorize() = runTest {
        val marker = "Bearer private"
        var called = false
        val tools = listOf(
            tool("badPolicy") { called = true; ok() }.copy(needsApproval = { error(marker) }),
            tool("noisy") { error(marker + "x".repeat(100_000)) },
            tool("last"),
        )
        provider.stream { tools.forEach { toolCall(it.name, it.name) }; finish() }
        provider.stream { text("done"); finish() }
        val final = runToEnd(request(tools = tools)).finished()
        assertFalse(called)
        assertEquals("ok", final.message.tool("last").outputText())
        assertTrue(final.message.tool("badPolicy").outputText().contains("approval_check_failed"))
        assertTrue(final.message.tool("noisy").outputText().length < 200)
        assertFalse(provider.requests.toString().contains(marker))
    }

    @Test fun cancellingOneOfTwoConcurrentTurnsCannotTouchTheSameCallIdInTheOther() = runTest {
        val started = List(2) { CompletableDeferred<Unit>() }
        val resume = CompletableDeferred<Unit>()
        val owners = List(2) { TurnControl("turn-$it") }
        val events = List(2) { mutableListOf<AgentEvent>() }
        val jobs = List(2) { index ->
            val provider = FakeProvider()
            val tool = tool("same-name") {
                started[index].complete(Unit)
                resume.await()
                listOf(UIMessagePart.Text("owner-$index"))
            }
            val pending = assistant(UIMessagePart.Tool("same-id", tool.name, "{}"))
            provider.stream { text("done"); finish() }
            val input = request(listOf(pending), listOf(tool)).copy(provider = provider, control = owners[index])
            launch { runAgent(input, RecordingHooks(model)).toList(events[index]) }
        }
        started.forEach { it.await() }
        assertEquals("cancel_requested", owners[0].interrupt())
        jobs[0].cancelAndJoin()
        resume.complete(Unit)
        jobs[1].join()
        assertEquals(TurnPhase.INTERRUPTED, owners[0].phase)
        assertFalse(events[0].toString().contains("owner-"))
        assertEquals(TurnPhase.COMPLETED, owners[1].phase)
        assertEquals("owner-1", events[1].finished().message.tool("same-id").outputText())
        events.flatten().filterIsInstance<AgentEvent.MessageUpdated>().forEach {
            assertTrue(it.message.activeApprovalTools().isEmpty())
        }
    }

    @Test fun malformedDirectoryReceiptsCannotReachTheProviderThroughACompletedTool() = runTest {
        val invalid = UIMessagePart.Tool(
            "bad", "infoset_tool_directory",
            """{"action":"execute","tool_name":"read","arguments":null}""",
            output = listOf(UIMessagePart.Text("bad-receipt")),
        )
        provider.stream { text("done"); finish() }
        runToEnd(request(listOf(assistant(UIMessagePart.Text("saved"), invalid))))
        val sent = provider.requests.single().messages.last()
        assertEquals(listOf("saved"), sent.texts())
        assertTrue(sent.getTools().isEmpty())
        assertFalse(sent.toString().contains("bad-receipt"))
    }

    @Test fun guardedDirectoryKeepsOnlyValidSchemaVersionUntilDispatch() = runTest {
        val dispatched = mutableListOf<String>()
        val directory = tool("infoset_tool_directory") { raw ->
            dispatched += raw.jsonObject.getValue("schema_version").jsonPrimitive.content
            ok()
        }
        val hash = "0123456789abcdef".repeat(2)
        val marker = "untrusted-opaque-payload"
        provider.stream {
            for (version in listOf(hash, marker)) {
                toolCall(if (version == hash) "valid" else "invalid", directory.name,
                    """{"action":"execute","tool_name":"infoset_vault_read","arguments":{},"schema_version":"$version"}""")
            }
            finish()
        }
        provider.stream { text("done"); finish() }
        val events = runToEnd(request(tools = listOf(directory)))
        assertEquals(listOf(hash), dispatched)
        assertFalse(provider.requests.toString().contains(marker))
        assertFalse(events.toString().contains(marker))
        assertFalse(events.finished().message.tool("valid").input.contains(hash))
    }

    @Test fun interruptedDirectoryInputNeverDispatches() = runTest {
        var calls = 0
        val directory = tool("infoset_tool_directory") { calls++; ok() }
        provider.stream {
            text("partial")
            toolCall("a", directory.name, "null")
            toolCall("b", directory.name, """{"action":"execute","tool_name":""")
            finish()
        }
        val events = runToEnd(request(tools = listOf(directory)))
        assertEquals(0, calls)
        assertTrue(events.finished().message.getTools().isEmpty())
        assertFalse(events.toString().contains("受保护的私密操作"))
    }

    @Test fun interruptedPostToolReadCannotBlockOrPublishIntoTheNextTurn() = kotlinx.coroutines.runBlocking {
        val blocking = CompletableDeferred<Unit>()
        val released = java.util.concurrent.CountDownLatch(1)
        val returned = CompletableDeferred<Unit>()
        val control = TurnControl("interrupted-post-tool")
        val events = mutableListOf<AgentEvent>()
        var calls = 0
        val search = tool("search") { calls++; ok() }
        provider.stream { toolCall("a", "search"); finish() }
        provider.stream {
            blocking.complete(Unit)
            try {
                released.await(10, java.util.concurrent.TimeUnit.SECONDS)
                text("late text")
                toolCall("b", "search")
                finish()
            } finally {
                returned.complete(Unit)
            }
        }
        provider.stream { text("new reply"); finish() }
        val old = launch { runAgent(request(tools = listOf(search)).copy(control = control), hooks).toList(events) }
        try {
            kotlinx.coroutines.withTimeout(4000) {
                blocking.await()
                control.interrupt()
                old.cancelAndJoin()
                val next = runToEnd(request(messages = listOf(UIMessage.user("new"))).copy(control = TurnControl("new")))
                assertEquals("new reply", next.finished().message.toText())
                assertFalse(returned.isCompleted)
            }
        } finally {
            released.countDown()
        }
        kotlinx.coroutines.withTimeout(3000) { returned.await() }
        assertEquals(1, calls)
        assertEquals(3, provider.requests.size)
        assertFalse(events.toString().contains("late text"))
        assertTrue(events.filterIsInstance<AgentEvent.MessageUpdated>().any { e ->
            e.message.getTools().any { it.toolCallId == "a" && it.isExecuted }
        })
    }

    @Test fun interruptedTextKeepsOnlyPublishedPrefix() = runTest {
        val control = TurnControl("text")
        val seen = mutableListOf<String>()
        provider.stream {
            text("prefix")
            control.interrupt()
            text("forbidden tail")
            finish()
        }
        val failure = runCatching {
            runAgent(request().copy(control = control), hooks).collect { event ->
                if (event is AgentEvent.MessageUpdated) seen += event.message.toText()
            }
        }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
        assertTrue(seen.any { it.contains("prefix") })
        assertFalse(seen.any { it.contains("forbidden tail") })
    }

    @Test fun partialToolCannotReachApprovalAfterInterrupt() = runTest {
        val control = TurnControl("partial")
        var calls = 0
        val directory = tool("infoset_tool_directory") { calls++; ok() }
        provider.stream {
            emit(StreamChunk.ToolCallStart("one", directory.name))
            emit(StreamChunk.ToolCallDelta("one", inputDelta = """{"action":"""))
            control.interrupt()
            emit(StreamChunk.ToolCallEnd("one"))
            finish()
        }
        runCatching { runToEnd(request(tools = listOf(directory)).copy(control = control)) }
        assertEquals("interrupted_before_dispatch", control.interruption)
        assertEquals(0, calls)
        assertEquals(1, provider.requests.size)
    }

    @Test fun lateToolReturnHasNoFollowupCall() = runTest {
        val audit = mutableListOf<String>()
        val control = TurnControl("flight") { _, status -> audit += status }
        val tools = listOf(tool("first") { control.interrupt(); ok() }, tool("second") { error("must not run") })
        provider.stream { toolCall("one", "first"); toolCall("two", "second"); finish() }
        val failure = runCatching { runToEnd(request(tools = tools).copy(control = control)) }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
        assertEquals("cancel_requested", control.interruption)
        assertEquals(1, audit.size)
        assertEquals(1, provider.requests.size)
    }

    @Test fun oldApprovalCannotReopenClosedGeneration() = runTest {
        val control = TurnControl("approval")
        var calls = 0
        val tools = listOf(tool("confirm", needsApproval = true) { calls++; ok() })
        provider.stream { toolCall("one", "confirm"); finish() }
        val waiting = runToEnd(request(tools = tools).copy(control = control)).finished().message
        assertEquals(TurnPhase.AWAITING_APPROVAL, control.phase)
        control.interrupt()
        val resumed = waiting.withApproval("one", ToolApprovalState.Approved)
        val failure = runCatching { runToEnd(request(listOf(resumed), tools).copy(control = control)) }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
        assertEquals(0, calls)
    }

    private val hooks = RecordingHooks(model)

    private fun request(
        messages: List<UIMessage> = listOf(UIMessage.user("hi")),
        tools: List<Tool> = emptyList(),
        stream: Boolean = true,
        maxSteps: Int = 256,
        retry: RetryPolicy = RetryPolicy.NONE,
    ) = AgentRequest(
        provider = provider,
        providerSetting = ProviderSetting.OpenAI(),
        messages = messages,
        tools = tools,
        stream = stream,
        maxSteps = maxSteps,
        retry = retry,
    )

    private suspend fun runToEnd(
        request: AgentRequest = request(),
        hooks: AgentHooks = this.hooks,
    ) = runAgent(request, hooks).toList()

    // 模拟会改内容的输出转换：给这一步新增的文本加后缀，之前步骤的文本不能被重复处理，也不能漏掉
    private val suffixHooks = object : AgentHooks by hooks {
        override suspend fun finishStep(message: UIMessage, newPartsFrom: Int) = message.copy(
            parts = message.parts.mapIndexed { index, part ->
                if (index >= newPartsFrom && part is UIMessagePart.Text) part.copy(text = part.text + "!") else part
            }
        )
    }

    @Test
    fun `reply without tool calls completes after one request`() = runTest {
        provider.stream {
            text("hello")
            finish()
        }

        val events = runToEnd()

        val finished = events.finished()
        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertEquals(listOf("hello"), finished.message.texts())
        assertEquals(MessageRole.ASSISTANT, finished.message.role)
        assertEquals(model.id, finished.message.modelId)
        assertNotNull(finished.message.finishedAt)
        assertEquals(1, provider.requests.size)
        // 第一步还没有内容的助手消息不能发给模型
        assertEquals(listOf(MessageRole.USER), hooks.prepared.single().map { it.role })
        assertEquals(setOf(finished.message.id), events.messageIds())
    }

    @Test
    fun `empty provider completion is a failed attempt and retries the same step`() = runTest {
        val failures = mutableListOf<Throwable>()
        val fallbackHooks = object : AgentHooks by hooks {
            override suspend fun onStepRequestFailed(error: Throwable): Boolean {
                failures += error
                return failures.size == 1
            }
        }
        provider.stream { finish() }
        provider.stream {
            text("fallback answer")
            finish()
        }

        val events = runToEnd(hooks = fallbackHooks)

        assertEquals(listOf("fallback answer"), events.finished().message.texts())
        assertEquals(2, provider.requests.size)
        assertEquals(1, failures.size)
        assertTrue(failures.single().message.orEmpty().contains("no visible answer content"))
    }

    @Test
    fun `provider model metadata is persisted independently from assistant self description`() = runTest {
        val evidenceHooks = object : AgentHooks by hooks {
            override suspend fun prepareStep(messages: List<UIMessage>) = StepRequest(
                messages = messages,
                params = TextGenerationParams(model = model),
                modelCallContext = ModelCallContext(
                    configuredModel = "configured-alias",
                    attemptId = "attempt-2",
                    fallbackFrom = "gpt-old",
                    fallbackReason = "MODEL_UNAVAILABLE",
                ),
            )
        }
        provider.stream {
            text("I am definitely the wrong-model")
            emit(StreamChunk.Finish(
                finishReason = "stop",
                responseId = "resp-42",
                model = "provider-resolved-model",
                modelEvidenceSource = "response.model",
            ))
        }

        val call = runToEnd(hooks = evidenceHooks).finished().message.modelCalls.single()

        assertEquals("configured-alias", call.configuredModel)
        assertEquals("test-model", call.requestedModel)
        assertEquals("provider-resolved-model", call.actualModel)
        assertEquals("response.model", call.actualModelEvidenceSource)
        assertEquals("resp-42", call.responseId)
        assertEquals("gpt-old", call.fallbackFrom)
        assertEquals("test-model", call.fallbackTo)
        assertEquals("attempt-2", call.attemptId)
    }

    @Test
    fun `request model stays unconfirmed when provider omits actual model`() = runTest {
        provider.stream {
            text("I claim to be provider-resolved-model")
            emit(StreamChunk.Finish(finishReason = "stop", responseId = "resp-no-model"))
        }

        val call = runToEnd().finished().message.modelCalls.single()

        assertEquals("test-model", call.requestedModel)
        assertNull(call.actualModel)
        assertNull(call.actualModelEvidenceSource)
        assertEquals(mapOf("response.id" to "resp-no-model"), call.providerEvidence)
    }

    @Test
    fun truncatedDirectoryNeverReachesApprovalOrDispatch() = runTest {
        var calls = 0
        val directory = tool("infoset_tool_directory") { calls++; emptyList() }
        provider.stream {
            toolCall("broken", "infoset_tool_directory", """{"action":"execute","tool_name":"historical_import","arguments":""")
            finish()
        }
        val result = runToEnd(request(tools = listOf(directory))).finished().message
        assertEquals(0, calls)
        assertTrue(result.getTools().isEmpty())
        assertEquals("interrupted_before_dispatch", result.interruption)
        assertTrue(result.texts().isEmpty())
    }

    @Test
    fun `tool results go back to the model inside the same assistant message`() = runTest {
        val received = mutableListOf<JsonElement>()
        val search = tool("search") { args ->
            received += args
            listOf(UIMessagePart.Text("result"))
        }
        provider.stream {
            toolCall("call-1", "search", """{"q":"kotlin"}""")
            finish()
        }
        provider.stream {
            text("answer")
            finish()
        }

        val finished = runToEnd(request(tools = listOf(search))).finished()

        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertEquals("kotlin", received.single().jsonObject["q"]?.jsonPrimitive?.content)
        assertEquals("result", finished.message.tool("call-1").outputText())
        assertEquals(listOf("answer"), finished.message.texts())
        // 第二步发给模型的是带工具结果的同一条助手消息，工具声明来自 AgentRequest
        val second = provider.requests[1]
        assertEquals(finished.message.id, second.messages.last().id)
        assertTrue(second.messages.last().tool("call-1").isExecuted)
        assertEquals(listOf("search"), second.params.tools.map { it.name })
        // 第二步新生成的 part 从工具调用之后开始
        assertEquals(listOf(0, 1), hooks.newPartsFrom)
    }

    @Test
    fun `composer selected tool subset is declared while full authorized set remains executable`() = runTest {
        val search = tool("search") { ok() }
        val write = tool("write") { ok() }
        val selectedHooks = object : AgentHooks by hooks {
            override suspend fun prepareStep(messages: List<UIMessage>) = StepRequest(
                messages = messages,
                params = TextGenerationParams(model = model, tools = listOf(search)),
                toolSelectionApplied = true,
            )
        }
        provider.stream {
            text("answer")
            finish()
        }

        runToEnd(request(tools = listOf(search, write)), selectedHooks)

        assertEquals(listOf("search"), provider.requests.single().params.tools.map { it.name })
    }

    @Test
    fun `a tool needing approval holds back the whole batch`() = runTest {
        val executed = mutableListOf<String>()
        val tools = listOf(
            tool("write", needsApproval = true) {
                executed += "write"
                ok()
            },
            tool("read") {
                executed += "read"
                ok()
            },
        )
        provider.stream {
            toolCall("call-1", "write")
            toolCall("call-2", "read")
            finish()
        }

        val finished = runToEnd(request(tools = tools)).finished()

        assertEquals(AgentFinishReason.AwaitingApproval(setOf("call-1")), finished.reason)
        assertEquals(ToolApprovalState.Pending, finished.message.tool("call-1").approvalState)
        assertEquals(ToolApprovalState.Auto, finished.message.tool("call-2").approvalState)
        assertTrue(executed.isEmpty())
        assertEquals(1, provider.requests.size)
    }

    @Test
    fun `resuming after approval runs every remaining tool in call order`() = runTest {
        val executed = mutableListOf<String>()
        val tools = listOf(
            tool("write", needsApproval = true) {
                executed += "write"
                ok()
            },
            tool("read") {
                executed += "read"
                ok()
            },
        )
        val user = UIMessage.user("hi")
        provider.stream {
            toolCall("call-1", "write")
            toolCall("call-2", "read")
            finish()
        }
        val waiting = runToEnd(request(messages = listOf(user), tools = tools)).finished().message

        provider.stream {
            text("done")
            finish()
        }
        val approved = waiting.withApproval("call-1", ToolApprovalState.Approved)
        val finished = runToEnd(request(messages = listOf(user, approved), tools = tools)).finished()

        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertEquals(listOf("write", "read"), executed)
        assertEquals(waiting.id, finished.message.id)
        assertTrue(provider.requests[1].messages.last().getTools().all { it.isExecuted })
    }

    @Test
    fun `resuming re-checks approval for tools that have not been decided`() = runTest {
        var executed = false
        val tools = listOf(tool("shell", needsApproval = true) {
            executed = true
            ok()
        })
        val message = assistant(UIMessagePart.Tool("call-1", "shell", "{}"))

        val finished = runToEnd(request(messages = listOf(UIMessage.user("hi"), message), tools = tools)).finished()

        assertEquals(AgentFinishReason.AwaitingApproval(setOf("call-1")), finished.reason)
        assertFalse(executed)
        assertTrue(provider.requests.isEmpty())
    }

    @Test
    fun `denied and answered tools get outputs without executing`() = runTest {
        val executed = mutableListOf<String>()
        val tools = listOf(
            tool("ask_user", needsApproval = true) {
                executed += "ask_user"
                ok()
            },
            tool("delete", needsApproval = true) {
                executed += "delete"
                ok()
            },
        )
        val message = assistant(
            UIMessagePart.Tool("call-1", "ask_user", "{}", approvalState = ToolApprovalState.Answered("blue")),
            UIMessagePart.Tool("call-2", "delete", "{}", approvalState = ToolApprovalState.Denied("too risky")),
        )
        provider.stream {
            text("ok")
            finish()
        }

        val finished = runToEnd(request(messages = listOf(UIMessage.user("hi"), message), tools = tools)).finished()

        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertEquals("blue", finished.message.tool("call-1").outputText())
        assertTrue(finished.message.tool("call-2").outputText().contains("too risky"))
        assertTrue(executed.isEmpty())
        // 没有真正运行的工具不计时
        assertNull(finished.message.tool("call-1").startedAt)
        assertNull(finished.message.tool("call-2").startedAt)
    }

    @Test
    fun `stopping during tool execution keeps results of tools that already ran`() = runTest {
        val secondStarted = CompletableDeferred<Unit>()
        val tools = listOf(
            tool("first") { listOf(UIMessagePart.Text("first done")) },
            tool("second") {
                secondStarted.complete(Unit)
                awaitCancellation()
            },
        )
        provider.stream {
            toolCall("call-1", "first")
            toolCall("call-2", "second")
            finish()
        }

        val events = mutableListOf<AgentEvent>()
        val job = launch { runAgent(request(tools = tools), hooks).toList(events) }
        secondStarted.await()
        job.cancelAndJoin()

        val last = (events.last() as AgentEvent.MessageUpdated).message
        assertEquals("first done", last.tool("call-1").outputText())
        assertNotNull(last.tool("call-1").startedAt)
        assertNotNull(last.tool("call-1").finishedAt)
        assertFalse(last.tool("call-2").isExecuted)
        // 开始执行时就写入了 startedAt，界面能实时计时
        assertNotNull(last.tool("call-2").startedAt)
        assertNull(last.tool("call-2").finishedAt)
    }

    @Test
    fun `a non cooperative tool releases the turn and cannot commit or start a successor`() = runTest {
        val start = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val late = CompletableDeferred<Unit>()
        var continued = false
        val tools = listOf(
            tool("slow") {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    start.complete(Unit)
                    release.await()
                    late.complete(Unit)
                    listOf(UIMessagePart.Text("ignored late result"))
                }
            },
            tool("next") {
                continued = true
                ok()
            },
        )
        provider.stream {
            toolCall("a", "slow")
            toolCall("b", "next")
            finish()
        }
        val events = mutableListOf<AgentEvent>()
        val job = launch { runAgent(request(tools = tools), hooks).toList(events) }
        start.await()
        try {
            job.cancelAndJoin()
            assertFalse(continued)
        } finally {
            release.complete(Unit)
        }
        late.await()
        assertFalse(events.toString().contains("ignored late result"))
        assertFalse(continued)
        assertEquals(1, provider.requests.size)
    }

    @Test
    fun `missing diary kind reaches the provider as a safe error and fails closed on retries`() = runTest {
        val name = "infoset_tool_directory"
        var called = 0
        val directory = tool(name) {
            called++
            ok()
        }
        val bad = """{"action":"execute","tool_name":"infoset_vault_append","arguments":{"body":"private-fixture"}}"""
        provider.stream {
            toolCall("a", name, bad)
            finish()
        }
        provider.stream {
            toolCall("b", name, bad)
            finish()
        }
        val events = runToEnd(request(tools = listOf(directory)))
        assertEquals(0, called)
        assertEquals(2, provider.requests.size)
        assertTrue(provider.requests.last().messages.last().tool("a").outputText().contains("INVALID_ARGUMENT"))
        assertFalse(events.toString().contains("private-fixture"))
    }

    @Test
    fun `only the next live step sees a verified diary receipt`() = runTest {
        val ref = java.util.UUID.randomUUID()
        val receipt = me.rerere.ai.core.vaultWriteReceipt(ref, 1234)
        val directory = tool("infoset_tool_directory") { raw ->
            val args = raw.jsonObject.getValue("arguments").jsonObject
            check(args["requestId"] != null && args.getValue("use_authorized_record").toString() == "false")
            listOf(UIMessagePart.Text(receipt))
        }
        val input = """{"action":"execute","tool_name":"infoset_vault_append","arguments":{"kind":"journal","use_authorized_record":false}}"""
        provider.stream {
            toolCall("a", directory.name, input)
            finish()
        }
        provider.stream {
            text("ok")
            finish()
        }
        val events = runToEnd(request(tools = listOf(directory)))
        assertEquals(receipt, provider.requests.last().messages.last().tool("a").outputText())
        assertEquals("已写入", events.finished().message.tool("a").outputText())
        assertFalse(events.toString().contains(ref.toString()))
        assertFalse(hooks.prepared.toString().contains(ref.toString()))
    }

    @Test
    fun `tool failures are reported to the model and the run continues`() = runTest {
        val tools = listOf(tool("broken") { throw IllegalStateException("disk full") })
        provider.stream {
            toolCall("call-1", "broken")
            finish()
        }
        provider.stream {
            text("sorry")
            finish()
        }

        val finished = runToEnd(request(tools = tools)).finished()

        val output = finished.message.tool("call-1").outputText()
        assertTrue(output.contains("IllegalStateException"))
        assertTrue(output.contains("disk full"))
        assertEquals(AgentFinishReason.Completed, finished.reason)
    }

    @Test
    fun `invalid calls are dropped and well formed unknown tools are reported`() = runTest {
        var executed = false
        val tools = listOf(tool("search") {
            executed = true
            ok()
        })
        provider.stream {
            toolCall("call-1", "search", "{bad")
            toolCall("call-2", "missing")
            finish()
        }
        provider.stream {
            text("ok")
            finish()
        }

        val message = runToEnd(request(tools = tools)).finished().message

        assertEquals("interrupted_before_dispatch", message.interruption)
        assertEquals(listOf("call-2"), message.getTools().map { it.toolCallId })
        assertFalse(provider.requests.toString().contains("{bad"))
        assertTrue(message.tool("call-2").outputText().contains("Tool missing not found"))
        assertFalse(executed)
    }

    @Test
    fun `vault rejects malformed extra and inherited calls without exposing input or executing`() = runTest {
        val marker = "synthetic-private-input"
        var invocations = 0
        val tools = listOf("infoset_vault_read", "gateway__read_decrypted_by_source_tag").map { name ->
            tool(name) {
                invocations++
                ok()
            }
        }
        provider.stream {
            toolCall("bad", tools.first().name, "{$marker")
            toolCall("extra", tools.first().name, """{"extra":"$marker"}""")
            toolCall("legacy", tools.last().name)
            finish()
        }
        provider.stream {
            text("ok")
            finish()
        }

        val events = runToEnd(request(tools = tools))
        assertEquals(0, invocations)
        assertFalse(events.toString().contains(marker))
        assertFalse(hooks.prepared.toString().contains(marker))
        assertTrue(provider.requests.last().messages.last().getTools().all { it.input == "{}" })
    }

    @Test
    fun `vault sends only fixed statuses for exceptions approvals and unexpected results`() = runTest {
        val marker = "synthetic-private-result"
        val read = tool("infoset_vault_read") { throw IllegalStateException(marker) }
        val append = tool("infoset_vault_append") { args ->
            assertEquals("journal", args.jsonObject["kind"]?.jsonPrimitive?.content)
            listOf(UIMessagePart.Text(marker))
        }
        val organize = tool("infoset_vault_organize") { listOf(UIMessagePart.Text("已整理")) }
        val message = assistant(
            UIMessagePart.Tool("throws", read.name, "{}"),
            UIMessagePart.Tool("returns", append.name, """{"kind":"journal"}"""),
            UIMessagePart.Tool("success", organize.name, """{"change":"title"}"""),
            UIMessagePart.Tool("answer", read.name, "{}", approvalState = ToolApprovalState.Answered(marker)),
            UIMessagePart.Tool("denial", read.name, "{}", approvalState = ToolApprovalState.Denied(marker)),
        )
        provider.stream {
            text("ok")
            finish()
        }
        val events = runToEnd(request(messages = listOf(message), tools = listOf(read, append, organize)))
        val results = provider.requests.single().messages.single().getTools().map { it.outputText() }
        assertEquals(listOf("私密操作暂不可用", "受保护的私密操作", "已整理", "私密操作暂不可用", "私密操作暂不可用"), results)
        assertFalse(events.toString().contains(marker))
        assertFalse(hooks.prepared.toString().contains(marker))
    }

    @Test
    fun `vault metadata refs reach only the next live provider step and never durable messages`() = runTest {
        val ref = "31bb7f3c-310e-4bb7-8ceb-c72d5d23b16b"
        val args = """{"action":"execute","tool_name":"infoset_vault_search","arguments":{}}"""
        val directory = tool("infoset_tool_directory") {
            listOf(UIMessagePart.Text("""{"count":1,"matches":[{"ref":"$ref","kind":"journal"}]}"""))
        }
        provider.stream {
            toolCall("lookup", directory.name, args)
            finish()
        }
        provider.stream {
            text("ok")
            finish()
        }
        val events = runToEnd(request(tools = listOf(directory)))
        assertTrue(provider.requests.last().messages.last().tool("lookup").outputText().contains(ref))
        assertFalse(events.toString().contains(ref))
        assertFalse(hooks.prepared.toString().contains(ref))
        assertFalse(events.finished().message.toString().contains(ref))
    }

    @Test
    fun `only validated private task status reaches the next step`() = runTest {
        val ref = "31bb7f3c-310e-4bb7-8ceb-c72d5d23b16b"
        val args = """{"action":"execute","tool_name":"infoset_vault_intent","arguments":{"action":"status","ref":"$ref"}}"""
        val receipt = """{"ref":"$ref","version":2,"taskId":"visible-plan","state":"IN_PROGRESS","completedSteps":1,"totalSteps":3}"""
        var count = 0
        val directory = tool("infoset_tool_directory") {
            val reply = if (++count == 1) receipt else receipt.dropLast(1) + ""","body":"synthetic-secret"}"""
            listOf(UIMessagePart.Text(reply))
        }
        provider.stream {
            toolCall("status-ok", directory.name, args)
            toolCall("status-bad", directory.name, args)
            finish()
        }
        provider.stream { text("ok"); finish() }
        val events = runToEnd(request(tools = listOf(directory)))
        val live = provider.requests.last().messages.last()
        assertEquals(receipt, live.tool("status-ok").outputText())
        assertEquals("受保护的私密操作", live.tool("status-bad").outputText())
        assertFalse(provider.requests.toString().contains("synthetic-secret"))
        assertFalse(events.toString().contains("synthetic-secret"))
        assertFalse(events.finished().message.toString().contains("visible-plan"))
        assertFalse(events.finished().message.toString().contains(ref))
    }

    @Test
    fun `directory vault rejects malformed args and shields failed outputs`() = runTest {
        val marker = "synthetic-private-error"
        var calls = 0
        val directory = tool("infoset_tool_directory") {
            calls++
            error(marker)
        }
        provider.stream {
            toolCall(
                "invalid",
                directory.name,
                """{"action":"execute","tool_name":"infoset_vault_read","arguments":"$marker"}"""
            )
            toolCall(
                "valid",
                directory.name,
                """{"action":"execute","tool_name":"infoset_vault_read","arguments":{}}"""
            )
            finish()
        }
        provider.stream {
            text("ok")
            finish()
        }
        val events = runToEnd(request(tools = listOf(directory)))
        assertEquals(1, calls)
        assertFalse(events.toString().contains(marker))
        assertFalse(provider.requests.toString().contains(marker))
    }

    @Test
    fun `a tool returning nothing still counts as executed and does not run again`() = runTest {
        var runs = 0
        val tools = listOf(tool("silent") {
            runs++
            emptyList()
        })
        provider.stream {
            toolCall("call-1", "silent")
            finish()
        }
        provider.stream {
            toolCall("call-2", "silent")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val message = runToEnd(request(tools = tools)).finished().message

        assertEquals(2, runs)
        assertTrue(message.getTools().all { it.isExecuted })
    }

    @Test
    fun `pausing after tools ends the run before the next request and a rerun continues`() = runTest {
        val pausing = object : AgentHooks by hooks {
            val asked = mutableListOf<UIMessage>()

            override suspend fun shouldPause(message: UIMessage): Boolean {
                asked += message
                return true
            }
        }
        provider.stream {
            toolCall("call-1", "search")
            finish()
        }

        val paused = runToEnd(request(tools = listOf(tool("search"))), pausing).finished()

        assertEquals(AgentFinishReason.Paused, paused.reason)
        assertTrue(paused.message.tool("call-1").isExecuted)
        assertEquals(1, provider.requests.size)
        assertTrue(pausing.asked.single().tool("call-1").isExecuted)

        // 接着这条消息再运行：工具已经执行完，不会还没请求模型就再次暂停
        provider.stream {
            text("done")
            finish()
        }
        val finished = runToEnd(
            request(messages = listOf(UIMessage.user("hi"), paused.message), tools = listOf(tool("search"))),
            pausing,
        ).finished()

        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertEquals(listOf("done"), finished.message.texts())
        assertEquals(1, pausing.asked.size)
    }

    @Test
    fun `step limit ends the run after the last request's tools are executed`() = runTest {
        provider.stream {
            toolCall("call-1", "search")
            finish()
        }

        val finished = runToEnd(request(tools = listOf(tool("search")), maxSteps = 1)).finished()

        assertEquals(AgentFinishReason.StepLimitReached, finished.reason)
        assertTrue(finished.message.tool("call-1").isExecuted)
        assertEquals(1, provider.requests.size)
    }

    @Test
    fun `finishStep only has to process the parts produced by the current step`() = runTest {
        provider.stream {
            text("checking")
            toolCall("call-1", "search")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val message = runToEnd(request(tools = listOf(tool("search"))), suffixHooks).finished().message

        assertEquals(listOf("checking!", "done!"), message.texts())
        // 下一步发给模型的是处理后的内容
        assertEquals(listOf("checking!"), provider.requests[1].messages.last().texts())
    }

    @Test
    fun `preview output is only emitted and never merged back into the step`() = runTest {
        val previewHooks = object : AgentHooks by hooks {
            override suspend fun previewStep(message: UIMessage, newPartsFrom: Int) = message.copy(
                parts = message.parts.map { part ->
                    if (part is UIMessagePart.Text) part.copy(text = part.text.uppercase()) else part
                }
            )
        }
        provider.stream {
            emit(StreamChunk.TextStart("text"))
            emit(StreamChunk.TextDelta("text", "hel"))
            emit(StreamChunk.TextDelta("text", "lo"))
            emit(StreamChunk.TextEnd("text"))
            finish()
        }

        val events = runToEnd(hooks = previewHooks)

        val previews = events.filterIsInstance<AgentEvent.MessageUpdated>().dropLast(1).map { it.message.texts() }
        assertTrue(listOf("HEL") in previews)
        assertTrue(listOf("HELLO") in previews)
        // 这一步结束时拿到的是原始内容，预览时的改动不会混进去
        assertEquals(listOf("hello"), events.finished().message.texts())
    }

    @Test
    fun `usage accumulates across steps while context tokens follow the last request`() = runTest {
        provider.stream {
            toolCall("call-1", "search")
            usage(100, 10)
            finish()
        }
        provider.stream {
            text("answer")
            usage(150, 20)
            finish()
        }

        val message = runToEnd(request(tools = listOf(tool("search")))).finished().message

        assertEquals(250, message.usage?.promptTokens)
        assertEquals(30, message.usage?.completionTokens)
        assertEquals(TokenUsage(promptTokens = 150, completionTokens = 20, totalTokens = 170), message.lastUsage)
        assertEquals(2, message.stepCount)
        assertNotNull(message.generationTimeMs)
    }

    @Test
    fun `stream retry starts the step over and keeps the message id`() = runTest {
        provider.stream {
            text("partial")
            throw IOException("connection reset")
        }
        provider.stream {
            text("full")
            finish()
        }

        val events = runToEnd(request(retry = RetryPolicy.NETWORK))

        val retrying = events.filterIsInstance<AgentEvent.Retrying>().single()
        assertEquals(1, retrying.attempt.retry)
        assertEquals(3, retrying.attempt.maxRetries)
        val finished = events.finished()
        assertEquals(listOf("full"), finished.message.texts())
        assertEquals(setOf(finished.message.id), events.messageIds())
        assertEquals(2, provider.requests.size)
    }

    @Test
    fun `routing fallback after a partial step replaces the preview under one message id`() = runTest {
        provider.stream {
            text("incomplete draft")
            throw IOException("provider unavailable")
        }
        provider.stream {
            text("completed reply")
            finish()
        }
        var fallbacks = 0
        val routingHooks = object : AgentHooks by hooks {
            override suspend fun onStepRequestFailed(error: Throwable): Boolean = ++fallbacks == 1
        }
        val events = runToEnd(hooks = routingHooks)
        assertEquals(1, fallbacks)
        assertEquals(2, provider.requests.size)
        assertEquals(listOf("completed reply"), events.finished().message.texts())
        assertEquals(setOf(events.finished().message.id), events.messageIds())
    }

    @Test
    fun `failures in the collector are not retried as network errors`() = runTest {
        provider.stream {
            text("hello")
            finish()
        }

        val error = runCatching {
            runAgent(request(retry = RetryPolicy.NETWORK), hooks).collect { event ->
                if (event is AgentEvent.MessageUpdated) throw IOException("ui failed")
            }
        }.exceptionOrNull()

        assertTrue(error is IOException)
        assertEquals("ui failed", error?.message)
        assertEquals(1, provider.requests.size)
    }

    @Test
    fun `errors other than network failures are not retried`() = runTest {
        provider.stream { throw IllegalArgumentException("bad request") }

        val error = runCatching { runToEnd(request(retry = RetryPolicy.NETWORK)) }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertEquals(1, provider.requests.size)
    }

    @Test
    fun `non-streaming steps merge into the same message`() = runTest {
        provider.result(
            assistant(UIMessagePart.Text("let me search"), UIMessagePart.Tool("call-1", "search", "{}")),
            usage = TokenUsage(promptTokens = 10, completionTokens = 2),
        )
        provider.result(
            UIMessage.assistant("answer"),
            usage = TokenUsage(promptTokens = 20, completionTokens = 3),
        )

        val events = runToEnd(request(tools = listOf(tool("search")), stream = false))

        val finished = events.finished()
        val message = finished.message
        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertTrue(message.tool("call-1").isExecuted)
        assertEquals(listOf("let me search", "answer"), message.texts())
        assertEquals(30, message.usage?.promptTokens)
        assertEquals(TokenUsage(promptTokens = 20, completionTokens = 3), message.lastUsage)
        assertEquals(setOf(message.id), events.messageIds())
    }

    @Test
    fun `non-streaming text after a step that ended with text is still transformed`() = runTest {
        provider.result(assistant(UIMessagePart.Tool("call-1", "search", "{}"), UIMessagePart.Text("before")))
        provider.result(UIMessage.assistant("after"))

        val message = runToEnd(request(tools = listOf(tool("search")), stream = false), suffixHooks)
            .finished().message

        assertEquals(listOf("before!", "after!"), message.texts())
    }

    @Test
    fun `pending parts start a new turn and go out with the first request`() = runTest {
        val noticeHooks = PendingHooks(hooks, listOf(notice("a")))
        provider.stream {
            text("seen")
            finish()
        }

        val events = runToEnd(hooks = noticeHooks)

        val message = events.finished().message
        assertEquals(notice("a"), message.parts.first())
        assertEquals(listOf("seen"), message.texts())
        assertEquals(model.id, message.modelId)
        assertEquals(notice("a"), provider.requests.single().messages.last().parts.single())
        // 追加的 part 不算这一步生成的
        assertEquals(listOf(1), hooks.newPartsFrom)
        assertEquals(setOf(message.id), events.messageIds())
    }

    @Test
    fun `pending parts are appended after executed tools`() = runTest {
        val noticeHooks = PendingHooks(hooks, emptyList(), listOf(notice("a")))
        provider.stream {
            toolCall("call-1", "search")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val message = runToEnd(request(tools = listOf(tool("search"))), noticeHooks).finished().message

        assertEquals(
            listOf(UIMessagePart.Tool::class, UIMessagePart.Notice::class, UIMessagePart.Text::class),
            message.parts.map { it::class },
        )
        assertEquals(notice("a"), provider.requests[1].messages.last().parts.last())
    }

    @Test
    fun `a message ending with a notice is answered as a new turn`() = runTest {
        val noticeHooks = PendingHooks(hooks, listOf(notice("b")))
        provider.stream {
            text("handled")
            finish()
        }

        val message = runToEnd(
            request(messages = listOf(UIMessage.user("hi"), assistant(notice("a")))),
            noticeHooks,
        ).finished().message

        assertEquals(listOf(notice("a"), notice("b")), message.parts.take(2))
        assertEquals(listOf("handled"), message.texts())
        assertEquals(model.id, message.modelId)
    }

    @Test
    fun `continuing a reply does not ask for pending parts`() = runTest {
        val noticeHooks = PendingHooks(hooks, listOf(notice("a")))
        provider.stream {
            text(" more", id = "more")
            finish()
        }

        val message = runToEnd(
            request(messages = listOf(UIMessage.user("hi"), assistant(UIMessagePart.Text("partial")))),
            noticeHooks,
        ).finished().message

        assertEquals(0, noticeHooks.calls)
        assertTrue(message.parts.none { it is UIMessagePart.Notice })
    }
}

/** 按调用顺序依次返回预设的响应，并记录每次请求 */
private class FakeProvider : Provider<ProviderSetting> {
    data class Request(val messages: List<UIMessage>, val params: TextGenerationParams)

    val requests = mutableListOf<Request>()
    private val streams = ArrayDeque<suspend FlowCollector<StreamChunk>.() -> Unit>()
    private val results = ArrayDeque<TextGenerationResult>()

    fun stream(block: suspend FlowCollector<StreamChunk>.() -> Unit) {
        streams += block
    }

    fun result(message: UIMessage, usage: TokenUsage? = null) {
        results += TextGenerationResult(id = "result", model = "test-model", message = message, usage = usage)
    }

    override suspend fun listModels(providerSetting: ProviderSetting): List<Model> = emptyList()

    override suspend fun generateText(
        providerSetting: ProviderSetting,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): TextGenerationResult {
        requests += Request(messages, params)
        return results.removeFirst()
    }

    override suspend fun streamText(
        providerSetting: ProviderSetting,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<StreamChunk> {
        requests += Request(messages, params)
        val block = streams.removeFirst()
        return flow { block() }
    }
}

private class RecordingHooks(private val model: Model) : AgentHooks {
    val prepared = mutableListOf<List<UIMessage>>()
    val newPartsFrom = mutableListOf<Int>()

    override suspend fun prepareStep(messages: List<UIMessage>): StepRequest {
        prepared += messages
        return StepRequest(messages, TextGenerationParams(model = model))
    }

    override suspend fun finishStep(message: UIMessage, newPartsFrom: Int): UIMessage {
        this.newPartsFrom += newPartsFrom
        return message
    }
}

/** 依次返回预设的 pending parts，用完后返回空 */
private class PendingHooks(
    delegate: AgentHooks,
    vararg batches: List<UIMessagePart>,
) : AgentHooks by delegate {
    private val batches = ArrayDeque(batches.toList())
    var calls = 0

    override suspend fun pendingParts(): List<UIMessagePart> {
        calls++
        return batches.removeFirstOrNull().orEmpty()
    }
}

private fun notice(name: String) = UIMessagePart.Notice(title = name, text = "<notice>$name</notice>")

private suspend fun FlowCollector<StreamChunk>.text(text: String, id: String = "text") {
    emit(StreamChunk.TextStart(id))
    emit(StreamChunk.TextDelta(id, text))
    emit(StreamChunk.TextEnd(id))
}

private suspend fun FlowCollector<StreamChunk>.toolCall(id: String, name: String, input: String = "{}") {
    emit(StreamChunk.ToolCallStart(id, name))
    emit(StreamChunk.ToolCallDelta(id, inputDelta = input))
    emit(StreamChunk.ToolCallEnd(id))
}

private suspend fun FlowCollector<StreamChunk>.usage(prompt: Int, completion: Int) {
    emit(StreamChunk.Usage(TokenUsage(promptTokens = prompt, completionTokens = completion)))
}

private suspend fun FlowCollector<StreamChunk>.finish() {
    emit(StreamChunk.Finish(finishReason = "stop"))
}

private fun tool(
    name: String,
    needsApproval: Boolean = false,
    execute: suspend (JsonElement) -> List<UIMessagePart> = { ok() },
) = Tool(name = name, description = name, needsApproval = { needsApproval }, execute = execute)

private fun ok() = listOf(UIMessagePart.Text("ok"))

private fun assistant(vararg parts: UIMessagePart) = UIMessage(role = MessageRole.ASSISTANT, parts = parts.toList())

private fun UIMessage.tool(id: String) = getTools().single { it.toolCallId == id }

private fun UIMessage.texts() = parts.filterIsInstance<UIMessagePart.Text>().map { it.text }

private fun UIMessage.withApproval(id: String, state: ToolApprovalState) = copy(
    parts = parts.map { part ->
        if (part is UIMessagePart.Tool && part.toolCallId == id) part.copy(approvalState = state) else part
    }
)

private fun UIMessagePart.Tool.outputText() =
    output.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }

private fun List<AgentEvent>.finished() = last() as AgentEvent.Finished

private fun List<AgentEvent>.messageIds() =
    filterIsInstance<AgentEvent.MessageUpdated>().map { it.message.id }.toSet()
