package org.dogcentral.droidport

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

private class Description : SdpObserver {
    val done = CompletableFuture<SessionDescription?>()
    override fun onCreateSuccess(sdp: SessionDescription) { done.complete(sdp) }
    override fun onSetSuccess() { done.complete(null) }
    override fun onCreateFailure(reason: String) { done.completeExceptionally(Exception(reason)) }
    override fun onSetFailure(reason: String) = onCreateFailure(reason)
    fun await() = done.get(6, TimeUnit.SECONDS)
}

class Stream(context: Context, permission: Intent, private val sound: Boolean,
             val finish: () -> Unit, private val onReady: () -> Unit = {},
             val input: (String, DataChannel) -> Unit) : PeerConnection.Observer {
    private val ctx = context.applicationContext
    private val egl = EglBase.create()
    private val helper = SurfaceTextureHelper.create("Screen", egl.eglBaseContext)
    private val capture = ScreenCapturerAndroid(permission, object : MediaProjection.Callback() {
        override fun onStop() = finish()
        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width > 0 && height > 0) resize(width, height)
        }
    })
    @Volatile private var record: AudioRecord? = null
    private var nextAudioNs = 0L
    // External audio mode has no blocking microphone read to pace libwebrtc.
    // Supply one 10 ms PCM block per tick, even for silence or a dead source.
    private fun paceAudio() {
        var now = System.nanoTime()
        while (nextAudioNs > now) {
            java.util.concurrent.locks.LockSupport.parkNanos(nextAudioNs - now)
            if (Thread.currentThread().isInterrupted) return
            now = System.nanoTime()
        }
        nextAudioNs = if (now - nextAudioNs > 5_000_000L) now + 10_000_000L
            else nextAudioNs + 10_000_000L
    }
    private val audio = JavaAudioDeviceModule.builder(ctx)
        .setSampleRate(48000).setUseHardwareAcousticEchoCanceler(false)
        .setUseHardwareNoiseSuppressor(false)
        .setAudioBufferCallback { buffer, _, _, _, count, stamp ->
            paceAudio()
            buffer.clear()
            val read = runCatching { record?.read(buffer, count, AudioRecord.READ_NON_BLOCKING) ?: 0 }.getOrDefault(-1)
            if (read < 0) audioError = true
            for (i in read.coerceAtLeast(0) until count) buffer.put(i, 0)
            buffer.clear()
            stamp
        }.createAudioDeviceModule().apply { setAudioRecordEnabled(false) }
    private val factory = PeerConnectionFactory.builder()
        .setAudioDeviceModule(audio)
        .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
        .createPeerConnectionFactory()
    private val videoSource = factory.createVideoSource(true)
    private val video = factory.createVideoTrack("screen", videoSource)
    private val audioSource = if (sound) factory.createAudioSource(MediaConstraints()) else null
    private val track = audioSource?.let { factory.createAudioTrack("playback", it) }
    @Volatile private var ice = CompletableFuture<Unit>()
    @Volatile private var connected = false
    @Volatile private var channelOpen = false
    val viewerConnected get() = connected && channelOpen && !closed
    private val firstConnection = java.util.concurrent.atomic.AtomicBoolean(true)
    @Volatile private var audioError = false
    private val audioWatch = Watchdog()
    private val encoderWatch = Watchdog()
    private var previousInput = 0L
    private var previousOutput = -1L
    @Volatile private var encoded = -1L
    private val candidates = java.util.concurrent.CopyOnWriteArrayList<IceCandidate>()
    private var peer: PeerConnection? = null
    @Volatile private var channel: DataChannel? = null
    @Volatile private var closed = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var relayIp = ""
    @Volatile private var relayPort = -1
    // Reuse the approved capture and audio source, never a suspended browser's DTLS session.
    @Synchronized fun resetPeer() {
        check(!closed)
        releasePeer()
        ice = CompletableFuture()
        candidates.clear()
        relayPort = -1
        previousOutput = -1L
        encoded = -1L
    }

    private fun releasePeer() {
        channel?.unregisterObserver()
        channel?.dispose()
        channel = null
        channelOpen = false
        peer?.dispose()
        peer = null
        connected = false
    }

    private fun dimensions(w: Int, h: Int): Pair<Int, Int> {
        val ratio = minOf(1.0, 1280.0 / maxOf(w, h))
        return (w * ratio / 2).toInt() * 2 to (h * ratio / 2).toInt() * 2
    }
    private fun resize(w: Int, h: Int) {
        val (x, y) = dimensions(w, h)
        if (!closed) capture.changeCaptureFormat(x, y, 30)
    }

    fun start() {
        val metrics = ctx.resources.displayMetrics
        val (w, h) = dimensions(metrics.widthPixels, metrics.heightPixels)
        capture.initialize(helper, ctx, videoSource.capturerObserver)
        capture.startCapture(w, h, 30)
        if (sound) startPlayback()
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun startPlayback() {
            val old = record
            record = null
            old?.release()
            val config = AudioPlaybackCaptureConfiguration.Builder(checkNotNull(capture.mediaProjection))
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()
            val format = AudioFormat.Builder().setSampleRate(48000)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
            record = AudioRecord.Builder().setAudioFormat(format).setBufferSizeInBytes(19200)
                .setAudioPlaybackCaptureConfig(config).build()
            record!!.startRecording()
            audioError = false
    }

    @Synchronized fun inspectMedia() {
        if (closed || !connected) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (sound && audioWatch.check(!audioError && record?.recordingState == AudioRecord.RECORDSTATE_RECORDING, now)) {
            runCatching { startPlayback() }.onFailure { audioError = true }
        }
        peer?.getStats { report ->
            val outbound = report.statsMap.values.firstOrNull {
                it.type == "outbound-rtp" && it.members["kind"] == "video"
            }
            encoded = (outbound?.members?.get("framesEncoded") as? Number)?.toLong() ?: -1L
        }
        val frames = capture.numCapturedFrames
        val sent = encoded
        // A static screen can legitimately produce no new frames.
        val healthy = frames == previousInput || sent < 0 || sent != previousOutput
        previousInput = frames
        previousOutput = sent
        if (encoderWatch.check(healthy, now)) {
            video.setEnabled(false)
            video.setEnabled(true)
            val m = ctx.resources.displayMetrics
            resize(m.widthPixels, m.heightPixels)
            if (channel?.state() == DataChannel.State.OPEN) {
                channel?.send(DataChannel.Buffer(java.nio.ByteBuffer.wrap("restart".toByteArray()), false))
            }
        }
    }

    fun answer(offer: String): String = answer(offer, TailNode.localIp)

    @Synchronized fun answer(offer: String, localAddress: String): String {
        check(!closed)
        relayIp = localAddress
        val config = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            enableIceGatheringOnAnyAddressPorts = true
        }
        val restart = peer != null
        val pc = peer ?: checkNotNull(factory.createPeerConnection(config, this)).also { created ->
            peer = created
            created.addTrack(video, listOf("phone"))
            track?.let { created.addTrack(it, listOf("phone")) }
        }
        if (restart) {
            ice = CompletableFuture()
            candidates.clear()
        }
        val remote = Description()
        pc.setRemoteDescription(remote, SessionDescription(SessionDescription.Type.OFFER, withoutCandidates(offer)))
        remote.await()
        val create = Description()
        pc.createAnswer(create, MediaConstraints())
        val answer = checkNotNull(create.await())
        val local = Description()
        pc.setLocalDescription(local, answer)
        local.await()
        if (!restart || pc.iceGatheringState() != PeerConnection.IceGatheringState.COMPLETE)
            ice.get(10, TimeUnit.SECONDS)
        val localSdp = pc.localDescription.description
        val result = withCandidates(localSdp, candidates.map { it.sdpMLineIndex to it.sdp })
        check("a=candidate:" in result) { "WebRTC 후보 없음 (수집 ${candidates.size}, 영상 ${"m=video 0 " !in result})" }
        check("H264/90000" in result) { "H.264 인코더를 사용할 수 없습니다." }
        return result
    }

    // Register the actual UDP socket from the private tsnet pipe before the
    // browser gets our answer. Never accept relay coordinates from the offer.
    @Synchronized fun registerRelay(port: Int): Boolean {
        val pc = peer ?: return false
        if (closed || port !in 1..65535 || relayIp.isBlank()) return false
        val mid = pc.remoteDescription.description.lineSequence()
            .firstOrNull { it.startsWith("a=mid:") }?.substringAfter(':') ?: return false
        relayPort = port
        return pc.addIceCandidate(IceCandidate(mid, 0, "candidate:1 1 udp 2122260223 $relayIp $port typ host"))
    }

    fun current(dc: DataChannel) = !closed && channel === dc

    @Synchronized fun respond(dc: DataChannel, message: String) {
        if (current(dc) && dc.state() == DataChannel.State.OPEN)
            dc.send(DataChannel.Buffer(java.nio.ByteBuffer.wrap(message.toByteArray()), false))
    }

    override fun onDataChannel(dc: DataChannel) {
        if (dc.label() != "controls" || channel != null) return
        channel = dc
        val notified = java.util.concurrent.atomic.AtomicBoolean()
        fun checkReady() {
            if (!current(dc)) return
            channelOpen = dc.state() == DataChannel.State.OPEN
            if (channelOpen && notified.compareAndSet(false, true))
                main.post { if (current(dc)) onReady() }
        }
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}
            override fun onStateChange() = checkReady()
            override fun onMessage(msg: DataChannel.Buffer) {
                if (closed || msg.binary || msg.data.remaining() > 50 * 1024) return
                input(Charsets.UTF_8.decode(msg.data).toString(), dc)
            }
        })
        checkReady()
    }
    override fun onSelectedCandidatePairChanged(event: CandidatePairChangeEvent) {
        if (closed) return
        fun describe(c: IceCandidate): String {
            val fields = c.sdp.trim().split(Regex("\\s+"))
            val address = fields.getOrNull(4)
            val kind = when (address) {
                relayIp -> "local"
                null, "", "0.0.0.0", "::" -> "hidden"
                else -> "other"
            }
            return "${fields.getOrNull(7)}:$kind"
        }
        if (!matchesRelay(event.local.sdp, event.remote.sdp, relayIp, relayPort)) {
            android.util.Log.w("DroidPort", "Rejected ICE pair: ${describe(event.local)}, ${describe(event.remote)}")
            ShareService.status.value = "연결 중단 · 등록된 중계 경로와 일치하지 않습니다."
            finish()
        }
    }
    override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
        if (state == PeerConnection.IceGatheringState.COMPLETE) ice.complete(Unit)
    }
    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
        if (closed) return
        connected = state == PeerConnection.IceConnectionState.CONNECTED ||
                state == PeerConnection.IceConnectionState.COMPLETED
        if (connected) {
            ShareService.stage.value = "WebRTC 연결됨 · 이 설정 화면은 공유되지 않습니다."
            if (firstConnection.compareAndSet(true, false)) main.post {
                if (!closed && ShareService.running.value) ShareService.showHome.value = true
            }
        }
        if (state == PeerConnection.IceConnectionState.DISCONNECTED || state == PeerConnection.IceConnectionState.FAILED) {
            ShareService.stage.value = "연결 복구 대기 중"
        }
    }
    override fun onSignalingChange(state: PeerConnection.SignalingState) {}
    override fun onIceConnectionReceivingChange(receiving: Boolean) {}
    override fun onIceCandidate(candidate: IceCandidate) { candidates.add(candidate) }
    override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) {}
    override fun onAddStream(stream: MediaStream) {}
    override fun onRemoveStream(stream: MediaStream) {}
    override fun onRenegotiationNeeded() {}

    @Synchronized fun close() {
        if (closed) return
        closed = true
        releasePeer()
        record?.release()
        record = null
        runCatching { capture.stopCapture() }
        capture.dispose()
        helper.dispose()
        video.dispose()
        videoSource.dispose()
        track?.dispose()
        audioSource?.dispose()
        factory.dispose()
        audio.release()
        egl.release()
    }
}
