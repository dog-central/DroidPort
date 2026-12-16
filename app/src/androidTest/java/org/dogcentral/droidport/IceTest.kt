package org.dogcentral.droidport

import android.content.Intent
import android.net.ConnectivityManager
import androidx.test.platform.app.InstrumentationRegistry
import java.net.Inet4Address
import org.junit.Test
import org.junit.Assert.*
import org.webrtc.PeerConnectionFactory

class IceTest {
    @Test fun browserOfferGetsRelayedCandidate() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val local = cm.getLinkProperties(cm.activeNetwork)!!.linkAddresses
            .first { it.address is Inet4Address }.address.hostAddress!!
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions())
        val media = Stream(context, Intent(), false, {}) { _, _ -> }
        try {
            val fingerprint = List(32) { "AB" }.joinToString(":")
            val offer = """
                v=0
                o=- 1234 2 IN IP4 127.0.0.1
                s=-
                t=0 0
                a=group:BUNDLE 0 1
                a=msid-semantic: WMS
                m=video 9 UDP/TLS/RTP/SAVPF 96
                c=IN IP4 0.0.0.0
                a=ice-ufrag:ice1234
                a=ice-pwd:012345678901234567890123
                a=ice-options:trickle
                a=fingerprint:sha-256 $fingerprint
                a=setup:actpass
                a=mid:0
                a=recvonly
                a=rtcp-mux
                a=rtpmap:96 H264/90000
                a=fmtp:96 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f
                m=application 9 UDP/DTLS/SCTP webrtc-datachannel
                c=IN IP4 0.0.0.0
                a=ice-ufrag:ice1234
                a=ice-pwd:012345678901234567890123
                a=ice-options:trickle
                a=fingerprint:sha-256 $fingerprint
                a=setup:actpass
                a=mid:1
                a=sctp-port:5000
            """.trimIndent().replace("\n", "\r\n") + "\r\n"
            val (answer, target) = bridgeSdp(media.answer(offer), local, "100.64.1.2")
            assertTrue(target.startsWith("$local:"))
            assertTrue(answer.contains("100.64.1.2 8444 typ host"))
            assertFalse(answer.contains(local))
            val restart = offer.replace("ice1234", "ice5678")
                .replace("012345678901234567890123", "123456789012345678901234")
            val (renewed, _) = bridgeSdp(media.answer(restart), local, "100.64.1.2")
            assertTrue(renewed.contains("100.64.1.2 8444 typ host"))
            assertFalse(renewed.contains(local))
        } finally {
            media.close()
        }
    }
}
