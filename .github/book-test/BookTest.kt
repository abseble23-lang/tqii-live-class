package com.tqii.liveclass

import android.content.Context
import android.graphics.*
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.webrtc.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

@RunWith(AndroidJUnit4::class)
class BookTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext.applicationContext
    private fun say(s: String) { Log.i("BookTest", s) }
    private fun sh(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(c)).bufferedReader().readText()
    private fun <T> ui(run: () -> T): T { var r: T? = null; ins.runOnMainSync { r = run() }; @Suppress("UNCHECKED_CAST") return r as T }
    private fun until(what: String, ms: Long, ok: () -> Boolean): Long { val t = System.currentTimeMillis(); while (!ok()) { if (System.currentTimeMillis() - t > ms) { shot("fail"); throw AssertionError("not in $ms ms: $what") }; Thread.sleep(80) }; return System.currentTimeMillis() - t }
    private fun save(b: Bitmap, n: String, w: Int = 540) { File(ctx.filesDir, "shots").mkdirs(); File(ctx.filesDir, "shots/$n.jpg").outputStream().use { Bitmap.createScaledBitmap(b, w, b.height * w / b.width, true).compress(Bitmap.CompressFormat.JPEG, 80, it) } }
    private fun shot(n: String) { ins.uiAutomation.takeScreenshot()?.let { save(it.copy(Bitmap.Config.ARGB_8888, false), n) } }
    private fun nodes(): List<AccessibilityNodeInfo> { ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo; val l = mutableListOf<AccessibilityNodeInfo>(); fun all(n: AccessibilityNodeInfo?) { if (n == null) return; l += n; for (i in 0 until n.childCount) all(n.getChild(i)) }; ins.uiAutomation.windows.forEach { all(it.root) }; return l }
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
    private class Paint2(f: PeerConnectionFactory, id: String, val y: Int) { val src: VideoSource = f.createVideoSource(false); val track: VideoTrack = f.createVideoTrack(id, src); @Volatile var run = true
        init { Thread { src.capturerObserver.onCapturerStarted(true); while (run) { val b = JavaI420Buffer.allocate(320, 240); for (i in 0 until b.dataY.capacity()) b.dataY.put(i, y.toByte()); for (i in 0 until b.dataU.capacity()) { b.dataU.put(i, -128); b.dataV.put(i, -128) }; val fr = VideoFrame(b, 0, System.nanoTime()); src.capturerObserver.onFrameCaptured(fr); fr.release(); Thread.sleep(66) } }.start() } }
    /** Keeps the newest picture that came from the other side. */
    private class Eye : VideoSink { @Volatile var w = 0; @Volatile var h = 0; @Volatile var n = 0; @Volatile var want = false; @Volatile var got: Bitmap? = null
        override fun onFrame(f: VideoFrame) { w = f.rotatedWidth; h = f.rotatedHeight; n++; if (!want) return; want = false
            val b = f.buffer.toI420()!!; val W = b.width; val H = b.height; val px = IntArray(W * H)
            for (y in 0 until H) for (x in 0 until W) { val Y = (b.dataY.get(y * b.strideY + x).toInt() and 255) - 16; val U = (b.dataU.get(y / 2 * b.strideU + x / 2).toInt() and 255) - 128; val V = (b.dataV.get(y / 2 * b.strideV + x / 2).toInt() and 255) - 128
                fun c(v: Double): Int { return v.toInt().coerceIn(0, 255) }
                px[y * W + x] = Color.rgb(c(1.164 * Y + 1.596 * V), c(1.164 * Y - 0.392 * U - 0.813 * V), c(1.164 * Y + 2.017 * U)) }
            b.release(); got = Bitmap.createBitmap(px, W, H, Bitmap.Config.ARGB_8888) }
        fun take(): Bitmap { got = null; want = true; val t = System.currentTimeMillis(); while (got == null && System.currentTimeMillis() - t < 8000) Thread.sleep(50); return got!! } }
    private fun red(b: Bitmap): Int { var n = 0; for (y in 0 until b.height step 2) for (x in 0 until b.width step 2) { val c = b.getPixel(x, y); if (Color.red(c) > 170 && Color.green(c) < 90 && Color.blue(c) < 100) n++ }; return n }
    private fun factory(m: CallManager) = CallManager::class.java.getDeclaredField("factory").let { it.isAccessible = true; it.get(m) as PeerConnectionFactory }
    private fun login() { ctx.getSharedPreferences("session_web", Context.MODE_PRIVATE).edit().putString("at", "x").putString("rt", "y").putLong("exp", System.currentTimeMillis() + 86_400_000).putString("uid", "u1").commit(); Api.init(ctx); Site.init(ctx) }

    @Test fun inClass() {
        ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        login(); val room = Room()
        fun open(uid: String, y: Int): Pair<CallManager, Paint2> = ui { val m = CallManager(ctx, "00000000-0000-4000-8000-000000000001", "t", "s", office = true, withCamera = false, me = uid) { _, meta, _, l -> Wire(room, uid, meta!!, l) }; runCatching { CallManager::class.java.getDeclaredField("myName").let { it.isAccessible = true; it.set(m, if (uid == "a") "উস্তাদ (নমুনা)" else "আব্দুল্লাহ (নমুনা)") } }; m.start(); val p = Paint2(factory(m), "cam-$uid", y); m.localVideo.value = p.track; m.camOn.value = true; m to p }
        val (t, tp) = open("a", 90); val (s, sp) = open("z", 150)
        CallManager.current = t; ui { t.callStatus.value = "active"; s.callStatus.value = "active" }
        val seeT = Eye(); val seeS = Eye(); val hung = HashMap<Eye, VideoTrack>()
        fun hang(e: Eye, v: VideoTrack?) { if (v != null && hung[e] !== v) { hung[e] = v; try { v.addSink(e) } catch (_: Exception) {} } }
        val h = android.os.Handler(android.os.Looper.getMainLooper()); val hook = object : Runnable { override fun run() { hang(seeS, t.peers["z"]?.video?.value); hang(seeT, s.peers["a"]?.video?.value); h.postDelayed(this, 50) } }; ui { hook.run() }
        var who by mutableStateOf(t)
        ActivityScenario.launch(ComponentActivity::class.java).use { a ->
            a.onActivity { it.setContent { AppTheme { key(who) { CallScreen(who, if (who === t) "আব্দুল্লাহ (নমুনা)" else "উস্তাদ (নমুনা)", {}, {}) } } } }
            say("met in ${until("meet", 30000) { seeS.n > 5 && seeT.n > 5 }} ms"); Thread.sleep(1500); shot("1-class")
            tap("বই"); until("list", 15000) { find("তালিমুল কোরআন কায়দা") != null }; Thread.sleep(2500); shot("2-list")
            tap("তালিমুল কোরআন কায়দা"); say("book open after ${until("open", 25000) { t.book.value != null }} ms")
            say("student sees page after ${until("page", 15000) { seeT.h > seeT.w && s.peers["a"]?.book?.value?.page == 1 }} ms, ${seeT.w}x${seeT.h}")
            tap("পরের"); tap("পরের"); until("page 3", 5000) { s.peers["a"]?.book?.value?.page == 3 }; Thread.sleep(2500)
            val clean = red(seeT.take()); tap("কলম"); val dm = ctx.resources.displayMetrics
            for (i in 0..2) sh("input swipe ${dm.widthPixels * 3 / 10} ${dm.heightPixels * (45 + i * 5) / 100} ${dm.widthPixels * 7 / 10} ${dm.heightPixels * (45 + i * 5) / 100} 400"); Thread.sleep(3000)
            shot("3-teacher"); sh("settings put system accelerometer_rotation 0"); sh("settings put system user_rotation 1"); Thread.sleep(2500); shot("3b-wide"); sh("settings put system user_rotation 0"); Thread.sleep(2500); val marked = seeT.take(); save(marked, "4-student-gets", 700); say("red before $clean, after ${red(marked)}"); assertTrue(red(marked) > clean + 300)
            tap("দাগ মুছুন"); Thread.sleep(2500); val wiped = red(seeT.take()); say("red after wiping $wiped"); assertTrue(wiped < clean + 150)
            tap("কলম"); val before = seeT.n; Thread.sleep(3000); say("still page: ${seeT.n - before} pictures in 3 s"); assertTrue(seeT.n - before >= 4)
            sh("input keyevent 4"); Thread.sleep(700); tap("না")
            // the student's own phone, and the student opens the same page
            ui { who = s; CallManager.current = s }; Thread.sleep(2500); shot("5-student")
            sh("settings put system accelerometer_rotation 0"); sh("settings put system user_rotation 1"); Thread.sleep(2500); shot("5b-wide"); sh("settings put system user_rotation 0"); Thread.sleep(2500)
            tap("বই"); until("now", 15000) { nodes().any { it.text?.contains("এখন পৃষ্ঠা ৩") == true } }; Thread.sleep(800); shot("6-student-list")
            tap("খুলুন"); say("student shows after ${until("student book", 20000) { s.book.value != null }} ms on page ${s.book.value?.page}"); assertEquals(3, s.book.value?.page)
            until("teacher's closes", 5000) { t.book.value == null && !t.sharing.value }; until("teacher sees", 15000) { seeS.h > seeS.w }; Thread.sleep(1200); shot("7-student-shows")
            tap("বই বন্ধ"); until("back to faces", 10000) { seeS.w > seeS.h && t.peers["z"]?.sharing?.value == false }; Thread.sleep(1000); shot("8-after")
            assertEquals(3, Books.last(ctx, "s")?.page); say("place kept")
            // open and close many times
            for (i in 1..12) { ui { kotlinx.coroutines.MainScope().let { sc -> sc.launch { s.openBook(Book("tqii-qaida", "x", "", "tqiiqaida"), i % 5 + 1) } } }; until("again $i", 15000) { s.book.value != null }; Thread.sleep(250); ui { s.stopShare() }; Thread.sleep(120) }
            say("12 times open and close: ok"); until("faces after", 10000) { seeS.w > seeS.h }
        }
        ui { h.removeCallbacks(hook) }; tp.run = false; sp.run = false; Thread.sleep(200); ui { s.leave() }; Thread.sleep(400); ui { t.leave() }; Thread.sleep(500); say("done")
    }

    /** Every book of the store on this phone. */
    @Test fun allBooks() = runBlocking {
        login(); val list = Books.list(); assertEquals(8, list.size)
        val sheet = Bitmap.createBitmap(4 * 300, 2 * 430, Bitmap.Config.ARGB_8888); val c = Canvas(sheet)
        list.forEachIndexed { i, b ->
            var t = System.currentTimeMillis(); val f = Books.file(ctx, b, "00000000-0000-4000-8000-000000000001") {}; val load = System.currentTimeMillis() - t
            t = System.currentTimeMillis(); val o = BookBoard.open(b, f, 1, null); val first = System.currentTimeMillis() - t
            var slow = 0L; for (n in 2..minOf(o.pages, 8)) { t = System.currentTimeMillis(); o.go(n); slow = maxOf(slow, System.currentTimeMillis() - t) }
            o.go(minOf(5, o.pages)); o.paint(c, (i % 4) * 300f, (i / 4) * 430f, 295f, 417f)
            say("${b.key}: ${o.pages} pages, ${o.shown!!.width}x${o.shown!!.height}, load $load ms, first page $first ms, slowest turn $slow ms"); o.close()
        }
        save(sheet, "9-books", 1200); assertTrue(File(ctx.cacheDir, "books").listFiles()!!.size <= 4)
    }
}
