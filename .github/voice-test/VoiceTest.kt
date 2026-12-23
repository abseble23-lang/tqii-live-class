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
import kotlinx.coroutines.launch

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
        repeat(2) { round ->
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
            CallManager::class.java.getDeclaredField("isTeacher").apply { isAccessible = true }.set(m, true)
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

    // ---------------- two people in one class, without a server ----------------
    private class Room { val on = java.util.concurrent.ConcurrentHashMap<String, Wire>()
        fun sync() { on.values.forEach { it.see() } } }
    private inner class Wire(val room: Room, val uid: String, val meta: org.json.JSONObject, val l: RtChannel.Listener) : CallLine {
        @Volatile var up = false; var said = 0
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        fun see() { val all = room.on.values.associate { it.uid to it.meta }; main.post { if (up) l.onPresence(all) } }
        override fun connect() { up = true; room.on[uid] = this; main.post { l.onConnection(true); l.onJoined() }; room.sync() }
        override fun broadcast(event: String, payload: org.json.JSONObject) { said++; if (up) room.on.values.filter { it !== this && it.up }.forEach { o -> val c = org.json.JSONObject(payload.toString()); main.post { o.l.onBroadcast(event, c) } } }
        override fun close() { up = false; room.on.remove(uid, this); room.sync() }
        fun cut(ms: Long) { up = false; room.on.remove(uid, this); room.sync(); main.post { l.onConnection(false) }; main.postDelayed({ connect() }, ms) }
    }
    /** How bright the picture is, and how long it ever stood still. */
    private class Eye : VideoSink { @Volatile var y = -1; @Volatile var last = 0L; @Volatile var worst = 0L
        override fun onFrame(f: VideoFrame) { val n = System.currentTimeMillis(); if (last > 0) worst = maxOf(worst, n - last); last = n; val b = f.buffer.toI420()!!; y = b.dataY.get(b.strideY * (b.height / 2) + b.width / 2).toInt() and 255; b.release() }
        fun gap(): Long = maxOf(worst, System.currentTimeMillis() - last)
        fun fresh() { worst = 0; last = System.currentTimeMillis() } }
    private class Paint(f: PeerConnectionFactory, id: String, val y: Int) { val src: VideoSource = f.createVideoSource(false); val track: VideoTrack = f.createVideoTrack(id, src); @Volatile var run = true
        init { Thread { src.capturerObserver.onCapturerStarted(true); while (run) { val b = JavaI420Buffer.allocate(320, 240); for (i in 0 until b.dataY.capacity()) b.dataY.put(i, y.toByte()); for (i in 0 until b.dataU.capacity()) { b.dataU.put(i, -128); b.dataV.put(i, -128) }; val fr = VideoFrame(b, 0, System.nanoTime()); src.capturerObserver.onFrameCaptured(fr); fr.release(); Thread.sleep(66) } }.start() } }

    private fun <T> ui(run: () -> T): T { var r: T? = null; ins.runOnMainSync { r = run() }; @Suppress("UNCHECKED_CAST") return r as T }
    private fun until(what: String, ms: Long, ok: () -> Boolean): Long { val t = System.currentTimeMillis(); while (!ok()) { if (System.currentTimeMillis() - t > ms) throw AssertionError("not in $ms ms: $what"); Thread.sleep(50) }; return System.currentTimeMillis() - t }
    private fun factory(m: CallManager) = CallManager::class.java.getDeclaredField("factory").let { it.isAccessible = true; it.get(m) as PeerConnectionFactory }

    private fun meet(teacher: String, student: String) {
        val room = Room(); val tag = "$teacher/$student"
        val wires = java.util.concurrent.ConcurrentHashMap<String, Wire>()
        fun open(uid: String, y: Int): Pair<CallManager, Paint> = ui {
            val m = CallManager(ctx, "test", "t", "s", office = true, withCamera = false, me = uid) { _, meta, _, l -> Wire(room, uid, meta!!, l).also { wires[uid] = it } }
            m.start(); val p = Paint(factory(m), "cam-$uid", y); m.localVideo.value = p.track; m.camOn.value = true; m to p
        }
        val (t, tp) = open(teacher, 60); var (s, sp) = open(student, 120)
        val screen = Paint(factory(t), "screen", 210)
        val seeT = Eye(); val seeS = Eye(); val face = Eye(); val hung = HashMap<Eye, VideoTrack>()
        fun hang(e: Eye, v: VideoTrack?) { if (v != null && hung[e] !== v) { hung[e] = v; try { v.addSink(e) } catch (_: Exception) {} } }
        val hook = object : Runnable { val h = android.os.Handler(android.os.Looper.getMainLooper()); override fun run() { hang(seeS, t.peers[student]?.video?.value); hang(seeT, s.peers[teacher]?.video?.value); hang(face, s.peers[teacher]?.face?.value); h.postDelayed(this, 50) } }
        ui { hook.run() }
        fun near(a: Int, b: Int) = kotlin.math.abs(a - b) < 14
        say("$tag met in ${until("meet", 25000) { near(seeS.y, 120) && near(seeT.y, 60) }} ms")
        Thread.sleep(1500)
        for ((who, name) in listOf(student to "student", teacher to "teacher")) {
            seeS.fresh(); seeT.fresh(); ui { wires[who]!!.cut(6000) }; Thread.sleep(12000)
            say("$tag $name line cut 6 s: longest freeze teacher sees ${seeS.gap()} ms, student sees ${seeT.gap()} ms"); assertTrue(seeS.gap() < 1500 && seeT.gap() < 1500)
        }
        ui { t.showScreen(screen.track) }
        say("$tag share: screen and face there after ${until("share", 8000) { near(seeT.y, 210) && near(face.y, 60) && s.peers[teacher]!!.sharing.value }} ms")
        ui { t.stopShare() }
        say("$tag share off: face back large after ${until("share off", 8000) { near(seeT.y, 60) && !s.peers[teacher]!!.sharing.value }} ms")
        // the microphone is opened again
        val off = LongArray(1); ui { kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { t.openMicAgain(); off[0] = android.os.SystemClock.elapsedRealtime() } }
        until("mic", 5000) { off[0] > 0 && t.heardAt > off[0] + 400 }; val was = android.os.SystemClock.elapsedRealtime(); Thread.sleep(500); assertTrue("microphone goes on", t.heardAt > was); say("$tag microphone opened again")
        // the picture itself breaks
        val pcs = CallManager::class.java.getDeclaredField("pcs").let { it.isAccessible = true; it.get(s) as HashMap<*, *> }
        ui { (pcs[teacher] as PeerConnection).close() }; Thread.sleep(700); seeS.y = -1; Thread.sleep(300); val still = seeS.y
        say("$tag picture broken: (still running: ${still != -1}) teacher sees again after 1000 + ${until("heal", 25000) { seeS.y in 100..140 }} ms")
        // the student's app closes without a word and opens again
        ui { wires[student]!!.up = false; room.on.remove(student); room.sync(); s.leave() }; sp.run = false; Thread.sleep(400); seeS.y = -1
        val again = open(student, 160); s = again.first; sp = again.second
        say("$tag student opened again: seen after ${until("again", 25000) { near(seeS.y, 160) }} ms")
        ui { s.leave() }
        say("$tag student left: gone after ${until("left", 6000) { t.peers.isEmpty() }} ms")
        Thread.sleep(500); ui { hook.h.removeCallbacks(hook) }; tp.run = false; sp.run = false; screen.run = false; Thread.sleep(200)
        ui { t.leave() }; Thread.sleep(500)
    }
    @Test fun classTeacherFirst() = meet("a", "z")
    @Test fun classStudentFirst() = meet("z", "a")

    @Test fun twoLinesOfOnePerson() {
        fun o(s: String) = org.json.JSONObject(s)
        val p = Present()
        p.state(o("""{"me":{"metas":[{"phx_ref":"1"}]},"b":{"metas":[{"phx_ref":"2","name":"B"}]}}"""))
        p.diff(o("""{"joins":{"b":{"metas":[{"phx_ref":"3","name":"B"}]}},"leaves":{}}"""))
        p.diff(o("""{"joins":{},"leaves":{"b":{"metas":[{"phx_ref":"2","name":"B"}]}}}""")); assertTrue("still here", "b" in p.now())
        p.diff(o("""{"joins":{},"leaves":{"b":{"metas":[{"phx_ref":"3","name":"B"}]}}}""")); assertFalse("gone", "b" in p.now())
    }
}
