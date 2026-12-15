package org.dogcentral.droidport

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.media.AudioManager
import android.view.accessibility.AccessibilityEvent
import org.json.JSONObject

class RemoteInput : AccessibilityService() {
    companion object { var instance: RemoteInput? = null }
    override fun onServiceConnected() { instance = this }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun accept(text: String) {
        runCatching {
            val cmd = JSONObject(text)
            when (val action = cmd.getString("key")) {
                "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                "recent" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                "power" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
                "up", "down" -> getSystemService(AudioManager::class.java).adjustStreamVolume(
                    AudioManager.STREAM_MUSIC, if (action == "up") 1 else -1, AudioManager.FLAG_SHOW_UI)
                "gesture" -> {
                    val m = resources.displayMetrics
                    fun point(name: String, size: Int) = cmd.getDouble(name).also { require(it in 0.0..1.0) }.toFloat() * (size - 1)
                    val path = Path().apply {
                        moveTo(point("x", m.widthPixels), point("y", m.heightPixels))
                        lineTo(point("toX", m.widthPixels), point("toY", m.heightPixels))
                    }
                    val stroke = GestureDescription.StrokeDescription(path, 0, cmd.getLong("ms").coerceIn(50, 2000))
                    dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
                }
            }
        }
    }
}
