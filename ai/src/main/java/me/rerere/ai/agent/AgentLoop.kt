package me.rerere.ai.agent

import me.rerere.ai.core.ToolTiming
import me.rerere.ai.core.timedToolStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.ExecutionApproval
import me.rerere.ai.core.INTERRUPTED_BEFORE_DISPATCH
import me.rerere.ai.core.ToolApprovalRequiredException
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ToolUnavailableException
import me.rerere.ai.core.VAULT_UNAVAILABLE
import me.rerere.ai.core.VaultWriteError
import me.rerere.ai.core.checkedReceipt
import me.rerere.ai.core.checkedWriteError
import me.rerere.ai.core.hasValidAppendArguments
import me.rerere.ai.core.discardUnfinishedTools
import me.rerere.ai.core.isProtectedVaultInvocation
import me.rerere.ai.core.isVaultAppend
import me.rerere.ai.core.protectVaultToolProtocol
import me.rerere.ai.core.sum
import me.rerere.ai.core.transientVaultSearchOutput
import me.rerere.ai.core.withWriteId
import me.rerere.ai.provider.ModelPricing
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.effectivePricing
import me.rerere.ai.ui.ModelCallEvidence
import me.rerere.ai.ui.passiveRecallUses
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.StreamChunkHandler
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.estimatedCostMicros
import me.rerere.ai.ui.finishReasoning
import me.rerere.ai.util.json
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

// 输出为空的工具会被当成没执行过，之后每一步都会再执行一次，所以换成占位文本
private const val EMPTY_TOOL_OUTPUT = "(no output)"

private class StreamChunkHandlingException(override val cause: Throwable) : RuntimeException(cause)
private class ProviderRequestException(override val cause: Throwable) : RuntimeException(cause)
private class EmptyProviderResponseException(provider: String, model: String) :
    RuntimeException("Provider $provider / model $model returned no visible answer content or tool call")

