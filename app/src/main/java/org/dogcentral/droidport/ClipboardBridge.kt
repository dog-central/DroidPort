package org.dogcentral.droidport

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.view.WindowManager
import android.widget.TextView
import org.json.JSONObject

// All operations run on main. Only keep the callback until focus arrives or the request expires.
internal class ClipboardBridge {
    private val main = Handler(Looper.getMainLooper())
    private var cancel: (() -> Unit)? = null
    private var editor: RemoteInput? = null

    fun enableInput(service: RemoteInput?) {
        if (Build.VERSION.SDK_INT < 33 || service == null || service === editor) return
        runCatching {
            val info = service.serviceInfo
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
            service.serviceInfo = info
            editor = service
        }
    }

    fun close() {
        cancel?.invoke()
        if (Build.VERSION.SDK_INT >= 33) editor?.let { service ->
            runCatching {
                val info = service.serviceInfo
                info.flags = info.flags and AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR.inv()
                service.serviceInfo = info
            }
        }
        editor = null
    }

    fun request(cmd: JSONObject, allowed: () -> Boolean, send: (String) -> Unit) {
        val id = cmd.optInt("id")
        if (id <= 0) return
        fun reply(status: String, text: String? = null) {
            send(JSONObject().put("key", "clipboard").put("id", id)
                .put("status", status).put("text", text).toString())
        }
        val service = RemoteInput.instance ?: return reply("disabled")
        fun valid() = allowed() && RemoteInput.instance === service &&
            !service.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (!valid()) return reply("disabled")
        if (cancel != null) return reply("busy")
        val action = cmd.optString("action")
        val text = cmd.opt("text") as? String
        if (action != "read" && (text.isNullOrEmpty() || text.toByteArray().size > 8192))
            return reply("invalid")
        val clipboard = service.getSystemService(ClipboardManager::class.java)
        when (action) {
            "type" -> {
                if (Build.VERSION.SDK_INT < 33) return reply("unsupported")
                enableInput(service)
                val connection = service.inputMethod?.currentInputConnection ?: return reply("focus")
                runCatching { connection.commitText(text!!, 1, null) }
                    .fold({ reply("typed") }, { reply("focus") })
            }
            "write" -> runCatching {
                val clip = ClipData.newPlainText("DroidPort", text!!)
                clip.description.extras = PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
                clipboard.setPrimaryClip(clip)
            }.fold({ reply("written") }, { reply("failed") })
            "read" -> {
                // A temporary focusable accessibility window lets Android grant clipboard access
                // without navigating away from the shared app or inspecting its view tree.
                val wm = service.getSystemService(WindowManager::class.java)
                val view = TextView(service).apply {
                    this.text = "DroidPort · 클립보드 가져오는 중"
                    setBackgroundColor(0xff12212b.toInt())
                    setTextColor(0xffffffff.toInt())
                    setPadding(32, 24, 32, 24)
                }
                val params = WindowManager.LayoutParams(-2, -2,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
                    PixelFormat.TRANSLUCENT)
                val timeout = Runnable { cancel?.invoke(); reply("failed") }
                fun remove() {
                    cancel = null
                    main.removeCallbacks(timeout)
                    runCatching { wm.removeViewImmediate(view) }
                }
                cancel = ::remove
                view.viewTreeObserver.addOnWindowFocusChangeListener { focused ->
                    if (focused) view.post {
                        if (!view.isAttachedToWindow || !view.hasWindowFocus()) return@post
                        try {
                            if (!valid()) return@post reply("disabled")
                            val clip = clipboard.primaryClip
                            val value = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).text else null
                            when {
                                value.isNullOrEmpty() -> reply("empty")
                                value.length > 8192 || value.toString().toByteArray().size > 8192 -> reply("invalid")
                                else -> reply("read", value.toString())
                            }
                        } catch (_: Exception) {
                            reply("failed")
                        } finally {
                            remove()
                        }
                    }
                }
                main.postDelayed(timeout, 2500)
                runCatching { wm.addView(view, params) }.onFailure { remove(); reply("failed") }
            }
            else -> reply("invalid")
        }
    }
}
