package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MemoryReferenceIndexTest {
    private fun atom(id: String, text: String) =
        MemoryAtom(id, "library", text, createdAt = 1L, updatedAt = 1L)

    @Test fun reusePreservesRankPrivacyAndPerPageExclusions() {
        val rows = listOf(
            atom("15", "月亮月亮月亮共同约定").copy(pinned = true),
            atom("14", "月亮月亮月亮共同约定").copy(pinned = true), // duplicate text, tie by ID
            atom("09", "一起看月亮的约定").copy(pinned = true),
            atom("08", "私密日记一起看月亮的约定").copy(pinned = true),
            atom("07", "看月亮的共同约定").copy(pinned = true, sourceExcerpt = "私密"),
            atom("06", "不相关但允许固定显示").copy(pinned = true),
            atom("05", "有空看月亮的共同约定").copy(pinned = true),
            atom("04", "一起看月亮的特别约定").copy(state = MemoryAtomState.COOLING),
            atom("03", "一起看月亮的约定" + "甲".repeat(200) + "密码").copy(pinned = true),
            atom("02", "一起看月亮的修改约定"),
            atom("01", "一起看月亮的改进约定"),
            atom("00", "ABC İXY βΓ 一起看月亮 一起看月亮"),
        ) + List(14) { atom("related-$it", "一起看月亮的约定 第${it}项") }
        val scopes = mapOf("15" to "granted", "14" to "granted", "05" to "blocked", "02" to "blocked")
        val permitted = setOf("granted")
        val index = MemoryReferenceIndex(rows, scopes, permitted)
        for (query in listOf("", "月亮月亮月亮共同约定", "一起看月亮的约定", "abc i̇xy Βγ", "月亮".repeat(3100))) {
            for (excluded in listOf(emptySet(), setOf("00", "14", "15", "09"), setOf("06", "01"))) {
                val actual = index.references(query, excluded)
                assertEquals(memoryReferences(rows, scopes, permitted, query, excluded), actual)
                assertFalse(actual.contains("私密"))
                assertFalse(actual.contains("特别约定"))
                assertFalse(actual.contains("有空看"))
            }
        }
    }

    @Test fun fiveThousandDistinctRowsPreserveExactReferenceOutputAcrossPages() {
        val vocabulary = listOf("星图颜色", "早晨阅读", "树下散步", "整理书架", "每周游泳", "研究数学", "看看海潮", "绘制地图")
        val rows = List(5000) { i ->
            val pattern = vocabulary[i % vocabulary.size]
            // Varied lengths, Chinese trigrams, duplicate grams, some equal texts, unique IDs.
            val text = "$pattern · 第${i / 8}次记录；$pattern " + ("山水风光天地星河".take(i % 9)).repeat(i % 12)
            atom("atom-${i.toString().padStart(4, '0')}", text)
                .copy(pinned = i % 911 == 0,
                    state = if (i % 92 == 1) MemoryAtomState.DORMANT else MemoryAtomState.ACTIVE,
                    sourceExcerpt = if (i % 73 == 1) "私密" else null)
        }.reversed()
        val scopes = rows.filterIndexed { i, _ -> i % 89 == 3 }.associate { it.id to "other-conversation" }
        val index = MemoryReferenceIndex(rows, scopes, emptySet())
        for (i in vocabulary.indices) {
            val page = rows.drop(i * 16).take(16)
            val query = page.joinToString(" ") { it.statement.take(320) }
            val excluded = page.mapTo(hashSetOf()) { it.id }
            assertEquals(memoryReferences(rows, scopes, emptySet(), query, excluded), index.references(query, excluded))
        }
    }

    @Test fun overCapacitySnapshotFallsBackWithoutTruncatingPotentialCandidates() {
        val rows = List(5001) { atom("atom-$it", if (it == 5000) "蓝色星空约定" else "乙") }
        val expected = memoryReferences(rows, emptyMap(), emptySet(), "蓝色星空约定")
        assertEquals("蓝色星空约定", expected)
        assertEquals(expected, MemoryReferenceIndex(rows, emptyMap(), emptySet()).references("蓝色星空约定"))
    }
}
