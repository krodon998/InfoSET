package me.rerere.rikkahub.web

import org.junit.Assert.*
import org.junit.Test

class ProjectionLeaseTest {
    private var now = 1L
    private val lease = ProjectionLease { now }

    @Test fun oneHostAndOneCode() {
        assertFalse(lease.accepts(""))
        lease.offer("12345678")
        assertTrue(lease.pair("12345678", "A"))
        assertFalse(lease.pair("12345678", "B"))
        assertFalse(lease.accepts("B"))
        assertTrue(lease.accepts("A"))
        lease.clear()
        assertFalse(lease.accepts("A"))
    }
    @Test fun expiresOnFailuresOrDisconnect() {
        lease.offer("code")
        repeat(5) { assertFalse(lease.pair("other", "x")) }
        assertFalse(lease.pair("code", "x"))
        lease.offer("code")
        now += 90001
        assertFalse(lease.pair("code", "x"))
        lease.offer("code")
        assertTrue(lease.pair("code", "x"))
        now += 60001
        assertFalse(lease.accepts("x"))
    }
    @Test fun pollingCannotKeepIdleSessionForever() {
        lease.offer("code")
        lease.pair("code", "x")
        repeat(59) { now += 30000; assertTrue(lease.accepts("x")) }
        now += 30000
        assertFalse(lease.accepts("x"))
    }
}
