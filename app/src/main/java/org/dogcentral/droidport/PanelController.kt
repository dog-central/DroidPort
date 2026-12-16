package org.dogcentral.droidport

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import java.util.concurrent.Executors
import rikka.shizuku.Shizuku

internal fun panelAuthorized() = runCatching {
    Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
}.getOrDefault(false)

// Connection and lifecycle changes run on main. Binder calls are serialized off main
// so a stop racing a pending blank always queues restoration after it.
internal class PanelController(context: Context, private val report: (String) -> Unit) :
    ServiceConnection, AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val args = Shizuku.UserServiceArgs(ComponentName(context, PanelService::class.java))
        .processNameSuffix("panel").daemon(false).version(5)
    private val power = context.getSystemService(PowerManager::class.java)
    private val token = Binder()
    var closed = false
        private set
    private var remote: IPanel? = null
    private val timeout = Runnable { fail("Shizuku 응답 시간 초과") }

    fun start() {
        main.postDelayed(timeout, 15000)
        runCatching {
            check(panelAuthorized())
            Shizuku.bindUserService(args, this)
        }.onFailure { fail("Shizuku 실행 및 권한을 확인하세요.") }
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        if (closed || remote != null) return
        val service = IPanel.Stub.asInterface(binder)
        remote = service
        io.execute {
            val ok = runCatching { power.isInteractive && service.blank(token) }.getOrDefault(false)
            main.post {
                if (!closed) {
                    main.removeCallbacks(timeout)
                    if (ok && power.isInteractive) report("기기 화면 꺼짐 · 공유 유지 중")
                    else fail("이 기기에서 화면 끄기에 실패했습니다.")
                }
            }
        }
    }

    override fun onServiceDisconnected(name: ComponentName) {
        if (!closed) fail("Shizuku 연결 끊김 · 필요하면 전원 버튼으로 화면을 켜세요.")
    }

    private fun fail(message: String) {
        close()
        report(message)
    }

    override fun close() {
        if (closed) return
        closed = true
        main.removeCallbacks(timeout)
        val service = remote
        io.execute {
            val restored = runCatching { service?.restore() != false }.getOrDefault(false)
            runCatching { Shizuku.unbindUserService(args, this, true) }
            if (!restored) main.post { report("화면 복구 실패 · 전원 버튼으로 화면을 켜세요.") }
        }
        io.shutdown()
    }
}
