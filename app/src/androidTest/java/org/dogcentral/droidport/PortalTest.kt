package org.dogcentral.droidport

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class PortalTest {
    @Test fun standbyRecoversAndStopsWithoutCapturing() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val prefs = context.getSharedPreferences("sharing", android.content.Context.MODE_PRIVATE)
        org.junit.Assume.assumeFalse(prefs.getBoolean("standby", false))
        val activity = test.startActivitySync(android.content.Intent(context, MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        fun awaitState(seconds: Int, predicate: () -> Boolean) {
            repeat(seconds * 5) {
                if (predicate()) return
                Thread.sleep(200)
            }
            fail("Timed out waiting for supervisor state: " + TailNode.label.value)
        }
        try {
            test.runOnMainSync { ConnectionService.configure(context, true) }
            awaitState(30) { TailNode.ip.value != null || TailNode.login.value != null }
            org.junit.Assume.assumeNotNull(TailNode.ip.value)
            assertFalse(ShareService.running.value)
            val first = TailNode.lastHealthy
            test.runOnMainSync { TailNode.disconnect() }
            awaitState(5) { TailNode.ip.value == null }
            awaitState(50) { TailNode.ip.value != null && TailNode.lastHealthy > first }
            assertFalse(ShareService.running.value)
        } finally {
            test.runOnMainSync { ConnectionService.configure(context, false); activity.finish() }
            awaitState(8) { !TailNode.busy.value && TailNode.ip.value == null }
            Thread.sleep(5500)
            assertFalse(ConnectionService.enabled.value)
            assertNull(TailNode.ip.value)
            assertFalse(TailNode.busy.value)
        }
    }

    @Test fun sessionResourcesRelease() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        SessionResources(context).use { resources ->
            resources.hold(false, 5000)
            assertTrue(resources.cpuHeld)
            assertTrue(resources.wifiHeld)
            resources.hold(true, 10000)
            assertTrue(resources.cpuHeld)
            assertTrue(resources.wifiHeld)
            resources.close()
            assertFalse(resources.cpuHeld)
            assertFalse(resources.wifiHeld)
        }
    }

    @Test fun onlyConnectedViewerHoldsDisplay() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        SharingDisplay(context.getSystemService(android.os.PowerManager::class.java)).use { display ->
            display.hold(false, 500)
            assertFalse(display.held)
            display.hold(true, 5000)
            Thread.sleep(750)
            assertTrue(display.held)
            display.hold(false, 5000)
            assertFalse(display.held)
            display.hold(true, 5000)
            assertTrue(display.held)
            display.close()
            assertFalse(display.held)
        }
    }

    @Test fun disconnectAndReconnectKeepTheSameCaptureSession() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val ip = "100.64.1.2"
        val previous = TailNode.ip.value
        var resets = 0
        var stops = 0
        val portal = Portal(context, ip, "test-password", {
            "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=candidate:1 1 udp 123 ${TailNode.localIp} 1234 typ host\r\n"
        }, { stops++ }, resetPeer = { resets++ })
        fun request(path: String, token: String = "") = portal.serve(JSONObject()
            .put("remote", "100.64.1.3").put("id", 1).put("method", "POST")
            .put("path", path).put("auth", "Bearer $token").put("body", "test-password"))
        try {
            TailNode.ip.value = ip
            val token = request("/login").getString("body")
            assertEquals(403, request("/disconnect", "wrong").getInt("status"))
            assertEquals(0, resets)
            assertEquals(200, request("/disconnect", token).getInt("status"))
            assertEquals(1, resets)
            assertEquals(403, request("/health", token).getInt("status"))
            assertTrue(portal.gate.waiting())
            assertEquals(200, request("/resume", token).getInt("status"))
            assertTrue(portal.gate.viewing())
            assertEquals(0, stops)
            assertEquals(200, request("/end", token).getInt("status"))
            assertEquals(1, stops)
        } finally {
            TailNode.ip.value = previous
        }
    }

    @Test fun loopbackIsDenied() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val portal = Portal(context, "100.64.1.2", "test", { error("unexpected offer") }, {})
        val req = JSONObject().put("remote", "127.0.0.1").put("id", 1)
        assertEquals(403, portal.serve(req).getInt("status"))
    }

    @Test fun embeddedNodeStarts() {
        val test = InstrumentationRegistry.getInstrumentation()
        test.runOnMainSync { TailNode.connect(test.targetContext) }
        try {
            repeat(40) {
                if (TailNode.login.value != null || TailNode.ip.value != null) return
                if (!TailNode.busy.value) fail(TailNode.label.value)
                Thread.sleep(1000)
            }
            fail("Timed out: " + TailNode.label.value)
        } finally {
            TailNode.disconnect()
            repeat(30) { if (TailNode.busy.value || TailNode.ip.value != null) Thread.sleep(100) }
            assertFalse(TailNode.busy.value)
            assertNull(TailNode.ip.value)
        }
    }
}
