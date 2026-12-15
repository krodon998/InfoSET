package me.rerere.rikkahub.service

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet

/** 仅在运行时保留本次压缩的气泡 ID。success 为 null 表示还在处理。 */
internal data class CompressionEvent(
    val token: Long,
    val sources: Set<String>,
    val success: Boolean? = null,
)

/** 每个会话各自持有。任务槽允许新任务接替正在取消的旧任务。 */
internal class CompressionSignal {
    private val events = MutableStateFlow<CompressionEvent?>(null)
    val state = events.asStateFlow()

    suspend fun track(sources: Set<String>, writeCheckpoint: suspend () -> Boolean) {
        currentCoroutineContext().ensureActive()
        val running =
            checkNotNull(events.updateAndGet { CompressionEvent((it?.token ?: 0L) + 1L, sources) })
        var success = false
        try {
            val written = writeCheckpoint()
            currentCoroutineContext().ensureActive()
            success = written
        } finally {
            events.compareAndSet(running, CompressionEvent(running.token, emptySet(), success))
        }
    }
}
