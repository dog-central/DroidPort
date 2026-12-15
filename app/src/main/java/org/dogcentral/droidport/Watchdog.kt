package org.dogcentral.droidport

/** Retry only after sustained failures. A successful probe resets the backoff. */
class Watchdog {
    var misses = 0
        private set
    private var attempts = 0
    private var retryAt = 0L

    fun check(healthy: Boolean, now: Long): Boolean {
        if (healthy) {
            misses = 0
            attempts = 0
            retryAt = 0L
            return false
        }
        misses++
        if (misses < 3 || now < retryAt) return false
        retryAt = now + (30_000L shl attempts.coerceAtMost(2))
        attempts++
        return true
    }

    fun delayMs(sharing: Boolean, authenticated: Boolean): Long = when {
        authenticated || misses > 0 -> 5_000L
        sharing -> 15_000L
        else -> 60_000L
    }
}
