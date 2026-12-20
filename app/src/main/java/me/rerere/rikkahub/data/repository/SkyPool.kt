package me.rerere.rikkahub.data.repository

import kotlin.random.Random

data class RandomPoolCandidate(val poolId: String, val sourceObjectId: String)

/** Each eligible sky has one ticket, independent of the number of rewards in that pool. */
internal fun skyPool(members: List<RandomPoolCandidate>, selected: Set<String>, previous: String?, random: Random): String {
    val eligible = members.filter { it.poolId in selected }
    require(eligible.isNotEmpty()) { "所选天象还没有内容，请先迁入作品或选择其他天象。" }
    val fresh = eligible.filterNot { it.sourceObjectId == previous }.ifEmpty { eligible }
    return fresh.map { it.poolId }.distinct().sorted().random(random)
}

// Virtual dial time and real save time are separate. Neither is used as an identity or a capacity.
internal const val SKY_DAY_MICROS = 86_400_000_000L

internal fun skyReceipt(id: String, micros: Long?, card: Int?): String {
    require(micros == null || micros in 0L until SKY_DAY_MICROS)
    return id + (micros?.let { ":sky:$it" } ?: "") + (card?.let { ":card:$it" } ?: "")
}

internal fun skyMicros(id: String): Long? =
    id.substringAfter(":sky:", "").substringBefore(':').toLongOrNull()?.takeIf { it in 0L until SKY_DAY_MICROS }

internal fun skyStamp(micros: Long): String {
    require(micros in 0L until SKY_DAY_MICROS)
    val seconds = micros / 1_000_000L
    fun two(n: Long) = n.toString().padStart(2, '0')
    return two(seconds / 3600) + ":" + two(seconds / 60 % 60) + ":" + two(seconds % 60) +
        "." + (micros % 1_000_000L).toString().padStart(6, '0')
}
