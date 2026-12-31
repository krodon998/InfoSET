package me.rerere.rikkahub.data.ai

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Facts from this actual invocation, not app-wide usage estimates or the
 * number of selected ledger facts. A resumed receipt is not a new request. */
internal class MemoryStepObservation : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<MemoryStepObservation>
    var observed = false
        private set
    private var providerResponses = 0
    private val changedPaths = linkedSetOf<String>()

    fun begin() { observed = true }
    fun providerReturned() { providerResponses++ }
    fun fileChanged(path: String) { changedPaths += path }

    fun completedLabel(label: String, resultCount: Int): String {
        val current = if (label == "记忆决策") "当前保留 $resultCount 条" else "当前返回 $resultCount 份账本"
        if (!observed) return "$label · $current · 本次请求与文件变化未核对"
        val calls = if (providerResponses == 0) "本次未调用模型" else "本次模型回执 $providerResponses 次"
        val files = if (changedPaths.isEmpty()) "文件未变" else "${changedPaths.size} 份文件已变更"
        return "$label · $current · $calls · $files"
    }
}
