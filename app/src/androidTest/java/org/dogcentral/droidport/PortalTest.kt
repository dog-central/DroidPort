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

    @Test fun displayTimeoutChangesFromWaitingToSession() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        SharingDisplay(context.getSystemService(android.os.PowerManager::class.java)).use { display ->
            display.hold(false, 500)
            assertTrue(display.held)
            display.hold(true, 5000)
            Thread.sleep(750)
            assertTrue(display.held)
            display.close()
            assertFalse(display.held)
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
