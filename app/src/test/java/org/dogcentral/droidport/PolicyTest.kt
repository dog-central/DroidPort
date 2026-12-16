package org.dogcentral.droidport

import org.junit.Assert.*
import org.junit.Test

class PolicyTest {
    @Test fun clipboardAndQrAcceptOnlyConnectionUrls() {
        val url = "https://droidport.example.ts.net:8443"
        assertTrue(isShareLink(url))
        assertTrue(isShareLink("https://100.64.1.2:8443/"))
        for (invalid in listOf("$url/?token=test", "$url#secret", "$url/login",
            "https://user:pw@example.org:8443", "http://example.org:8443", "연결 준비 중"))
            assertFalse(isShareLink(invalid))
    }
    @Test fun peerReflexiveAddressBehindTailnetRelay() {
        val mapped = "candidate:3 1 udp 1845501695 100.64.1.2 8444 typ prflx raddr 192.168.1.8 rport 51200"
        val socket = "candidate:1 1 udp 2122260223 192.168.1.8 41000 typ host"
        assertTrue(matchesRelay(mapped, socket, "192.168.1.8", 41000))
        assertTrue(matchesRelay(socket, socket, "192.168.1.8", 41000))
        assertFalse(matchesRelay(mapped, socket, "192.168.1.8", 41001))
        assertFalse(matchesRelay(mapped, socket, "192.168.1.9", 41000))
        assertFalse(matchesRelay(mapped, socket.replace("udp", "tcp"), "192.168.1.8", 41000))
        assertFalse(matchesRelay(mapped.replace("prflx", "host"), socket, "192.168.1.8", 41000))
        assertFalse(matchesRelay(mapped, socket, "192.168.1.8", -1))
    }
    @Test fun watchdogCadenceAndBackoff() {
        val watch = Watchdog()
        assertEquals(60000L, watch.delayMs(false, false))
        assertEquals(15000L, watch.delayMs(true, false))
        assertEquals(5000L, watch.delayMs(true, true))
        assertFalse(watch.check(false, 5000))
        assertFalse(watch.check(false, 10000))
        assertTrue(watch.check(false, 15000))
        assertFalse(watch.check(false, 44999))
        assertTrue(watch.check(false, 45000))
        assertFalse(watch.check(false, 104999))
        assertTrue(watch.check(false, 105000))
        assertFalse(watch.check(false, 224999))
        assertTrue(watch.check(false, 225000))
        assertFalse(watch.check(true, 225001))
        assertEquals(0, watch.misses)
    }

    @Test fun unlimitedDoesNotOverrideManualStop() {
        val gate = Gate("pw", Limits(0, 0)) { now }
        now = 7L * 86400000
        assertNotNull(gate.login(ip, "pw"))
        now *= 2
        assertTrue(gate.active())
        gate.close()
        assertFalse(gate.active())
        assertNull(gate.login(ip, "pw"))
    }

    private val ip = "100.64.1.2"
    private var now = 0L
    private val gate = Gate("password123") { now }

