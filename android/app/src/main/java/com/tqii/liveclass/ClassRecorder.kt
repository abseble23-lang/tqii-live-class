package com.tqii.liveclass

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.media.*
import android.net.Uri
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.*
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.core.content.res.ResourcesCompat
import org.webrtc.*
import org.webrtc.AudioTrack
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** One picture in the recording. [big]: a shared screen or a book, [page]: it is a book. */
data class RecTile(val key: String, val name: String, val track: VideoTrack?, val shown: Boolean, val big: Boolean = false, val page: Boolean = false)

/**
 * Records a class as one clean video (1280×720): TQII header, everyone side by side, or the shared screen or book with
 * everyone next to it, and all voices together; the same picture as the recording on the website. It is put together on
 * this phone and lies in the gallery afterwards; nothing is sent anywhere. The call itself never waits for it.
 */
class ClassRecorder(private val ctx: Context, private val shared: EglBase.Context, private val title: String, private val gentle: Int = 0, private val onEnd: (saved: Boolean, full: Boolean) -> Unit) {
    companion object {
        private const val FPS = 24; private const val RATE = 48000; private const val PIECE = 1024
        private const val HEAD = 64f; private const val PAD = 18f; private const val GAP = 14f
        fun room(): Long = try { StatFs(Environment.getExternalStorageDirectory().path).availableBytes } catch (_: Exception) { Long.MAX_VALUE }

        /** Where everyone stands, in a picture of 1280×720. */
        fun places(tiles: List<RecTile>): List<RectF> {
            val W = 1280f; val H = 720f; val top = HEAD + 6; val bottom = H - PAD; val n = maxOf(1, tiles.size)
            val big = tiles.firstOrNull { it.big }
            if (big != null) {
                val rest = tiles.filter { it !== big }; val k = maxOf(1, rest.size); val out = HashMap<RecTile, RectF>()
                if (big.page) {
                    val cw = 266f; out[big] = RectF(PAD, top, W - PAD - cw - GAP, bottom)
                    val th = minOf(cw * 10 / 16, (bottom - top - (k - 1) * GAP) / k)
                    rest.forEachIndexed { i, t -> val y = top + i * (th + GAP); out[t] = RectF(W - PAD - cw, y, W - PAD, y + th) }
                } else {
                    val row = 134f; val bh = bottom - top - (if (rest.isEmpty()) 0f else row + GAP); val bw = minOf(W - 2 * PAD, bh * 16 / 9)
                    out[big] = RectF((W - bw) / 2, top, (W + bw) / 2, top + bh)
                    val tw = row * 16 / 10; val all = rest.size * tw + (rest.size - 1) * GAP
                    rest.forEachIndexed { i, t -> val x = (W - all) / 2 + i * (tw + GAP); out[t] = RectF(x, bottom - row, x + tw, bottom) }
                }
                return tiles.map { out[it]!! }
            }
            val cols = if (n == 4) 2 else n; val rows = if (n == 4) 2 else 1
            val tw = (W - 2 * PAD - (cols - 1) * GAP) / cols; val th = minOf((bottom - top - (rows - 1) * GAP) / rows, tw * 3 / 4 + 134)
            val y0 = top + (bottom - top - rows * th - (rows - 1) * GAP) / 2
            return tiles.indices.map { i -> val x = PAD + (i % cols) * (tw + GAP); val y = y0 + (i / cols) * (th + GAP); RectF(x, y, x + tw, y + th) }
        }
    }

    /** One voice, waiting to be mixed. A little is kept back, so that a late piece leaves no hole. */
    class Voice {
        private val ring = ShortArray(RATE); private var w = 0L; private var r = 0L; private var runs = false; private var rest = 0.0
        @Synchronized fun push(x: ShortArray, n: Int, rate: Int) {
            if (rate == RATE) { for (i in 0 until n) ring[((w + i) % ring.size).toInt()] = x[i]; w += n } else {
                val step = rate.toDouble() / RATE; var p = rest
                while (p < n) { val i = p.toInt(); val f = p - i; val b = if (i + 1 < n) x[i + 1] else x[i]; ring[(w % ring.size).toInt()] = (x[i] * (1 - f) + b * f).toInt().toShort(); w++; p += step }
                rest = p - n
            }
            if (w - r > RATE * 3 / 10) r = w - RATE / 10 // two clocks never run alike: what piles up is let go
        }
        @Synchronized fun pull(into: IntArray) {
            if (!runs) { if (w - r < RATE * 6 / 100) return; runs = true }
            val n = minOf(into.size.toLong(), w - r).toInt()
            for (i in 0 until n) into[i] += ring[((r + i) % ring.size).toInt()].toInt()
            r += n; if (n < into.size) runs = false
        }
    }

