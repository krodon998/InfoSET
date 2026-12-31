package me.rerere.ui.toast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class ToasterStateTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val state = ToasterState(scope, maxVisibleToasts = 3)
    private val shown get() = state.items.filter { it.visibleState.targetState }

    @After fun close() = scope.cancel()

    @Test fun blankAndExpiredEventsNeverOccupySpace() {
        state.show("   ")
        state.show("过期", duration = Duration.ZERO)
        assertTrue(state.items.isEmpty())
    }

    @Test fun duplicateCallbacksRefreshOneTimerAndDoNotReplayEntrance() {
        state.show("已保存", ToastType.Success)
        val first = shown.single()
        val timer = requireNotNull(first.job)
        state.show(" 已保存 ", ToastType.Success, 7.seconds)
        assertSame(first, shown.single())
        assertTrue(timer.isCancelled)
        assertTrue(first.job!!.isActive)
    }

    @Test fun onlyLatestRoutineStatusRemainsAlongsideFailures() {
        state.show("连接失败", ToastType.Error)
        state.show("需要重试", ToastType.Warning)
        repeat(100) { state.show("已完成 $it", ToastType.Info) }
        assertEquals(listOf("连接失败", "需要重试", "已完成 99"), shown.map { it.message })
        state.show("保存失败", ToastType.Error)
        state.show("已更新")
        assertEquals(listOf("连接失败", "需要重试", "保存失败"), shown.map { it.message })
    }

    @Test fun progressHandlesWithTheSameLabelRemainIndependent() {
        val one = state.showProgress("同步中")
        val two = state.showProgress("同步中")
        state.show("同步中")
        assertEquals(3, shown.size)
        one.dismiss()
        one.dismiss()
        assertEquals(1, shown.count { it.progress })
        two.dismiss()
        assertFalse(shown.single().progress)
    }
}
