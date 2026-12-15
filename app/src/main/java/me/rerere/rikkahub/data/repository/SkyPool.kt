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
