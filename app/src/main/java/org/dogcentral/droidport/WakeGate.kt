package org.dogcentral.droidport

import java.security.MessageDigest
import java.security.SecureRandom

// A standby credential never creates a media session. Its lifetime is the running service.
internal class WakeGate(password: String, private val clock: () -> Long) {
    init { require(password.trim().length >= 10 && password.length <= 128) }
    private val salt = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private fun digest(value: String) = MessageDigest.getInstance("SHA-256").run {
        update(salt)
        digest(value.toByteArray())
    }
    private val expected = digest(password)
    private var failures = 0
    private var nextAttempt = 0L

    @Synchronized fun authorize(remote: String, input: String): Int {
        if (!tailAddress(remote)) return 403
        val now = clock()
        if (now < nextAttempt) return 429
        if (input.length > 128 || !MessageDigest.isEqual(expected, digest(input))) {
            if (++failures >= 5) {
                nextAttempt = now + 30000
                failures = 0
            }
            return 403
        }
        failures = 0
        nextAttempt = now + 5000
        return 200
    }
}