    @Test fun addressBoundaries() {
        for (a in listOf("100.64.0.0", "100.127.255.255")) assertTrue(tailAddress(a))
        for (a in listOf("100.63.1.2", "100.128.1.2", "192.168.0.1", "100.64.0.256", "100.064.1.1", "::1"))
            assertFalse(tailAddress(a))
    }
    @Test fun sessionAccess() {
        assertNull(gate.login("10.0.0.1", "password123"))
        assertNull(gate.login(ip, "incorrect"))
        val token = "Bearer " + gate.login(ip, "password123")
        assertTrue(gate.allows(ip, token))
        assertFalse(gate.allows("100.64.1.3", token))
        assertFalse(gate.allows(ip, ""))
        assertNull(gate.login(ip, "password123"))
        gate.close()
        assertFalse(gate.allows(ip, token))
    }
    @Test fun bruteForceCooldown() {
        repeat(5) { assertNull(gate.login(ip, "bad")) }
        assertNull(gate.login(ip, "password123"))
        now += 30000
        assertNotNull(gate.login(ip, "password123"))
    }
    @Test fun expiry() {
        val token = "Bearer " + gate.login(ip, "password123")
        now = 1800000
        assertFalse(gate.allows(ip, token))
        assertNull(gate.login(ip, "password123"))
    }
    @Test fun sessionStartsAtAuthentication() {
        val custom = Gate("pw", Limits(2, 60)) { now }
        now = 119999
        assertEquals(1L, custom.remainingMs())
        assertNotNull(custom.login(ip, "pw"))
        assertEquals(3600000L, custom.remainingMs())
        now += 3600000
        assertFalse(custom.active())
    }
    @Test fun noLoginAfterWaitLimit() {
        val custom = Gate("", Limits(1, 1440)) { now }
        now = 60000
        assertNull(custom.login(ip, ""))
    }
    @Test fun resumeRequiresSamePeerAndDoesNotExtendSession() {
        val gate = Gate("pw", Limits(5, 6)) { now }
        val auth = "Bearer " + gate.login(ip, "pw")
        now = 180000
        assertTrue(gate.waiting())
        assertFalse(gate.checkIn("100.64.1.3", auth))
        assertFalse(gate.checkIn(ip, "wrong"))
        assertEquals(135000L, gate.remainingMs())
        assertTrue(gate.checkIn(ip, auth))
        assertFalse(gate.waiting())
        assertEquals(180000L, gate.remainingMs())
        now = 360000
        assertFalse(gate.checkIn(ip, auth))
    }
    @Test fun abandonedTabExpiresEvenWithUnlimitedSession() {
        val gate = Gate("pw", Limits(1, 0)) { now }
        val auth = "Bearer " + gate.login(ip, "pw")
        now = 75000
        assertFalse(gate.checkIn(ip, auth))
        assertFalse(gate.active())
    }
    @Test fun disconnectReleasesViewerButPreservesApprovalAndDeadline() {
        val gate = Gate("pw", Limits(1, 3)) { now }
        assertFalse(gate.viewing())
        val auth = "Bearer " + gate.login(ip, "pw")
        assertTrue(gate.viewing())
        assertFalse(gate.disconnect(ip, "wrong"))
        now = 20000
        assertTrue(gate.disconnect(ip, auth))
        assertFalse(gate.viewing())
        assertTrue(gate.active())
        assertEquals(60000L, gate.remainingMs())
        assertFalse(gate.checkIn(ip, auth))
        assertFalse(gate.checkIn("100.64.1.3", auth, resume = true))
        now += 30000
        assertTrue(gate.checkIn(ip, auth, resume = true))
        assertTrue(gate.viewing())
        assertEquals(130000L, gate.remainingMs())
        assertTrue(gate.disconnect(ip, auth))
        now += 60000
        assertFalse(gate.checkIn(ip, auth, resume = true))
        assertNull(gate.login(ip, "pw"))
    }
    @Test fun newTabRequiresPasswordAndRotatesTokenWithoutExtendingSession() {
        val gate = Gate("pw", Limits(1, 2)) { now }
        val old = "Bearer " + gate.login(ip, "pw")
        now = 14999
        assertNull(gate.login(ip, "pw"))
        now++
        assertNull(gate.login(ip, "wrong"))
        val next = checkNotNull(gate.login(ip, "pw"))
        assertFalse(gate.checkIn(ip, old, resume = true))
        assertTrue(gate.checkIn(ip, "Bearer $next"))
        assertEquals(105000L, gate.remainingMs())
        val open = Gate("") { now }
        val auth = "Bearer " + open.login(ip, "")
        assertTrue(open.disconnect(ip, auth))
        assertNull(open.login(ip, ""))
        assertTrue(open.checkIn(ip, auth, resume = true))
    }
    @Test fun callbackOnlyCandidate() {
        val sdp = "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=mid:0\r\nm=application 9 UDP/DTLS/SCTP webrtc-datachannel\r\n"
        val candidate = "candidate:1 1 udp 100 192.168.1.2 9876 typ host"
        val (result, target) = bridgeSdp(withCandidates(sdp, listOf(0 to candidate)), "192.168.1.2", ip)
        assertEquals("192.168.1.2:9876", target)
        assertTrue(result.substringBefore("m=application").contains("$ip 8444 typ host"))
    }
    @Test fun optionalPasswordStillRequiresTailnet() {
        val open = Gate("") { now }
        assertNull(open.login("127.0.0.1", ""))
        assertNotNull(open.login(ip, ""))
    }
    @Test fun filterCandidates() {
        val host = "a=candidate:1 1 udp 100 192.168.1.2 9000 typ host"
        val offer = "v=0\r\n$host\r\n" + host.replace("host", "relay")
        assertEquals("v=0\r\n", withoutCandidates(offer))
        val (sdp, target) = bridgeSdp(offer, "192.168.1.2", ip)
        assertEquals("192.168.1.2:9000", target)
        assertFalse(sdp.contains("192.168."))
        assertTrue(sdp.contains("$ip 8444 typ host"))
    }

    @Test(expected = IllegalStateException::class)
    fun wrongInterfaceFailsClosed() {
        bridgeSdp("a=candidate:1 1 udp 100 10.0.0.7 9000 typ host", "10.0.0.8", ip)
    }
}
