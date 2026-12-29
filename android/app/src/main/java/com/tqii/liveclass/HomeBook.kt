package com.tqii.liveclass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Help
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/** The student's own book: the one the class reads. Before any class has opened a book the student is asked once. The same as components/book-home.tsx on the website. */
object HomeBook {
    class Stage(val book: Book, val name: String)
    class Home(val who: String?, val mine: Book?, val page: Int, val choose: List<Stage>)
    var home by mutableStateOf<Home?>(null)
    var bad by mutableStateOf(false)

    suspend fun load() {
        bad = false
        try {
            val o = Site.panel("books", "?home=1"); val m = o.optJSONObject("mine")
            home = Home(Api.userId, m?.let(Books::of), m?.optInt("page", 1) ?: 1, o.rows("choose").map { Stage(Books.of(it), it.optString("stage")) })
        } catch (e: Exception) { e.pass(); bad = true }
    }
    fun at(page: Int) { home?.let { home = Home(it.who, it.mine, page, it.choose) } }
}

/** The card on the student's first page. */
@Composable
fun MyBookCard(nav: Nav) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { HomeBook.load() }
    val h = HomeBook.home?.takeIf { it.who == Api.userId }
    var pick by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val mine = h?.mine
    when {
        mine != null -> Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.White).border(2.dp, Sky, RoundedCornerShape(20.dp)).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(mine.cover, null, contentScale = ContentScale.Crop, modifier = Modifier.size(76.dp, 106.dp).clip(RoundedCornerShape(9.dp)).background(Navy3))
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(tr("আমার বই", "My book"), color = BlueDeep, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Title(mine.title, size = 19.sp, maxLines = 3)
                    Text(tr("পৃষ্ঠা ", "Page ") + num(h.page), color = Muted, fontSize = 15.sp)
                }
            }
            Spacer(Modifier.height(13.dp))
            MainButton(tr("বই পড়ো", "Read"), Modifier.fillMaxWidth(), icon = Icons.AutoMirrored.Rounded.MenuBook) { nav.open(Go("mybook")) }
        }
        h != null && h.choose.isNotEmpty() -> AppCard {
            Title(tr("তুমি এখন কী পড়ো?", "What do you read now?"), size = 21.sp)
            Text(tr("বেছে নাও। এরপর থেকে তোমার বইটা এখানেই থাকবে।", "Choose. From then on your book stays here."), color = Muted, fontSize = 14.sp)
            h.choose.forEach { s ->
                val on = pick == s.book.key; val shape = RoundedCornerShape(16.dp)
                Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(shape).background(if (on) Color(0xFFF3F7FF) else Color.White).border(2.dp, if (on) Blue else Line, shape).clickable { pick = s.book.key }.padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(s.book.cover, null, contentScale = ContentScale.Crop, modifier = Modifier.size(50.dp, 70.dp).clip(RoundedCornerShape(6.dp)).background(Navy3))
                    Column(Modifier.weight(1f).padding(horizontal = 13.dp)) { Title(s.name, size = 18.sp); Text(s.book.title, color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    Box(Modifier.size(28.dp).clip(CircleShape).background(if (on) Blue else Color.White).border(2.dp, if (on) Blue else Color(0xFFC9D6F2), CircleShape), Alignment.Center) { if (on) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
                }
            }
            Spacer(Modifier.height(13.dp))
            MainButton(tr("ঠিক আছে", "OK"), Modifier.fillMaxWidth(), enabled = pick.isNotEmpty(), loading = busy) {
                busy = true
                scope.launch { try { Site.keepPage("choose", pick, 1) } catch (e: Exception) { e.pass() }; HomeBook.load(); busy = false }
            }
        }
        HomeBook.bad && h == null -> AppCard {
            Text(tr("বই আসেনি। ইন্টারনেট দেখে আবার চেষ্টা করো।", "The book did not load. Check the internet and try again."), color = Muted)
            Spacer(Modifier.height(10.dp)); MainButton(tr("আবার চেষ্টা করো", "Try again"), Modifier.fillMaxWidth()) { scope.launch { HomeBook.load() } }
        }
    }
}

