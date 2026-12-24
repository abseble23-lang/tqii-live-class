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
/** An open book and its page, as the two sides tell each other. */
data class BookAt(val key: String, val page: Int, val title: String) {
    fun json(): JSONObject = JSONObject().put("k", key).put("p", page).put("t", title)
    companion object { fun of(o: JSONObject?): BookAt? = o?.str("k")?.let { BookAt(it, o.optInt("p", 1), o.optString("t")) } }
}

/** The books of the TQII book store. A new file in the store is a new "v", so nobody needs an app update for it. */
object Books {
    private const val KEEP = 4
    suspend fun list(): List<Book> = Site.panel("books").rows("books").map {
        val c = it.optString("cover")
        Book(it.optString("key"), it.optString("title"), if (c.startsWith("/")) Site.HOME + c else c, it.optString("v"))
    }

    /** The book's file: from this phone when it was opened before, otherwise from the book store. */
    suspend fun file(ctx: Context, b: Book, call: String, progress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "books").apply { mkdirs() }
        val f = File(dir, b.v.filter { it.isLetterOrDigit() } + ".pdf")
        if (f.exists()) { f.setLastModified(System.currentTimeMillis()); return@withContext f }
        val part = File(dir, f.name + ".part")
        Api.http.newCall(Request.Builder().url(Site.bookUrl(b.key, call)).build()).execute().use { r ->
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
    private val ready = LinkedHashMap<Int, Bitmap>()
    @Volatile private var marks: Map<Int, List<List<Pair<Float, Float>>>> = emptyMap()
    @Volatile private var finger: Pair<Float, Float>? = null
    private var fingerAt = 0L

    private suspend fun render(n: Int): Bitmap = one.withLock {
        ready[n]?.let { return@withLock it }
        withContext(Dispatchers.IO) {
            pdf.openPage(n - 1).use { p ->
                val k = LONG.toFloat() / maxOf(p.width, p.height)
                val b = Bitmap.createBitmap((p.width * k).toInt() / 2 * 2, (p.height * k).toInt() / 2 * 2, Bitmap.Config.ARGB_8888)
                b.eraseColor(android.graphics.Color.WHITE)
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                b
            }
        }.also { ready[n] = it; while (ready.size > 3) ready.remove(ready.keys.first()) }
    }

    /** Turn to a page. The page after it is made ready, so the next turn is instant. */
    suspend fun go(to: Int) {
        val n = to.coerceIn(1, pages)
        if (n == page) return
        val b = render(n)
        page = n; shown = b; finger = null; changed()
        if (n < pages) scope.launch { delay(150); if (!closed) try { render(n + 1) } catch (_: Exception) {} }
    }

    private fun changed() { dirty = true; turn++ }

    /** Pen: a red line. Without the pen: a blue ring where the finger is. x and y are parts of the page (0..1). */
    fun touch(first: Boolean, x: Float, y: Float) {
        val p = x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f)
        if (pen) {
            val all = marks[page].orEmpty()
            marks = marks + (page to (if (first || all.isEmpty()) all + listOf(listOf(p)) else all.dropLast(1) + listOf(all.last() + p)))
        } else { finger = p; fingerAt = System.currentTimeMillis() }
        changed()
    }
    fun wipe() { marks = marks - page; changed() }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFDC1F2E.toInt(); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2563EB.toInt(); style = Paint.Style.STROKE }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2E2563EB }
    private val soft = Paint(Paint.FILTER_BITMAP_FLAG)

    fun paint(c: Canvas, left: Float, top: Float, w: Float, h: Float, line: Paint = Paint(this.line), ring: Paint = Paint(this.ring)) {
        val b = shown ?: return
        c.drawBitmap(b, null, android.graphics.RectF(left, top, left + w, top + h), soft)
        line.strokeWidth = w * 0.007f; ring.strokeWidth = w * 0.005f
        for (m in marks[page].orEmpty()) {
            val path = Path()
            m.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(left + x * w, top + y * h) else path.lineTo(left + x * w, top + y * h) }
            if (m.size == 1) path.lineTo(left + m[0].first * w + 0.1f, top + m[0].second * h)
            c.drawPath(path, line)
        }
        finger?.let { (x, y) -> c.drawCircle(left + x * w, top + y * h, w * 0.034f, glow); c.drawCircle(left + x * w, top + y * h, w * 0.034f, ring) }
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
            try { paint(c, 0f, 0f, c.width.toFloat(), c.height.toFloat()) } finally { s.unlockCanvasAndPost(c) }
        } catch (e: Exception) { android.util.Log.w("Book", "frame", e) }
    }

    fun close() {
        synchronized(lock) { if (closed) return; closed = true; surface?.release(); surface = null }
        scope.cancel()
        CoroutineScope(Dispatchers.IO).launch { one.withLock { ready.clear(); try { pdf.close() } catch (_: Exception) {}; try { fd.close() } catch (_: Exception) {} } }
    }
}

