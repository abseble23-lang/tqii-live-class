package com.tqii.liveclass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.Surface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import kotlin.math.roundToInt
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Add
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import org.webrtc.SurfaceTextureHelper
import java.io.File

data class Book(val key: String, val title: String, val cover: String, val v: String)
/** An open book and its page, as the two sides tell each other. [draw]: the others may draw on this page too. */
/** [view]: exactly where the page is enlarged to (k, cx, cy in parts of the page); [vs]/[vb]: when it last changed and who changed it — newest wins, either side. */
data class BookAt(val key: String, val page: Int, val title: String, val draw: Boolean = false, val view: PageView? = null, val vs: Long = 0, val vb: String = "") {
    fun json(): JSONObject = JSONObject().put("k", key).put("p", page).put("t", title).apply {
        if (draw) put("d", 1)
        view?.let { put("v", org.json.JSONArray().put(it.k.toDouble()).put(it.cx.toDouble()).put(it.cy.toDouble())); put("vs", vs); put("vb", vb) }
    }
    companion object { fun of(o: JSONObject?): BookAt? = o?.str("k")?.let {
        val a = o.optJSONArray("v")
        val v = if (a != null && a.length() == 3) PageView(a.optDouble(0, 1.0).toFloat().coerceIn(1f, 4f), a.optDouble(1, 0.5).toFloat(), a.optDouble(2, 0.5).toFloat()) else null
        BookAt(it, o.optInt("p", 1), o.optString("t"), o.optInt("d") == 1, v, o.optLong("vs"), o.optString("vb"))
    } }
}

/** The books of the TQII book store. A new file in the store is a new "v", so nobody needs an app update for it. */
object Books {
    private const val KEEP = 4
    fun of(it: JSONObject): Book {
        val c = it.optString("cover")
        return Book(it.optString("key"), it.optString("title"), if (c.startsWith("/")) Site.HOME + c else c, it.optString("v"))
    }
    /** The books, and on which page this class's student stopped in each of them. */
    class Shelf(val books: List<Book>, val pages: Map<String, Int>, val last: String?)
    suspend fun list(call: String): Shelf {
        val o = Site.panel("books", if (call.isEmpty()) "" else "?call=$call"); val p = o.sub("pages")
        return Shelf(o.rows("books").map(::of), p.keys().asSequence().associateWith { p.optInt(it) }, o.str("last"))
    }

    /** The book's file: from this phone when it was opened before, otherwise from the book store. [call]: the running class; null: the student's own book at home. */
    suspend fun file(ctx: Context, b: Book, call: String?, progress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "books").apply { mkdirs() }
        val f = File(dir, b.v.filter { it.isLetterOrDigit() } + ".pdf")
        if (f.exists()) { f.setLastModified(System.currentTimeMillis()); return@withContext f }
        val part = File(dir, f.name + ".part")
        Api.http.newCall(Request.Builder().url(if (call == null) Site.homeBookUrl(b.key) else Site.bookUrl(b.key, call)).build()).execute().use { r ->
            val body = r.body
            if (!r.isSuccessful || body == null) throw ApiException(r.code, "book")
            val total = body.contentLength(); var got = 0L; var said = 0
            part.outputStream().use { out ->
                val buf = ByteArray(64 * 1024); val src = body.byteStream()
                while (true) {
                    val n = src.read(buf); if (n < 0) break
                    if (!isActive) throw kotlinx.coroutines.CancellationException()
                    out.write(buf, 0, n); got += n
                    if (total > 0) { val p = (got * 100 / total).toInt().coerceAtMost(99); if (p > said) { said = p; progress(p) } }
                }
            }
            if (total > 0 && got < total) throw ApiException(0, "book")
        }
        if (!part.renameTo(f)) throw ApiException(0, "book")
        dir.listFiles().orEmpty().filter { it != f }.sortedByDescending { it.lastModified() }.drop(KEEP - 1).forEach { it.delete() }
        f
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("books", Context.MODE_PRIVATE)
    /** Where this student's last class stopped. */
    fun last(ctx: Context, who: String): BookAt? = try { prefs(ctx).getString(who, null)?.let { BookAt.of(JSONObject(it)) } } catch (_: Exception) { null }
    fun remember(ctx: Context, who: String, at: BookAt) = prefs(ctx).edit().putString(who, at.json().toString()).apply()
}