/** The book over the whole screen, to read at any time. [c]: whom to ask. */
@Composable
fun BookReader(c: Contact?, onBack: () -> Unit) {
    val h = HomeBook.home; val book = h?.mine
    if (book == null) { LaunchedEffect(Unit) { onBack() }; return }
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var board by remember { mutableStateOf<BookBoard?>(null) }
    var percent by remember { mutableIntStateOf(0) }; var bad by remember { mutableStateOf(false) }; var tries by remember { mutableIntStateOf(0) }
    var jump by remember { mutableStateOf<String?>(null) }
    var ask by remember { mutableStateOf(false) }
    val from = remember { h.page }
    LaunchedEffect(tries) {
        bad = false; percent = 0
        try { val f = Books.file(ctx, book, null) { p -> scope.launch { percent = p } }; board = BookBoard.open(book, f, HomeBook.home?.page ?: from, null) } catch (e: Exception) { e.pass(); bad = true }
    }
    DisposableEffect(board) { val b = board; onDispose { b?.close() } }
    // the place at home is written once the turning has stopped, and when the page is left
    fun keep(p: Int) { HomeBook.at(p); CoroutineScope(Dispatchers.IO).launch { try { Site.keepPage("home", book.key, p) } catch (_: Exception) {} } }
    val page = board?.page ?: from
    var kept by remember { mutableIntStateOf(from) }
    LaunchedEffect(page) { if (page != kept) { delay(1500); kept = page; keep(page) } }
    DisposableEffect(Unit) { onDispose { val p = board?.page ?: from; if (p != kept) keep(p) } }
    fun go(n: Int) { scope.launch { try { board?.go(n) } catch (e: Exception) { e.pass() } } }

    Box(Modifier.fillMaxSize().background(Navy)) {
        Column(Modifier.fillMaxSize()) {
            BrandHeader(book.title, tr("পৃষ্ঠা ", "Page ") + num(page), onBack = onBack)
            Box(Modifier.weight(1f).fillMaxWidth().background(Color(0xFFE9EFFC)), Alignment.Center) {
                val b = board
                if (b != null) {
                    var at = 0f to 0f
                    BookPage(b, Modifier.fillMaxSize().pointerInput(b) {
                        pageTouch(b, { first, x, y -> if (!first && b.view.k > 1.02f) b.move(x - at.first, y - at.second); at = x to y },
                            lift = { dx, dy -> if (b.view.k <= 1.02f && abs(dx) > size.width * 0.16f && abs(dx) > abs(dy) * 1.5f) go(b.page + if (dx < 0) 1 else -1) })
                    })
                } else if (bad) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text(tr("বই খোলা যায়নি। ইন্টারনেট দেখো।", "The book did not open. Check the internet."), color = Ink, fontSize = 17.sp, textAlign = TextAlign.Center); Spacer(Modifier.height(12.dp))
                    MainButton(tr("আবার চেষ্টা করো", "Try again")) { tries++ }
                } else Column(horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator(color = Blue); Spacer(Modifier.height(12.dp)); Text(tr("বই খুলছে… ", "Opening… ") + if (percent > 0) "${num(percent)}%" else "", color = Ink, fontSize = 16.sp) }
            }
            Column(Modifier.fillMaxWidth().background(Navy).navigationBarsPadding().padding(9.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (c != null) Row(Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(13.dp)).background(ToneGold).clickable(enabled = board != null) { ask = true }.padding(horizontal = 8.dp), Arrangement.Center, Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Rounded.Help, null, tint = Color(0xFF3A2500), modifier = Modifier.size(21.dp)); Spacer(Modifier.width(7.dp))
                        Text(tr("উস্তাযকে জিজ্ঞেস করো", "Ask the teacher"), color = Color(0xFF3A2500), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, lineHeight = 18.sp)
                    } else Spacer(Modifier.weight(1f))
                    board?.let { ZoomButtons(it) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val part = Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(13.dp)); val last = board?.pages ?: 0
                    Row(part.background(if (page > 1) BlueDeep else Navy3).clickable(enabled = page > 1) { go(page - 1) }, Arrangement.Center, Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, null, tint = Color.White); Text(tr("আগের", "Back"), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Box(part.background(Color.White).clickable { jump = "" }, Alignment.Center) { Text(num(page) + if (last > 0) " / ${num(last)}" else "", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
                    Row(part.background(if (page < last) BlueDeep else Navy3).clickable(enabled = page < last) { go(page + 1) }, Arrangement.Center, Alignment.CenterVertically) {
                        Text(tr("পরের", "Next"), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1); Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Color.White)
                    }
                }
            }
        }
        val b = board
        if (ask && c != null && b != null) AskSheet(b, c) { ask = false }
    }
    jump?.let { v -> JumpDialog(v, board?.pages ?: 1, { jump = it }) { n -> jump = null; if (n != null) go(n) } }
}

