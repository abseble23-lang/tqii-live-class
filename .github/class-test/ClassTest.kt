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
import androidx.compose.runtime.*
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.webrtc.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(AndroidJUnit4::class)
class ClassTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext.applicationContext
    private fun say(s: String) { Log.i("ClassTest", s) }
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
        fun take(): Bitmap { got = null; want = true; val t = System.currentTimeMillis(); while (got == null && System.currentTimeMillis() - t < 20000) Thread.sleep(50); Log.i("ClassTest", "picture after ${System.currentTimeMillis() - t} ms, seen $n"); return got!! } }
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

    @Test fun inClass() {
        ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        FaceLight.most = 5000.0; films().forEach { ctx.contentResolver.delete(it.uri, null, null) }
        login(); val room = Room()
        fun open(uid: String, pic: String): Pair<CallManager, Cam> = ui { val m = CallManager(ctx, "00000000-0000-4000-8000-000000000001", "t", "s", withCamera = false, me = uid) { _, meta, _, l -> Wire(room, uid, meta!!, l) }; m.start(); val p = Cam(m, factory(m), "cam-$uid", pic, true); m.localVideo.value = p.track; m.camOn.value = true; m to p }
        val (t, tc) = open("a", "a.jpg"); val (s, sc) = open("z", "b.jpg")
        CallManager.current = t; ui { t.callStatus.value = "active"; s.callStatus.value = "active" }
        val seeT = Eye(); val seeS = Eye(); val hung = HashMap<Eye, VideoTrack>()
        fun hang(e: Eye, v: VideoTrack?) { if (v != null && hung[e] !== v) { hung[e] = v; try { v.addSink(e) } catch (_: Exception) {} } }
        val h = android.os.Handler(android.os.Looper.getMainLooper()); val hook = object : Runnable { override fun run() { hang(seeS, t.peers["z"]?.video?.value); hang(seeT, s.peers["a"]?.video?.value); h.postDelayed(this, 100) } }; h.post(hook)
        var who by mutableStateOf(t)
        ActivityScenario.launch(ComponentActivity::class.java).use { a ->
            a.onActivity { it.setContent { AppTheme { key(who) { CallScreen(who, if (who === t) "আব্দুল্লাহ (নমুনা)" else "উস্তাদ (নমুনা)", {}, {}) } } } }
            say("met in ${until("meet", 40000) { seeS.n > 5 && seeT.n > 5 }} ms"); Thread.sleep(5000)
            val lit = seeT.take(); save(lit, "02-student-gets-light", 480); say("light: ${tc.light.done} pictures, ${"%.0f".format(tc.light.cost)} ms, gone ${tc.light.gone}, bright ${lum(lit).toInt()}, camera ${lum(tc.pic).toInt()}")
            assertFalse(tc.light.gone); assertTrue(lum(lit) > lum(tc.pic) * 1.25)
            shot("01-class"); ui { t.unread.value = 2 }; Thread.sleep(700); tap("আরো"); until("menu", 15000) { find("ছবির আলো") != null }; Thread.sleep(3500); shot("03-menu"); tap("আরো"); Thread.sleep(1500)
            // recording
            tap("রেকর্ড"); until("records", 5000) { t.recSince.value != 0L }; until("student is told", 5000) { s.peers["a"]?.rec?.value == true }
            val rec = field<ClassRecorder>(t, "recorder"); var tone = true
            Thread { var i = 0; val x = ShortArray(480); while (tone) { for (k in 0 until 480) { x[k] = (6000 * sin(i * 2 * Math.PI * 440 / 48000)).toInt().toShort(); i++ }; rec.mine.push(x, 480, 48000); Thread.sleep(10) } }.start()
            Thread.sleep(5000); shot("04-recording"); ui { who = s }; Thread.sleep(2500); shot("05-student-is-told"); ui { who = t }
            say("voices heard from the others: ${field<Map<Any, ClassRecorder.Voice>>(rec, "others").values.map { field<Long>(it, "w") }}")
            // the student shows something
            val page = ui { Cam(s, factory(s), "page", "a.jpg", false) }; ui { s.showScreen(page.track) }; until("sharing seen", 8000) { t.peers["z"]?.sharing?.value == true }; Thread.sleep(6000); shot("06-shared")
            ui { val f = CallManager::class.java.getDeclaredField("screenTrack"); f.isAccessible = true; f.set(s, null); s.stopShare() }; Thread.sleep(2500)
            say("milliseconds of a picture: frame, copy, together, hand over: ${rec.took.map { it.toInt() }}")
            ui { t.toggleRecord() }; say("saved in ${until("saved", 12000) { t.recSince.value == 0L && films().any { it.ms > 0 } }} ms"); tone = false; Thread.sleep(1200); shot("07-saved")
            val f = films().last(); val r = MediaMetadataRetriever().apply { setDataSource(ctx, f.uri) }
            say("${f.name}: ${f.ms} ms, ${f.size / 1024} KB, ${r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)}x${r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)}, loud ${loud(f.uri)}")
            r.getFrameAtTime(4_000_000, MediaMetadataRetriever.OPTION_CLOSEST)?.let { save(it, "08-film", 960) }; r.getFrameAtTime((f.ms - 5500) * 1000, MediaMetadataRetriever.OPTION_CLOSEST)?.let { save(it, "09-film-shared", 960); assertTrue(lum(it) > 20) }
            val x = MediaExtractor().apply { setDataSource(ctx, f.uri, null) }; val vi = (0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video") }; x.selectTrack(vi); var n = 0; while (x.sampleTime >= 0) { n++; if (!x.advance()) break }; say("pictures in the film: $n, ${n * 1000 / f.ms} a second")
            assertTrue(f.ms > 14000); assertTrue(loud(f.uri).drop(2).take(4).all { it > 1500 })
            // light off, camera off, and the call ends while it is recorded
            ui { t.toggleRecord() }; Thread.sleep(1500); tc.light.on = false; Thread.sleep(1200); save(seeT.take(), "10-light-off", 480); ui { t.toggleCam() }; Thread.sleep(2500); shot("11-camera-off")
        }
        val before = films().count { it.ms > 0 }; val k = System.currentTimeMillis(); tc.run = false; Thread.sleep(200); ui { h.removeCallbacks(hook); t.leave() }; say("left while recording in ${System.currentTimeMillis() - k} ms"); Thread.sleep(1500); val all = films().filter { it.ms > 0 }; say("films: ${all.map { it.ms }}"); assertEquals(before + 1, all.size)
        MediaMetadataRetriever().apply { setDataSource(ctx, all.last().uri) }.getFrameAtTime((all.last().ms - 800) * 1000, MediaMetadataRetriever.OPTION_CLOSEST)?.let { save(it, "12-film-camera-off", 960) }
        sc.close(); ui { s.leave() }; Thread.sleep(500); say("done")
    }

    /** The phone's own camera, through the light, and back again many times. */
    @Test fun ownCamera() {
        login(); FaceLight.most = 5000.0; val room = Room()
        for (round in 1..3) { say("round $round begins")
            val m = ui { CallManager(ctx, "00000000-0000-4000-8000-000000000001", "t", "s", withCamera = true, me = "a") { _, meta, _, l -> Wire(room, "a", meta!!, l) }.also { it.start() } }
            val e = Eye(); ui { m.localVideo.value!!.addSink(e) }; val bg = field<BackgroundProcessor>(m, "bgProcessor")
            say("round $round: picture after ${until("camera", 20000) { e.n > 10 }} ms, ${e.w}x${e.h}, light ${bg.light?.done} pictures ${"%.0f".format(bg.light?.cost ?: 0.0)} ms, gone ${bg.light?.gone}")
            assertTrue((bg.light?.done ?: 0) > 5); save(e.take(), "2$round-own-camera", 480)
            if (round == 2) { say("blur"); ui { m.setBackground(BG_OPTIONS[1]) }; val n = e.n; until("blurred", 15000) { e.n > n + 5 }; save(e.take(), "24-own-camera-blur", 480); ui { m.setBackground(BG_OPTIONS[0]); m.flipCamera() }; Thread.sleep(2500); val q = e.n; until("after the turn", 8000) { e.n > q + 5 } }
            ui { m.toggleRecord() }; Thread.sleep(3000); ui { m.leave() }; Thread.sleep(700)
        }
        say("films ${films().map { it.ms }}")
    }

    /** The recorder with one camera and nothing else on this phone: does it keep its pace? */
    @Test fun alone() {
        login(); films().forEach { ctx.contentResolver.delete(it.uri, null, null) }; val room = Room()
        val m = ui { CallManager(ctx, "00000000-0000-4000-8000-000000000001", "t", "s", withCamera = false, me = "a") { _, meta, _, l -> Wire(room, "a", meta!!, l) }.also { it.start() } }
        val cam = ui { Cam(m, factory(m), "cam", "a.jpg", false).also { c -> m.localVideo.value = c.track; m.camOn.value = true } }
        ui { m.toggleRecord() }; Thread.sleep(300); val rec = field<ClassRecorder>(m, "recorder"); Thread.sleep(9700); say("alone, ms: frame, copy, together, hand over: ${rec.took.map { it.toInt() }}")
        ui { m.toggleRecord() }; val k = until("recorder done", 12000) { m.recSince.value == 0L }; val g = until("in the gallery", 40000) { films().any { it.ms > 0 } }; say("done after $k ms, in the gallery after ${g} ms more"); val f = films().last()
        val x = MediaExtractor().apply { setDataSource(ctx, f.uri, null) }; val c = IntArray(2); val end = LongArray(2)
        for (i in 0 until x.trackCount) { val v = if (x.getTrackFormat(i).getString(MediaFormat.KEY_MIME)!!.startsWith("video")) 0 else 1; x.selectTrack(i); x.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC); while (x.sampleTime >= 0) { c[v]++; end[v] = x.sampleTime / 1000; if (!x.advance()) break }; x.unselectTrack(i) }
        say("alone: ${f.ms} ms, ${c[0]} pictures to ${end[0]} ms, ${c[1]} pieces of sound to ${end[1]} ms"); assertTrue(kotlin.math.abs(end[1] - f.ms) < 700)
        cam.run = false; Thread.sleep(200); ui { m.leave() }
    }

    @Test fun small() {
        val v = ClassRecorder.Voice(); val s = ShortArray(160) { 1000 }; repeat(40) { v.push(s, 160, 16000) } // 0.4 s at 16 kHz
        val out = IntArray(1024); v.pull(out); assertEquals(1000, out[500]); var n = 1; while (true) { out.fill(0); v.pull(out); if (out[1023] == 0) break; n++ }; say("resampled pieces $n")
        fun t(k: String, big: Boolean = false, page: Boolean = false) = RecTile(k, k, null, true, big, page)
        for (l in listOf(listOf(t("a")), listOf(t("a"), t("b")), listOf(t("a"), t("b"), t("c")), listOf(t("a"), t("b"), t("c"), t("d")), listOf(t("a", true), t("b"), t("c")), listOf(t("a", true, true), t("b"), t("c"), t("d")), listOf(t("a", true)))) {
            val p = ClassRecorder.places(l); assertEquals(l.size, p.size); p.forEach { assertTrue(it.left >= 0 && it.top >= 60 && it.right <= 1280.5f && it.bottom <= 720) }
            for (i in p.indices) for (j in i + 1 until p.size) assertFalse(RectF.intersects(p[i], p[j])) }
        val d = FaceLight.toneOf(FloatArray(500) { .03f + .52f * it / 499 }, .22f); assertTrue(d.lo < .06f && d.gam < .8f); assertEquals(.85f, FaceLight.toneOf(FloatArray(500) { it / 499f }, null).gam, .001f)
        say("small ones ok")
    }
}
