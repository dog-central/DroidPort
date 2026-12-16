package org.dogcentral.droidport

import android.app.*
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.Log
import android.view.View

// Emulator-only harness. No image data is stored. Observe a solid test target
// change colour after a tap while the physical display reports OFF.
class PanelProbe : Activity() {
    private var panel: PanelController? = null
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == "probe.blank" && packageName.endsWith(".probe")) {
            if (!panelAuthorized()) rikka.shizuku.Shizuku.requestPermission(35)
            else if (panel == null) {
                panel = PanelController(applicationContext) { Log.i("PanelProbe", it) }
                panel?.start()
            }
        }
        if (intent.action == "probe.restore") {
            panel?.close()
            panel = null
        }
        if (intent.action == "probe.tap") {
            checkNotNull(RemoteInput.instance).accept(
                org.json.JSONObject("""{"key":"gesture","x":0.5,"y":0.5,"toX":0.5,"toY":0.5,"ms":100}"""))
        }
    }

    override fun onDestroy() {
        panel?.close()
        super.onDestroy()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (intent.action == "probe.wake" && packageName.endsWith(".probe")) {
            // Exercise the real standby request handler after the app has lost foreground.
            ConnectionService.enabled.value = true
            TailNode.ip.value = "100.64.0.1"
            RemoteWake.configure("emulator-test")
            val handler = Handler(Looper.getMainLooper())
            fun request(password: String) {
                val msg = org.json.JSONObject().put("remote", "100.64.0.2").put("method", "POST")
                    .put("path", "/wake").put("body", password).put("id", 1)
                RemoteWake.handle(applicationContext, msg) {
                    Log.i("WakeProbe", "status=" + it.getInt("status") + " state=" + it.getString("body") +
                        " interactive=" + getSystemService(PowerManager::class.java).isInteractive +
                        " locked=" + getSystemService(KeyguardManager::class.java).isKeyguardLocked)
                }
            }
            handler.postDelayed({ request("incorrect") }, 12000)
            handler.postDelayed({ request("emulator-test") }, 16000)
            moveTaskToBack(true)
            return
        }
        setContentView(View(this).apply {
            keepScreenOn = true
            setBackgroundColor(Color.RED)
            setOnClickListener { setBackgroundColor(Color.GREEN) }
        })
        val manager = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(manager.createScreenCaptureIntent(
            MediaProjectionConfig.createConfigForDefaultDisplay()), 1)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (result == RESULT_OK && data != null)
            startForegroundService(Intent(this, ProbeCapture::class.java).putExtra("permission", data))
    }
}

class ProbeCapture : Service() {
    private var projection: MediaProjection? = null
    private val reader by lazy { ImageReader.newInstance(256, 512, PixelFormat.RGBA_8888, 2) }
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent, flags: Int, id: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("probe", "Test capture", NotificationManager.IMPORTANCE_LOW))
        startForeground(10, Notification.Builder(this, "probe").setContentTitle("DroidPort panel test")
            .setSmallIcon(android.R.drawable.ic_menu_share).build())
        val main = Handler(Looper.getMainLooper())
        main.postDelayed({ stopSelf() }, 120000)
        var last = ""
        reader.setOnImageAvailableListener({ source ->
            source.acquireLatestImage()?.use { image ->
                val plane = image.planes[0]
                val offset = 256 * plane.rowStride + 128 * plane.pixelStride
                val color = when {
                    plane.buffer.get(offset).toInt() == -1 && plane.buffer.get(offset + 1).toInt() == 0 -> "RED"
                    plane.buffer.get(offset).toInt() == 0 && plane.buffer.get(offset + 1).toInt() == -1 -> "GREEN"
                    else -> "OTHER"
                }
                if (last != color) Log.i("PanelProbe", color)
                last = color
            }
        }, main)
        projection = getSystemService(MediaProjectionManager::class.java)
            .getMediaProjection(Activity.RESULT_OK, intent.getParcelableExtra("permission", Intent::class.java)!!)!!.apply {
                registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() { Log.i("PanelProbe", "STOP"); stopSelf() }
                }, main)
                createVirtualDisplay("probe", 256, 512, 160, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.surface, null, main)
            }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        projection?.stop()
        reader.close()
        super.onDestroy()
    }
}

// Run as shell via app_process on a disposable emulator with the probe APK in CLASSPATH.
object PanelShellProbe {
    private fun verifyOff() {
        val dump = ProcessBuilder("/system/bin/dumpsys", "SurfaceFlinger").start()
        val states = dump.inputStream.bufferedReader().useLines { lines ->
            lines.filter { "powerMode=" in it }.map { it.trim() }.toList()
        }
        println(states)
        check(states.any { it.contains("powerMode=Off", true) })
    }

    @JvmStatic fun main(args: Array<String>) {
        val panel = PanelService()
        if (args.singleOrNull() == "check-only") {
            check(panel.supported())
            println("Physical display token available")
            return
        }
        check(Build.FINGERPRINT.contains("emulator") || Build.MODEL.contains("sdk"))
        try {
            check(panel.blank(Binder()))
            check(!panel.blank(Binder()))
            Thread.sleep(1500)
            verifyOff()
            println("OFF " + System.currentTimeMillis())
            Log.i("PanelProbe", "OFF")
            check(ProcessBuilder("/system/bin/am", "start", "--activity-single-top", "-a", "probe.tap",
                "-n", "org.dogcentral.droidport.probe/org.dogcentral.droidport.PanelProbe").start().waitFor() == 0)
            Thread.sleep(3500)
            verifyOff()
        } finally {
            check(panel.restore())
            check(panel.restore())
            Log.i("PanelProbe", "RESTORED")
            println("RESTORED")
        }
    }
}
