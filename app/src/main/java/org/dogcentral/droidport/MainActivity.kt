package org.dogcentral.droidport

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private var sound by mutableStateOf(false)
    private var clipboardEnabled by mutableStateOf(false)
    private var controls by mutableStateOf(false)
    private var auth by mutableStateOf(true)
    private var password by mutableStateOf("")
    private val preferences by lazy { getSharedPreferences("sharing", MODE_PRIVATE) }
    private var waitMinutes by mutableStateOf("5")
    private var sessionMinutes by mutableStateOf("30")
    private var keepDisplay by mutableStateOf(true)
    private val panelPermission = Shizuku.OnRequestPermissionResultListener { request, result ->
        if (request == 35 && ShareService.running.value) {
            ShareService.panelStatus.value = if (result == PackageManager.PERMISSION_GRANTED)
                "권한 승인됨 · 화면 끄기를 다시 누르세요." else "Shizuku에서 DroidPort 권한을 허용하세요."
        }
    }

    private fun requestPanelOff() {
        if (panelAuthorized()) {
            ShareService.blankPanel?.invoke()
        } else runCatching {
            check(Shizuku.pingBinder())
            Shizuku.requestPermission(35)
        }.onFailure { ShareService.panelStatus.value = "Shizuku를 실행하고 DroidPort 권한을 허용하세요." }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(panelPermission)
        super.onDestroy()
    }
    private val capture = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK && it.data != null) {
            startForegroundService(Intent(this, ShareService::class.java)
                .putExtra("projection", it.data)
                .putExtra("audio", sound)
                .putExtra("controls", controls)
                .putExtra("clipboard", clipboardEnabled && controls && auth)
                .putExtra("wait", waitMinutes.toInt())
                .putExtra("session", sessionMinutes.toInt())
                .putExtra("keepDisplay", keepDisplay)
                .putExtra("password", if (auth) password else ""))
            password = ""
        }
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (sound && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            sound = false
            ShareService.status.value = "오디오 권한이 필요합니다. 소리 없이 시작할 수 있습니다."
        } else project()
    }

    private fun project() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        capture.launch(if (Build.VERSION.SDK_INT >= 34)
            manager.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
            else manager.createScreenCaptureIntent())
    }

    private fun start() {
        val needed = buildList {
            if (sound) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) project() else permissions.launch(needed.toTypedArray())
    }

    private fun showLauncher() {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(home)
        } catch (_: android.content.ActivityNotFoundException) {
            ShareService.stage.value = "연결됨 · Galaxy의 홈 버튼을 눌러 주세요."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Shizuku.addRequestPermissionResultListener(panelPermission)
        waitMinutes = preferences.getInt("wait", 5).toString()
        sessionMinutes = preferences.getInt("session", 30).toString()
        keepDisplay = preferences.getBoolean("keepDisplay", true)
        if (preferences.getBoolean("standby", false) && !ConnectionService.enabled.value)
            ConnectionService.configure(this, true)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            val mint = Color(0xFF7CE8C5)
            val bg = Color(0xFF0C151D)
            MaterialTheme(colorScheme = darkColorScheme(primary = mint, background = bg, surface = Color(0xFF182630))) {
                val running by ShareService.running
                LaunchedEffect(ShareService.showHome.value) {
                    if (ShareService.showHome.value) {
                        ShareService.showHome.value = false
                        // Never replace a different app the user already opened.
                        if (running && lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED &&
                            window.decorView.hasWindowFocus()) showLauncher()
                    }
                }
                DisposableEffect(keepDisplay) {
                    if (keepDisplay) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                }
                val ip by TailNode.ip
                val standby by ConnectionService.enabled
                var boot by remember { mutableStateOf(preferences.getBoolean("boot", false)) }
                var ready by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    while (true) {
                        ready = RemoteInput.instance != null
                        delay(1200)
                    }
                }
                Column(Modifier.fillMaxSize().background(bg).safeDrawingPadding().verticalScroll(rememberScrollState())
                    .padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Spacer(Modifier.height(12.dp))
                    Text("DroidPort", color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Bold)
                    Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(if (ip != null) "●  Tailnet  ·  $ip" else TailNode.label.value, color = mint)
                            if (ip != null) Text(TailNode.dnsStatus, fontSize = 13.sp)
                            val link = ip?.let { "https://${TailNode.host}:8443" }?.takeIf(::isShareLink)
                            if (!running) {
                                val login = TailNode.login.value
                                if (login != null) Button({
                                    startActivity(Intent(Intent.ACTION_VIEW, login))
                                }) { Text("Tailscale 로그인") }
                                if (standby) {
                                    Text(if (link == null) "상시 접속 · 연결 준비 중" else "상시 접속 · $link")
                                    if (link != null) CopyLink(link)
                                } else if (TailNode.busy.value || ip != null) {
                                    TextButton({ TailNode.disconnect() }) { Text(if (ip != null) "연결 끊기" else "연결 취소") }
                                } else Button({ TailNode.connect(this@MainActivity) }) { Text("Tailnet 연결") }
                            }
                            Text(ShareService.status.value.ifEmpty { "같은 Tailnet의 기기에서 접속하세요." }, fontSize = 17.sp)
                            if (running) {
                                if (link != null && ShareService.status.value == link) {
                                    ShareQr(link, Modifier.align(Alignment.CenterHorizontally))
                                    CopyLink(link)
                                    if (ShareService.blankPanel != null) {
                                        Text("주소를 저장한 뒤 화면만 끄세요. 기기는 잠기지 않으며 로컬 터치도 가능합니다. 브라우저가 연결되거나 공유를 중지하면 화면이 켜집니다.")
                                        OutlinedButton(onClick = { requestPanelOff() }) {
                                            Text("기기 화면만 끄기 · Shizuku")
                                        }
                                        Text(ShareService.panelStatus.value, color = mint)
                                    }
                                }
                                if (ShareService.fingerprint.value.isNotEmpty()) Text("인증서 SHA-256\n" + ShareService.fingerprint.value, fontSize = 12.sp)
                                Text(ShareService.stage.value, color = mint)
                                Text(ShareService.countdown.value)
                                Text("이 설정 화면은 보호되어 원격 화면에서 검게 보입니다. 연결되면 자동으로 홈으로 이동합니다. 기기를 잠그면 공유가 종료됩니다.")
                                TextButton(onClick = { showLauncher() }) { Text("홈으로 이동") }
                            }
                        }
                    }
                    if (!running) {
                        Option("상시 접속", standby) {
                            ConnectionService.configure(this@MainActivity, it)
                            if (!it) {
                                boot = false
                                preferences.edit().putBoolean("boot", false).apply()
                            }
                        }
                        if (standby) {
                            Text("Tailnet 대기 페이지를 유지합니다. 화면 공유는 직접 승인해야 합니다.", color = Color.LightGray, fontSize = 13.sp)
                            val wakeEnabled by RemoteWake.enabled
                            var wakePassword by remember { mutableStateOf("") }
                            Text("접속 시 화면 깨우기", fontWeight = FontWeight.Bold)
                            Text("공유가 끝나면 대기 페이지에서 별도 비밀번호로 화면만 켭니다. 잠금은 유지됩니다. 상시 접속이나 앱 프로세스가 종료되면 다시 설정하세요.", fontSize = 13.sp)
                            if (wakeEnabled) {
                                TextButton({ RemoteWake.configure(null) }) { Text("화면 깨우기 끄기") }
                            } else {
                                OutlinedTextField(wakePassword, { wakePassword = it.take(128) },
                                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                                    label = { Text("깨우기 전용 비밀번호 · 10자 이상") },
                                    visualTransformation = PasswordVisualTransformation())
                                Button({
                                    RemoteWake.configure(wakePassword)
                                    wakePassword = ""
                                }, enabled = ready && wakePassword.trim().length >= 10) { Text("화면 깨우기 켜기") }
                            }
                            if (!ready) {
                                Text("화면을 켜려면 DroidPort 접근성 서비스가 필요합니다.", fontSize = 13.sp)
                                TextButton({ startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("접근성 설정 열기") }
                            }
                            Option("부팅 시 상시 접속 시작", boot) {
                                boot = it
                                preferences.edit().putBoolean("boot", it).apply()
                            }
                            TextButton({ startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) {
                                Text("배터리 최적화 설정 열기")
                            }
                        }
                        Option("비밀번호 보호", auth) { auth = it }
                        if (auth) OutlinedTextField(password, { password = it.take(128) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(), label = { Text("이번 공유의 비밀번호 · 10자 이상") },
                            visualTransformation = PasswordVisualTransformation())
                        else Text("접근 가능한 Tailnet 기기가 비밀번호 없이 접속할 수 있습니다.", color = Color(0xFFFFCA83))
                        Option("기기 내부 소리", sound) { sound = it }
                        Option("원격 제어", controls) { controls = it }
                        if (controls && auth) {
                            Option("클립보드 공유", clipboardEnabled) { clipboardEnabled = it }
                            Text("연결한 브라우저에서 복사한 글을 가져오거나 바꿀 수 있습니다. Android 13 이상에서는 입력란에 바로 입력할 수도 있습니다.", color = Color.LightGray, fontSize = 13.sp)
                        } else if (controls) Text("클립보드 공유에는 비밀번호 보호가 필요합니다.")
                        if (controls && !ready) {
                            Text("터치와 버튼 조작을 위해 접근성에서 DroidPort를 켜세요.", color = Color.LightGray)
                            TextButton({ startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("접근성 설정 열기") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Minutes("접속 대기 (분)", waitMinutes, Modifier.weight(1f)) {
                                waitMinutes = it
                                it.toIntOrNull()?.takeIf { n -> n in 0..1440 }?.let { n ->
                                    preferences.edit().putInt("wait", n).apply()
                                }
                            }
                            Minutes("세션 (분)", sessionMinutes, Modifier.weight(1f)) {
                                sessionMinutes = it
                                it.toIntOrNull()?.takeIf { n -> n in 0..1440 }?.let { n ->
                                    preferences.edit().putInt("session", n).apply()
                                }
                            }
                        }
                        Text("각각 1~1440분 · 0은 무제한입니다. 세션은 인증 성공부터 계산합니다.", color = Color.LightGray, fontSize = 13.sp)
                        Option("자동 화면 꺼짐 방지", keepDisplay) {
                            keepDisplay = it
                            preferences.edit().putBoolean("keepDisplay", it).apply()
                        }
                        Text("앱을 보고 있을 때와 백그라운드에서 접속 대기·공유 중일 때 적용됩니다. 배터리 소모가 늘며 직접 잠그면 공유가 종료됩니다.", color = Color.LightGray, fontSize = 13.sp)
                        if (Build.VERSION.SDK_INT >= 35) {
                            Text("접속할 때 화면이 켜지게 하려면 비밀번호 보호, 원격 제어, 자동 화면 꺼짐 방지를 켜세요. 공유 시작 후 Shizuku로 기기 화면만 끌 수 있습니다.", color = mint)
                        }
                    }
                    Button(onClick = {
                        if (running) stopService(Intent(this@MainActivity, ShareService::class.java)) else start()
                    }, enabled = running || (ip != null && (!auth || password.trim().length >= 10) && (!controls || ready)
                        && waitMinutes.toIntOrNull() in 0..1440 && sessionMinutes.toIntOrNull() in 0..1440),
                        modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Text(if (running) "공유 중지" else "화면 공유 시작", fontSize = 17.sp)
                    }
                }
            }
        }
    }
}

@Composable private fun CopyLink(link: String) {
    val context = LocalContext.current
    var result by remember(link) { mutableStateOf("") }
    LaunchedEffect(result) {
        if (result.isNotEmpty()) {
            delay(2000)
            result = ""
        }
    }
    OutlinedButton(onClick = {
        result = runCatching {
            val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
            clipboard.setPrimaryClip(ClipData.newPlainText("DroidPort", link))
            "링크 복사됨"
        }.getOrDefault("복사 실패 · 다시 시도")
    }, modifier = Modifier.fillMaxWidth()) {
        Text(result.ifEmpty { "링크 복사" })
    }
}

@Composable private fun Minutes(title: String, value: String, modifier: Modifier, change: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= 4 && it.all { c -> c in '0'..'9' }) change(it) },
        label = { Text(title) }, modifier = modifier, singleLine = true,
        isError = value.toIntOrNull() !in 0..1440,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}

@Composable private fun Option(title: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, color = Color.White, fontSize = 17.sp)
        Switch(value, change)
    }
}
