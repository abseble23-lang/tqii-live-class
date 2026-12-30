package com.tqii.liveclass

import android.content.Context
import android.graphics.*
import android.media.*
import android.opengl.GLES20
import android.opengl.GLUtils
import android.provider.MediaStore
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.webrtc.*
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(AndroidJUnit4::class)
class RecTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext.applicationContext
    private fun say(s: String) { Log.i("RecTest", s) }
    private fun sh(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(c)).bufferedReader().readText()
    private fun <T> ui(run: () -> T): T { var r: T? = null; ins.runOnMainSync { r = run() }; @Suppress("UNCHECKED_CAST") return r as T }
    private fun until(what: String, ms: Long, ok: () -> Boolean): Long { val t = System.currentTimeMillis(); while (!ok()) { if (System.currentTimeMillis() - t > ms) { shot("fail"); say("on screen: " + nodes().mapNotNull { it.text ?: it.contentDescription }.joinToString(" | ")); throw AssertionError("not in $ms ms: $what") }; Thread.sleep(80) }; return System.currentTimeMillis() - t }
    private fun save(b: Bitmap, n: String, w: Int = 540) { File(ctx.filesDir, "shots").mkdirs(); File(ctx.filesDir, "shots/$n.jpg").outputStream().use { Bitmap.createScaledBitmap(b, w, b.height * w / b.width, true).compress(Bitmap.CompressFormat.JPEG, 82, it) } }
    private fun shot(n: String) { ins.uiAutomation.takeScreenshot()?.let { save(it.copy(Bitmap.Config.ARGB_8888, false), n) } }
    private fun nodes(): List<AccessibilityNodeInfo> { ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS }; val l = mutableListOf<AccessibilityNodeInfo>(); fun all(n: AccessibilityNodeInfo?) { n ?: return; l += n; for (i in 0 until n.childCount) all(n.getChild(i)) }; ins.uiAutomation.windows.forEach { all(it.root) }; if (l.isEmpty()) all(ins.uiAutomation.rootInActiveWindow); return l }
    private fun find(t: String) = nodes().firstOrNull { it.text?.toString() == t || it.contentDescription?.toString() == t }
    private fun tap(t: String) { var n: AccessibilityNodeInfo? = null; until("text $t", 20000) { n = find(t); n != null }; val r = Rect(); n!!.getBoundsInScreen(r); sh("input tap ${r.centerX()} ${r.centerY()}"); Thread.sleep(900) }

    private class Room { val on = ConcurrentHashMap<String, Wire>(); fun sync() { on.values.forEach { it.see() } } }
    private class Wire(val room: Room, val uid: String, val meta: JSONObject, val l: RtChannel.Listener) : CallLine {
        @Volatile var up = false; val main = android.os.Handler(android.os.Looper.getMainLooper())
        fun see() { val all = room.on.values.associate { it.uid to it.meta }; main.post { if (up) l.onPresence(all) } }
        override fun connect() { up = true; room.on[uid] = this; main.post { l.onConnection(true); l.onJoined() }; room.sync() }
        override fun broadcast(event: String, payload: JSONObject) { if (up) room.on.values.filter { it !== this && it.up }.forEach { o -> val c = JSONObject(payload.toString()); main.post { o.l.onBroadcast(event, c) } } }
        override fun close() { up = false; room.on.remove(uid, this); room.sync() }
    }
    /** A camera that shows a drawn person, as a texture like a real one, through the app's own picture path. */
    private inner class Cam(m: CallManager, f: PeerConnectionFactory, id: String, file: String, lit: Boolean, old: Boolean = false) {
        val helper: SurfaceTextureHelper = SurfaceTextureHelper.create("fake-$id", m.egl.eglBaseContext); val h = helper.handler
        val src: VideoSource = f.createVideoSource(false); val bg = BackgroundProcessor(ctx); val light = FaceLight(h).also { it.on = lit }
        val track: VideoTrack; var tex = 0; var yuv: YuvConverter? = null; @Volatile var run = true; @Volatile var side = 0f
        val pic: Bitmap = BitmapFactory.decodeStream(ins.context.assets.open(file))
        init {
            bg.light = light; val was = OldLight(h); var to: VideoSink? = null
            src.setVideoProcessor(if (!old) bg else object : VideoProcessor { override fun setSink(s: VideoSink?) { to = s }; override fun onCapturerStarted(ok: Boolean) {}; override fun onCapturerStopped() {}
                override fun onFrameCaptured(f: VideoFrame) { val l = was.light(f); if (l == null) to?.onFrame(f) else { to?.onFrame(l); l.release() } } }); track = f.createVideoTrack(id, src)
            h.post { tex = GlUtil.generateTexture(GLES20.GL_TEXTURE_2D); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex); GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, pic, 0); yuv = YuvConverter(); src.capturerObserver.onCapturerStarted(true); step() }
        }
        private fun step() { if (!run) return
            val b = TextureBufferImpl(640, 480, VideoFrame.TextureBuffer.Type.RGB, tex, Matrix().apply { preTranslate(side, 1f); preScale(1f, -1f) }, h, yuv!!, null)
            val fr = VideoFrame(b, 0, System.nanoTime()); src.capturerObserver.onFrameCaptured(fr); fr.release(); h.postDelayed({ step() }, 60) }
        fun close() { run = false; Thread.sleep(150); light.release() }
    }
    private class Eye : VideoSink { @Volatile var w = 0; @Volatile var h = 0; @Volatile var n = 0; @Volatile var want = false; @Volatile var got: Bitmap? = null
        override fun onFrame(f: VideoFrame) { w = f.rotatedWidth; h = f.rotatedHeight; n++; if (!want) return; want = false; got = bmp(f) }
        fun take(): Bitmap { got = null; want = true; val t = System.currentTimeMillis(); while (got == null && System.currentTimeMillis() - t < 20000) Thread.sleep(50); Log.i("RecTest", "picture after ${System.currentTimeMillis() - t} ms, seen $n"); return got!! } }
    companion object {
        private fun c(v: Double) = v.toInt().coerceIn(0, 255)
        fun bmp(f: VideoFrame): Bitmap {
            val b = f.buffer.toI420()!!; val w = b.width; val h = b.height; val px = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                val l = 1.164 * ((b.dataY.get(y * b.strideY + x).toInt() and 255) - 16)
                val u = (b.dataU.get(y / 2 * b.strideU + x / 2).toInt() and 255) - 128
                val v = (b.dataV.get(y / 2 * b.strideV + x / 2).toInt() and 255) - 128
                px[y * w + x] = Color.rgb(c(l + 1.596 * v), c(l - 0.392 * u - 0.813 * v), c(l + 2.017 * u))
            }
            b.release()
            return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        }
    }
    private fun lum(b: Bitmap): Double { var s = 0.0; var n = 0; for (y in 0 until b.height step 8) for (x in 0 until b.width step 8) { val c = b.getPixel(x, y); s += .3 * Color.red(c) + .59 * Color.green(c) + .11 * Color.blue(c); n++ }; return s / n }
    private fun <T> field(o: Any, n: String): T = o.javaClass.getDeclaredField(n).let { it.isAccessible = true; @Suppress("UNCHECKED_CAST") (it.get(o) as T) }
    private fun factory(m: CallManager) = field<PeerConnectionFactory>(m, "factory")
    private fun login() { ctx.getSharedPreferences("session_web", Context.MODE_PRIVATE).edit().putString("at", "x").putString("rt", "y").putLong("exp", System.currentTimeMillis() + 86_400_000).putString("uid", "u1").commit(); Api.init(ctx); Site.init(ctx) }

    private class Film(val name: String, val uri: android.net.Uri, val ms: Long, val size: Long)
    private fun films(): List<Film> { val l = ArrayList<Film>(); val V = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ctx.contentResolver.query(V, arrayOf("_id", "_display_name", "duration", "_size"), null, null, "_id")!!.use { c -> while (c.moveToNext()) if (c.getString(1).startsWith("TQII-class")) l += Film(c.getString(1), android.content.ContentUris.withAppendedId(V, c.getLong(0)), c.getLong(2), c.getLong(3)) }; return l }
    /** How loud each second of the film's sound is. */
    private fun loud(u: android.net.Uri): List<Int> { val x = MediaExtractor(); x.setDataSource(ctx, u, null); val t = (0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio") }; x.selectTrack(t); val f = x.getTrackFormat(t)
        val c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!); c.configure(f, null, null, 0); c.start(); val info = MediaCodec.BufferInfo(); val sums = java.util.TreeMap<Int, Pair<Double, Int>>(); var end = false
        while (true) { if (!end) { val i = c.dequeueInputBuffer(5000); if (i >= 0) { val n = x.readSampleData(c.getInputBuffer(i)!!, 0); if (n < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); end = true } else { c.queueInputBuffer(i, 0, n, x.sampleTime, 0); x.advance() } } }
            val o = c.dequeueOutputBuffer(info, 5000); if (o >= 0) { val b = c.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer(); var s = 0.0; for (k in 0 until info.size / 2) { val v = b.get(k).toDouble(); s += v * v }; val sec = (info.presentationTimeUs / 1_000_000).toInt(); val p = sums[sec] ?: (0.0 to 0); sums[sec] = (p.first + s) to (p.second + info.size / 2); c.releaseOutputBuffer(o, false); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break } }
        c.release(); x.release(); return sums.values.map { sqrt(it.first / maxOf(1, it.second)).toInt() } }


    private fun people(n: Int): Pair<Room, List<Pair<CallManager, Cam>>> { val room = Room(); val ids = listOf("a", "m", "z").take(n)
        val all = ids.map { uid -> ui { val m = CallManager(ctx, "00000000-0000-4000-8000-000000000001", "t", "s", withCamera = false, me = uid) { _, meta, _, l -> Wire(room, uid, meta!!, l) }; m.start(); val p = Cam(m, factory(m), "cam-$uid", if (uid == "a") "a.jpg" else "b.jpg", true); m.localVideo.value = p.track; m.camOn.value = true; m to p } }
        CallManager.current = all[0].first; ui { all.forEach { it.first.callStatus.value = "active" } }; return room to all }
    private fun together(all: List<Pair<CallManager, Cam>>) = until("met", 60000) { all.all { (m, _) -> m.peers.size == all.size - 1 && m.peers.values.all { it.conn.value == "connected" } } }


    /** Writes down how bright every picture is; a plain picture between lit ones stands out. Keeps pictures for a while, as a busy encoder does. */
    private class Bright(val keep: Int) : VideoSink { val all = java.util.Collections.synchronizedList(ArrayList<Pair<Long, Double>>()); private val held = java.util.concurrent.ConcurrentLinkedQueue<VideoFrame>(); @Volatile var hold = false
        override fun onFrame(f: VideoFrame) {
            val b = f.buffer.toI420()!!; var s = 0.0; var n = 0; for (y in b.height / 4 until b.height * 3 / 4 step 6) for (x in b.width / 4 until b.width * 3 / 4 step 6) { s += b.dataY.get(y * b.strideY + x).toInt() and 255; n++ }; b.release(); all += System.currentTimeMillis() to s / n
            if (hold && held.size < keep) { f.retain(); held += f }
        }
        fun free() { hold = false; while (true) (held.poll() ?: break).release() }
        fun line() = synchronized(all) { all.map { it.second.toInt() } }.joinToString(" ")
        /** pictures that jump away from the ones around them */
        fun jumps(by: Double): Int = synchronized(all) { all.map { it.second } }.let { v -> (1 until v.size).count { kotlin.math.abs(v[it] - v[it - 1]) > by } } }
    private fun alone(old: Boolean): Pair<Cam, Bright> { FaceLight.most = 5000.0; OldLight.most = 5000.0; login()
        val m = ui { CallManager(ctx, "00000000-0000-4000-8000-000000000001", "t", "s", withCamera = false, me = "a") { _, _, _, l -> Wire(Room(), "a", JSONObject(), l) }.also { it.start() } }
        val cam = Cam(m, factory(m), "one", "a.jpg", true, old); val eye = Bright(12); cam.track.addSink(eye); Thread.sleep(8000); eye.all.clear(); return cam to eye }
    /** The encoder is slow and keeps pictures: no plain picture may slip in between the lit ones. */
    private fun busy(old: Boolean) { val (cam, eye) = alone(old)
        repeat(5) { eye.hold = true; Thread.sleep(1200); eye.free(); Thread.sleep(1000) }
        say("busy old=$old ${eye.line()}"); val j = eye.jumps(6.0); say("busy old=$old jumps $j of ${eye.all.size}"); cam.close(); if (!old) { assertTrue("jumps $j", j == 0); assertTrue("pictures ${eye.all.size}", eye.all.size > 30) } }
    @Test fun lightBusyOld() = busy(true)
    @Test fun lightBusy() = busy(false)
    /** The phone has too much to do for a while: the fine work goes, but the face stays as bright as it was. */
    private fun load(old: Boolean) { val (cam, eye) = alone(old)
        FaceLight.most = .01; OldLight.most = .01; Thread.sleep(9000); say("kind ${cam.light.kind}"); FaceLight.most = 5000.0; OldLight.most = 5000.0; Thread.sleep(18000)
        say("load old=$old ${eye.line()}"); val j = eye.jumps(6.0); say("load old=$old jumps $j of ${eye.all.size}, kind ${cam.light.kind}"); cam.close(); if (!old) assertTrue("jumps $j", j == 0) }
    @Test fun lightLoadOld() = load(true)
    @Test fun lightLoad() = load(false)
    /** The person leans out of the middle again and again: their light stays what it was. */
    @Test fun lightMoves() { val (cam, eye) = alone(false); val tone = field<SteadyTone>(cam.light, "steady").now; val seen = ArrayList<Float>()
        repeat(6) { cam.side = if (it % 2 == 0) .42f else 0f; repeat(if (it % 2 == 0) 5 else 12) { Thread.sleep(250); seen += tone.gam } }
        say("moves ${seen.joinToString(" ") { "%.2f".format(it) }}"); val r = seen.max() - seen.min(); say("moves range $r"); cam.close(); assertTrue("range $r", r < .1f); assertTrue(eye.all.size > 20) }
    /** Three in a class; the microphone is opened again and again while the recording goes on and off. */
    @Test fun micAndRecord() = go(mic = true, rejoin = false)
    @Test fun recordOnly() = go(mic = false, rejoin = false)
    /** The line of one of them breaks and comes back meanwhile. */
    @Test fun lineAndRecord() = go(mic = true, rejoin = true)

    /** One after the other leaves; nobody has recorded anything. */
    @Test fun leaveOnly() = away(1500)
    @Test fun leaveAtOnce() = away(0)
    /** As in real life: the others sit on phones of their own, only this one's factory goes, theirs stay. */
    @Test fun leaveOne() { FaceLight.most = 5000.0; login(); val (_, all) = people(2); together(all); Thread.sleep(5000); ui { all[0].first.leave() }; say("left, the other stays"); Thread.sleep(8000); say("done") }
    private var gap = 0L
    private fun away(ms: Long) { gap = ms; FaceLight.most = 5000.0; login(); val (_, all) = people(3); together(all); Thread.sleep(5000); all.forEachIndexed { i, (m, _) -> ui { m.leave() }; say("left $i"); Thread.sleep(gap) }; Thread.sleep(5000); say("done") }

    /** A microphone that hangs: its thread is still busy when the next one is opened, and class recording goes on. */
    @Test fun stuckAndRecord() {
        FaceLight.most = 5000.0; login(); val (_, all) = people(3); val a = all[0].first
        ActivityScenario.launch(ComponentActivity::class.java).use { act ->
            act.onActivity { it.setContent { AppTheme { CallScreen(a, "নমুনা", {}, {}) } } }
            say("met in ${together(all)} ms"); Thread.sleep(2000)
            val adm = field<Any>(a, "adm"); val rec = field<Any>(adm, "audioInput"); val cf = rec.javaClass.getDeclaredField("audioSamplesReadyCallback").apply { isAccessible = true }
            val old = cf.get(rec) as org.webrtc.audio.JavaAudioDeviceModule.SamplesReadyCallback?; val hang = java.util.concurrent.atomic.AtomicLong(0)
            cf.set(rec, org.webrtc.audio.JavaAudioDeviceModule.SamplesReadyCallback { s -> old?.onWebRtcAudioRecordSamplesReady(s); val ms = hang.getAndSet(0); if (ms > 0) Thread.sleep(ms) })
            for (i in 1..8) {
                hang.set(2300L + i * 25); Thread.sleep(60); val s = kotlinx.coroutines.MainScope(); s.launch { a.openMicAgain() }
                Thread.sleep(500); ui { a.toggleRecord() }; Thread.sleep(3500); say("stuck $i recording=${a.recSince.value != 0L} heard ${android.os.SystemClock.elapsedRealtime() - a.heardAt} ms ago")
                if (a.recSince.value != 0L) { ui { a.toggleRecord() }; until("saved $i", 15000) { a.recSince.value == 0L } }
            }
            Thread.sleep(9000); say("at the end heard ${android.os.SystemClock.elapsedRealtime() - a.heardAt} ms ago")
        }
        say("films ${films().map { it.ms }}"); all.forEach { it.second.run = false }; Thread.sleep(200); all.forEachIndexed { i, (m, _) -> ui { m.leave() }; say("left $i"); Thread.sleep(gap) }; Thread.sleep(5000); say("done")
    }

    private fun go(mic: Boolean, rejoin: Boolean) {
        FaceLight.most = 5000.0; login(); val (_, all) = people(3); val a = all[0].first
        var who by mutableStateOf(a); val scope = kotlinx.coroutines.MainScope(); var stop = false
        ActivityScenario.launch(ComponentActivity::class.java).use { act ->
            act.onActivity { it.setContent { AppTheme { key(who) { CallScreen(who, "নমুনা", {}, {}) } } } }
            say("met in ${together(all)} ms, mic=$mic rejoin=$rejoin"); Thread.sleep(3000)
            if (mic) scope.launch { while (!stop) { a.openMicAgain(); kotlinx.coroutines.delay(350) } }
            if (rejoin) scope.launch { val f = CallManager::class.java.getDeclaredMethod("onPeerFailed", String::class.java).apply { isAccessible = true }; while (!stop) { kotlinx.coroutines.delay(4000); try { f.invoke(a, "z") } catch (e: Exception) { say("fail $e") } } }
            for (i in 1..12) {
                ui { a.toggleRecord() }; Thread.sleep(if (i % 3 == 0) 4500L else 1600L); say("round $i since=${a.recSince.value != 0L}")
                if (a.recSince.value != 0L) { ui { a.toggleRecord() }; until("saved $i", 15000) { a.recSince.value == 0L } }
                Thread.sleep(300)
            }
            stop = true; Thread.sleep(800)
        }
        say("films ${films().map { it.ms }}"); all.forEach { it.second.run = false }; Thread.sleep(200); all.forEachIndexed { i, (m, _) -> ui { m.leave() }; say("left $i"); Thread.sleep(gap) }; Thread.sleep(5000); say("done")
    }

    /** The other one is missing: the card, the button, the pause, a declined ring, and the ring on the other phone. */
    @Test fun ringAgain() {
        login(); val asked = java.util.concurrent.atomic.AtomicInteger(); var rung = System.currentTimeMillis(); var cut = false; var broken = false
        val srv = java.net.ServerSocket(8099, 50, java.net.InetAddress.getByName("127.0.0.1"))
        kotlin.concurrent.thread(isDaemon = true) { while (!srv.isClosed) try { srv.accept().use { c ->
            val i = c.getInputStream(); val h = StringBuilder(); while (!h.endsWith("\r\n\r\n")) { val x = i.read(); if (x < 0) break; h.append(x.toChar()) }
            val n = Regex("(?i)content-length: (\\d+)").find(h)?.groupValues?.get(1)?.toInt() ?: 0; val b = ByteArray(n); var at = 0; while (at < n) at += i.read(b, at, n - at)
            val ago = ((System.currentTimeMillis() - rung) / 1000).toInt()
            val out = when { h.contains("live_heartbeat") -> JSONObject().put("ok", true).put("status", "ringing").put("rung", ago).put("cut", cut).toString()
                h.contains("live_ring_again") && broken -> "x"
                h.contains("live_ring_again") -> { say("asked to ring " + String(b)); if (ago < 30) JSONObject().put("ok", false).put("wait", 30 - ago).toString() else { asked.incrementAndGet(); rung = System.currentTimeMillis(); cut = false; JSONObject().put("ok", true).put("status", "ringing").put("wait", 30).toString() } }
                else -> "{}" }.toByteArray()
            c.getOutputStream().apply { write("HTTP/1.1 ${if (broken && h.contains("live_ring_again")) "500 No" else "200 OK"}\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
        } } catch (e: Exception) { say("server $e") } }
        fun has(t: String) = nodes().any { it.text?.toString()?.contains(t) == true }
        val room = Room()
        fun person(uid: String, me: Me) = ui { Api.me = me; val m = CallManager(ctx, "00000000-0000-4000-8000-000000000001", "t", "s", withCamera = false, me = uid) { _, meta, _, l -> Wire(room, uid, meta!!, l) }; m.start(); val p = Cam(m, factory(m), "cam-$uid", if (uid == "a") "a.jpg" else "b.jpg", true); m.localVideo.value = p.track; m.camOn.value = true; m to p }
        val teacher = Me("a", "উস্তাদ", "teacher", true, "t", null, false); val student = Me("m", "আব্দুল্লাহ", "student", true, null, "s", false)
        val (a, camA) = person("a", teacher); a.callerIsMe = true; CallManager.current = a; var who by mutableStateOf(a)
        ActivityScenario.launch(ComponentActivity::class.java).use { act ->
            act.onActivity { it.setContent { AppTheme { key(who) { CallScreen(who, if (who.isTeacher) "আব্দুল্লাহ" else "উস্তাদ আব্দুল করিম", {}, {}) } } } }
            until("ringing now", 15000) { has("আব্দুল্লাহ-এর ফোনে রিং হচ্ছে") }; assertTrue(has("সেকেন্ড পর আবার")); assertNull(find("আবার রিং দিন")); shot("draw-ring-1-now")
            until("the button", 40000) { find("আবার রিং দিন") != null }; assertTrue(has("আব্দুল্লাহ এখনো ঢোকেনি")); shot("draw-ring-2-button")
            broken = true; tap("আবার রিং দিন"); until("says it failed", 8000) { has("রিং দেওয়া গেল না") }; shot("draw-ring-3-failed"); broken = false
            tap("আবার রিং দিন"); until("rings again", 8000) { has("আব্দুল্লাহ-এর ফোনে রিং হচ্ছে") }; assertEquals(1, asked.get()); assertNull(find("আবার রিং দিন"))
            cut = true; until("declined", 20000) { has("কলটি কেটে দেওয়া হয়েছে") }; shot("draw-ring-4-cut")
            until("the button after a cut", 40000) { find("আবার রিং দিন") != null }
            // a book is open: a slim line above it, nothing covered
            page(); kotlinx.coroutines.MainScope().launch { a.openBook(Book("k", "নমুনা বই", "", "testv"), 1) }; until("book", 20000) { find("কলম") != null }; Thread.sleep(1500); until("line", 9000) { find("আবার রিং দিন") != null }; shot("draw-ring-5-book")
            tap("আবার রিং দিন"); until("asked twice", 8000) { asked.get() == 2 }; Thread.sleep(1200); shot("draw-ring-6-book-rings")
            // the student comes: all of it goes away
            val (m, camM) = person("m", student); until("met", 60000) { a.peers.size == 1 && m.peers.size == 1 && a.peers.values.all { it.conn.value == "connected" } }; Thread.sleep(5000)
            assertTrue("gone", !has("রিং")); shot("draw-ring-7-met"); ui { a.stopShare() }
            // the teacher goes, the student stays
            ui { a.leave() }; rung = System.currentTimeMillis() - 300_000; CallManager.current = m; who = m; until("student's button", 40000) { find("উস্তাদকে রিং দিন") != null }; assertTrue(has("উস্তাদ এখন ক্লাসে নেই")); assertTrue(has("মিনিট আগে")); shot("draw-ring-8-student")
            // the other phone: the first ring, the same ring told twice, the next ring
            fun ring(n: String, by: String) = ui { Push.showIncoming(ctx, IncomingCall("00000000-0000-4000-8000-000000000001", "t", "s", "", "উস্তাদ আব্দুল করিম", "আব্দুল্লাহ", ring = n, waiting = by)) }
            ring("8", "teacher"); Thread.sleep(1500); assertNull("in this class already: silent", Ringer.callId)
            CallManager.current = null
            ring("", ""); until("incoming", 9000) { find("ধরুন") != null }; assertEquals("00000000-0000-4000-8000-000000000001", Ringer.callId); assertTrue(!has("অপেক্ষা করছেন"))
            ui { Push.cancelRing(ctx, "00000000-0000-4000-8000-000000000001") }; until("quiet", 9000) { find("ধরুন") == null }; assertNull(Ringer.callId)
            ring("", ""); Thread.sleep(1500); assertNull("told twice, rings once", Ringer.callId)
            ring("1", "teacher"); until("rings again", 9000) { has("উস্তাদ ক্লাসে আপনার জন্য অপেক্ষা করছেন") && find("ধরুন") != null }; assertEquals("00000000-0000-4000-8000-000000000001", Ringer.callId); Thread.sleep(700); shot("draw-ring-9-phone")
            ring("2", "teacher"); Thread.sleep(2500); assertNotNull(find("ধরুন")); assertEquals("00000000-0000-4000-8000-000000000001", Ringer.callId)
            say("notices " + ctx.getSystemService(android.app.NotificationManager::class.java).activeNotifications.count { it.notification.category == android.app.Notification.CATEGORY_CALL })
            ui { Push.cancelRing(ctx, "00000000-0000-4000-8000-000000000001") }; Thread.sleep(1500)
            camM.run = false; Thread.sleep(200); ui { m.leave() }
        }
        camA.run = false; srv.close(); Thread.sleep(1500); say("done")
    }

    private fun page(): File { val d = android.graphics.pdf.PdfDocument(); for (i in 1..3) { val g = d.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(500, 700, i).create()); val c = g.canvas; val t = Paint().apply { textSize = 34f; color = 0xFF16244A.toInt() }
        c.drawText("Page $i", 200f, 70f, t); val l = Paint().apply { color = 0xFFB9C3DA.toInt(); strokeWidth = 5f }; for (y in 130..640 step 46) c.drawLine(50f, y.toFloat(), 450f, y.toFloat(), l); d.finishPage(g) }
        return File(File(ctx.cacheDir, "books").apply { mkdirs() }, "testv.pdf").also { f -> f.outputStream().use { d.writeTo(it) }; d.close() } }
    private fun red(c: Int) = Color.red(c) > 150 && Color.green(c) < 110 && Color.blue(c) < 120
    private fun redNear(b: Bitmap, x: Int, y: Int) = (-14..14).any { dy -> (-14..14).any { dx -> red(b.getPixel((x + dx).coerceIn(0, b.width - 1), (y + dy).coerceIn(0, b.height - 1))) } }
    private fun resize(m: CallManager, w: Int, h: Int) = field<org.webrtc.VideoSource>(m, "screenSource").adaptOutputFormat(w, h, 30)
    private fun screen() = ins.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
    private fun lines(b: BookBoard) = field<Map<Int, List<PenLine>>>(b, "marks")[b.page].orEmpty()
    /** One shows a book, the other draws on it: both see the line, at the spot that was touched, also when the page is enlarged. */
    @Test fun drawBoth() {
        FaceLight.most = 5000.0; login(); page(); val (room, all) = people(2); val a = all[0].first; val m = all[1].first; var who by mutableStateOf(a); CallManager.current = m // the one who shows the book is this phone's class
        ActivityScenario.launch(ComponentActivity::class.java).use { act ->
            act.onActivity { it.setContent { AppTheme { key(who) { CallScreen(who, "নমুনা", {}, {}) } } } }
            say("met in ${together(all)} ms"); val sc = kotlinx.coroutines.MainScope(); sc.launch { say("book open ${m.openBook(Book("k", "নমুনা বই", "", "testv"), 1)}") }
            until("their book", 30000) { a.peers["m"]?.book?.value?.draw == true && find("দাগ টানুন") != null }; Thread.sleep(6000); val b = m.book.value!!
            shot("draw-1-before"); tap("দাগ টানুন"); Thread.sleep(500)
            val r = Rect(); find("দাগ টানুন")!!.getBoundsInScreen(r); val W = ctx.resources.displayMetrics.widthPixels; val y = r.top - ctx.resources.displayMetrics.heightPixels * 3 / 10; val x0 = W * 35 / 100; val x1 = W * 65 / 100
            fun line(n: String, y: Int) { val had = lines(b).size; sh("input swipe $x0 $y $x1 ${y + 40} 700"); shot("draw-$n-at-once"); until("line $n", 8000) { lines(b).size == had + 1 }; Thread.sleep(4500); val l = lines(b).last(); val s = screen(); save(s, "draw-$n-come-back")
                say("line $n ${l.p.size} points ${l.p.first()} to ${l.p.last()}"); assertTrue("the end of the line", redNear(s, x1, y + 40)); val on = (0..6).count { redNear(s, x0 + (x1 - x0) * it / 6, y + 40 * it / 6) }; say("line $n red at $on of 7 touched spots"); assertTrue("spots $on", on >= 6) }
            line("2", y); val one = lines(b).last(); assertEquals(1f, one.p.first().first + one.p.last().first, .05f)
            ui { b.zoom(2f) }; Thread.sleep(4000); line("3-large", y + 90); val two = lines(b).last(); assertEquals((one.p.last().first - one.p.first().first) / 2, two.p.last().first - two.p.first().first, .04f)
            ui { b.zoom(1f) }; Thread.sleep(1500)
            val had = lines(b).size; val sc2 = Thread { sh("input swipe $x0 ${y - 60} $x1 ${y - 60} 2500") }.also { it.start() }; Thread.sleep(900); resize(m, 700, 990); Thread.sleep(700); resize(m, 1018, 1440); sc2.join(); Thread.sleep(4000)
            say("line while the picture changes ${lines(b).last().p.first()} to ${lines(b).last().p.last()}"); assertEquals(had + 1, lines(b).size); assertEquals(one.p.last().first, lines(b).last().p.last().first, .05f)
            // a line as the website sends it, and odd things
            val w = room.on["a"]!!; w.broadcast("mark", JSONObject("""{"from":"w","to":"m","id":"w:x1","p":[[0.2,0.15],[0.5,0.2],[0.8,0.15]]}""")); w.broadcast("mark", JSONObject("""{"to":"m","id":5,"p":"no"}""")); w.broadcast("mark", JSONObject("""{"to":"z","id":"n","p":[[0,0]]}""")); w.broadcast("mark", JSONObject("""{"to":"m","id":"q","p":[["a",1],[1]]}"""))
            Thread.sleep(1500); assertEquals(4, lines(b).size); assertEquals(3, lines(b).last().p.size)
            who = m; Thread.sleep(4000); shot("draw-4-who-shows"); tap("কলম"); Thread.sleep(400); val g = Rect(); find("কলম")!!.getBoundsInScreen(g); val H = ctx.resources.displayMetrics.heightPixels; sh("input swipe $x0 ${g.top - H * 30 / 100} $x1 ${g.top - H * 28 / 100} 500"); Thread.sleep(800); assertEquals(5, lines(b).size); shot("draw-5-both")
            who = a; Thread.sleep(4000); tap("দাগ মুছুন"); until("wiped", 5000) { lines(b).isEmpty() }; Thread.sleep(3000); shot("draw-6-wiped")
            // someone with an older app shows a book: no pen
            ui { a.peers["m"]!!.book.value = BookAt("k", 1, "নমুনা বই") }; Thread.sleep(1200); assertNull(find("দাগ টানুন"))
        }
        all.forEach { it.second.run = false }; Thread.sleep(200); all.forEach { (m, _) -> ui { m.leave() } }; Thread.sleep(2000); say("done")
    }

    private fun down() { val m = ctx.resources.displayMetrics; val x = m.widthPixels / 40; sh("input swipe $x ${m.heightPixels * 8 / 10} $x ${m.heightPixels * 3 / 10} 350"); Thread.sleep(900) }
    /** One's own profile: a turned picture is chosen, moved, saved and shown; the words go to the website, the official name stays. */
    @Test fun ownCard() {
        login(); val got = java.util.Collections.synchronizedList(ArrayList<JSONObject>()); var pic = ByteArray(0)
        val srv = java.net.ServerSocket(8099, 50, java.net.InetAddress.getByName("127.0.0.1"))
        kotlin.concurrent.thread(isDaemon = true) { while (!srv.isClosed) try { srv.accept().use { c ->
            val i = c.getInputStream(); val h = StringBuilder(); while (!h.endsWith("\r\n\r\n")) { val x = i.read(); if (x < 0) break; h.append(x.toChar()) }
            val n = Regex("(?i)content-length: (\\d+)").find(h)?.groupValues?.get(1)?.toInt() ?: 0; val b = ByteArray(n); var at = 0; while (at < n) at += i.read(b, at, n - at)
            say("asked ${h.lineSequence().first()} $n")
            val out = if (h.startsWith("GET /api/app/card/photo")) pic else if (!h.startsWith("POST /api/app/card ")) "{}".toByteArray() else {
                val j = JSONObject(String(b)); got += j; j.str("photo")?.let { pic = android.util.Base64.decode(it, 0) }
                val card = JSONObject(); listOf("name", "place", "work", "skill", "about").forEach { card.put(it, j.optString(it)) }; card.put("photo", if (j.str("photo") != null) "/api/app/card/photo/x?v=${got.size}" else "")
                JSONObject().put("ok", true).put("message", "আপনার প্রোফাইল সেভ হয়েছে।").put("card", card).toString().toByteArray()
            }
            c.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
        } } catch (e: Exception) { say("server $e") } }
        // a picture lying on its side, as phones save them
        val up = BitmapFactory.decodeStream(ins.context.assets.open("a.jpg")); val f = File(ctx.cacheDir, "side.jpg")
        f.outputStream().use { Bitmap.createBitmap(up, 0, 0, up.width, up.height, Matrix().apply { postRotate(-90f) }, true).compress(Bitmap.CompressFormat.JPEG, 92, it) }
        android.media.ExifInterface(f.path).apply { setAttribute(android.media.ExifInterface.TAG_ORIENTATION, "6"); saveAttributes() }
        uprightPicture(f.readBytes())!!.let { assertEquals("upright", up.width > up.height, it.width > it.height) }
        val registry = object : androidx.activity.result.ActivityResultRegistry() { override fun <I, O> onLaunch(code: Int, contract: androidx.activity.result.contract.ActivityResultContract<I, O>, input: I, options: androidx.core.app.ActivityOptionsCompat?) { dispatchResult(code, android.net.Uri.fromFile(f)) } }
        val owner = object : androidx.activity.result.ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        val none = JSONObject("""{"name":"","place":"","work":"","skill":"","about":"","photo":""}""")
        for (teacher in listOf(true, false)) {
            val d = LiveData(); d.me = Me("u1", if (teacher) "আব্দুল করিম" else "আব্দুল্লাহ আল মাহমুদ", null, true, if (teacher) "t" else null, if (teacher) null else "s", false)
            d.panel = JSONObject().put("honor", if (teacher) "উস্তায" else "").put("course", "নাজেরা কোর্স").put("studentsCount", 5).put("mine", none); d.loading = false
            var page by mutableStateOf(false); val nav = Nav({ page = it.kind == "card" }, { page = false }, {}, {}, {}, {}, { _, _ -> }, {}); val k = if (teacher) "t" else "s"
            ActivityScenario.launch(ComponentActivity::class.java).use { act ->
                act.onActivity { it.setContent { CompositionLocalProvider(androidx.activity.compose.LocalActivityResultRegistryOwner provides owner) { AppTheme { if (page) CardPage(d, nav) else if (teacher) ProfileTab(d, nav) else StudentTab("home", d, nav, null) } } } }
                Thread.sleep(2500); shot("card-$k-1"); if (teacher) tap("আমার প্রোফাইল") else ui { page = true }
                Thread.sleep(1500); shot("card-$k-2"); tap("ছবি দিন"); Thread.sleep(1500); shot("card-$k-3")
                var box: AccessibilityNodeInfo? = null; until("name box", 9000) { box = nodes().firstOrNull { it.isEditable }; box != null }
                box!!.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, if (teacher) "মাওলানা আব্দুল করিম" else "মাহমুদ") }); Thread.sleep(500)
                until("save", 20000) { find("সেভ করুন") != null || run { down(); false } }; down(); tap("সেভ করুন")
                until("saved", 15000) { d.panel?.optJSONObject("mine")?.str("photo") != null }; Thread.sleep(1200); shot("card-$k-4"); ui { page = false }; Thread.sleep(1500); shot("card-$k-5")
            }
            val sent = got.last(); val b = BitmapFactory.decodeByteArray(pic, 0, pic.size); say("sent $k ${sent.optString("name")} picture ${b.width}x${b.height} ${pic.size} marker ${pic[3].toInt() and 0xff}")
            assertEquals(400, b.width); assertEquals(400, b.height); assertTrue(pic.size < 120_000); assertEquals("official name", if (teacher) "আব্দুল করিম" else "আব্দুল্লাহ আল মাহমুদ", d.me!!.name)
        }
        assertEquals(2, got.size); srv.close()
    }
}
