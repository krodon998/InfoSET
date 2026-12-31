package me.rerere.rikkahub.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossAppOperationPolicyTest {
    @Test
    fun `only fully reversible low risk plan retries once`() {
        val steps = listOf(
            step("wallet", OperationRiskLevel.REVERSIBLE_LOW),
            step("calendar", OperationRiskLevel.REVERSIBLE_LOW),
        )

        assertEquals(2, CrossAppOperationPolicy.maxAttempts(steps))
        assertTrue(CrossAppOperationPolicy.confirmationKeys(steps).isEmpty())
    }

    @Test
    fun `each high risk or irreversible step gets confirmation and disables replay`() {
        val steps = listOf(
            step("wallet", OperationRiskLevel.REVERSIBLE_HIGH),
            step("calendar", OperationRiskLevel.IRREVERSIBLE),
        )

        assertEquals(1, CrossAppOperationPolicy.maxAttempts(steps))
        assertEquals(
            setOf(
                "wallet",
                "calendar" + CrossAppOperationPolicy.IRREVERSIBLE_CONFIRM_FIRST_SUFFIX,
                "calendar" + CrossAppOperationPolicy.IRREVERSIBLE_CONFIRM_SECOND_SUFFIX,
            ),
            CrossAppOperationPolicy.confirmationKeys(steps),
        )
    }

    @Test
    fun `irreversible step requires two confirmations`() {
        val step = step("delete", OperationRiskLevel.IRREVERSIBLE)
        assertEquals(2, CrossAppOperationPolicy.confirmationKeysForStep(step).size)
    }

    private fun step(key: String, risk: OperationRiskLevel) = CrossAppOperationStep(
        key = key,
        targetAppId = "infoset.$key",
        riskLevel = risk,
        execute = {},
    )
}