/** A question about this page, spoken or written; the picture of the page goes along. */
@Composable
private fun AskSheet(b: BookBoard, c: Contact, onClose: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val page = remember { b.page }
    var pic by remember { mutableStateOf<ByteArray?>(null) }
    var voice by remember { mutableStateOf<Pair<ByteArray, Int>?>(null) }
    var talking by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }; var sent by remember { mutableStateOf(false) }; var err by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { try { pic = b.picture() } catch (e: Exception) { e.pass(); err = L.t("netError") } }
    androidx.activity.compose.BackHandler { if (!busy) onClose() }
    fun send() {
        val p = pic ?: return
        busy = true; err = ""
        scope.launch {
            try {
                val v = voice
                val said = v?.let { Api.uploadFile(c.teacherId, c.studentId, "boi-voice.m4a", Voice.MIME, it.first) }
                val shown = Api.uploadFile(c.teacherId, c.studentId, Voice.PAGE_PICTURE, "image/jpeg", p)
                Api.sendMessage(c.teacherId, c.studentId, listOf("📖 ${b.book.title}, " + tr("পৃষ্ঠা ", "page ") + num(page), text.trim()).filter { it.isNotEmpty() }.joinToString("\n"), shown, Voice.PAGE_PICTURE, "image/jpeg", p.size.toLong())
                if (v != null) Api.sendMessage(c.teacherId, c.studentId, null, said, "voice.m4a", Voice.MIME, v.first.size.toLong())
                sent = true
            } catch (e: Exception) { e.pass(); err = tr("পাঠানো যায়নি। ইন্টারনেট দেখে আবার চাপো।", "Not sent. Check the internet and tap again.") }
            busy = false
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0x99091130)).clickable(enabled = !busy && !talking, onClick = onClose)) {
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).background(Mist).clickable(enabled = false) {}.imePadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Title(tr("উস্তাযকে জিজ্ঞেস করো", "Ask the teacher"), Modifier.weight(1f), size = 21.sp); IconButton(onClick = onClose, enabled = !busy) { Icon(Icons.Rounded.Close, L.t("close"), tint = Muted) } }
            if (sent) {
                Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.CheckCircle, null, tint = Success, modifier = Modifier.size(28.dp)); Spacer(Modifier.width(10.dp)); Text(tr("পাঠানো হয়েছে। উত্তর এলে চ্যাটে দেখতে পাবে।", "Sent. The answer comes in the chat."), color = Success, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
                MainButton(tr("পড়ায় ফিরে যাও", "Back to the book"), Modifier.fillMaxWidth(), onClick = onClose)
                return@Column
            }
            val card = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White).padding(horizontal = 12.dp, vertical = 10.dp)
            Row(card, verticalAlignment = Alignment.CenterVertically) {
                val shot = remember(pic) { pic?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap() } }
                Box(Modifier.size(38.dp, 54.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFFE9EFFC)).border(1.dp, Line, RoundedCornerShape(4.dp))) { shot?.let { androidx.compose.foundation.Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) } }
                Column(Modifier.padding(start = 12.dp)) { Text(tr("পৃষ্ঠা ${num(page)}-এর ছবি", "A picture of page ${num(page)}"), color = Ink, fontSize = 16.sp); Text(tr("সাথে নিজে থেকেই যাবে", "goes along by itself"), color = Muted, fontSize = 14.sp) }
            }
            Row(card.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                val v = voice
                if (v != null) {
                    val file = remember(v) { File(ctx.cacheDir, "ask.m4a").apply { writeBytes(v.first) } }
                    key(v) { VoiceNote(Modifier.weight(1f), seconds = v.second, onRemove = { voice = null }) { file.path } }
                } else {
                    VoiceButton(if (talking) Modifier.weight(1f) else Modifier, keep = true, size = 50, onOpen = { talking = it }, onError = { err = it }) { x, s -> voice = x to s }
                    if (!talking) Column(Modifier.padding(start = 12.dp)) { Text(tr("মাইকে চেপে কথা বলো", "Tap the microphone and speak"), color = Ink, fontSize = 16.sp); Text(tr("সর্বোচ্চ ১ মিনিট", "1 minute at most"), color = Muted, fontSize = 14.sp) }
                }
            }
            OutlinedTextField(text, { text = it.take(1000) }, Modifier.fillMaxWidth(), minLines = 2, maxLines = 4, shape = RoundedCornerShape(16.dp), colors = fieldColors(), placeholder = { Text(tr("অথবা এখানে লেখো…", "Or write here…")) })
            if (err.isNotEmpty()) Note(err, Tone.BAD)
            MainButton(tr("পাঠাও", "Send"), Modifier.fillMaxWidth(), enabled = pic != null && !talking && (voice != null || text.isNotBlank()), loading = busy) { send() }
        }
    }
}

/** Asks for a page number. */
@Composable
fun JumpDialog(v: String, pages: Int, onText: (String) -> Unit, onDone: (Int?) -> Unit) = AlertDialog(
    onDismissRequest = { onDone(null) }, containerColor = Color.White,
    title = { Text(tr("কোন পৃষ্ঠায় যাবেন?", "Go to which page?"), fontFamily = Head, fontSize = 20.sp) },
    text = {
        OutlinedTextField(v, { t -> onText(t.map { if (it in '০'..'৯') '0' + (it - '০') else it }.filter { it in '0'..'9' }.joinToString("").take(4)) }, singleLine = true,
            placeholder = { Text("${num(1)} – ${num(pages)}") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    },
    confirmButton = { TextButton(onClick = { onDone(v.toIntOrNull()) }) { Text(tr("যান", "Go")) } },
    dismissButton = { TextButton(onClick = { onDone(null) }) { Text(tr("বাতিল", "Cancel")) } }
)
