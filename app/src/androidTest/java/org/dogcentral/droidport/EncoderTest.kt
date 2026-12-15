package org.dogcentral.droidport

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.PeerConnectionFactory

class EncoderTest {
    @Test fun webrtcAdvertisesH264() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(ctx).createInitializationOptions())
        val egl = EglBase.create()
        try {
            val factory = DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)
            assertTrue(factory.supportedCodecs.any { it.name.equals("H264", ignoreCase = true) })
        } finally {
            egl.release()
        }
    }

    @Test fun encodePortraitTestFrame() {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 720, 1280).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = encoder.createInputSurface()
            try {
                encoder.start()
                val canvas = surface.lockCanvas(null)
                canvas.drawColor(android.graphics.Color.CYAN)
                surface.unlockCanvasAndPost(canvas)
                encoder.signalEndOfInputStream()
                val info = MediaCodec.BufferInfo()
                repeat(30) {
                    val index = encoder.dequeueOutputBuffer(info, 100_000)
                    if (index >= 0) {
                        encoder.releaseOutputBuffer(index, false)
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) return
                    }
                }
                error("No H.264 key frame")
            } finally {
                surface.release()
            }
        } finally {
            encoder.release()
        }
    }
}
