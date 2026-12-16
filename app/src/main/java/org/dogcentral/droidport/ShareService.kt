package org.dogcentral.droidport

import android.app.*
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.net.wifi.WifiManager
import androidx.compose.runtime.mutableStateOf
import org.webrtc.PeerConnectionFactory
import java.util.concurrent.Executors

class ShareService : Service() {
    companion object {
        val status = mutableStateOf("")
        val running = mutableStateOf(false)
        val showHome = mutableStateOf(false)
        val stage = mutableStateOf("")
        val countdown = mutableStateOf("")
        val fingerprint = mutableStateOf("")
        val panelStatus = mutableStateOf("")
        internal var blankPanel: (() -> Unit)? = null
        private val worker = Executors.newSingleThreadExecutor()
    }
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stopped = false
    @Volatile private var portal: Portal? = null
    private var stream: Stream? = null
    private var address = ""
    private val clipboard = ClipboardBridge()
    private var controls = false
    private var keepDisplay = false
    private var passwordProtected = false
    private var panel: PanelController? = null
    private val displayLock by lazy { SharingDisplay(getSystemService(PowerManager::class.java)) }
    private var resourcesHeld: SessionResources? = null
    private var lastMediaCheck = 0L
    private var lostSince = 0L

    override fun onBind(intent: Intent?) = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running.value) return START_STICKY
        val notices = getSystemService(NotificationManager::class.java)
        notices.createNotificationChannel(NotificationChannel("share", "화면 공유", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
        // A sticky restart cannot reuse the previous MediaProjection consent.
        if (intent == null) {
            status.value = "서비스가 다시 시작되었습니다. 화면 공유를 다시 승인하세요."
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED || android.os.Build.VERSION.SDK_INT < 33) {
                notices.notify(2, Notification.Builder(this, "share")
                    .setSmallIcon(android.R.drawable.ic_menu_share)
                    .setContentTitle("DroidPort · 공유 재개 필요")
                    .setContentText(status.value).setAutoCancel(true).setContentIntent(open).build())
            }
            stopSelf()
            return START_NOT_STICKY
        }
        notices.cancel(2)
        val stop = PendingIntent.getService(this, 0, Intent(this, ShareService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, "share")
            .setSmallIcon(android.R.drawable.ic_menu_share).setContentTitle("DroidPort · 화면 공유 중")
            .setContentText("공유 상태를 확인하려면 누르세요").setOngoing(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "공유 중지", stop).build()).build())
        running.value = true
        panelStatus.value = ""
        stage.value = "브라우저 접속 대기 중"
        status.value = "보안 연결 준비 중…"
        controls = intent.getBooleanExtra("controls", false)
        passwordProtected = intent.getStringExtra("password").orEmpty().trim().length >= 10
        val allowClipboard = controls && intent.getBooleanExtra("clipboard", false) && passwordProtected
        if (allowClipboard) clipboard.enableInput(RemoteInput.instance)
        keepDisplay = intent.getBooleanExtra("keepDisplay", true)
        val limits = Limits(intent.getIntExtra("wait", 5), intent.getIntExtra("session", 30))
        val initial = if (limits.waitMinutes == 0) 600_000L else limits.waitMinutes * 60_000L
        resourcesHeld = SessionResources(applicationContext).also { it.hold(false, initial) }
        address = TailNode.ip.value.orEmpty()
        val permission = intent.getParcelableExtra<Intent>("projection")
        if (address.isEmpty() || permission == null) {
            status.value = "Tailscale 연결 및 화면 공유 권한을 확인하세요."
            stopSelf()
            return START_NOT_STICKY
        }
        Supervisor.attach(applicationContext, false)
        worker.execute {
            try {
                // Native teardown runs on the worker after Android destroys this service.
                // Its network receivers must survive until PeerConnection.dispose().
                val app = applicationContext
                PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions())
                val media = Stream(app, permission, intent.getBooleanExtra("audio", false), ::end, ::onViewerReady) { text, dc ->
                    main.post {
                        fun active() = !stopped && portal?.gate?.viewing() == true &&
                            TailNode.ip.value == address && stream?.current(dc) == true
                        if (!active()) return@post
                        val cmd = runCatching { org.json.JSONObject(text) }.getOrNull() ?: return@post
                        if (cmd.optString("key") == "clipboard") {
                            clipboard.request(cmd, { allowClipboard && active() }) { response ->
                                if (active()) stream?.respond(dc, response)
                            }
                        } else if (controls && text.length <= 1024) RemoteInput.instance?.accept(cmd)
                    }
                }
                stream = media
                media.start()
                val server = Portal(app, address, intent.getStringExtra("password").orEmpty(), media::answer, ::end,
                    limits, media::registerRelay, media::resetPeer)
                portal = server
                if (stopped) return@execute
                TailNode.startServing(server)
                main.post {
                    if (!stopped) {
                        fingerprint.value = TailNode.fingerprint
                        status.value = "https://${TailNode.host}:8443"
                        if (android.os.Build.VERSION.SDK_INT >= 35 && keepDisplay && controls &&
                            intent.getStringExtra("password").orEmpty().trim().length >= 10) {
                            blankPanel = ::turnPanelOff
                        }
                        monitor()
                    }
                }
            } catch (error: Exception) {
                main.post {
                    if (!stopped) {
                        status.value = "시작 실패 · " + error.javaClass.simpleName + " " + error.message.orEmpty().take(120)
                        stopSelf()
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun onViewerReady() {
        if (stopped || portal?.gate?.viewing() != true || TailNode.ip.value != address) return
        if (panel?.closed == false) {
            panelStatus.value = "브라우저 연결됨 · 화면 켜기 요청"
            panel?.close()
        }
    }

    private fun turnPanelOff() {
        if (stopped || panel?.closed == false) return
        if (stream?.viewerConnected == true) {
            panelStatus.value = "브라우저 연결을 끊은 후 사용하세요."
            return
        }
        if (!keepDisplay || RemoteInput.instance == null) {
            panelStatus.value = "화면 유지 및 접근성 서비스 상태를 확인하세요."
            return
        }
        panelStatus.value = "화면을 끄는 중…"
        val controller = PanelController(applicationContext) { message ->
            if (!stopped) panelStatus.value = message
        }
        panel = controller
        // Manual panel blanking keeps the logical display awake until a viewer returns.
        displayLock.hold(true, minOf(portal?.gate?.remainingMs() ?: 0L, 600_000L))
        controller.start()
    }

    private fun monitor() {
        if (stopped) return
        val gate = portal?.gate ?: return
        val remaining = gate.remainingMs()
        val now = android.os.SystemClock.elapsedRealtime()
        val current = TailNode.ip.value
        if (current == null && lostSince == 0L) lostSince = now
        if (current != null && lostSince != 0L) {
            lostSince = 0L
            fingerprint.value = TailNode.fingerprint
            status.value = "https://${TailNode.host}:8443"
        }
        if ((current != null && current != address) || remaining == 0L ||
            (lostSince != 0L && now - lostSince > 120_000)) {
            stopSelf()
            return
        }
        val active = gate.active()
        val viewing = gate.viewing() && current == address && stream?.viewerConnected == true
        val bounded = minOf(remaining, 600_000L)
        resourcesHeld?.hold(active, bounded)
        val seconds = remaining / 1000 + if (remaining % 1000 > 0) 1 else 0
        countdown.value = (if (!active) "접속 대기" else if (gate.waiting()) "복귀 대기" else "세션") +
            if (remaining == Long.MAX_VALUE) " · 무제한" else " · %02d:%02d 남음".format(seconds / 60, seconds % 60)
        if (keepDisplay) displayLock.hold(viewing || panel?.closed == false, bounded)
        RemoteWake.viewerChanged(applicationContext, viewing && (keepDisplay || (passwordProtected && RemoteWake.enabled.value)))
        if (viewing && now - lastMediaCheck >= 5000) {
            lastMediaCheck = now
            worker.execute { if (!stopped) stream?.inspectMedia() }
        }
        main.postDelayed(::monitor, minOf(1000L, remaining))
    }

    private fun end() { main.post { if (!stopped) stopSelf() } }

    override fun onDestroy() {
        stopped = true
        RemoteWake.viewerChanged(applicationContext, false)
        clipboard.close()
        blankPanel = null
        panel?.close()
        panel = null
        panelStatus.value = ""
        resourcesHeld?.close()
        resourcesHeld = null
        if (keepDisplay) displayLock.close()
        countdown.value = ""
        portal?.gate?.close()
        running.value = false
        showHome.value = false
        Supervisor.detach(false)
        fingerprint.value = ""
        if (!status.value.startsWith("시작 실패") && !status.value.startsWith("서비스가 다시") &&
            !status.value.startsWith("연결 중단")) {
            status.value = if (getSystemService(KeyguardManager::class.java).isKeyguardLocked)
                "기기가 잠겨 공유가 종료되었습니다. 잠금을 풀고 다시 시작하세요."
            else "공유가 종료되었습니다."
        }
        worker.execute {
            portal?.let(TailNode::stopServing)
            stream?.close()
        }
        super.onDestroy()
    }
}

class SessionResources(context: android.content.Context) : AutoCloseable {
    private val cpu = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DroidPort:CPU")
        .apply { setReferenceCounted(false) }
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        ?.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "DroidPort:WiFi")
        ?.apply { setReferenceCounted(false) }
    private var session: Boolean? = null
    val cpuHeld get() = cpu.isHeld
    val wifiHeld get() = wifi?.isHeld == true

    fun hold(active: Boolean, remainingMs: Long) {
        if (remainingMs <= 0) return close()
        if (session != active || !cpuHeld) {
            cpu.acquire(remainingMs)
            session = active
        }
        if (!wifiHeld) {
            try {
                wifi?.acquire()
            } catch (_: SecurityException) {
                // Wi-Fi performance hints can be denied by device policy.
            }
        }
    }

    override fun close() {
        if (wifiHeld) wifi?.release()
        if (cpuHeld) cpu.release()
        session = null
    }
}

// Releasing the lock restarts the normal inactivity timer. Never force sleep on disconnect.
@Suppress("DEPRECATION")
class SharingDisplay(power: PowerManager) : AutoCloseable {
    private val lock = power.newWakeLock(
        PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE, "DroidPort:Sharing"
    ).apply { setReferenceCounted(false) }
    val held get() = lock.isHeld
    private var renewAt = 0L

    fun hold(active: Boolean, remainingMs: Long) {
        if (!active || remainingMs <= 0) return close()
        val now = android.os.SystemClock.elapsedRealtime()
        if (!held || now >= renewAt) {
            lock.acquire(remainingMs)
            renewAt = now + (remainingMs - 30_000L).coerceAtLeast(1000L)
        }
    }

    override fun close() {
        if (held) lock.release()
        renewAt = 0L
    }
}
