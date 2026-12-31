package me.rerere.rikkahub.service

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet

/** 仅在运行时保留本次压缩的气泡 ID。success 为 null 表示还在处理。 */
internal data class CompressionEvent(
    val token: Long,
    val sources: Set<String>,
    val success: Boolean? = null,
    val automatic: Boolean = false,
    // ID of the persisted summary message, not its containing node or a predicted index.
    val checkpointId: String? = null,
)

/** 每个会话各自持有。任务槽允许新任务接替正在取消的旧任务。 */
internal class CompressionSignal {
    private val events = MutableStateFlow<CompressionEvent?>(null)
    val state = events.asStateFlow()

    // A notification to the currently visible page, not history. There is no replay when
    // a conversation is opened, a window resumes, or a previously hidden marker is scrolled to.
    private val quietLandings = MutableSharedFlow<String>(
        replay = 0, extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val backgroundLandings = quietLandings.asSharedFlow()

    // The row's actual generated ID becomes known inside the session's insertion
    // transaction, before it can be published to the UI. Reserve no durable record
    // and emit no success until flush verifies the very same row.
    private val staged = MutableStateFlow<String?>(null)
    val stagedCheckpoint = staged.asStateFlow()
    private val prepared = MutableStateFlow<String?>(null)
    val preparedCheckpoint = prepared.asStateFlow()

    fun checkpointStaged(messageId: String) {
        require(messageId.isNotBlank())
        prepared.value = messageId
        staged.value = messageId
    }

    fun checkpointAborted(messageId: String) {
        staged.compareAndSet(messageId, null)
        prepared.compareAndSet(messageId, null)
    }

    /** Call only after a real summary node has been flushed and its exact message ID verified. */
    fun checkpointCommitted(messageId: String, background: Boolean, foregroundToken: Long? = null) {
        require(messageId.isNotBlank())
        if (background) {
            quietLandings.tryEmit(messageId)
        } else {
            // Finish the lens at the same durable boundary, not at a later runtime bookkeeping step.
            events.updateAndGet { running ->
                if (running != null && running.token == foregroundToken && running.success == null)
                    running.copy(sources = emptySet(), success = true, checkpointId = messageId)
                else running
            }
        }
        staged.compareAndSet(messageId, null)
    }

    suspend fun track(
        sources: Set<String>,
        automatic: Boolean = false,
        writeCheckpoint: suspend () -> String?,
    ) {
        currentCoroutineContext().ensureActive()
        val running =
            checkNotNull(
                events.updateAndGet {
                    CompressionEvent((it?.token ?: 0L) + 1L, sources, automatic = automatic)
                }
            )
        var committed: String? = null
        try {
            val written = writeCheckpoint()
            currentCoroutineContext().ensureActive()
            committed = written?.takeIf { it.isNotBlank() }
        } finally {
            events.compareAndSet(
                running,
                running.copy(
                    sources = emptySet(),
                    success = committed != null,
                    checkpointId = committed,
                ),
            )
        }
    }
}
