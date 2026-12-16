package org.dogcentral.droidport

import android.content.Intent
import android.net.ConnectivityManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.webrtc.*
import java.net.*
import java.nio.ByteBuffer
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class ConnectionTest {
    @Test fun qrContainsOnlyTheConnectionUrl() {
        val url = "https://100.64.1.2:8443"
        val image = shareCode(url)
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        val source = com.google.zxing.RGBLuminanceSource(image.width, image.height, pixels)
        val code = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source))
        assertEquals(url, com.google.zxing.qrcode.QRCodeReader().decode(code).text)
        assertTrue(runCatching { shareCode("$url/?token=example") }.isFailure)
    }

    private class Sdp : SdpObserver {
        val done = CompletableFuture<SessionDescription?>()
        override fun onCreateSuccess(value: SessionDescription) { done.complete(value) }
        override fun onSetSuccess() { done.complete(null) }
        override fun onCreateFailure(message: String) { done.completeExceptionally(Exception(message)) }
        override fun onSetFailure(message: String) = onCreateFailure(message)
        fun await() = done.get(6, TimeUnit.SECONDS)
    }

    // Connect two actual DTLS peers through a local UDP relay without screen capture.
    @Test fun connectSendAndClose() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val addr = cm.getLinkProperties(cm.activeNetwork)!!.linkAddresses.first { it.address is Inet4Address }.address
        val ip = addr.hostAddress!!
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(ctx).createInitializationOptions())
        val egl = EglBase.create()
        val factory = PeerConnectionFactory.builder()
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext)).createPeerConnectionFactory()
        val stopped = AtomicBoolean()
        val received = LinkedBlockingQueue<String>()
        val ready = LinkedBlockingQueue<Boolean>()
        val server = Stream(ctx, Intent(), true, { stopped.set(true) }, { ready.offer(true) }) { text, _ -> received.offer(text) }
        val config = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            enableIceGatheringOnAnyAddressPorts = true
        }
        val observer = java.lang.reflect.Proxy.newProxyInstance(PeerConnection.Observer::class.java.classLoader,
            arrayOf(PeerConnection.Observer::class.java)) { _, _, _ -> null } as PeerConnection.Observer
        try {
            repeat(2) { round ->
                if (round > 0) server.resetPeer()
                assertFalse(server.viewerConnected)
                val client = checkNotNull(factory.createPeerConnection(config, observer))
                client.setAudioPlayout(false)
                val incoming = client.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
                    RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY))
                incoming.setCodecPreferences(factory.getRtpReceiverCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO)
                    .codecs.filter { it.name.equals("H264", true) })
                client.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
                    RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY))
                val dc = client.createDataChannel("controls", DataChannel.Init())
                val socket = DatagramSocket(0, addr)
                try {
                    val create = Sdp()
                    client.createOffer(create, MediaConstraints())
                    val offer = checkNotNull(create.await())
                    val local = Sdp()
                    client.setLocalDescription(local, offer)
                    local.await()
                    val response = server.answer(offer.description, ip)
                    val (sdp, target) = bridgeSdp(response, ip, "100.64.1.2")
                    val destination = InetSocketAddress(addr, target.substringAfterLast(':').toInt())
                    assertTrue(server.registerRelay(socket.localPort))
                    thread(isDaemon = true) {
                        var source: SocketAddress? = null
                        val bytes = ByteArray(65535)
                        while (!socket.isClosed) {
                            val packet = DatagramPacket(bytes, bytes.size)
                            try {
                                socket.receive(packet)
                                val to = if (packet.socketAddress == destination) source ?: continue else {
                                    source = packet.socketAddress
                                    destination
                                }
                                packet.socketAddress = to
                                socket.send(packet)
                            } catch (_: SocketException) { break }
                        }
                    }
                    val remote = Sdp()
                    val answer = sdp.replace("100.64.1.2 8444", "$ip ${socket.localPort}").replace("100.64.1.2", ip)
                    client.setRemoteDescription(remote, SessionDescription(SessionDescription.Type.ANSWER, answer))
                    remote.await()
                    for (i in 0..100) {
                        if (stopped.get() || dc.state() == DataChannel.State.OPEN) break
                        Thread.sleep(100)
                    }
                    assertFalse("Unexpected stop during ICE", stopped.get())
                    assertEquals(DataChannel.State.OPEN, dc.state())
                    assertEquals(true, ready.poll(5, TimeUnit.SECONDS))
                    assertTrue(server.viewerConnected)
                    val payload = "한글📋".repeat(500)
                    dc.send(DataChannel.Buffer(ByteBuffer.wrap(payload.toByteArray()), false))
                    assertEquals(payload, received.poll(5, TimeUnit.SECONDS))
                    // Exercise the external audio callback in silence and send synthetic
                    // changing luminance through the hardware H.264 encoder and decoder.
                    val source = Stream::class.java.getDeclaredField("videoSource").apply { isAccessible = true }
                        .get(server) as VideoSource
                    val observer = source.capturerObserver
                    val decoded = java.util.concurrent.atomic.AtomicInteger()
                    val track = incoming.receiver.track() as VideoTrack
                    val sink = VideoSink { frame ->
                        val yuv = frame.buffer.toI420() ?: return@VideoSink
                        if ((yuv.dataY.get(0).toInt() and 255) > 60) decoded.incrementAndGet()
                        yuv.release()
                    }
                    track.addSink(sink)
                    observer.onCapturerStarted(true)
                    try {
                        repeat(130) { i ->
                            val buffer = JavaI420Buffer.allocate(320, 480)
                            buffer.dataY.put(ByteArray(320 * 480) { (90 + i % 90).toByte() })
                            val chroma = ByteArray(160 * 240) { 128.toByte() }
                            buffer.dataU.put(chroma)
                            buffer.dataV.put(chroma)
                            val frame = VideoFrame(buffer, 0, System.nanoTime())
                            observer.onFrameCaptured(frame)
                            frame.release()
                            Thread.sleep(100)
                        }
                        assertTrue("No visible H.264 frames: ${decoded.get()}", decoded.get() > 20)
                        val stats = CompletableFuture<RTCStatsReport>()
                        client.getStats { stats.complete(it) }
                        val audioPackets = stats.get(5, TimeUnit.SECONDS).statsMap.values
                            .first { it.type == "inbound-rtp" && it.members["kind"] == "audio" }
                            .members["packetsReceived"] as Number
                        assertTrue("Unexpected Opus packet count: $audioPackets", audioPackets.toLong() in 1..1500)
                    } finally {
                        observer.onCapturerStopped()
                        track.removeSink(sink)
                    }
                    assertFalse(stopped.get())
                    dc.close()
                    for (i in 0..50) {
                        if (!server.viewerConnected) break
                        Thread.sleep(100)
                    }
                    assertFalse("Closed channel still holds the display", server.viewerConnected)
                } finally {
                    socket.close()
                    dc.dispose()
                    client.dispose()
                }
            }
        } finally {
            server.close()
            factory.dispose()
            egl.release()
        }
    }
}
