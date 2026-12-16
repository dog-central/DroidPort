package org.dogcentral.droidport

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.util.concurrent.Executors

object TailNode {
    val ip = mutableStateOf<String?>(null)
    val login = mutableStateOf<Uri?>(null)
    val label = mutableStateOf("Tailnet에 연결하세요")
    val busy = mutableStateOf(false)
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var process: Process? = null
    @Volatile private var portal: Portal? = null
    @Volatile var lastHealthy = 0L
        private set
    @Volatile var tlsDeadline = 0L
        private set
    private var standby = false
    private var restartRequested = false
    @Volatile private var cancelled = false
    fun authenticated() = portal?.gate?.active() == true
    fun setStandby(value: Boolean) {
        standby = value
        if (ip.value != null) runCatching { send(JSONObject().put("op", when {
            !value -> "noidle"
            RemoteWake.enabled.value -> "wakeidle"
            else -> "idle"
        })) }
    }
    @Volatile var localIp = ""
        private set
    var host = ""
        private set
    var dnsStatus = ""
        private set
    var fingerprint = ""
        private set

    fun connect(ctx: Context) {
        if (busy.value || ip.value != null) return
        val app = ctx.applicationContext
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val props = cm.getLinkProperties(cm.activeNetwork)
        val address = props?.linkAddresses?.firstOrNull { it.address is Inet4Address }
        if (address == null) {
            label.value = "Wi-Fi 또는 모바일 데이터의 IPv4 연결이 필요합니다."
            return
        }
        localIp = address.address.hostAddress!!
        val init = JSONObject().put("name", props.interfaceName)
            .put("address", "$localIp/${address.prefixLength}")
            .put("dns", props.dnsServers.firstOrNull()?.hostAddress ?: "")
        busy.value = true
        cancelled = false
        label.value = "Tailscale 연결 중…"
        io.execute {
            var reason = "연결이 종료되었습니다."
            try {
                val dir = File(app.noBackupFilesDir, "tsnet").apply { mkdirs() }
                val bin = File(app.applicationInfo.nativeLibraryDir, "libtailnode.so")
                val p = ProcessBuilder(bin.path, dir.path).directory(dir).apply {
                    environment()["HOME"] = dir.path
                    environment()["TMPDIR"] = app.cacheDir.path
                    environment()["TS_NO_LOGS_NO_SUPPORT"] = "true"
                }.redirectError(File("/dev/null")).start()
                process = p
                if (cancelled) return@execute
                send(init)
                p.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        val msg = JSONObject(line)
                        when (msg.getString("event")) {
                            "tls" -> {
                                tlsDeadline = android.os.SystemClock.elapsedRealtime() + 95_000L
                                main.post { label.value = "HTTPS 인증서 발급 및 검증 중…" }
                            }
                            "healthy" -> lastHealthy = android.os.SystemClock.elapsedRealtime()
                            "login" -> {
                                val url = Uri.parse(msg.getString("value"))
                                require(url.scheme == "https" && url.host in setOf("login.tailscale.com", "controlplane.tailscale.com"))
                                main.post {
                                    login.value = url
                                    label.value = "브라우저에서 기기 등록을 승인하세요."
                                }
                            }
                            "ready" -> main.post {
                                tlsDeadline = 0L
                                if (cancelled) return@post
                                host = msg.getString("host")
                                val dns = when {
                                    !msg.optBoolean("tailnetKnown") -> "확인 불가"
                                    msg.optBoolean("magicDNS") -> "켜짐"
                                    else -> "꺼짐"
                                }
                                val cert = if (msg.optBoolean("hasCertDomain")) "있음" else "없음"
                                dnsStatus = if (msg.getString("fingerprint").isEmpty())
                                    "MagicDNS $dns · HTTPS 인증서 검증 완료"
                                else "노드 시작 시 MagicDNS $dns · HTTPS 인증서용 도메인 $cert"
                                fingerprint = msg.getString("fingerprint")
                                login.value = null
                                ip.value = msg.getString("ip")
                                label.value = "연결됨"
                                busy.value = false
                                lastHealthy = android.os.SystemClock.elapsedRealtime()
                                setStandby(standby)
                                portal?.let { server ->
                                    if (server.address == ip.value && !server.expired()) runCatching { startServing(server) }
                                }
                                Supervisor.refresh()
                            }
                            "relay" -> {
                                val ok = runCatching { portal?.registerRelay(msg.getInt("port")) == true }.getOrDefault(false)
                                send(JSONObject().put("op", "relay-ready").put("id", msg.getLong("id"))
                                    .put("status", if (ok) 200 else 503))
                            }
                            "http" -> {
                                val server = portal
                                if (server != null) send(server.serve(msg))
                                else RemoteWake.handle(app, msg) { response ->
                                    if (process === p && !cancelled) runCatching { send(response) }
                                }
                            }
                            "error" -> reason = msg.optString("value").take(120)
                        }
                    }
                }
                if (p.waitFor() != 0) reason = "내장 모듈 종료 (${p.exitValue()})"
            } catch (_: java.io.InterruptedIOException) {
                // Closing the child process interrupts a pending pipe read.
            } catch (e: Exception) {
                reason = "연결 실패 · " + e.javaClass.simpleName
            } finally {
                process?.destroy()
                process = null
                main.post {
                    tlsDeadline = 0L
                    ip.value = null
                    login.value = null
                    busy.value = false
                    label.value = reason
                    if (restartRequested) {
                        restartRequested = false
                        connect(app)
                    } else Supervisor.refresh()
                }
            }
        }
    }

    @Synchronized private fun send(obj: JSONObject) {
        val out = checkNotNull(process).outputStream
        out.write((obj.toString() + "\n").toByteArray())
        out.flush()
    }

    fun restart(context: Context) {
        if (ip.value == null && !busy.value) connect(context)
        else {
            restartRequested = true
            cancelled = true
            process?.destroy()
        }
    }

    fun disconnect() {
        restartRequested = false
        cancelled = true
        process?.destroy()
    }

    fun startServing(value: Portal) {
        portal = value
        send(JSONObject().put("op", "start"))
    }
    fun stopServing(value: Portal) {
        if (portal !== value) return
        portal = null
        runCatching { send(JSONObject().put("op", "stop")) }
    }
}
