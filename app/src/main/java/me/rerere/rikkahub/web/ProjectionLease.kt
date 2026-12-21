package me.rerere.rikkahub.web

/** An opt-in ticket belongs to one foreground session. Never persist or log it. */
internal class ProjectionLease(private val clock: () -> Long) {
    private var code: String? = null
    private var ticket: String? = null
    private var tries = 0
    private var deadline = 0L
    private var lastInput = 0L
    fun clear() {
        code = null
        ticket = null
        deadline = 0L
    }
    fun offer(pin: String) {
        clear()
        code = pin
        tries = 5
        deadline = clock() + 90_000L
    }
    fun expired() = clock() >= deadline
    fun pair(pin: String, key: String): Boolean {
        if (code == null || expired() || key.isBlank()) return false
        if (code != pin) {
            if (--tries <= 0) clear()
            return false
        }
        code = null
        ticket = key
        lastInput = clock()
        deadline = lastInput + 60_000L
        return true
    }
    fun accepts(key: String, input: Boolean = false): Boolean {
        if (ticket != key || expired()) return false
        val now = clock()
        if (input) lastInput = now
        deadline = minOf(now + 60_000L, lastInput + 30 * 60_000L)
        return !expired()
    }
}