    private inner class Feed(val track: VideoTrack) : VideoSink {
        val wait = AtomicReference<VideoFrame?>(null); var fb: GlTextureFrameBuffer? = null; var tw = 0; var th = 0; var fit = false; var got = false; var pw = 0; var ph = 0
        @Volatile var shut = false
        // a frame of the camera or the decoder must go back at once, or their picture stops: it is copied on the recorder's thread
        override fun onFrame(f: VideoFrame) { if (shut) return; f.retain(); wait.getAndSet(f)?.release() ?: h.post { copy() } }
        fun copy() {
            val f = wait.getAndSet(null) ?: return
            val from = System.nanoTime()
            try {
                if (dead || shut || tw == 0) return
                val fw = f.rotatedWidth.toFloat(); val fh = f.rotatedHeight.toFloat(); val m = Matrix()
                if (fit) { val s = minOf(tw / fw, th / fh); pw = maxOf(2, (fw * s).toInt()); ph = maxOf(2, (fh * s).toInt()) } else {
                    pw = tw; ph = th; val a = fw / fh; val l = tw.toFloat() / th
                    m.preTranslate(.5f, .5f); if (a > l) m.preScale(l / a, 1f) else m.preScale(1f, a / l); m.preTranslate(-.5f, -.5f)
                }
                val b = fb ?: GlTextureFrameBuffer(GLES20.GL_RGBA).also { fb = it }
                b.setSize(pw, ph)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, b.frameBufferId); GLES20.glDisable(GLES20.GL_BLEND)
                if (!got) step("first picture ${f.buffer.javaClass.simpleName} ${f.rotatedWidth}x${f.rotatedHeight}")
                frames!!.drawFrame(f, drawer!!, m, 0, 0, pw, ph)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0); got = true
                note(1, from)
            } catch (e: Throwable) { Log.w("Recorder", "copy", e) } finally { f.release() }
        }
        fun close() { shut = true; wait.getAndSet(null)?.release(); fb?.release(); fb = null }
    }

    private val thread = HandlerThread("recorder").apply { start() }
    private val h = Handler(thread.looper); private val main = Handler(Looper.getMainLooper())
    private var egl: EglBase? = null; private var drawer: GlRectDrawer? = null; private var frames: VideoFrameDrawer? = null
    private var video: MediaCodec? = null; private var audio: MediaCodec? = null; private var surface: Surface? = null
    private var muxer: MediaMuxer? = null; private var vt = -1; private var at = -1; private var muxing = false
    private class Kept(val video: Boolean, val data: ByteBuffer, val info: MediaCodec.BufferInfo)
    private val early = ArrayList<Kept>()
    private val gate = Any() // the file takes pictures and sound from two threads
    private var speaker: Thread? = null
    /** average milliseconds of a picture: writing the frame around it, copying the cameras, putting it together, handing it over */
    val took = DoubleArray(4)
    private fun note(i: Int, from: Long) { val ms = (System.nanoTime() - from) / 1e6; took[i] = if (took[i] == 0.0) ms else took[i] * .95 + ms * .05 }
    private var uri: Uri? = null; private var fd: ParcelFileDescriptor? = null; private var file: File? = null
    private var W = 1280; private var H = 720; private var t0 = 0L; private var written = 0L; private var drawn = 0L
    @Volatile private var dead = false
    @Volatile private var over = false
    // touched on the main thread only
    private val feeds = LinkedHashMap<VideoTrack, Feed>(); private var said: List<RecTile> = emptyList()
    // touched on the recorder's thread only
    private var tiles: List<RecTile> = emptyList(); private var spots: List<RectF> = emptyList(); private var shownFeeds: Map<RecTile, Feed> = emptyMap()
    private var cover = 0; private var coverAt = -1L; private var coverBmp: Bitmap? = null; private var stale = true
    val mine = Voice(); private val others = java.util.concurrent.ConcurrentHashMap<Any, Voice>()
    private val sinks = HashMap<AudioTrack, AudioTrackSink>()

    fun start() { h.post { try { open(); h.post(tick) } catch (e: Throwable) { Log.w("Recorder", "start", e); Diag.log("recorder start: ${e.message}"); fail() } } }

    private fun step(s: String) = Fall.step(ctx, s)
    private fun open() {
        step("file, carefully $gentle")
        val name = "TQII-class-" + SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.US).format(Date()) + ".mp4"
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply { put(MediaStore.Video.Media.DISPLAY_NAME, name); put(MediaStore.Video.Media.MIME_TYPE, "video/mp4"); put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/TQII"); put(MediaStore.Video.Media.IS_PENDING, 1) }
            uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v) ?: throw IllegalStateException("no place")
            fd = ctx.contentResolver.openFileDescriptor(uri!!, "rw") ?: throw IllegalStateException("no file")
            muxer = MediaMuxer(fd!!.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } else {
            @Suppress("DEPRECATION") val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "TQII").apply { mkdirs() }
            file = File(dir, name); muxer = MediaMuxer(file!!.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }
        step("picture encoder")
        for ((w, hh) in if (gentle > 0) listOf(960 to 540) else listOf(1280 to 720, 960 to 540)) try {
            val c = (if (gentle > 0) try { MediaCodec.createByCodecName("c2.android.avc.encoder") } catch (_: Exception) { null } else null) ?: MediaCodec.createEncoderByType("video/avc")
            try {
                c.configure(MediaFormat.createVideoFormat("video/avc", w, hh).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface); setInteger(MediaFormat.KEY_BIT_RATE, if (w == 1280) 2_200_000 else 1_400_000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, FPS); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                surface = c.createInputSurface(); c.start(); video = c; W = w; H = hh; break
            } catch (e: Exception) { c.release(); if (w == 960) throw e }
        } catch (e: Exception) { if (w == 960) throw e }
        step("sound encoder")
        audio = MediaCodec.createEncoderByType("audio/mp4a-latm").apply {
            configure(MediaFormat.createAudioFormat("audio/mp4a-latm", RATE, 1).apply { setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); setInteger(MediaFormat.KEY_BIT_RATE, 96_000); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, PIECE * 2) }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
        step("drawing")
        egl = EglBase.create(shared, EglBase.CONFIG_RECORDABLE).apply { createSurface(surface); makeCurrent() }
        drawer = GlRectDrawer(); frames = VideoFrameDrawer()
        coverBmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        cover = GlUtil.generateTexture(GLES20.GL_TEXTURE_2D)
        t0 = System.nanoTime()
        // the sound has a thread of its own: however long a picture takes, no word is lost
        speaker = Thread({ sounds() }, "recorder-sound").apply { start() }
        step("running")
        Diag.log("recording ${W}x$H${if (gentle > 0) " carefully $gentle" else ""}")
    }

    // ---------------- who is in the picture (main thread) ----------------
    fun show(all: List<RecTile>) {
        val list = if (gentle > 1) all.map { it.copy(track = null, shown = false) } else all
        if (dead || list == said) return
        said = list
        val want = list.filter { it.shown }.mapNotNull { it.track }.toSet()
        feeds.keys.filter { it !in want }.forEach { drop(it) }
        want.forEach { t -> if (t !in feeds) { val f = Feed(t); try { step("camera"); t.addSink(f); feeds[t] = f } catch (e: Exception) { Log.w("Recorder", "sink", e) } } }
        val of = list.filter { it.shown && it.track != null }.mapNotNull { t -> feeds[t.track]?.let { t to it } }.toMap()
        h.post {
            tiles = list; spots = places(list); shownFeeds = of; stale = true
            val s = H / 720f
            list.forEachIndexed { i, t -> of[t]?.let { f -> f.tw = (spots[i].width() * s).toInt(); f.th = (spots[i].height() * s).toInt(); f.fit = t.big } }
        }
    }
    private fun drop(t: VideoTrack) { feeds.remove(t)?.let { f -> f.shut = true; try { t.removeSink(f) } catch (_: Exception) {}; h.post { f.close() } } }

    /** This picture or voice is about to end. */
    fun forget(t: MediaStreamTrack?) {
        when (t) {
            is VideoTrack -> { drop(t); said = said.map { if (it.track === t) it.copy(track = null, shown = false) else it } }
            is AudioTrack -> { sinks.remove(t)?.let { try { t.removeSink(it) } catch (_: Exception) {} }; others.remove(t) }
        }
    }
    fun hear(t: AudioTrack) {
        if (dead || t in sinks) return
        val v = Voice(); others[t] = v
        val s = object : AudioTrackSink {
            var a = ShortArray(0); var odd = false
            override fun onData(b: ByteBuffer, bits: Int, rate: Int, channels: Int, n: Int, at: Long) {
                if (bits != 16 || dead) return
                try {
                if (a.size < n) a = ShortArray(n)
                val x = b.duplicate().order(ByteOrder.nativeOrder()); x.rewind(); val q = x.asShortBuffer()
                for (i in 0 until n) { var m = 0; for (c in 0 until channels) m += q.get(i * channels + c); a[i] = (m / channels).toShort() }
                v.push(a, n, rate)
                } catch (e: Throwable) { if (!odd) { odd = true; Log.w("Recorder", "voice", e); Diag.log("recorder voice: ${e.javaClass.simpleName}") } }
            }
        }
        try { step("voice"); t.addSink(s); sinks[t] = s } catch (e: Exception) { Log.w("Recorder", "voice", e); others.remove(t) }
    }

    // ---------------- the recorder's own thread ----------------
    private var stepped = 0L
    private val tick = object : Runnable {
        override fun run() {
            if (dead || over) return
            try {
                val now = System.nanoTime() - t0
                if (drawn == 0L) step("first film picture"); picture(now); drain(video, true, false)
                if (drawn / (FPS * 5) != stepped) { stepped = drawn / (FPS * 5); step("${stepped * 5} s") }
                if (drawn % (FPS * 5) == 0L && room() < 120_000_000) { Diag.log("recorder: phone full"); finish(full = true); return }
            } catch (e: Throwable) { Log.w("Recorder", "tick", e); Diag.log("recorder: ${e.message}"); finish(); return }
            val next = drawn * 1_000_000_000L / FPS - (System.nanoTime() - t0)
            h.postDelayed(this, maxOf(2L, next / 1_000_000))
        }
    }

    private val sum = IntArray(PIECE); private val pcm = ByteBuffer.allocateDirect(PIECE * 2).order(ByteOrder.LITTLE_ENDIAN)
    private fun sounds() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
        try {
            while (!over) { sound(System.nanoTime() - t0); drain(audio, false, false); Thread.sleep(10) }
            sound(System.nanoTime() - t0)
            audio?.let { a -> val i = a.dequeueInputBuffer(500_000); if (i >= 0) a.queueInputBuffer(i, 0, 0, written * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM) }
            drain(audio, false, true)
        } catch (e: Throwable) { Log.w("Recorder", "sound", e); Diag.log("recorder sound: ${e.message}") }
    }
    private fun sound(now: Long) {
        val a = audio ?: return
        while ((written + PIECE) * 1_000_000_000L / RATE <= now) {
            val i = a.dequeueInputBuffer(0); if (i < 0) { drain(a, false, false); if (over) return; Thread.sleep(2); continue }
            sum.fill(0); mine.pull(sum); others.values.forEach { it.pull(sum) }
            pcm.clear(); for (v in sum) pcm.putShort(v.coerceIn(-32768, 32767).toShort()); pcm.flip()
            a.getInputBuffer(i)!!.apply { clear(); put(pcm) }
            a.queueInputBuffer(i, 0, PIECE * 2, written * 1_000_000 / RATE, 0); written += PIECE
        }
    }

    private val flat = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f); private val turned = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)
    private fun picture(now: Long) {
        val d = drawer ?: return; val s = H / 720f
        if (stale || now / 1_000_000_000 != coverAt) { coverAt = now / 1_000_000_000; stale = false; val from = System.nanoTime(); paint(); note(0, from) }
        val from = System.nanoTime()
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0); GLES20.glDisable(GLES20.GL_BLEND); GLES20.glViewport(0, 0, W, H); GLES20.glClearColor(.05f, .1f, .24f, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        tiles.forEachIndexed { i, t ->
            val f = shownFeeds[t] ?: return@forEachIndexed; val b = f.fb ?: return@forEachIndexed; if (!f.got) return@forEachIndexed
            val r = spots[i]; val x = (r.left * s).toInt(); val y = H - (r.top * s).toInt() - f.th
            if (f.fit) { GLES20.glEnable(GLES20.GL_SCISSOR_TEST); GLES20.glScissor(x, y, f.tw, f.th); if (t.page) GLES20.glClearColor(1f, 1f, 1f, 1f) else GLES20.glClearColor(0f, 0f, 0f, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT); GLES20.glDisable(GLES20.GL_SCISSOR_TEST) }
            d.drawRgb(b.textureId, flat, f.pw, f.ph, x + (f.tw - f.pw) / 2, y + (f.th - f.ph) / 2, f.pw, f.ph)
        }
        // everything that is no video lies over it, with holes for the pictures
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        d.drawRgb(cover, turned, W, H, 0, 0, W, H); GLES20.glDisable(GLES20.GL_BLEND)
        note(2, from); val hand = System.nanoTime(); egl!!.swapBuffers(now); note(3, hand); drawn = maxOf(drawn + 1, now * FPS / 1_000_000_000L)
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bold by lazy { ResourcesCompat.getFont(ctx, R.font.anek_bold) }; private val plain by lazy { ResourcesCompat.getFont(ctx, R.font.noto_semibold) }
    private val logo by lazy { BitmapFactory.decodeResource(ctx.resources, R.drawable.logo) }
    private fun paint() {
        val bmp = coverBmp ?: return; val c = Canvas(bmp); bmp.eraseColor(0); c.scale(W / 1280f, H / 720f)
        p.reset(); p.isAntiAlias = true; p.isFilterBitmap = true
        p.shader = LinearGradient(0f, 0f, 1280f, 720f, intArrayOf(0xFF1E3A8A.toInt(), 0xFF0D1B3E.toInt(), 0xFF0B1430.toInt()), floatArrayOf(0f, .7f, 1f), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, 1280f, 720f, p); p.shader = null
        logo?.let { c.drawBitmap(it, null, RectF(PAD, 13f, PAD + 40, 53f), p) }
        p.color = Color.WHITE; p.typeface = bold; p.textSize = 27f; c.drawText("তালিমুল কোরআন লাইভ ক্লাস", PAD + 52, 42f, p)
        val meta = (if (title.isBlank()) "" else "$title   ") + "%02d:%02d".format(coverAt / 60, coverAt % 60)
        p.typeface = plain; p.textSize = 18f; val mw = minOf(p.measureText(meta), 420f); p.color = 0x24FFFFFF; c.drawRoundRect(RectF(1280 - PAD - mw - 28, 18f, 1280 - PAD, 50f), 16f, 16f, p)
        p.color = Color.WHITE; c.save(); c.clipRect(1280 - PAD - mw - 16, 0f, 1280 - PAD, HEAD); c.drawText(meta, 1280 - PAD - mw - 14, 40f, p); c.restore()
        tiles.forEachIndexed { i, t ->
            val r = spots[i]; val live = shownFeeds[t]?.got == true || (shownFeeds[t] != null && t.big)
            if (live) { p.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR); c.drawRoundRect(r, 17f, 17f, p); p.xfermode = null } else {
                if (shownFeeds[t] != null) stale = true // its first picture is on the way
                p.shader = LinearGradient(0f, r.top, 0f, r.bottom, 0xFF2C4377.toInt(), 0xFF16244A.toInt(), Shader.TileMode.CLAMP); c.drawRoundRect(r, 17f, 17f, p); p.shader = null
                p.color = 0xFFDBE7FF.toInt(); p.typeface = bold; p.textAlign = Paint.Align.CENTER; p.textSize = minOf(r.width(), r.height()) / 3.2f; c.drawText(t.name.trim().take(1), r.centerX(), r.centerY() + p.textSize * .34f, p); p.textAlign = Paint.Align.LEFT
            }
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = 0x33FFFFFF; c.drawRoundRect(r, 17f, 17f, p); p.style = Paint.Style.FILL
            if (!t.page) {
                p.typeface = plain; p.textSize = 16f; val nw = minOf(p.measureText(t.name), r.width() - 44); val b = RectF(r.left + 11, r.bottom - 40, r.left + 33 + nw, r.bottom - 11)
                p.color = 0x80000000.toInt(); c.drawRoundRect(b, 14f, 14f, p); p.color = Color.WHITE; c.save(); c.clipRect(b); c.drawText(t.name, b.left + 11, b.bottom - 9, p); c.restore()
            }
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, cover); GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    /** Hands what is ready to the file. With [end] it waits for the last piece. */
    private fun drain(codec: MediaCodec?, isVideo: Boolean, end: Boolean) {
        val c = codec ?: return; val info = MediaCodec.BufferInfo(); val until = SystemClock.elapsedRealtime() + 2500
        while (true) {
            val i = c.dequeueOutputBuffer(info, if (end) 20_000 else 0)
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!end || SystemClock.elapsedRealtime() > until) break; continue }
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized(gate) {
                    val t = muxer!!.addTrack(c.outputFormat); if (isVideo) vt = t else at = t
                    if (vt >= 0 && at >= 0) { muxer!!.start(); muxing = true; early.sortedBy { it.info.presentationTimeUs }.forEach { k -> muxer!!.writeSampleData(if (k.video) vt else at, k.data, k.info) }; early.clear() }
                }
                continue
            }
            if (i < 0) continue
            val b = c.getOutputBuffer(i)
            if (b != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                b.position(info.offset); b.limit(info.offset + info.size)
                synchronized(gate) {
                    if (muxing) muxer!!.writeSampleData(if (isVideo) vt else at, b, info)
                    else early += Kept(isVideo, ByteBuffer.allocateDirect(info.size).also { it.put(b); it.flip() }, MediaCodec.BufferInfo().also { it.set(0, info.size, info.presentationTimeUs, info.flags) })
                }
            }
            c.releaseOutputBuffer(i, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
    }

    private fun fail() = finish(broken = true)
    private fun finish(full: Boolean = false, broken: Boolean = false) {
        if (over) return
        over = true; step("ending")
        val from = System.nanoTime()
        var ok = false
        if (!broken) try {
            video?.signalEndOfInputStream()
            drain(video, true, true); speaker?.join(3000)
            if (muxing) { muxer!!.stop(); ok = true }
        } catch (e: Throwable) { Log.w("Recorder", "finish", e); Diag.log("recorder finish: ${e.message}") }
        try { speaker?.join(1000) } catch (_: Throwable) {}
        dead = true
        fun quiet(run: () -> Unit) = try { run() } catch (_: Throwable) {}
        quiet { muxer?.release() }; quiet { video?.stop() }; quiet { video?.release() }; quiet { audio?.stop() }; quiet { audio?.release() }
        quiet { shownFeeds.values.forEach { it.close() }; if (cover != 0) GLES20.glDeleteTextures(1, intArrayOf(cover), 0); drawer?.release(); frames?.release() }
        quiet { egl?.release() }; quiet { surface?.release() }; quiet { fd?.close() }; coverBmp = null
        quiet {
            uri?.let { u -> if (ok) ctx.contentResolver.update(u, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null) else ctx.contentResolver.delete(u, null, null) }
            file?.let { f -> if (ok) MediaScannerConnection.scanFile(ctx, arrayOf(f.path), arrayOf("video/mp4"), null) else f.delete() }
        }
        Log.i("Recorder", "saved=$ok pictures $drawn sound $written tracks $vt $at muxing $muxing in ${(System.nanoTime() - from) / 1_000_000} ms")
        Diag.log("recording pictures $drawn, ms ${took.joinToString { "%.0f".format(it) }}")
        Diag.log("recording saved=$ok ${(System.nanoTime() - t0) / 1_000_000_000}s")
        main.post { feeds.keys.toList().forEach { t -> feeds.remove(t)?.let { f -> f.shut = true; try { t.removeSink(f) } catch (_: Exception) {} } }; sinks.keys.toList().forEach { forget(it) }; onEnd(ok, full) }
        Fall.step(ctx, null)
        thread.quitSafely()
    }

    /** Ends the recording. It needs nothing of the call any more; with [wait] it gets a moment to be done before the call closes. */
    fun stop(wait: Boolean = false) {
        feeds.keys.toList().forEach { t -> feeds[t]?.let { f -> f.shut = true; try { t.removeSink(f) } catch (_: Exception) {}; f.wait.getAndSet(null)?.release() } }; feeds.clear()
        sinks.keys.toList().forEach { forget(it) }
        val done = CountDownLatch(1)
        if (h.post { finish(); done.countDown() } && wait) done.await(1500, TimeUnit.MILLISECONDS)
    }
}
