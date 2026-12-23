package me.rerere.rikkahub.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ReviewFailureReasonsTest {
    @Test fun reportsClassifiedFailuresWithoutProviderText() {
        assertEquals("模型授权失败；模型额度或请求频率受限。已保留进度，可继续重试。",
            reviewFailureReasons(listOf("AUTH", "RATE_LIMIT", "AUTH"), "all_candidates_exhausted"))
        assertFalse(reviewFailureReasons(listOf("secret-token-123"), null).contains("secret-token"))
    }

    @Test fun reportsKnownWaitAndUnknownWithoutGuessing() {
        assertEquals("没有可用的整理模型。已保留进度，可继续重试。",
            reviewFailureReasons(emptyList(), "no_available_candidate"))
        assertEquals("本步发生未分类错误。已保留进度，可继续重试。",
            reviewFailureReasons(emptyList(), "secret"))
    }
}
