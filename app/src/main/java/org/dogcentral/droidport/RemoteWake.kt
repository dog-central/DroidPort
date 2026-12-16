package org.dogcentral.droidport

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.widget.TextView
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject

// Only the accessibility service launches this private, short-lived screen.
// No keyguard dismissal, capture consent or remote controls are requested.
class WakeActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val elapsed = SystemClock.elapsedRealtime() - intent.getLongExtra("at", -10000L)
        val allowed = if (intent.getBooleanExtra("viewer", false)) RemoteWake.viewerActive
            else RemoteWake.enabled.value && ConnectionService.enabled.value
        if (!allowed || elapsed !in 0..3500L) {
            finish()
            return
        }
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setContentView(TextView(this).apply {
            gravity = Gravity.CENTER
            text = "DroidPort · Tailnet 기기에서 화면을 켰습니다."
            postDelayed({ finish() }, 1500)
        })
    }
}

internal object RemoteWake {
    val enabled = mutableStateOf(false)
    @Volatile private var gate: WakeGate? = null
    private val main = Handler(Looper.getMainLooper())

    fun configure(password: String?) {
        gate = password?.let { WakeGate(it, SystemClock::elapsedRealtime) }
        enabled.value = gate != null
        TailNode.setStandby(ConnectionService.enabled.value)
    }

    // Scoped to the live Tailnet viewer, independent of standby wake credentials.
    var viewerActive = false
        private set

    fun viewerChanged(context: Context, active: Boolean) {
        if (active == viewerActive) return
        viewerActive = active
        if (active) wake(context, viewer = true) { status ->
            if (viewerActive && status != "awake") ShareService.stage.value =
                "화면 깨우기 실패 · 접근성 서비스와 백그라운드 실행 설정을 확인하세요."
        }
    }

    private fun wake(context: Context, viewer: Boolean = false, result: (String) -> Unit) {
        val power = context.getSystemService(PowerManager::class.java)
        if (power.isInteractive) return result("awake")
        val service = RemoteInput.instance ?: return result("accessibility")
        runCatching {
            service.startActivity(Intent(service, WakeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                .putExtra("viewer", viewer).putExtra("at", SystemClock.elapsedRealtime()))
        }.onFailure { return result("blocked") }
        main.postDelayed({ result(if (power.isInteractive) "awake" else "blocked") }, 2200)
    }

    fun handle(context: Context, msg: JSONObject, send: (JSONObject) -> Unit) {
        fun reply(status: Int, body: String = "", type: String = "text/plain") {
            send(JSONObject().put("op","reply").put("id",msg.getLong("id"))
                .put("status",status).put("body",body).put("type",type))
        }
        val remote = msg.getString("remote")
        val current = gate ?: return reply(403)
        if (!tailAddress(remote) || !ConnectionService.enabled.value || TailNode.ip.value == null)
            return reply(403)
        val path = msg.getString("path")
        val method = msg.getString("method")
        if (method == "GET") {
            val (name, type) = when (path) {
                "/" -> "wake.html" to "text/html"
                "/wake.js" -> "wake.js" to "application/javascript"
                "/style.css" -> "style.css" to "text/css"
                else -> return reply(404)
            }
            return reply(200, context.assets.open(name).bufferedReader().use { it.readText() }, type)
        }
        if (method != "POST" || path != "/wake") return reply(404)
        val code = current.authorize(remote, msg.getString("body"))
        if (code != 200) return reply(code)
        main.post {
            if (gate !== current || !ConnectionService.enabled.value || ShareService.running.value)
                reply(409)
            else wake(context) { reply(if (it == "awake") 200 else 503, it) }
        }
    }
}