/** One open book: the page with pen marks and the finger, drawn on this screen and into the picture the others get. */
class BookBoard private constructor(val book: Book, private val fd: ParcelFileDescriptor, private val pdf: PdfRenderer, private val out: SurfaceTextureHelper?) {
    companion object {
        private const val LONG = 1440 // longest side of the picture that is sent
        suspend fun open(book: Book, file: File, page: Int, out: SurfaceTextureHelper?): BookBoard {
            val b = withContext(Dispatchers.IO) {
                val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                try { BookBoard(book, fd, PdfRenderer(fd), out) } catch (e: Exception) { fd.close(); file.delete(); throw e }
            }
            try { b.go(page) } catch (e: Exception) { b.close(); throw e }
            b.send()
            return b
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val one = Mutex()          // the PDF reader does one page at a time
    private val lock = Any()
    private var surface: Surface? = null
    private var closed = false
    private var size = 0 to 0
    val pages = pdf.pageCount
    var page by mutableIntStateOf(0); private set
    var pen by mutableStateOf(false)
    /** goes up with every change, so the screen draws again */
    var turn by mutableIntStateOf(0); private set
    @Volatile private var dirty = true
    @Volatile var shown: Bitmap? = null; private set
    /** the same page drawn finer, while it is enlarged */
    @Volatile private var fine: Bitmap? = null
    private var fineJob: kotlinx.coroutines.Job? = null
    var view by mutableStateOf(PageView()); private set
    /** told when I enlarge/move the page, so the others look at the same part */
    var onView: ((PageView) -> Unit)? = null
    private var applying = false
    private var fw = 1f; private var fh = 1f // the room on this screen
    private val ready = LinkedHashMap<Int, Bitmap>()
    @Volatile private var marks: Map<Int, List<PenLine>> = emptyMap()
    private var mine = 0 // my line, counted
    private val began = LinkedHashMap<String, Int>() // on which page a line of the others began
    @Volatile private var finger: Pair<Float, Float>? = null
    private var fingerAt = 0L

    private suspend fun draw(n: Int, long: Int): Bitmap = withContext(Dispatchers.IO) {
        pdf.openPage(n - 1).use { p ->
            val k = long.toFloat() / maxOf(p.width, p.height)
            val b = Bitmap.createBitmap((p.width * k).toInt() / 2 * 2, (p.height * k).toInt() / 2 * 2, Bitmap.Config.ARGB_8888)
            b.eraseColor(android.graphics.Color.WHITE)
            p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            b
        }
    }
    private suspend fun render(n: Int): Bitmap = one.withLock {
        ready[n]?.let { return@withLock it }
        draw(n, LONG).also { ready[n] = it; while (ready.size > 3) ready.remove(ready.keys.first()) }
    }

    /** Turn to a page. The page after it is made ready, so the next turn is instant. */
    suspend fun go(to: Int) {
        val n = to.coerceIn(1, pages)
        if (n == page) return
        val b = render(n)
        fineJob?.cancel(); fine = null
        page = n; shown = b; finger = null
        look(view.copy(cy = if (view.k > 1f) 0f else 0.5f)) // enlarged, the next page begins at its top
        if (n < pages) scope.launch { delay(150); if (!closed) try { render(n + 1) } catch (_: Exception) {} }
    }

    private fun changed() { dirty = true; turn++ }

    /** The room there is on this screen. */
    fun fit(w: Float, h: Float) { if (w != fw || h != fh) { fw = maxOf(1f, w); fh = maxOf(1f, h); look(view) } }
    private fun look(v: PageView) {
        val b = shown ?: return
        val was = view.k
        view = Zoom.hold(v, fw, fh, b.width.toFloat(), b.height.toFloat())
        if (!applying) onView?.invoke(view)
        if (view.k <= 1.05f) { fineJob?.cancel(); fine = null }
        else if (fine == null && (fineJob?.isActive != true || view.k != was)) {
            val n = page
            fineJob?.cancel()
            fineJob = scope.launch {
                delay(200)
                // twice as fine; a phone without room for such a picture keeps the first one
                try { val f = one.withLock { if (closed || page != n) return@launch; draw(n, LONG * 2) }; withContext(Dispatchers.Main) { if (!closed && page == n && view.k > 1.05f) { fine = f; changed() } } }
                catch (_: OutOfMemoryError) {} catch (e: Exception) { e.pass() }
            }
        }
        changed()
    }
    /** x and y: a point of this screen that stays where it is. */
    fun zoom(k: Float, x: Float = fw / 2, y: Float = fh / 2) {
        val b = shown ?: return; val (px, py) = place(x, y)
        look(Zoom.at(view, k, px, py, fw, fh, b.width.toFloat(), b.height.toFloat()))
    }
    /** The other side enlarged or moved the page: look exactly where they look. */
    fun lookRemote(v: PageView) { applying = true; try { look(v) } finally { applying = false } }
    fun move(dx: Float, dy: Float) {
        val b = shown ?: return; val s = Zoom.scale(view.k, fw, fh, b.width.toFloat(), b.height.toFloat())
        look(view.copy(cx = view.cx - dx / (b.width * s), cy = view.cy - dy / (b.height * s)))
    }
    /** From a point of this screen to a point of the page (0 to 1; outside it when beside the page). */
    fun place(x: Float, y: Float): Pair<Float, Float> {
        val b = shown ?: return 0f to 0f; val s = Zoom.scale(view.k, fw, fh, b.width.toFloat(), b.height.toFloat())
        return view.cx + (x - fw / 2) / (b.width * s) to view.cy + (y - fh / 2) / (b.height * s)
    }
    /** A second finger came down: what the first one began was no pointing and no line. */
    fun undo() {
        if (pen) marks[page]?.let { l -> marks = marks + (page to l.filter { it.id != "me:$mine" }) }
        finger = null; changed()
    }
    /** A light picture of this page, to send along with a question. */
    suspend fun picture(): ByteArray = withContext(Dispatchers.Default) {
        val b = render(page); val k = minOf(1f, 1100f / b.height)
        val o = Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true)
        java.io.ByteArrayOutputStream().also { o.compress(Bitmap.CompressFormat.JPEG, 78, it) }.toByteArray()
    }

    /** Pen: a red line. Without the pen: a blue ring where the finger is. x and y are parts of the page (0..1). */
    fun touch(first: Boolean, x: Float, y: Float) {
        val p = x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f)
        if (pen) {
            if (first) mine++
            marks = marks + (page to Marks.drawOn(marks[page].orEmpty(), "me:$mine", listOf(p)))
        } else { finger = p; fingerAt = System.currentTimeMillis() }
        changed()
    }
    fun wipe() { marks = marks - page; changed() }
    /** Someone who looks on draws, or wipes. A line that began before the page was turned ends there. */
    fun theirs(o: JSONObject) {
        if (o.opt("wipe") == true) return wipe()
        val l = Marks.read(o) ?: return
        val on = began.getOrPut(l.id) { page }; if (began.size > 400) began.remove(began.keys.first())
        if (on != page) return
        marks = marks + (page to Marks.drawOn(marks[page].orEmpty(), l.id, l.p)) // points are of the page itself, on every screen
        changed()
    }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFDC1F2E.toInt(); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2563EB.toInt(); style = Paint.Style.STROKE }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2E2563EB }
    private val soft = Paint(Paint.FILTER_BITMAP_FLAG)

    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x732563EB; style = Paint.Style.STROKE }

    /** This screen. */
    fun paint(c: Canvas) = paint(c, view, fw, fh, null)
    private fun paint(c: Canvas, v: PageView, fw: Float, fh: Float, others: PageView?, line: Paint = Paint(this.line), ring: Paint = Paint(this.ring)) {
        val b = shown ?: return
        val s = Zoom.scale(v.k, fw, fh, b.width.toFloat(), b.height.toFloat())
        val w = b.width * s; val h = b.height * s; val left = fw / 2 - v.cx * w; val top = fh / 2 - v.cy * h
        c.drawBitmap(fine ?: b, null, android.graphics.RectF(left, top, left + w, top + h), soft)
        line.strokeWidth = w * 0.007f; ring.strokeWidth = w * 0.005f
        for (m in marks[page].orEmpty()) {
            val path = Path()
            m.p.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(left + x * w, top + y * h) else path.lineTo(left + x * w, top + y * h) }
            if (m.p.size == 1) path.lineTo(left + m.p[0].first * w + 0.1f, top + m.p[0].second * h)
            c.drawPath(path, line)
        }
        finger?.let { (x, y) -> val r = w * 0.034f / kotlin.math.sqrt(v.k); ring.strokeWidth = r * 0.15f; c.drawCircle(left + x * w, top + y * h, r, glow); c.drawCircle(left + x * w, top + y * h, r, ring) }
        // what the others see, when this screen shows more than that
        if (others != null) { val pw = w / others.k; val ph = h / others.k; val x = left + others.cx * w; val y = top + others.cy * h
            if (pw < fw * 0.92f) c.drawRect(x - pw / 2, y - ph / 2, x + pw / 2, y + ph / 2, Paint(edge).apply { strokeWidth = maxOf(2f, fw * 0.003f); pathEffect = android.graphics.DashPathEffect(floatArrayOf(fw * 0.02f, fw * 0.014f), 0f) }) }
    }

    /** A still page keeps going out, so someone who joins late sees it too. */
    private fun send() {
        scope.launch {
            var last = 0L
            while (isActive) {
                val now = System.currentTimeMillis()
                if (finger != null && now - fingerAt > 1200) { finger = null; withContext(Dispatchers.Main) { changed() } }
                if (dirty || now - last > 400) { dirty = false; last = now; push() }
                delay(66)
            }
        }
    }

    private fun push() = synchronized(lock) {
        val b = shown
        if (closed || b == null || out == null) return@synchronized
        try {
            if (size != b.width to b.height) { size = b.width to b.height; out.setTextureSize(b.width, b.height) }
            val s = surface ?: Surface(out.surfaceTexture).also { surface = it }
            val c = s.lockCanvas(null)
            c.drawColor(android.graphics.Color.WHITE)
            // the whole page goes out; where it is enlarged to travels beside it (BookAt.view), so no side is ever cut
            try { paint(c, PageView(), c.width.toFloat(), c.height.toFloat(), null) } finally { s.unlockCanvasAndPost(c) }
        } catch (e: Exception) { android.util.Log.w("Book", "frame", e) }
    }

    fun close() {
        synchronized(lock) { if (closed) return; closed = true; surface?.release(); surface = null }
        scope.cancel(); fine = null
        CoroutineScope(Dispatchers.IO).launch { one.withLock { ready.clear(); try { pdf.close() } catch (_: Exception) {}; try { fd.close() } catch (_: Exception) {} } }
    }
}

