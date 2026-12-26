package me.rerere.rikkahub.data.datastore

import kotlinx.serialization.Serializable

@Serializable
enum class MemorySyncCategory(val label: String) { LEDGER("长期账本"), ATOMS("原子记忆"), GALAXIES("星系与归属") }

@Serializable
data class MemorySyncPolicy(
    val enabled: Boolean = false,
    val categories: List<MemorySyncCategory> = emptyList(),
    val startHour: Int = 0,
    val endHour: Int = 7,
    val directory: String? = null,
    val bindingId: String? = null,
    val canonicalWriteEnabled: Boolean = false,
) {
    // Compatibility metadata for earlier multi-file mirrors; no deployed setting may
    // authorize that obsolete network writer. The canonical ledger has its own scoped entry.
    val legacyMirrorEnabled: Boolean get() = false

    fun root(library: String): String = directory ?: "InfoSET/忆脉/$library"

    fun permits(hour: Int) = enabled && when {
        startHour == endHour -> true
        startHour < endHour -> hour in startHour until endHour
        else -> hour >= startHour || hour < endHour
    }

    /** Compute a real elapsed delay, including midnight and local daylight-saving transitions. */
    internal fun nextWindowDelaySeconds(now: java.time.ZonedDateTime): Long? {
        if (!enabled || categories.isEmpty() || startHour !in 0..23 || endHour !in 0..23) return null
        if (permits(now.hour)) return 0L
        val opening = now.toLocalDate().plusDays(if (now.hour >= startHour) 1L else 0L)
            .atTime(startHour, 0).atZone(now.zone)
        return java.time.Duration.between(now, opening).seconds.coerceAtLeast(1L) + 1L
    }

    fun ranked(order: List<MemorySyncCategory>): MemorySyncPolicy {
        require(order.size == categories.size && order.toSet() == categories.toSet()) { "只能重排隐已勾选的类别" }
        return copy(categories = order)
    }
}

internal fun syncDirectory(input: String): String? {
    val path = input.trim().trimEnd('/').ifEmpty { return null }
    require(path.split('/').all { it.isNotBlank() && it == it.trim() && it != "." && it != ".." } &&
        path.none { it.isISOControl() || it == '\\' }) { "请输入仓库内的相对目录" }
    return path
}

fun Settings.updateMemorySync(id: String, edit: (MemorySyncPolicy) -> MemorySyncPolicy): Settings =
    copy(memorySync = memorySync + (id to edit(memorySync[id] ?: MemorySyncPolicy())))
