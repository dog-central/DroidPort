package org.dogcentral.droidport

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.LinkProperties
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.mutableStateOf
import java.net.Inet4Address

/** Only the user-selected standby mode runs independently of MediaProjection. */
class ConnectionService : Service() {
    companion object {
        val enabled = mutableStateOf(false)
        fun configure(context: Context, on: Boolean) {
            val prefs = context.getSharedPreferences("sharing", MODE_PRIVATE)
            prefs.edit().putBoolean("standby", on).apply()
            enabled.value = on
            val intent = Intent(context, ConnectionService::class.java)
            if (on) context.startForegroundService(intent) else {
                RemoteWake.configure(null)
                context.stopService(intent)
                if (!ShareService.running.value) TailNode.disconnect()
            }
        }
    }

    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences("sharing", MODE_PRIVATE)
        if (intent?.action == "disconnect" || !prefs.getBoolean("standby", false)) {
            configure(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        val notices = getSystemService(NotificationManager::class.java)
        notices.createNotificationChannel(NotificationChannel("standby", "상시 접속", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 3, Intent(this, javaClass).setAction("disconnect"), PendingIntent.FLAG_IMMUTABLE)
        startForeground(3, Notification.Builder(this, "standby")
            .setSmallIcon(android.R.drawable.ic_menu_share).setContentTitle("DroidPort · Tailnet 상시 접속")
            .setContentText("화면 공유는 별도 승인이 필요합니다.").setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "상시 접속 끄기", stop).build()).build())
        enabled.value = true
        TailNode.setStandby(true)
        Supervisor.attach(applicationContext, true)
        return START_STICKY
    }
    override fun onDestroy() {
        enabled.value = false
        RemoteWake.configure(null)
        Supervisor.detach(true)
        if (!ShareService.running.value) TailNode.disconnect()
        super.onDestroy()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = ctx.getSharedPreferences("sharing", Context.MODE_PRIVATE)
        if (prefs.getBoolean("standby", false) && prefs.getBoolean("boot", false)) {
            runCatching { ConnectionService.configure(ctx, true) }
                .onFailure { TailNode.label.value = "자동 시작이 제한되었습니다. 앱을 열어 연결하세요." }
        }
    }
}

// Both services share a single monitor. All scheduling decisions run on the main thread.
object Supervisor {
    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var standby = false
    private var sharing = false
    private var policy = Watchdog()
    private val tick = Runnable { check() }
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = schedule()
        override fun onLost(network: Network) = schedule()
        override fun onLinkPropertiesChanged(network: Network, props: LinkProperties) = schedule()
    }
    private fun schedule() {
        main.post {
            if (app != null) {
                main.removeCallbacks(tick)
                main.postDelayed(tick, 1000)
            }
        }
    }

    fun attach(context: Context, idle: Boolean) {
        if (idle) standby = true else sharing = true
        if (app == null) {
            app = context.applicationContext
            policy = Watchdog()
            context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(callback)
            if (TailNode.ip.value == null) TailNode.connect(context)
        }
        check()
    }

    fun detach(idle: Boolean) {
        if (idle) standby = false else sharing = false
        if (standby || sharing) return
        main.removeCallbacks(tick)
        app?.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback)
        app = null
    }

    fun refresh() {
        if (app != null) check()
    }

    private fun check() {
        main.removeCallbacks(tick)
        val context = app ?: return
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val local = cm.getLinkProperties(cm.activeNetwork)?.linkAddresses
            ?.firstOrNull { it.address is Inet4Address }?.address?.hostAddress
        val now = SystemClock.elapsedRealtime()
        val connected = TailNode.ip.value != null
        val healthy = connected && local == TailNode.localIp && now - TailNode.lastHealthy < 15_000
        if (now >= TailNode.tlsDeadline && TailNode.login.value == null && policy.check(healthy, now)) {
            if (local != null) {
                if (connected || TailNode.busy.value) TailNode.restart(context)
                else TailNode.connect(context)
            }
        }
        main.postDelayed(tick, policy.delayMs(sharing, TailNode.authenticated()))
    }
}