internal class AgentLoop(
    private val request: AgentRequest,
    private val hooks: AgentHooks,
    private val events: FlowCollector<AgentEvent>,
) {
    private val history: List<UIMessage>

    // 本轮的助手消息；新的一轮在第一次请求模型时才创建
    private var message: UIMessage?

    // Search refs live only in this AgentLoop and are injected after context compilation.
    // Never place them in the durable message, Inspector, preview, or runtime checkpoint.
    private val transientVaultResults = mutableMapOf<String, List<UIMessagePart>>()

    init {
        val messages = request.messages.map { it.discardUnfinishedTools().protectVaultToolProtocol().discardUnfinishedTools() }
        val last = messages.lastOrNull()
        if (last?.role == MessageRole.ASSISTANT) {
            history = messages.dropLast(1)
            message = last
        } else {
            history = messages
            message = null
        }
    }

    private var repeatedAppend = false
    private val repeatedReadProgress = RepeatedReadProgress()

    suspend fun run() {
        var steps = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            request.control?.requireOpen()
            val current = message
            var toolsExecuted = false
            if (current != null && current.getTools().any { !it.isExecuted }) {
                val pending = requestApprovals(current)
                if (pending.isNotEmpty()) return finish(AgentFinishReason.AwaitingApproval(pending))
                val batchIds = current.getTools().filter { !it.isExecuted }.mapTo(HashSet()) { it.toolCallId }
                val revoked = executeTools()
                if (revoked != null) return finish(AgentFinishReason.AwaitingApproval(setOf(revoked)))
                if (repeatedAppend) return finish(AgentFinishReason.Completed)
                val actual = checkNotNull(message).getTools().filter { it.toolCallId in batchIds }
                if (actual.size == batchIds.size && repeatedReadProgress.observe(actual)) {
                    val latest = checkNotNull(message)
                    update(latest.copy(parts = latest.parts + UIMessagePart.Notice(
                        title = "重复读取已暂停",
                        text = "连续三批查询已实际重新检查，但与此前完全相同，没有新证据。已暂停本轮以避免继续消耗额度；此前读取和操作回执仍保留。可以主动继续，或指定其他查询、范围及下一步操作。",
                    )))
                    return finish(AgentFinishReason.StepLimitReached)
                }
                toolsExecuted = true
            } else if (current != null && steps > 0) {
                return finish(AgentFinishReason.Completed)
            }
            if (steps == request.maxSteps) return finish(AgentFinishReason.StepLimitReached)
            // 只在刚执行完工具时问：接着一条已经执行完的消息继续时不问，否则暂停之后再运行又会立刻暂停
            if (toolsExecuted && hooks.shouldPause(checkNotNull(message))) return finish(AgentFinishReason.Paused)
            currentCoroutineContext().ensureActive()
            request.control?.enter(TurnPhase.STREAMING_TEXT)
            generateStep()
            steps++
        }
    }

    // 新的工具调用按定义判断是否需要审批，需要的标为 Pending；返回仍在等待审批的调用
    private suspend fun requestApprovals(current: UIMessage): Set<String> {
        val updated = current.copy(
            parts = current.parts.map { part ->
                if (part is UIMessagePart.Tool) checkApproval(part) else part
            }
        )
        if (updated != current) update(updated)
        return updated.getTools().filter { it.isPending }.mapTo(LinkedHashSet()) { it.toolCallId }
    }

    // A failed policy check must neither authorize this call nor strand the other calls.
    private fun checkApproval(part: UIMessagePart.Tool): UIMessagePart.Tool {
        if (part.isExecuted || part.approvalState != ToolApprovalState.Auto) return part
        return try {
            if (findTool(part.toolName)?.needsApproval?.invoke(part.inputAsJson()) == true) {
                part.copy(approvalState = ToolApprovalState.Pending, startedAt = null, finishedAt = null)
            } else part
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            part.copy(output = errorOutput("approval_check_failed"))
        }
    }

    private suspend fun generateStep() {
        appendPendingParts()
        val current = message
        // Keep one assistant-message identity while a failed Provider is replaced at the step boundary.
        val seed = (current ?: UIMessage(role = MessageRole.ASSISTANT, parts = emptyList())).copy(
            runtimeTaskId = request.runtimeTaskId ?: current?.runtimeTaskId,
        )
        while (true) {
            val step = hooks.prepareStep(if (current == null) history else history + current)
            val params = if (step.toolSelectionApplied) step.params else step.params.copy(tools = request.tools)
            val sanitized = step.messages.map { it.discardUnfinishedTools(checkReceipts = true) }
            val providerMessages = if (transientVaultResults.isEmpty()) {
                sanitized
            } else {
                sanitized.map { item ->
                    if (item.id != current?.id) {
                        item
                    } else {
                        item.copy(parts = item.parts.map { part ->
                            if (part is UIMessagePart.Tool && part.isExecuted) {
                                transientVaultResults[part.toolCallId]?.let { part.copy(output = it) } ?: part
                            } else {
                                part
                            }
                        })
                    }
                }
            }
            val provider = step.provider ?: request.provider
            val providerSetting = step.providerSetting ?: request.providerSetting
            val base = seed.copy(
                modelId = params.model.id,
                providerId = params.providerId,
                providerSnapshot = params.providerName,
                reasoningLevel = params.reasoningLevel,
                contextSegmentId = params.contextSegmentId,
                contextBlocks = params.contextBlocks,
            )
            val generated = try {
                if (request.stream) {
                    stream(
                        providerMessages,
                        params,
                        base,
                        provider,
                        providerSetting,
                        step.modelCallContext,
                    )
                } else {
                    generate(
                        providerMessages,
                        params,
                        base,
                        provider,
                        providerSetting,
                        step.modelCallContext,
                    )
                }
            } catch (e: ProviderRequestException) {
                // A partial stream belongs to the failed attempt, not the business reply. Project the
                // pre-attempt state before selecting another candidate or entering waitingModel.
                events.emit(AgentEvent.MessageUpdated(base.copy(parts = seed.parts)))
                if (hooks.onStepRequestFailed(e.cause)) continue
                throw e.cause
            }
            val interrupted = generated.interruption == INTERRUPTED_BEFORE_DISPATCH &&
                generated.interruption != base.interruption
            if (!interrupted && !generated.hasVisibleProviderOutputFrom(base.parts.size)) {
                // HTTP/stream completion without any answer is still a failed model attempt. Roll back
                // the preview and let Runtime try the next authorized candidate at the same boundary.
                events.emit(AgentEvent.MessageUpdated(base.copy(parts = seed.parts)))
                val empty = EmptyProviderResponseException(
                    provider = providerSetting.name,
                    model = params.model.displayName.ifBlank { params.model.modelId },
                )
                if (hooks.onStepRequestFailed(empty)) continue
                throw empty
            }
            hooks.onStepRequestSucceeded()
            transientVaultResults.clear()
            update(
                hooks.finishStep(
                    generated.discardUnfinishedTools().protectVaultToolProtocol().discardUnfinishedTools(),
                    newPartsFrom = base.parts.size,
                ).copy(
                    finishedAt = now(),
                    passiveRecallUses = if (generated.interruption == null) {
                        val prior = base.passiveRecallUses
                        val used = passiveRecallUses(params.contextBlocks, base.parts.size)
                        prior + used.mapNotNull { use ->
                            val seen = prior.filter { it.traceId == use.traceId }.flatMap { it.atomIds }.toSet()
                            val novel = use.atomIds.filterNot { it in seen }
                            use.copy(atomIds = novel).takeIf { novel.isNotEmpty() }
                        }
                    } else base.passiveRecallUses,
                )
            )
            hooks.onStepCommitted(checkNotNull(message))
            return
        }
    }

    // 续写普通回复时最后一个 part 不是执行完的工具或通知，这时追加会把续写变成新的一轮
    private suspend fun appendPendingParts() {
        val current = message
        if (current != null && !current.parts.lastOrNull().isModelsTurn()) return
        val parts = hooks.pendingParts()
        if (parts.isEmpty()) return
        val base = current ?: UIMessage(role = MessageRole.ASSISTANT, parts = emptyList())
        update(base.copy(parts = base.parts + parts))
    }

    private suspend fun stream(
        messages: List<UIMessage>,
        params: TextGenerationParams,
        base: UIMessage,
        provider: Provider<ProviderSetting>,
        providerSetting: ProviderSetting,
        callContext: ModelCallContext?,
    ): UIMessage {
        // 多轮工具调用共用同一条助手消息，消息上已有的 usage 和耗时来自之前的步骤。
        // 本步从清空的统计开始（merge 只适合同一次请求内的快照），再与之前的步骤累加。
        val stepStart = base.copy(usage = null, generationTimeMs = null)
        return try {
            withRetry(request.retry, onRetry = { events.emit(AgentEvent.Retrying(it)) }) {
                // 每次重试都从本步开始时的消息重新合并，不会把重试的响应接在已经展示的半截回复后面；
                // 各次尝试共用同一个消息 id，调用方直接覆盖即可。
                val handler = StreamChunkHandler(params.model, request.authoredMessageBreakLimit)
                val assembly = ToolAssembly(stepStart)
                var attempt = stepStart
                var firstChunk: TimeMark? = null
                var finish: StreamChunk.Finish? = null
                val requestedAt = System.currentTimeMillis()
                request.control?.requireOpen()
                val wait = currentCoroutineContext()[ToolTiming]?.start(ToolTiming.Stage.MODEL_WAIT)
                try {
                    val read: suspend () -> kotlinx.coroutines.flow.Flow<StreamChunk> = {
                        request.control?.requireOpen()
                        provider.streamText(providerSetting, messages, params)
                    }
                    val consume: suspend (StreamChunk) -> Unit = chunk@{ chunk ->
                        if (firstChunk == null) wait?.end()
                        try {
                            currentCoroutineContext().ensureActive()
                            request.control?.requireOpen()
                            if (!assembly.accept(chunk)) return@chunk
                            if (chunk is StreamChunk.Finish) finish = chunk
                            val mark = firstChunk ?: TimeSource.Monotonic.markNow().also { firstChunk = it }
                            attempt = handler.handle(listOf(attempt), chunk).single()
                            if (chunk is StreamChunk.ToolCallStart)
                                request.control?.enter(TurnPhase.BUILDING_TOOL_CALL)
                            preview(
                                attempt.withStepStats(base, mark.elapsedNow(), params.model.effectivePricing()),
                                newPartsFrom = base.parts.size,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            // 合并失败或下游处理失败都不是网络故障，不能重放模型请求
                            throw StreamChunkHandlingException(e)
                        }
                    }
                    if (request.control == null) read().collect(consume)
                    else collectProviderStream(read, consume)
                } finally {
                    wait?.end()
                }
                currentCoroutineContext().ensureActive()
                assembly.seal(attempt, finish)
                    .withModelCallEvidence(
                        params = params,
                        providerSetting = providerSetting,
                        context = callContext,
                        responseId = finish?.responseId,
                        responseModel = finish?.model,
                        evidenceSource = finish?.modelEvidenceSource,
                        requestedAt = requestedAt,
                    )
                    .withStepStats(base, firstChunk?.elapsedNow() ?: Duration.ZERO, params.model.effectivePricing())
            }
        } catch (e: StreamChunkHandlingException) {
            throw e.cause
        } catch (e: CancellationException) {
            if (request.control?.phase == TurnPhase.BUILDING_TOOL_CALL) request.control.interrupt()
            throw e
        } catch (e: Throwable) {
            throw ProviderRequestException(e)
        }
    }

    private suspend fun generate(
        messages: List<UIMessage>,
        params: TextGenerationParams,
        base: UIMessage,
        provider: Provider<ProviderSetting>,
        providerSetting: ProviderSetting,
        callContext: ModelCallContext?,
    ): UIMessage {
        // 非流式拿不到首 token 时间，只能统计最后一次尝试的整个请求耗时
        var requestMark = TimeSource.Monotonic.markNow()
        val requestedAt = System.currentTimeMillis()
        val result = try {
            withRetry(request.retry, onRetry = { events.emit(AgentEvent.Retrying(it)) }) {
                requestMark = TimeSource.Monotonic.markNow()
                timedToolStage(ToolTiming.Stage.MODEL_WAIT) {
                    val control = request.control
                    if (control == null) provider.generateText(providerSetting, messages, params)
                    else awaitTurnOperation {
                        control.requireOpen()
                        provider.generateText(providerSetting, messages, params)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw ProviderRequestException(e)
        }
        currentCoroutineContext().ensureActive()
        if (result.message.getTools().isNotEmpty()) request.control?.enter(TurnPhase.BUILDING_TOOL_CALL)
        val requestTime = requestMark.elapsedNow()
        // 和流式一样只追加 part，不并进之前步骤的文本或推理里，否则 newPartsFrom 之后就不全是这一步的内容了。
        // 一次请求只有一份 usage；没有返回时保持为空，累加时沿用之前步骤的统计
        val generated = base.copy(
            parts = base.parts + result.message.parts,
            interruption = result.message.interruption ?: base.interruption,
            annotations = result.message.annotations.ifEmpty { base.annotations },
            modelId = params.model.id,
            usage = result.usage,
        ).finishReasoning()
            .discardUnfinishedTools(
                streamingFrom = if (result.finishReason.interruptedToolStream()) base.parts.size else Int.MAX_VALUE,
                checkReceipts = true,
            )
            .markToolDispatchBatch(base.getTools().mapTo(hashSetOf()) { it.toolCallId })
            .withModelCallEvidence(
                params = params,
                providerSetting = providerSetting,
                context = callContext,
                responseId = result.id,
                responseModel = result.model,
                evidenceSource = result.modelEvidenceSource,
                requestedAt = requestedAt,
            )
            .withStepStats(base, requestTime, params.model.effectivePricing())
        preview(generated, newPartsFrom = base.parts.size)
        return generated
    }

    // 按调用顺序逐个执行，每执行完一个就更新一次，中途取消时已经执行的结果不会丢
    private suspend fun executeTools(): String? {
        val tools = checkNotNull(message).getTools().filter { !it.isExecuted }
        for (pending in tools) {
            currentCoroutineContext().ensureActive()
            request.control?.requireOpen()
            // A grant could be revoked while a sibling was running. Re-check before
            // publishing the in-flight marker, and guard again inside the capability.
            val checked = checkApproval(pending)
            if (checked != pending) {
                updateTool(pending.toolCallId) { checked }
                if (checked.isPending) return checked.toolCallId
                continue
            }
            val tool = pending.withWriteId(checkNotNull(message).id.toString())
            val prior = if (tool.isVaultAppend()) {
                checkNotNull(message).getTools().firstOrNull {
                    it.isVaultAppend() && it.isExecuted &&
                        (it.output.singleOrNull() as? UIMessagePart.Text)?.text != "已写入"
                }
            } else {
                null
            }
            if (prior != null) {
                // A model may try a second call even after an explicit failure. Never send it again.
                repeatedAppend = true
                val result = (prior.output.singleOrNull() as? UIMessagePart.Text)?.text
                val code = checkedWriteError(result) ?: VaultWriteError.REQUEST_CONFLICT
                updateTool(tool.toolCallId) { it.copy(output = listOf(UIMessagePart.Text(code.json()))) }
                continue
            }
            val definition = findTool(tool.toolName)
            val runs = tool.approvalState == ToolApprovalState.Auto || tool.approvalState == ToolApprovalState.Approved
            val policy = definition?.executionPolicyFor(tool.inputAsJson())
            val toolKey = policy?.runtimeKey ?: tool.toolName
            val autoRetryAllowed = policy?.autoRetryAllowed == true
            if (runs) {
                request.control?.enter(TurnPhase.BUILDING_TOOL_CALL)
                hooks.onToolExecutionStarted(tool.toolName, toolKey, autoRetryAllowed)
                updateTool(tool.toolCallId) { it.copy(startedAt = Clock.System.now(), finishedAt = null) }
            }
            val output = try {
                awaitTurnOperation(ExecutionApproval(tool.approvalState == ToolApprovalState.Approved)) {
                    currentCoroutineContext().ensureActive()
                    if (runs) request.control?.enter(TurnPhase.TOOL_IN_FLIGHT)
                    currentCoroutineContext().ensureActive()
                    val result = execute(tool)
                    if (runs) request.control?.let { control ->
                        val raw = (result.singleOrNull() as? UIMessagePart.Text)?.text
                        val receipt = when {
                            tool.isVaultAppend() && checkedReceipt(raw) != null -> ToolReceipt.COMMITTED
                            tool.isProtectedVaultInvocation() -> ToolReceipt.PRIVATE
                            else -> ToolReceipt.fromOutput(raw)
                        }
                        control.applyResult(receipt)
                    }
                    result
                }
            } catch (e: CancellationException) {
                // A single SDK timeout/cancellation must not abort its siblings. A stopped
                // parent turn still owns the cancellation and must never dispatch another call.
                currentCoroutineContext().ensureActive()
                request.control?.enter(TurnPhase.APPLYING_RESULT)
                // Cancellation of a local SDK operation is not proof of remote rollback.
                listOf(UIMessagePart.Text("""{"status":"cancel_requested"}"""))
            } catch (_: ToolApprovalRequiredException) {
                if (tool.approvalState == ToolApprovalState.Auto) {
                    // The guard rejected the operation before invoking the target. Release
                    // the runtime reservation and leave exactly this call on its real card.
                    updateTool(tool.toolCallId) {
                        it.copy(approvalState = ToolApprovalState.Pending, startedAt = null, finishedAt = null)
                    }
                    hooks.onToolExecutionCommitted(checkNotNull(message), tool.toolName, toolKey)
                    return tool.toolCallId
                }
                errorOutput("permission_denied")
            } catch (e: ToolUnavailableException) {
                // Only the durable runtime can own a safe, isolated retry. A write of
                // unknown outcome must not become a fresh request to authorize a replay.
                if (e.autoRetryAllowed && autoRetryAllowed && request.runtimeTaskId != null && tools.size == 1) {
                    // Runtime owns exactly one safe retry. Clear the prior attempt's
                    // timestamps without fabricating an approval or an execution receipt.
                    request.control?.enter(TurnPhase.APPLYING_RESULT)
                    updateTool(tool.toolCallId) { it.copy(startedAt = null, finishedAt = null) }
                    throw e
                }
                request.control?.enter(TurnPhase.APPLYING_RESULT)
                if (tool.isProtectedVaultInvocation()) listOf(UIMessagePart.Text(VAULT_UNAVAILABLE))
                else listOf(UIMessagePart.Text(UNAVAILABLE_RECEIPT))
            }
            currentCoroutineContext().ensureActive()
            if (runs) {
                if (tool.isVaultAppend()) {
                    checkedReceipt((output.singleOrNull() as? UIMessagePart.Text)?.text)?.let {
                        transientVaultResults[tool.toolCallId] = listOf(UIMessagePart.Text(it))
                    }
                }
                tool.transientVaultSearchOutput(output)?.let {
                    transientVaultResults[tool.toolCallId] = it
                }
            }
            updateTool(tool.toolCallId) {
                it.copy(output = output, finishedAt = if (runs) Clock.System.now() else it.finishedAt)
            }
            request.control?.requireOpen()
            if (runs) hooks.onToolExecutionCommitted(checkNotNull(message), tool.toolName, toolKey)
        }
        return null
    }

    private suspend fun updateTool(toolCallId: String, transform: (UIMessagePart.Tool) -> UIMessagePart.Tool) {
        val current = checkNotNull(message)
        update(
            current.copy(
                parts = current.parts.map { part ->
                    if (part is UIMessagePart.Tool && part.toolCallId == toolCallId) transform(part) else part
                }
            )
        )
    }

    private suspend fun execute(tool: UIMessagePart.Tool): List<UIMessagePart> {
        if (tool.isProtectedVaultInvocation() && (tool.input == "null" ||
                tool.approvalState is ToolApprovalState.Denied || tool.approvalState is ToolApprovalState.Answered)) {
            return listOf(UIMessagePart.Text(VAULT_UNAVAILABLE))
        }
        if (tool.isVaultAppend() && !tool.hasValidAppendArguments()) {
            return listOf(UIMessagePart.Text(VaultWriteError.INVALID_ARGUMENT.json()))
        }
        return when (val state = tool.approvalState) {
            is ToolApprovalState.Denied -> errorOutput(
                "Tool execution denied by user. Reason: ${state.reason.ifBlank { "No reason provided" }}"
            )

            is ToolApprovalState.Answered -> listOf(UIMessagePart.Text(state.answer))
            ToolApprovalState.Auto, ToolApprovalState.Approved -> runTool(tool)
            ToolApprovalState.Pending -> error("Tool ${tool.toolCallId} is still waiting for approval")
        }
    }

    private suspend fun runTool(tool: UIMessagePart.Tool): List<UIMessagePart> = try {
        val definition = findTool(tool.toolName) ?: error("Tool ${tool.toolName} not found")
        val args = runCatching { json.parseToJsonElement(tool.input) }
            .getOrElse { error("Invalid tool arguments JSON for ${tool.toolName}: ${it.message}") }
        require(args is kotlinx.serialization.json.JsonObject) { "Invalid tool arguments" }
        val discovery = tool.toolName == "infoset_tool_directory" &&
            (args["action"] as? kotlinx.serialization.json.JsonPrimitive)?.content != "execute"
        timedToolStage(if (discovery) ToolTiming.Stage.DISCOVERY else ToolTiming.Stage.EXECUTE) {
            definition.execute(args)
        }.ifEmpty { listOf(UIMessagePart.Text(EMPTY_TOOL_OUTPUT)) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: ToolApprovalRequiredException) {
        throw e
    } catch (e: ToolUnavailableException) {
        if (tool.isProtectedVaultInvocation()) {
            throw ToolUnavailableException(tool.toolName, VAULT_UNAVAILABLE, autoRetryAllowed = false)
        }
        val definition = findTool(tool.toolName)
        val policy = definition?.executionPolicyFor(tool.inputAsJson())
        throw ToolUnavailableException(
            toolKey = e.toolKey.ifBlank { policy?.runtimeKey ?: tool.toolName },
            safeReason = e.safeReason,
            autoRetryAllowed = policy?.autoRetryAllowed == true,
        )
    } catch (e: Throwable) {
        if (tool.isProtectedVaultInvocation()) {
            listOf(UIMessagePart.Text(VAULT_UNAVAILABLE))
        } else {
            errorOutput(toolFailure(e, tool.toolName))
        }
    }

    private fun findTool(name: String) = request.tools.find { it.name == name }

    private suspend fun update(updated: UIMessage) {
        currentCoroutineContext().ensureActive()
        request.control?.requireOpen()
        val safe = updated.discardUnfinishedTools().protectVaultToolProtocol().discardUnfinishedTools()
        message = safe
        events.emit(AgentEvent.MessageUpdated(safe))
    }

    // 生成中途的内容只发给调用方，这一步结束前循环内部一直基于原始内容合并
    private suspend fun preview(generating: UIMessage, newPartsFrom: Int) {
        request.control?.requireOpen()
        val safe = generating.copy(parts = generating.parts.filterIndexed { index, part ->
            index < newPartsFrom || part !is UIMessagePart.Tool
        })
        events.emit(AgentEvent.MessageUpdated(hooks.previewStep(safe.protectVaultToolProtocol(), newPartsFrom)))
    }

    private suspend fun finish(reason: AgentFinishReason) {
        when (reason) {
            is AgentFinishReason.AwaitingApproval -> request.control?.enter(TurnPhase.AWAITING_APPROVAL)
            AgentFinishReason.Paused -> Unit
            else -> request.control?.enter(TurnPhase.COMPLETED)
        }
        events.emit(AgentEvent.Finished(checkNotNull(message), reason))
    }
}

private fun UIMessagePart?.isModelsTurn() =
    (this is UIMessagePart.Tool && isExecuted) || this is UIMessagePart.Notice

private const val UNAVAILABLE_RECEIPT =
    """{"error":"tool_unavailable","outcome":"unknown","retry":false,"next":"verify_before_retry"}"""

// Never feed a stack trace, serialized response, or credentials into the next model step.
private val sensitiveError = Regex(
    """(?i)authorization|bearer|cookie|token|secret|password|api[_-]?key|https?://|[{}]|[A-Za-z0-9_-]{32}""",
)

private fun toolFailure(error: Throwable, name: String): String {
    val type = error.javaClass.simpleName.take(60)
    if (name == "historical_import_github" || name == "infoset_tool_directory") return type
    val detail = error.message?.take(161)?.takeIf {
        it.length <= 160 && it.none(Char::isISOControl) && !sensitiveError.containsMatchIn(it)
    } ?: return type
    return "[$type] $detail"
}

private fun errorOutput(error: String): List<UIMessagePart> =
    listOf(UIMessagePart.Text(buildJsonObject { put("error", error) }.toString()))

// 把本步的 usage 和生成耗时累加到之前步骤的统计上；接收者只带本步的 usage
private fun UIMessage.withStepStats(
    stepBase: UIMessage,
    stepTime: Duration,
    pricing: ModelPricing,
): UIMessage {
    val totalUsage = stepBase.usage.sum(usage)
    return copy(
        usage = totalUsage,
        generationTimeMs = (stepBase.generationTimeMs ?: 0L) + stepTime.inWholeMilliseconds,
        // 上下文占用只看最后一次请求，usage 是多步累计值；本步没返回 usage 时沿用之前步骤的
        lastUsage = usage ?: stepBase.lastUsage,
        stepCount = (stepBase.stepCount ?: 0) + 1,
        estimatedCostMicros = totalUsage?.estimatedCostMicros(pricing) ?: stepBase.estimatedCostMicros,
    )
}

private fun UIMessage.withModelCallEvidence(
    params: TextGenerationParams,
    providerSetting: ProviderSetting,
    context: ModelCallContext?,
    responseId: String?,
    responseModel: String?,
    evidenceSource: String?,
    requestedAt: Long,
): UIMessage {
    val confirmedModel = responseModel
        ?.takeIf(String::isNotBlank)
        ?.takeIf { !evidenceSource.isNullOrBlank() }
    val providerEvidence = buildMap {
        responseId?.takeIf(String::isNotBlank)?.let { put("response.id", it) }
        if (confirmedModel != null) put(checkNotNull(evidenceSource), confirmedModel)
    }
    val fallbackFrom = context?.fallbackFrom
    val evidence = ModelCallEvidence(
        providerId = params.providerId?.toString() ?: providerSetting.id.toString(),
        providerName = params.providerName ?: providerSetting.name,
        configuredModel = context?.configuredModel ?: params.model.modelId,
        requestedModel = params.model.modelId,
        actualModel = confirmedModel,
        actualModelEvidenceSource = evidenceSource?.takeIf { confirmedModel != null },
        fallbackFrom = fallbackFrom,
        fallbackTo = params.model.modelId.takeIf { fallbackFrom != null },
        fallbackReason = context?.fallbackReason,
        attemptId = context?.attemptId ?: UUID.randomUUID().toString(),
        responseId = responseId?.takeIf(String::isNotBlank),
        usage = usage,
        timestampEpochMillis = requestedAt,
        providerEvidence = providerEvidence,
    )
    return copy(modelCalls = modelCalls + evidence)
}

private fun now() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())

private fun UIMessage.hasVisibleProviderOutputFrom(startIndex: Int): Boolean =
    parts.drop(startIndex).any { part ->
        when (part) {
            is UIMessagePart.Text -> part.text.isNotBlank()
            is UIMessagePart.Image -> part.url.isNotBlank()
            is UIMessagePart.Video -> part.url.isNotBlank()
            is UIMessagePart.Audio -> part.url.isNotBlank()
            is UIMessagePart.Document -> part.url.isNotBlank()
            is UIMessagePart.Reasoning -> false
            is UIMessagePart.Notice -> false
            is UIMessagePart.Tool,
            is UIMessagePart.ServerTool,
            is UIMessagePart.ToolCall,
            is UIMessagePart.ToolResult,
            UIMessagePart.Search,
            -> true
        }
    }
