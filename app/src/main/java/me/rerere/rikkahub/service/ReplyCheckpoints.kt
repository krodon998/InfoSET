package me.rerere.rikkahub.service

/** 每段生成独立计时，按单调时钟限频。工具待确认、开始执行和失败回滚立即保存。 */
internal class ReplyCheckpoints {
    private var lastSave: Long? = null
    private var previousParts = 0

    fun shouldSave(parts: Int, toolTransition: Boolean, now: Long = System.nanoTime()): Boolean {
        val rollback = parts < previousParts
        previousParts = parts
        val last = lastSave
        if (
            !rollback &&
                !toolTransition &&
                (parts == 0 || (last != null && now - last < 1_000_000_000L))
        ) {
            return false
        }
        lastSave = if (parts == 0) null else now
        return true
    }
}
