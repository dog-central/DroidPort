package org.dogcentral.droidport

import org.junit.Assert.*
import org.junit.Test

class WakeGateTest {
    private var now = 100L
    private val password = "wake only 🔒"
    private val gate = WakeGate(password) { now }
    private val ip = "100.64.1.2"

    @Test fun requireStandbyPassword() {
        assertThrows(IllegalArgumentException::class.java) { WakeGate("     short     ") { now } }
        assertThrows(IllegalArgumentException::class.java) { WakeGate("x".repeat(129)) { now } }
        assertEquals(403, gate.authorize("10.0.0.1", password))
        assertEquals(403, gate.authorize(ip, ""))
        assertEquals(403, gate.authorize(ip, "x".repeat(129)))
        assertEquals(200, gate.authorize(ip, password))
    }

    @Test fun throttleAcrossPeersAndAllowAnotherWake() {
        repeat(5) { assertEquals(403, gate.authorize(ip, "wrong")) }
        now += 29999
        assertEquals(429, gate.authorize("100.64.1.3", password))
        now++
        assertEquals(200, gate.authorize(ip, password))
        assertEquals(429, gate.authorize(ip, password))
        now += 5000
        assertEquals(200, gate.authorize(ip, password))
    }
}
