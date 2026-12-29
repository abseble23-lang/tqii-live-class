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

    /** The website, on this phone: books, pages, chat. Everything the app sends is kept in [posts]. */
    private object Web {
        class P(val path: String, val body: ByteArray)
        val posts = java.util.concurrent.CopyOnWriteArrayList<P>(); @Volatile var mine = false; @Volatile var voice = ByteArray(0)
        private val pdf by lazy { val d = android.graphics.pdf.PdfDocument(); val p = Paint(Paint.ANTI_ALIAS_FLAG)
            for (n in 1..12) { val g = d.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(420, 594, n).create()); val c = g.canvas; p.color = Color.rgb(29, 78, 216); p.style = Paint.Style.STROKE; p.strokeWidth = 6f; c.drawRect(14f, 14f, 406f, 580f, p)
                p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.textSize = 22f; for (y in 0..6) for (x in 0..4) c.drawText("${n}-${y * 5 + x + 1}", 66f + x * 72, 130f + y * 66, p); p.textSize = 34f; c.drawText("PAGE $n", 210f, 70f, p); d.finishPage(g) }
            java.io.ByteArrayOutputStream().also { d.writeTo(it); d.close() }.toByteArray() }
        private fun book(i: Int, t: String) = JSONObject().put("key", "0000000$i-0000-0000-0000-000000000000:0").put("title", t).put("cover", "/cover.jpg").put("v", "v$i")
        private val names = listOf("তালিমুল কোরআন কায়দা", "আমার মজার কায়দা (Kids)", "তালিমুল কোরআন আমপারা", "নূরানী হাফেজী কোরআন শরীফ"); private val stages = listOf("কায়দা", "ছোটদের কায়দা", "আমপারা", "কোরআন শরীফ")
        val said = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        fun start(cover: ByteArray) { val ss = java.net.ServerSocket(8099, 50, java.net.InetAddress.getByName("127.0.0.1")); Thread { while (true) { val c = ss.accept(); Thread { try { one(c, cover) } catch (e: Exception) { Log.i("ClassTest", "web $e") }; try { c.close() } catch (_: Exception) {} }.start() } }.start() }
        private fun one(c: java.net.Socket, cover: ByteArray) {
            val i = java.io.BufferedInputStream(c.getInputStream()); fun line(): String { val b = StringBuilder(); while (true) { val x = i.read(); if (x < 0 || x == 10) break; if (x != 13) b.append(x.toChar()) }; return b.toString() }
            val first = line().split(" "); if (first.size < 2) return; val path = first[1]; var len = 0; while (true) { val h = line(); if (h.isEmpty()) break; if (h.startsWith("content-length:", true)) len = h.substringAfter(":").trim().toInt() }
            val body = ByteArray(len); var at = 0; while (at < len) { val n = i.read(body, at, len - at); if (n < 0) break; at += n }
            if (first[0] == "POST") posts += P(path, body); val text = String(body)
            var type = "application/json"; var code = 200
            val out: ByteArray = when {
                path.startsWith("/book.pdf") -> { type = "application/pdf"; pdf }
                path.startsWith("/cover.jpg") -> { type = "image/jpeg"; cover }
                path.startsWith("/api/app/books") && first[0] == "GET" -> (if ("home=1" in path) { if (mine) JSONObject().put("mine", book(1, names[0]).put("page", 7)) else JSONObject().put("mine", JSONObject.NULL).put("choose", org.json.JSONArray(names.indices.map { book(it + 1, names[it]).put("stage", stages[it]) })) }
                    else JSONObject().put("books", org.json.JSONArray(names.indices.map { book(it + 1, names[it]) })).put("pages", JSONObject().put(book(1, "").getString("key"), 7).put(book(3, "").getString("key"), 3)).put("last", book(1, "").getString("key"))).toString().toByteArray()
                path.startsWith("/api/app/books") -> { if ("choose" in text) mine = true; JSONObject().put("ok", true).put("url", "http://127.0.0.1:8099/book.pdf").toString().toByteArray() }
                path.startsWith("/storage/v1/object/sign/") && first[0] == "POST" -> JSONObject().put("signedURL", if ("voice" in path) "/voice" else "/pic").toString().toByteArray()
                path.startsWith("/storage/v1/voice") -> { type = "audio/mp4"; voice }
                path.startsWith("/storage/v1/pic") -> { type = "image/jpeg"; cover }
                path.startsWith("/storage/") -> { if ("voice" in path) voice = body; "{}".toByteArray() }
                path.startsWith("/rest/v1/live_messages") && first[0] == "POST" -> { val o = JSONObject(text); said += o.put("id", said.size + 1).put("created_at", java.time.Instant.now().toString()); "[]".toByteArray() }
                path.startsWith("/rest/v1/live_messages") -> org.json.JSONArray(said).toString().toByteArray()
                else -> { code = 404; "{}".toByteArray() }
            }
            c.getOutputStream().apply { write("HTTP/1.1 $code OK\r\nContent-Type: $type\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
        }
    }
    private fun kept(place: String) = Web.posts.filter { it.path.startsWith("/api/app/books") }.map { JSONObject(String(it.body)) }.filter { it.optString("place") == place }
    private fun saw(t: String) = nodes().any { (it.text?.toString() ?: "").contains(t) || (it.contentDescription?.toString() ?: "").contains(t) }
    /** fingers on the glass; each step gives the place of every finger, as parts of the screen */
    private fun touch(steps: List<List<Pair<Float, Float>>>) {
        val m = ctx.resources.displayMetrics; val real = Point().also { @Suppress("DEPRECATION") (ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealSize(it) }; val t0 = android.os.SystemClock.uptimeMillis()
        fun send(a: Int, p: List<Pair<Float, Float>>) { val pr = Array(p.size) { k -> android.view.MotionEvent.PointerProperties().apply { id = k; toolType = android.view.MotionEvent.TOOL_TYPE_FINGER } }; val co = Array(p.size) { k -> android.view.MotionEvent.PointerCoords().apply { x = p[k].first * real.x; y = p[k].second * real.y; pressure = 1f; size = 1f } }
            val e = android.view.MotionEvent.obtain(t0, android.os.SystemClock.uptimeMillis(), a, p.size, pr, co, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0); ins.uiAutomation.injectInputEvent(e, true); e.recycle(); Thread.sleep(25) }
        val s = steps.first(); send(android.view.MotionEvent.ACTION_DOWN, s.take(1)); if (s.size > 1) send(android.view.MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), s)
        steps.drop(1).forEach { send(android.view.MotionEvent.ACTION_MOVE, it) }; val z = steps.last(); if (z.size > 1) send(android.view.MotionEvent.ACTION_POINTER_UP or (1 shl 8), z); send(android.view.MotionEvent.ACTION_UP, z.take(1)); Thread.sleep(700); say("screen ${real.x}x${real.y} ${m.densityDpi}")
    }
    private fun pinch(y: Float) = touch((0..10).map { listOf((.42f - .025f * it) to y, (.58f + .025f * it) to y) })
    private fun windows() { ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS } }
    private fun web() = Web.start(ins.context.assets.open("b.jpg").readBytes())

    /** The student's own book at home, the question by voice, and the chat of both. */
    @Test fun home() {
        login(); windows(); web(); File(ctx.cacheDir, "books").deleteRecursively()
        val c = Contact("t", "উস্তায (নমুনা)", "u2", "s", "আব্দুল্লাহ (নমুনা)", "u1", null, emptyList(), null, "active")
        var page by mutableStateOf("home"); val nav = Nav({ page = it.kind }, { page = "home" }, {}, {}, {}, {}, { _, _ -> }, {})
        ActivityScenario.launch(ComponentActivity::class.java).use { a ->
            a.onActivity { it.setContent { AppTheme { when (page) { "home" -> androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(16.dp)) { MyBookCard(nav) }; "chat" -> ChatScreen(c) { page = "home" }; else -> BookReader(c) { page = "home" } } } } }
            until("asked", 20000) { find("আমপারা") != null }; Thread.sleep(1500); shot("31-choose"); tap("কায়দা"); tap("ঠিক আছে"); until("card", 10000) { find("আমার বই") != null }; Thread.sleep(1500); shot("32-card"); assertEquals(1, kept("choose").size)
            tap("বই পড়ো"); until("page 7", 20000) { find("৭ / ১২") != null }; Thread.sleep(1500); shot("33-reader")
            touch((0..6).map { listOf((.8f - .1f * it) to .4f) }); until("swiped", 6000) { find("৮ / ১২") != null }; until("kept at home", 6000) { kept("home").lastOrNull()?.optInt("page") == 8 }
            pinch(.4f); until("larger", 5000) { find("১০০%") == null }; Thread.sleep(900); shot("34-larger"); say("zoom ${nodes().mapNotNull { it.text }.firstOrNull { it.endsWith("%") }}")
            touch((0..5).map { listOf(.5f to (.5f - .05f * it)) }); assertNotNull(find("৮ / ১২")); shot("35-moved"); tap("পরের"); until("next", 6000) { find("৯ / ১২") != null }
            tap("উস্তাযকে জিজ্ঞেস করো"); until("sheet", 8000) { find("পৃষ্ঠা ৯-এর ছবি") != null }; Thread.sleep(800); shot("36-ask"); tap("ভয়েস"); Thread.sleep(3500); shot("37-speaks"); tap("রেকর্ড শেষ"); until("voice there", 6000) { find("ভয়েস শুনুন") != null }; Thread.sleep(500); shot("38-voice"); tap("ভয়েস শুনুন"); Thread.sleep(700); shot("39-plays")
            tap("পাঠাও"); until("sent", 15000) { saw("পাঠানো হয়েছে") }; shot("40-sent"); say("said ${Web.said.map { it.optString("body") + " " + it.optString("file_path").takeLast(14) + " " + it.optLong("file_size") }}")
            assertEquals(2, Web.said.size); assertTrue(Web.said[0].getString("body").startsWith("📖 তালিমুল কোরআন কায়দা, পৃষ্ঠা ৯")); assertTrue(Web.said[0].getString("file_path").endsWith("-boi.jpg")); assertTrue(Web.said[1].getString("file_path").endsWith("-boi-voice.m4a")); assertTrue(Web.voice.size > 5000)
            tap("পড়ায় ফিরে যাও"); ui { page = "chat" }; until("chat", 15000) { find("ভয়েস শুনুন") != null }; Thread.sleep(1500); shot("41-chat"); tap("ভয়েস শুনুন"); until("plays", 8000) { find("থামান") != null }; shot("42-chat-plays")
            tap("ভয়েস"); Thread.sleep(2500); shot("43-chat-records"); tap("পাঠান"); until("third", 8000) { Web.said.size == 3 }; assertTrue(Web.said[2].getString("file_path").endsWith("-voice.m4a")); Thread.sleep(1500); shot("44-chat-sent")
        }
        val r = MediaMetadataRetriever().apply { val f = File(ctx.cacheDir, "v.m4a"); f.writeBytes(Web.voice); setDataSource(f.path) }; say("voice ${Web.voice.size / 1024} KB, ${r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)} ms")
    }

    /** The teacher opens a book in class: it begins where the last class stopped, grows under two fingers, and the student gets the part around the finger. */
    @Test fun bookInClass() {
        login(); windows(); web(); FaceLight.most = 5000.0; val room = Room(); File(ctx.cacheDir, "books").deleteRecursively()
        fun open(uid: String, pic: String): Pair<CallManager, Cam> = ui { val m = CallManager(ctx, "00000000-0000-4000-8000-000000000001", "t", "s", withCamera = false, me = uid) { _, meta, _, l -> Wire(room, uid, meta!!, l) }; m.start(); val p = Cam(m, factory(m), "cam-$uid", pic, true); m.localVideo.value = p.track; m.camOn.value = true; m to p }
        val (t, tc) = open("a", "a.jpg"); val (s, sc) = open("z", "b.jpg"); CallManager.current = t; ui { t.callStatus.value = "active"; s.callStatus.value = "active" }
        val seeP = Eye(); val seeF = Eye(); val hung = HashMap<Eye, VideoTrack>(); fun hang(e: Eye, v: VideoTrack?) { if (v != null && hung[e] !== v) { hung[e] = v; try { v.addSink(e) } catch (_: Exception) {} } }
        val h = android.os.Handler(android.os.Looper.getMainLooper()); val hook = object : Runnable { override fun run() { hang(seeP, s.peers["a"]?.video?.value); hang(seeF, s.peers["a"]?.face?.value); h.postDelayed(this, 100) } }; h.post(hook)
        var who by mutableStateOf(t)
        ActivityScenario.launch(ComponentActivity::class.java).use { a ->
            a.onActivity { it.setContent { AppTheme { key(who) { CallScreen(who, if (who === t) "আব্দুল্লাহ (নমুনা)" else "উস্তাদ (নমুনা)", {}, {}) } } } }
            say("met in ${until("meet", 40000) { seeP.n > 5 }} ms"); tap("বই"); until("shelf", 15000) { find("খুলুন") != null }; Thread.sleep(1500); shot("51-shelf"); assertTrue(saw("পৃষ্ঠা ৭")); tap("খুলুন")
            until("page 7", 25000) { t.book.value?.page == 7 }; Thread.sleep(4000); shot("52-book"); assertTrue(saw("প্রথম পৃষ্ঠা"))
            until("student has it", 10000) { s.peers["a"]?.book?.value?.page == 7 }; Thread.sleep(2500); save(seeP.take(), "53-student-page", 480); say("page ${seeP.w}x${seeP.h}, small face ${seeF.w}x${seeF.h} seen ${seeF.n}, bright ${if (seeF.n > 0) lum(seeF.take()).toInt() else -1}, camera ${lum(tc.pic).toInt()}")
            pinch(.5f); say("k ${t.book.value!!.view}"); assertTrue(t.book.value!!.view.k > 1.5f); Thread.sleep(1500); shot("54-larger")
            touch((0..12).map { listOf((.35f + .02f * it) to (.45f + .012f * it)) }); Thread.sleep(2500); save(seeP.take(), "55-student-larger", 480); shot("56-pointed"); tap("পরের পৃষ্ঠা".let { if (find(it) != null) it else "পরের" }); until("8", 6000) { t.book.value?.page == 8 }
            until("kept", 8000) { kept("class").lastOrNull()?.optInt("page") == 8 }; assertEquals("00000000-0000-4000-8000-000000000001", kept("class").last().getString("call"))
            ui { who = s }; Thread.sleep(3500); shot("57-student-screen"); ui { who = t }; Thread.sleep(1500); tap("পরের পৃষ্ঠা".let { if (find(it) != null) it else "পরের" }); until("9", 6000) { t.book.value?.page == 9 }; tap("বই বন্ধ"); until("kept at once", 1200) { kept("class").lastOrNull()?.optInt("page") == 9 }
            say("caps: ${field<Map<String, Int>>(t, "caps")}")
        }
        tc.run = false; sc.run = false; Thread.sleep(200); ui { h.removeCallbacks(hook); t.leave(); s.leave() }; Thread.sleep(400); say("done")
    }

    /** A busy phone: the light gives way, and is back by itself once the phone is at ease. */
    @Test fun lightBack() {
        login(); val room = Room(); FaceLight.most = 5000.0
        val m = ui { CallManager(ctx, "00000000-0000-4000-8000-000000000001", "t", "s", withCamera = false, me = "a") { _, meta, _, l -> Wire(room, "a", meta!!, l) }.also { it.start() } }
        val cam = ui { Cam(m, factory(m), "cam", "a.jpg", true) }; val e = Eye(); ui { cam.track.addSink(e) }; until("lit", 20000) { cam.light.done > 20 }; Thread.sleep(2500); val lit = lum(e.take()).toInt()
        FaceLight.most = 0.01; until("lighter", 15000) { cam.light.lite }; until("rests", 15000) { cam.light.resting }; val was = lum(e.take()).toInt(); FaceLight.most = 5000.0; assertFalse(cam.light.gone)
        val ms = until("back", 20000) { !cam.light.resting }; Thread.sleep(3500); val back = lum(e.take()).toInt(); save(e.take(), "61-lite", 480); val full = until("full again", 40000) { !cam.light.lite }; Thread.sleep(2500); save(e.take(), "62-full", 480)
        say("bright: lit $lit, plain $was, back $back after $ms ms, full kind after $full ms more"); assertTrue(lit > was * 1.2 && back > was * 1.2); cam.close(); ui { m.leave() }
    }

    @Test fun rules() {
        val p = Zoom.at(PageView(), 2f, .25f, .25f, 400f, 600f, 400f, 566f); assertEquals(2f, p.k, .001f); assertEquals(.375f, p.cx, .01f)
        assertEquals(1f, Zoom.step(1f, false), .001f); assertEquals(1.25f, Zoom.step(1f, true), .001f); assertEquals(4f, Zoom.step(4f, true), .001f); assertEquals(1.5f, Zoom.step(1.6f, false), .001f)
        val f = Zoom.follow(PageView(3f, .5f, .5f), null, .9f to .9f); assertTrue(.9f - f.cx <= 1f / 6 + .001f && f.cx <= 1 - 1f / 6 + .001f); assertEquals(1f, Zoom.hold(PageView(.2f, 0f, 0f), 10f, 10f, 5f, 9f).k, .001f)
        assertEquals(270_000, nextCap(600_000, .3, 600_000)); assertEquals(120_000, nextCap(130_000, .5, 600_000)); assertEquals(337_500, nextCap(270_000, .0, 600_000)); assertEquals(270_000, nextCap(270_000, .05, 600_000))
        fun m(path: String, days: Int, mime: String? = null) = ChatMsg(1, "t", "s", "u", null, "t/s/0000-$path", path, mime, 1, System.currentTimeMillis() - days * 86_400_000L)
        assertTrue(Voice.isGone(m("voice.m4a", 31)) && Voice.isGone(m("boi.jpg", 31)) && !Voice.isGone(m("photo.jpg", 400)) && !Voice.isGone(m("boi-voice.webm", 29))); assertTrue(Voice.isVoice(m("boi-voice.webm", 1)) && !Voice.isVoice(m("boi.jpg", 1, "image/jpeg"))); assertTrue(Voice.asked(listOf(m("boi.jpg", 0))) && !Voice.asked(listOf(m("boi.jpg", 2)))); say("rules ok")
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
