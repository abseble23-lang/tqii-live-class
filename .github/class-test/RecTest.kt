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
    private fun until(what: String, ms: Long, ok: () -> Boolean): Long { val t = System.currentTimeMillis(); while (!ok()) { if (System.currentTimeMillis() - t > ms) { shot("fail"); throw AssertionError("not in $ms ms: $what") }; Thread.sleep(80) }; return System.currentTimeMillis() - t }
    private fun save(b: Bitmap, n: String, w: Int = 540) { File(ctx.filesDir, "shots").mkdirs(); File(ctx.filesDir, "shots/$n.jpg").outputStream().use { Bitmap.createScaledBitmap(b, w, b.height * w / b.width, true).compress(Bitmap.CompressFormat.JPEG, 82, it) } }
    private fun shot(n: String) { ins.uiAutomation.takeScreenshot()?.let { save(it.copy(Bitmap.Config.ARGB_8888, false), n) } }
    private fun nodes(): List<AccessibilityNodeInfo> { ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo; val l = mutableListOf<AccessibilityNodeInfo>(); fun all(n: AccessibilityNodeInfo?) { n ?: return; l += n; for (i in 0 until n.childCount) all(n.getChild(i)) }; ins.uiAutomation.windows.forEach { all(it.root) }; return l }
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
    private inner class Cam(m: CallManager, f: PeerConnectionFactory, id: String, file: String, lit: Boolean) {
        val helper: SurfaceTextureHelper = SurfaceTextureHelper.create("fake-$id", m.egl.eglBaseContext); val h = helper.handler
        val src: VideoSource = f.createVideoSource(false); val bg = BackgroundProcessor(ctx); val light = FaceLight(h).also { it.on = lit }
        val track: VideoTrack; var tex = 0; var yuv: YuvConverter? = null; @Volatile var run = true
        val pic: Bitmap = BitmapFactory.decodeStream(ins.context.assets.open(file))
        init {
            bg.light = light; src.setVideoProcessor(bg); track = f.createVideoTrack(id, src)
            h.post { tex = GlUtil.generateTexture(GLES20.GL_TEXTURE_2D); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex); GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, pic, 0); yuv = YuvConverter(); src.capturerObserver.onCapturerStarted(true); step() }
        }
        private fun step() { if (!run) return
            val b = TextureBufferImpl(640, 480, VideoFrame.TextureBuffer.Type.RGB, tex, Matrix().apply { preTranslate(0f, 1f); preScale(1f, -1f) }, h, yuv!!, null)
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
}
