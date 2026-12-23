package com.tqii.liveclass

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.log10

@RunWith(AndroidJUnit4::class)
class VoiceTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext.applicationContext
    private fun say(s: String) { Log.i("VoiceTest", s) }
    private fun db(sum: Double, n: Int) = 10 * log10(sum / n / (32768.0 * 32768.0) + 1e-10)

    private open class Obs : PeerConnection.Observer {
        override fun onSignalingChange(s: PeerConnection.SignalingState) {}
        override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) {}
        override fun onIceConnectionReceivingChange(b: Boolean) {}
        override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
        override fun onIceCandidate(c: IceCandidate) {}
        override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
        override fun onAddStream(s: MediaStream) {}
        override fun onRemoveStream(s: MediaStream) {}
        override fun onDataChannel(d: DataChannel) {}
        override fun onRenegotiationNeeded() {}
    }
    private fun sdp(run: (SdpObserver) -> Unit): SessionDescription? {
        val l = CountDownLatch(1); var r: SessionDescription? = null; var err: String? = null
        run(object : SdpObserver {
            override fun onCreateSuccess(s: SessionDescription) { r = s; l.countDown() }
            override fun onSetSuccess() { l.countDown() }
            override fun onCreateFailure(e: String?) { err = e; l.countDown() }
            override fun onSetFailure(e: String?) { err = e; l.countDown() }
        })
        assertTrue(l.await(10, TimeUnit.SECONDS)); assertNull(err); return r
    }

    /** A real call between two ends in this phone; noisy speech is put in where the microphone sound comes out of the echo remover. */
    @Test fun call() {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(ctx).createInitializationOptions())
        val wav = ins.context.assets.open("noisy.raw").readBytes(); val pcm = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val total = pcm.limit() / 480
        repeat(4) { round ->
            var unable = false
            val cleaner = VoiceCleaner.create { unable = true }
            assertNotNull("library loads", cleaner); cleaner!!
            var at = 0; val sizes = java.util.TreeSet<String>()
            val feed = object : ExternalAudioProcessingFactory.AudioProcessing {
                override fun initialize(r: Int, c: Int) { say("initialize $r Hz, $c channel"); cleaner.initialize(r, c) }
                override fun reset(r: Int) { cleaner.reset(r) }
                override fun process(b: Int, n: Int, buf: ByteBuffer) {
                    sizes += "$b bands $n frames ${buf.capacity()} bytes direct=${buf.isDirect}"
                    if (n == 480) { val f = buf.order(ByteOrder.nativeOrder()).asFloatBuffer(); val k = (at % total) * 480; for (i in 0 until 480) f.put(i, pcm.get(k + i).toFloat()); at++ }
                    cleaner.process(b, n, buf)
                }
            }
            val apf = ExternalAudioProcessingFactory().also { it.setCapturePostProcessing(feed) }
            val adm = JavaAudioDeviceModule.builder(ctx).setUseHardwareAcousticEchoCanceler(true).setUseHardwareNoiseSuppressor(false).createAudioDeviceModule()
            val f = PeerConnectionFactory.builder().setAudioDeviceModule(adm).setAudioProcessingFactory(apf).createPeerConnectionFactory()
            val src = f.createAudioSource(MediaConstraints().apply { mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "false")) })
            val track = f.createAudioTrack("audio0", src)
            val levels = CopyOnWriteArrayList<Double>()
            lateinit var a: PeerConnection; lateinit var b: PeerConnection
            val cfg = PeerConnection.RTCConfiguration(emptyList()).apply { sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN }
            a = f.createPeerConnection(cfg, object : Obs() { override fun onIceCandidate(c: IceCandidate) { b.addIceCandidate(c) } })!!
            b = f.createPeerConnection(cfg, object : Obs() {
                override fun onIceCandidate(c: IceCandidate) { a.addIceCandidate(c) }
                override fun onAddTrack(r: RtpReceiver, s: Array<out MediaStream>) {
                    (r.track() as? AudioTrack)?.addSink { d, bits, rate, ch, n, _ -> val x = d.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer(); var q = 0.0; for (i in 0 until n * ch) { val v = x.get(i).toDouble(); q += v * v }; levels += db(q, n * ch) }
                }
            })!!
            a.addTrack(track, listOf("s"))
            val offer = sdp { a.createOffer(it, MediaConstraints()) }!!; sdp { a.setLocalDescription(it, offer) }; sdp { b.setRemoteDescription(it, offer) }
            val ans = sdp { b.createAnswer(it, MediaConstraints()) }!!; sdp { b.setLocalDescription(it, ans) }; sdp { a.setRemoteDescription(it, ans) }
            fun heard(ms: Long): Pair<Double, Double> { Thread.sleep(1500); levels.clear(); Thread.sleep(ms); val l = levels.sorted(); return if (l.isEmpty()) 0.0 to 0.0 else l[(l.size * .1).toInt()] to l[(l.size * .8).toInt()] }
            Thread.sleep(2000)
            val on = heard(6200); cleaner.on = false; val off = heard(6200); cleaner.on = true
            say("round $round sizes $sizes"); say("round $round cleaned ${cleaner.cleaned} pieces; heard on: quiet %.1f voice %.1f | off: quiet %.1f voice %.1f".format(on.first, on.second, off.first, off.second))
            assertFalse(unable); assertTrue(cleaner.cleaned > 500)
            assertTrue("noise goes down", on.first < off.first - 12); assertTrue("voice stays", on.second > off.second - 3)
            a.dispose(); b.dispose(); track.dispose(); src.dispose(); f.dispose(); cleaner.release(); say("round $round closed")
        }
    }

    @Test fun screen() {
        ActivityScenario.launch(ComponentActivity::class.java).use { s ->
            val m = CallManager(ctx, "x", "t", "s", withCamera = false).apply { canClean.value = true; noiseOff.value = true; callStatus.value = "active" }
            s.onActivity { it.setContent { AppTheme { CallScreen(m, "আব্দুল্লাহ (নমুনা)", {}, {}) } } }
            Thread.sleep(3000)
            val ui = ins.uiAutomation; val l = mutableListOf<android.view.accessibility.AccessibilityNodeInfo>()
            fun all(n: android.view.accessibility.AccessibilityNodeInfo?) { if (n == null) return; l += n; for (i in 0 until n.childCount) all(n.getChild(i)) }
            fun tap(t: String) { for (k in 0 until 40) { l.clear(); all(ui.rootInActiveWindow); if (l.any { it.text?.toString() == t || it.contentDescription?.toString() == t }) break; Thread.sleep(500) }; say("texts ${l.mapNotNull { it.text }}"); val r = android.graphics.Rect(); l.first { it.text?.toString() == t || it.contentDescription?.toString() == t }.getBoundsInScreen(r); android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("input tap ${r.centerX()} ${r.centerY()}")).readBytes(); Thread.sleep(1200) }
            tap(L.t("more"))
            val p = ui.takeScreenshot(); val q = Bitmap.createScaledBitmap(p.copy(Bitmap.Config.ARGB_8888, false), 540, 540 * p.height / p.width, true)
            val o = java.io.ByteArrayOutputStream(); q.compress(Bitmap.CompressFormat.JPEG, 70, o)
            Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP).chunked(3000).forEachIndexed { i, x -> Log.i("VoicePic", "%03d:%s".format(i, x)) }
            assertNotNull(l.let { l.clear(); all(ui.rootInActiveWindow); l.firstOrNull { it.text?.toString() == tr("আশেপাশের শব্দ কমান", "Reduce background noise") } })
        }
    }
}