private val Eraser: ImageVector by lazy {
    ImageVector.Builder("eraser", 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes("M9 20h11M5 14l8-9 6 5-8 9H9z"), stroke = SolidColor(Color.White), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
}

/** One finger is given on (true: just came down); two fingers move the page and make it larger or smaller. */
internal suspend fun androidx.compose.ui.input.pointer.PointerInputScope.pageTouch(b: BookBoard, one: (first: Boolean, x: Float, y: Float) -> Unit, lift: (dx: Float, dy: Float) -> Unit = { _, _ -> }) = awaitEachGesture {
    val d = awaitFirstDown(); d.consume(); one(true, d.position.x, d.position.y)
    var two = false; var at = d.position
    while (true) {
        val e = awaitPointerEvent(); val on = e.changes.filter { it.pressed }
        if (on.isEmpty()) break
        if (on.size >= 2) {
            if (!two) { two = true; b.undo() }
            val c = e.calculateCentroid(); val pan = e.calculatePan(); val z = e.calculateZoom()
            if (c.isSpecified) { b.move(pan.x, pan.y); if (z != 1f) b.zoom(b.view.k * z, c.x, c.y) }
        } else if (!two) on.firstOrNull { it.id == d.id }?.let { if (it.positionChanged()) { at = it.position; one(false, at.x, at.y) } }
        e.changes.forEach { it.consume() }
    }
    if (!two) lift(at.x - d.position.x, at.y - d.position.y)
}

/** The page itself. */
@Composable
internal fun BookPage(b: BookBoard, modifier: Modifier) = androidx.compose.foundation.Canvas(modifier.clipToBounds().onSizeChanged { b.fit(it.width.toFloat(), it.height.toFloat()) }) {
    b.turn // draw again after every change
    drawIntoCanvas { b.paint(it.nativeCanvas) }
}

/** The − % + buttons. */
@Composable
fun ZoomButtons(b: BookBoard) = Row(Modifier.height(44.dp).clip(RoundedCornerShape(13.dp)).background(Navy3), verticalAlignment = Alignment.CenterVertically) {
    val k = b.view.k
    @Composable fun one(up: Boolean, on: Boolean, label: String) = Box(Modifier.size(42.dp, 44.dp).clickable(enabled = on) { b.zoom(Zoom.step(k, up)) }, Alignment.Center) {
        Icon(if (up) Icons.Rounded.Add else Icons.Rounded.Remove, label, tint = if (on) Color.White else Color(0x66FFFFFF), modifier = Modifier.size(21.dp))
    }
    one(false, k > 1f, tr("ছোট করুন", "Smaller"))
    Text("${num((k * 100).roundToInt())}%", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.width(50.dp))
    one(true, k < Zoom.MOST, tr("বড় করুন", "Larger"))
}

/** The open book on the phone of the person who shows it: the page, and the buttons under it. [back]: it opened where the last class stopped. */
@Composable
fun BookStage(b: BookBoard, modifier: Modifier, back: Int = 0) {
    val scope = rememberCoroutineScope()
    var jump by remember { mutableStateOf<String?>(null) }
    fun go(n: Int) { scope.launch { try { b.go(n) } catch (e: Exception) { e.pass() } } }
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Color.White)) {
        BookPage(b, Modifier.weight(1f).fillMaxWidth().pointerInput(b) { pageTouch(b, { first, x, y -> b.place(x, y).let { b.touch(first, it.first, it.second) } }) })
        Row(Modifier.fillMaxWidth().background(Navy).padding(start = 6.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            BoxWithConstraints(Modifier.weight(1f).padding(end = 6.dp)) {
                val wide = maxWidth
                if (back > 1 && b.page == back) Row(Modifier.clip(CircleShape).background(Navy3).padding(start = if (wide > 165.dp) 12.dp else 4.dp, end = 4.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
// on a narrow phone the words get shorter, never cut off
                    if (wide > 165.dp) { Text(if (wide > 225.dp) tr("গত ক্লাসের পৃষ্ঠা", "Last class") else tr("গত ক্লাস", "Last class"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false); Spacer(Modifier.width(7.dp)) }
                    Text(tr("প্রথম পৃষ্ঠা", "First page"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.clip(CircleShape).background(Blue).clickable { go(1) }.padding(horizontal = 11.dp, vertical = 8.dp))
                } else if (b.view.k > 1f) Text(tr("দুই আঙুলে টেনে সরান", "Move with two fingers"), color = Color(0xFFCFDCFB), fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, modifier = Modifier.padding(start = 6.dp))
            }
            ZoomButtons(b)
        }
        Row(Modifier.fillMaxWidth().background(Navy).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val part = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(13.dp))
            Row(part.background(if (b.page > 1) BlueDeep else Navy3).clickable(enabled = b.page > 1) { go(b.page - 1) }, Arrangement.Center, Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, null, tint = Color.White, modifier = Modifier.size(17.dp))
                Text(tr("আগের", "Back"), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
            Box(part.background(Color.White).clickable { jump = "" }, Alignment.Center) {
                Text("${num(b.page)} / ${num(b.pages)}", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Row(part.background(if (b.page < b.pages) BlueDeep else Navy3).clickable(enabled = b.page < b.pages) { go(b.page + 1) }, Arrangement.Center, Alignment.CenterVertically) {
                Text(tr("পরের", "Next"), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Color.White, modifier = Modifier.size(17.dp))
            }
            val small = Modifier.size(40.dp, 44.dp).clip(RoundedCornerShape(13.dp))
            Box(small.background(if (b.pen) Color(0xFFFDE047) else Navy3).clickable { b.pen = !b.pen }, Alignment.Center) {
                Icon(Icons.Rounded.Edit, tr("কলম", "Pen"), tint = if (b.pen) Ink else Color.White, modifier = Modifier.size(21.dp))
            }
            Box(small.background(Navy3).clickable { b.wipe() }, Alignment.Center) { Icon(Eraser, tr("দাগ মুছুন", "Clear marks"), tint = Color.White, modifier = Modifier.size(21.dp)) }
        }
    }
    jump?.let { v -> JumpDialog(v, b.pages, { jump = it }) { n -> jump = null; if (n != null) go(n) } }
}

/** Someone else shows the page: my pen goes over their picture ([pic]: its width and height). The line is seen here at once; they draw it into the page, and so it comes back to everyone. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class) // historical: the points between two pictures of the screen
@Composable
fun DrawOver(page: String, me: String, pic: Pair<Int, Int>, modifier: Modifier, view: PageView = PageView(), send: (JSONObject) -> Unit) {
    val scope = rememberCoroutineScope()
    var lines by remember(page) { mutableStateOf(emptyList<PenLine>()) }
    val hand = remember(page) { Hand(me, scope, send) }
    androidx.compose.runtime.DisposableEffect(hand) { onDispose { hand.up() } }
    val now = androidx.compose.runtime.rememberUpdatedState(pic to view) // the call changes the picture's size at any moment; a line under the finger goes on
    androidx.compose.foundation.Canvas(modifier.pointerInput(page) {
        awaitEachGesture {
            fun at(o: androidx.compose.ui.geometry.Offset): Pair<Float, Float> { val (pic, v) = now.value; val r = Marks.whole(size.width.toFloat(), size.height.toFloat(), pic.first.toFloat(), pic.second.toFloat()); return v.cx + ((o.x - r[0]) / r[2] - 0.5f) / v.k to v.cy + ((o.y - r[1]) / r[3] - 0.5f) / v.k }
            val d = awaitFirstDown(); d.consume(); val p = at(d.position)
            if (p.first !in 0f..1f || p.second !in 0f..1f) return@awaitEachGesture
            val id = hand.down(p); lines = Marks.drawOn(lines, id, listOf(p))
            try {
                while (true) {
                    val c = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                    // a fast finger: also the points between two pictures of the screen, and the one where it is lifted
                    val q = (c.historical.map { it.position } + c.position).map { o -> at(o).let { it.first.coerceIn(0f, 1f) to it.second.coerceIn(0f, 1f) } }
                    q.forEach(hand::move); lines = Marks.drawOn(lines, id, q)
                    if (!c.pressed) break
                    c.consume()
                }
            } finally { hand.up(); scope.launch { delay(1500); lines = lines.filter { it.id != id } } } // by then it has come back with their picture
        }
    }) {
        val r = Marks.whole(size.width, size.height, pic.first.toFloat(), pic.second.toFloat())
        val px = { x: Float -> r[0] + (0.5f + (x - view.cx) * view.k) * r[2] }; val py = { y: Float -> r[1] + (0.5f + (y - view.cy) * view.k) * r[3] }
        for (l in lines) {
            val path = androidx.compose.ui.graphics.Path()
            l.p.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(px(x), py(y)) else path.lineTo(px(x), py(y)) }
            if (l.p.size == 1) path.lineTo(px(l.p[0].first) + 0.1f, py(l.p[0].second))
            drawPath(path, Color(0xFFDC1F2E), style = androidx.compose.ui.graphics.drawscope.Stroke(r[2] * 0.007f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** The buttons under a page that someone else shows. */
@Composable
fun DrawTools(pen: Boolean, onPen: () -> Unit, onWipe: () -> Unit, k: Float = 1f, onZoom: (Float) -> Unit = {}) = Row(Modifier.fillMaxWidth().background(Navy).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    @Composable fun one(icon: ImageVector, text: String, back: Color, front: Color, run: () -> Unit) =
        Row(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(13.dp)).background(back).clickable(onClick = run), Arrangement.Center, Alignment.CenterVertically) {
            Icon(icon, null, tint = front, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(7.dp))
            Text(text, color = front, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
        }
    one(Icons.Rounded.Edit, tr("দাগ টানুন", "Draw"), if (pen) Color(0xFFFDE047) else BlueDeep, if (pen) Ink else Color.White, onPen)
    one(Eraser, tr("দাগ মুছুন", "Clear marks"), Navy3, Color.White, onWipe)
}

/** The list of books. [at] is the page open right now on the other side, or where this student stopped last time. */
@Composable
fun BookShelf(call: String, at: BookAt?, now: Boolean, busy: Pair<String, Int>?, failed: Boolean, onOpen: (Book, Int) -> Unit, onClose: () -> Unit) {
    var shelf by remember { mutableStateOf<Books.Shelf?>(null) }
    var bad by remember { mutableStateOf(false) }
    var again by remember { mutableIntStateOf(0) }
    LaunchedEffect(again) { bad = false; try { shelf = Books.list(call) } catch (e: Exception) { e.pass(); bad = true } }
    fun state(b: Book) = busy?.takeIf { it.first == b.key }?.let { if (it.second > 0) "${num(it.second)}%" else tr("খুলছে…", "Opening…") }
    Box(Modifier.fillMaxSize().background(Color(0x99060A1C)).clickable(onClick = onClose)) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.78f).clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(Color(0xFFEEF3FF)).clickable(enabled = false) {}.navigationBarsPadding().padding(horizontal = 16.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("কোন বই দেখাবেন?", "Which book?"), color = Ink, fontFamily = Head, fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, L.t("close"), tint = Ink) }
            }
            if (failed) Note(tr("বই খোলা যায়নি। ইন্টারনেট দেখে আবার চাপুন।", "The book did not open. Check the internet and tap again."), true)
            val list = shelf?.books
            // what stands on the server counts for every device; what this phone remembers is for when the server has nothing yet
            fun pageOf(b: Book) = if (now && at?.key == b.key) at.page else shelf?.pages?.get(b.key) ?: at?.takeIf { it.key == b.key }?.page ?: 0
            when {
                bad -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Note(tr("বইয়ের তালিকা আসেনি।", "The list of books did not load."), true)
                    TextButton(onClick = { again++ }) { Text(tr("আবার চেষ্টা করুন", "Try again"), fontWeight = FontWeight.Bold) }
                }
                list == null -> Note(tr("বই আসছে…", "Loading books…"), false)
                list.isEmpty() -> Note(tr("বুক স্টোরে এখনো কোনো বই নেই।", "No books in the book store yet."), false)
                else -> {
                    list.firstOrNull { it.key == (if (now) at?.key else shelf?.last ?: at?.key) }?.let { b ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(18.dp)).background(Color.White).clickable(enabled = busy == null) { onOpen(b, maxOf(1, pageOf(b))) }.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(b.cover, null, contentScale = ContentScale.Crop, modifier = Modifier.size(40.dp, 56.dp).clip(RoundedCornerShape(6.dp)).background(Navy3))
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(b.title, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text((if (now) tr("এখন", "Now") else tr("গত ক্লাসে", "Last class")) + tr(" পৃষ্ঠা ", ", page ") + num(maxOf(1, pageOf(b))), color = Muted, fontSize = 13.sp)
                            }
                            Text(state(b) ?: tr("খুলুন", "Open"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.clip(CircleShape).background(BlueDeep).padding(horizontal = 18.dp, vertical = 9.dp))
                        }
                    }
                    LazyVerticalGrid(GridCells.Fixed(if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600) 3 else 6), Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                        items(list, key = { it.key }) { b ->
                            Column(Modifier.clickable(enabled = busy == null) { onOpen(b, maxOf(1, pageOf(b))) }, horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.fillMaxWidth().aspectRatio(5f / 7f).clip(RoundedCornerShape(12.dp)).background(Navy3), Alignment.Center) {
                                    AsyncImage(b.cover, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    if (pageOf(b) > 1) Text(tr("পৃষ্ঠা ", "Page ") + num(pageOf(b)), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1,
                                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xE00D1B3E)).padding(vertical = 4.dp))
                                    state(b)?.let { Box(Modifier.fillMaxSize().background(Color(0xB80D1B3E)), Alignment.Center) { Text(it, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp) } }
                                }
                                Text(b.title, color = Ink, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String, bad: Boolean) {
    Text(text, color = if (bad) Color(0xFF9F1D28) else Muted, fontSize = 14.sp, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(14.dp)).background(if (bad) Color(0xFFFDE8EA) else Color.Transparent).padding(12.dp))
}
