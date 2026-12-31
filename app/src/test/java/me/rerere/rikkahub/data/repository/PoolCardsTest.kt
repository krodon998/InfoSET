package me.rerere.rikkahub.data.repository

import org.junit.Assert.assertEquals
import org.junit.Test

class PoolCardsTest {
    @Test fun numberedCardsKeepContinuationAndOmitPreamble() {
        assertEquals(listOf("甲\n  下一行", "乙"),
            poolCards("# 小纸条\n> 使用说明\n\n1. 甲\n  下一行\n\n2、乙"))
    }
    @Test fun separatedNotesPreserveInternalParagraphs() {
        assertEquals(listOf("甲\n\n乙","丙"),
            poolCards("---\ntitle: 测试\n---\n# 纸条\n甲\n\n乙\n---\n丙"))
        assertEquals(listOf("甲","乙"), poolCards("- 甲\n- 乙"))
        assertEquals(listOf("甲","乙"), poolCards("甲\n\n乙"))
    }
}
