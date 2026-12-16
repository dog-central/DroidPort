package org.dogcentral.droidport

import android.content.Context
import android.os.SystemClock
import org.json.JSONObject

class Portal(
    private val context: Context, private val ip: String, password: String,
    private val answer: (String) -> String, private val stop: () -> Unit,
    limits: Limits = Limits(), private val register: (Int) -> Boolean = { false },
    private val resetPeer: () -> Unit = {}
) {
    fun registerRelay(port: Int) = gate.viewing() && TailNode.ip.value == ip && register(port)
    val address get() = ip
    val gate = Gate(password, limits, SystemClock::elapsedRealtime)
    private val auth = password.isNotEmpty()
    @Volatile private var loggedIn = false
    fun expired() = gate.remainingMs() == 0L

    fun serve(request: JSONObject): JSONObject {
        val remote = request.getString("remote")
        fun reply(status: Int, body: String = "", type: String = "text/plain") =
            JSONObject().put("op", "reply").put("id", request.getLong("id"))
                .put("status", status).put("type", type).put("body", body)
        if (!tailAddress(remote) || TailNode.ip.value != ip || expired()) return reply(403)
        val path = request.getString("path")
        if (request.getString("method") == "GET") {
            if (path == "/auth") {
                if (!loggedIn) ShareService.stage.value = "브라우저 접속 · 로그인 대기 중"
                return reply(200, auth.toString())
            }
            val type = when (path) {
                "/" -> "text/html"
                "/client.js" -> "application/javascript"
                "/style.css" -> "text/css"
                else -> return reply(404)
            }
            val name = if (path == "/") "index.html" else path.drop(1)
            return reply(200, context.assets.open(name).bufferedReader().use { it.readText() }, type)
        }
        val body = request.getString("body")
        if (path == "/login") {
            val token = gate.login(remote, body) ?: return reply(403)
            if (loggedIn) resetPeer()
            loggedIn = true
            ShareService.stage.value = "인증 완료 · 영상 연결 중"
            android.os.Handler(android.os.Looper.getMainLooper()).post { Supervisor.refresh() }
            return reply(200, token)
        }
        val credential = request.optString("auth")
        if (path == "/disconnect") {
            if (!gate.disconnect(remote, credential)) return reply(403)
            resetPeer()
            ShareService.stage.value = "연결 끊김 · 다시 연결 대기 중"
            return reply(200)
        }
        if (!gate.checkIn(remote, credential, resume = path == "/resume" || path == "/end")) return reply(403)
        return when (path) {
            "/health" -> reply(200, "ok")
            "/offer", "/resume" -> runCatching {
                if (path == "/resume") resetPeer()
                val (sdp, target) = bridgeSdp(answer(body), TailNode.localIp, ip)
                reply(200, sdp).put("target", target).put("peer", remote)
            }.getOrElse {
                reply(500, it.message ?: "WebRTC")
            }
            "/end" -> { gate.close(); stop(); reply(200) }
            else -> reply(403)
        }
    }
}