private val Eraser: ImageVector by lazy {
    ImageVector.Builder("eraser", 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes("M9 20h11M5 14l8-9 6 5-8 9H9z"), stroke = SolidColor(Color.White), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
}

/** The open book on the phone of the person who shows it: the page, and the buttons under it. */
@Composable
fun BookStage(b: BookBoard, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var jump by remember { mutableStateOf<String?>(null) }
    fun go(n: Int) { scope.launch { try { b.go(n) } catch (e: Exception) { e.pass() } } }
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Color.White)) {
        androidx.compose.foundation.Canvas(
            Modifier.weight(1f).fillMaxWidth().pointerInput(b) {
                fun place(x: Float, y: Float): Pair<Float, Float> { val (l, t, w, h) = fit(b, size.width.toFloat(), size.height.toFloat()); return (x - l) / w to (y - t) / h }
                awaitEachGesture {
                    val d = awaitFirstDown(); d.consume()
                    place(d.position.x, d.position.y).let { b.touch(true, it.first, it.second) }
                    while (true) {
                        val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                        if (!e.pressed) break
                        e.consume(); place(e.position.x, e.position.y).let { b.touch(false, it.first, it.second) }
                    }
                }
            }
        ) {
            b.turn // draw again after every change
            val (l, t, w, h) = fit(b, size.width, size.height)
            drawIntoCanvas { b.paint(it.nativeCanvas, l, t, w, h) }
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
    jump?.let { v ->
        fun done() { val n = v.toIntOrNull(); jump = null; if (n != null) go(n) }
        AlertDialog(
            onDismissRequest = { jump = null }, containerColor = Color.White,
            title = { Text(tr("কোন পৃষ্ঠায় যাবেন?", "Go to which page?"), fontFamily = Head, fontSize = 20.sp) },
            text = {
                OutlinedTextField(v, { t -> jump = t.map { if (it in '০'..'৯') '0' + (it - '০') else it }.filter { it in '0'..'9' }.joinToString("").take(4) }, singleLine = true,
                    placeholder = { Text("${num(1)} – ${num(b.pages)}") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            },
            confirmButton = { TextButton(onClick = { done() }) { Text(tr("যান", "Go")) } },
            dismissButton = { TextButton(onClick = { jump = null }) { Text(tr("বাতিল", "Cancel")) } }
        )
    }
}

private fun fit(b: BookBoard, w: Float, h: Float): List<Float> {
    val s = b.shown ?: return listOf(0f, 0f, maxOf(1f, w), maxOf(1f, h))
    val k = minOf(w / s.width, h / s.height).coerceAtLeast(0.001f)
    return listOf((w - s.width * k) / 2, (h - s.height * k) / 2, s.width * k, s.height * k)
}

/** The list of books. [at] is the page open right now on the other side, or where this student stopped last time. */
@Composable
fun BookShelf(at: BookAt?, now: Boolean, busy: Pair<String, Int>?, failed: Boolean, onOpen: (Book, Int) -> Unit, onClose: () -> Unit) {
    var books by remember { mutableStateOf<List<Book>?>(null) }
    var bad by remember { mutableStateOf(false) }
    var again by remember { mutableIntStateOf(0) }
    LaunchedEffect(again) { bad = false; try { books = Books.list() } catch (e: Exception) { e.pass(); bad = true } }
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
            val list = books
            when {
                bad -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Note(tr("বইয়ের তালিকা আসেনি।", "The list of books did not load."), true)
                    TextButton(onClick = { again++ }) { Text(tr("আবার চেষ্টা করুন", "Try again"), fontWeight = FontWeight.Bold) }
                }
                list == null -> Note(tr("বই আসছে…", "Loading books…"), false)
                list.isEmpty() -> Note(tr("বুক স্টোরে এখনো কোনো বই নেই।", "No books in the book store yet."), false)
                else -> {
                    list.firstOrNull { it.key == at?.key }?.let { b ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(18.dp)).background(Color.White).clickable(enabled = busy == null) { onOpen(b, at!!.page) }.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(b.cover, null, contentScale = ContentScale.Crop, modifier = Modifier.size(40.dp, 56.dp).clip(RoundedCornerShape(6.dp)).background(Navy3))
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(b.title, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text((if (now) tr("এখন", "Now") else tr("গত ক্লাসে", "Last class")) + tr(" পৃষ্ঠা ", ", page ") + num(at!!.page), color = Muted, fontSize = 13.sp)
                            }
                            Text(state(b) ?: tr("খুলুন", "Open"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.clip(CircleShape).background(BlueDeep).padding(horizontal = 18.dp, vertical = 9.dp))
                        }
                    }
                    LazyVerticalGrid(GridCells.Fixed(if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600) 3 else 6), Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                        items(list, key = { it.key }) { b ->
                            Column(Modifier.clickable(enabled = busy == null) { onOpen(b, 1) }, horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.fillMaxWidth().aspectRatio(5f / 7f).clip(RoundedCornerShape(12.dp)).background(Navy3), Alignment.Center) {
                                    AsyncImage(b.cover, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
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
