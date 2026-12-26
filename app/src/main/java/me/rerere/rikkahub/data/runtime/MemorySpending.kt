package me.rerere.rikkahub.data.runtime

import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode

/** CNY only. Quantities are integer micro-yuan. No fallback to the model's USD prices. */
@Serializable
internal data class MemoryPrice(val input: String, val output: String, val cached: String = "") {
    private fun price(value: String) = value.toBigDecimalOrNull()?.takeIf {
        it.scale() in 0..8 && it >= BigDecimal.ZERO && it <= BigDecimal(1000000)
    }
    fun valid() = price(input) != null && price(output) != null &&
        (cached.isEmpty() || price(cached)?.let { it <= price(input)!! } == true)
    fun quote(prompt: Int, completion: Int, hits: Int = 0): Long {
        require(valid() && hits in 0..prompt && completion >= 0)
        val normal = price(input)!!
        return (normal * (prompt - hits).toBigDecimal() +
            (price(cached) ?: normal) * hits.toBigDecimal() +
            price(output)!! * completion.toBigDecimal()).setScale(0, RoundingMode.CEILING).longValueExact()
    }
}

@Serializable
internal data class MemoryLimits(
    val enabled: Boolean = false,
    val paused: Boolean = false,
    val daily: Long = 2_000_000,
    // Serialization compatibility: former task field is now a soft daily goal.
    val task: Long = 1_000_000,
    val prices: Map<String, MemoryPrice> = emptyMap(),
) {
    val dailyGoal get() = task.coerceAtMost(daily)
    fun validate() { require(task in 0..daily && daily in 0..1_000_000_000_000L) { "每日目标不得超过停发上限" } }
}

@Serializable
internal data class MemoryCharge(
    val id: String, val day: String, val task: String, val stage: String, val model: String,
    val reserved: Long?, val price: MemoryPrice?, val created: Long,
    val status: String = "请求中", val estimate: Long? = null, val input: Int? = null,
    val output: Int? = null, val hits: Int? = null, val reasoning: Int? = null,
) {
    val counted get() = estimate ?: reserved
    val unresolved get() = status != "用量估算" && status != "手动核对"
}

internal class MemoryBudgetStop(message: String) : IllegalStateException(message)

@Serializable
internal data class MemorySpending(
    val limits: MemoryLimits = MemoryLimits(),
    val charges: List<MemoryCharge> = emptyList(),
) {
    fun reserve(request: MemoryCharge): MemorySpending {
        if (limits.paused) throw MemoryBudgetStop("记忆模型请求已暂停")
        check(charges.none { it.id == request.id })
        // Outstanding holds and unknown charges cannot disappear at a date rollover.
        val today = charges.filter { it.day == request.day || it.unresolved }
        if (limits.enabled) {
            val amount = request.reserved ?: throw MemoryBudgetStop("请先填写当前记忆模型的人民币单价")
            fun fits(rows: List<MemoryCharge>, ceiling: Long): Boolean {
                var left = ceiling
                for (row in rows) {
                    val value = row.counted ?: throw MemoryBudgetStop("有未定价请求，请先核对本机记忆用量")
                    if (value > left) return false
                    left -= value
                }
                return amount <= left
            }
            if (!fits(today, limits.daily)) throw MemoryBudgetStop("本次预留将超过今日记忆预算")
        }
        return copy(charges = charges + request)
    }

    /** Recover process-death reservations without releasing possibly billed work. */
    fun recoverInterrupted(active: Set<String>): MemorySpending {
        if (charges.none { it.status == "请求中" && it.id !in active }) return this
        return copy(charges = charges.map {
            if (it.status == "请求中" && it.id !in active) it.copy(status = "中断待核") else it
        })
    }

    fun retainSince(earliest: String): MemorySpending =
        copy(charges = charges.filter { it.day >= earliest || it.unresolved })

    fun finish(id: String, prompt: Int?, output: Int?, hits: Int?, reasoning: Int?, failed: Boolean): MemorySpending =
        copy(charges = charges.map { row ->
            if (row.id != id || row.status != "请求中") return@map row
            val valid = !failed && prompt != null && prompt > 0 && output != null && output > 0 &&
                (hits == null || hits in 0..prompt) && (reasoning == null || reasoning >= 0)
            val charge = if (valid) row.price?.let { price ->
                runCatching { price.quote(requireNotNull(prompt), maxOf(requireNotNull(output), reasoning ?: 0), hits ?: 0) }.getOrNull()
            } else null
            row.copy(input = prompt, output = output, hits = hits, reasoning = reasoning, estimate = charge,
                status = when {
                    failed -> "失败待核"
                    !valid -> "用量待核"
                    charge == null -> "未定价"
                    else -> "用量估算"
                })
        })

    fun reconcile(id: String, micros: Long): MemorySpending {
        require(micros in 0..1_000_000_000_000L)
        require(charges.any { it.id == id })
        return copy(charges = charges.map { if (it.id == id) it.copy(estimate = micros, status = "手动核对") else it })
    }
}
