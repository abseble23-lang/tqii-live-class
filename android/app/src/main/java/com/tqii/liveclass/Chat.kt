package com.tqii.liveclass

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager

// ---------------- Chats: teacher and student, main admin, groups ----------------
data class PickedFile(val name: String, val mime: String, val bytes: ByteArray)

fun readPicked(ctx: Context, uri: Uri): PickedFile? {
    val cr = ctx.contentResolver
    var name = "file"; var size = -1L
    cr.query(uri, null, null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); val si = c.getColumnIndex(OpenableColumns.SIZE)
            if (ni >= 0) name = c.getString(ni) ?: name
            if (si >= 0) size = c.getLong(si)
        }
    }
    if (size > 25L * 1024 * 1024) return null
    val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: return null
    if (bytes.size > 25 * 1024 * 1024) return null
    return PickedFile(name, cr.getType(uri) ?: "application/octet-stream", bytes)
}

private fun stamp(ms: Long): String {
    val loc = if (L.lang == "bn") Locale("bn", "BD") else Locale.ENGLISH
    val same = SimpleDateFormat("yyyyMMdd", Locale.US).let { it.format(Date(ms)) == it.format(Date()) }
    return if (same) clock(ms) else SimpleDateFormat("d MMM", loc).format(Date(ms)) + ", " + clock(ms)
}

/** One chat page. The list opens at the newest message; sending shows at once and is confirmed by a reload. */
@Composable
fun TalkScreen(
    title: String, subtitle: String?, onBack: () -> Unit, signal: Any?, load: suspend () -> List<ChatMsg>,
    names: Map<String, String> = emptyMap(), sendText: (suspend (String) -> Unit)? = null, sendFile: (suspend (PickedFile) -> Unit)? = null, voice: Boolean = false,
    lead: @Composable () -> Unit = { InitialAvatar(title, 40.dp) }, actions: @Composable RowScope.() -> Unit = {},
    hint: String? = null, hintFor: ((List<ChatMsg>) -> Boolean)? = null, readOnlyNote: String? = null, onDelete: (suspend (ChatMsg) -> Unit)? = null, above: (@Composable ColumnScope.() -> Unit)? = null
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var messages by remember { mutableStateOf<List<ChatMsg>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var asking by remember { mutableStateOf<ChatMsg?>(null) }

    suspend fun reload() { try { messages = load(); err = "" } catch (e: Exception) { e.pass(); if (messages == null) messages = emptyList(); err = L.t("netError") } }
    LaunchedEffect(signal) { reload() }
    WhileOpen(45_000) { reload() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null || sendFile == null) return@rememberLauncherForActivityResult
        busy = true; err = ""
        scope.launch {
            try {
                val f = withContext(Dispatchers.IO) { readPicked(ctx, uri)?.let(::lighten) }
                if (f == null) err = L.t("fileTooBig") else { sendFile(f); reload() }
            } catch (e: Exception) { err = L.t("netError") }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().background(Mist)) {
        BrandHeader(title, subtitle, onBack = onBack, lead = lead, actions = actions)
        if (err.isNotEmpty()) Note(err, Tone.BAD, Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
        else if (hint != null && hintFor?.invoke(messages.orEmpty()) != false) Note(hint, Tone.WAIT, Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
        ChatPanel(
            messages, names, dark = false, modifier = Modifier.weight(1f).imePadding().navigationBarsPadding(),
            readOnly = sendText == null, uploading = busy, onAttach = if (sendFile == null) null else ({ picker.launch(it) }),
            onLong = if (onDelete == null) null else ({ asking = it }), above = above, onError = { err = it },
            onVoice = if (!voice || sendFile == null) null else ({ b ->
                busy = true; err = ""
                scope.launch { try { sendFile(PickedFile("voice.m4a", Voice.MIME, b)); reload() } catch (e: Exception) { e.pass(); err = L.t("netError") }; busy = false }
            })
        ) { text ->
            messages = messages.orEmpty() + ChatMsg(-System.nanoTime(), "", "", Api.userId ?: "", text, null, null, null, 0, System.currentTimeMillis())
            scope.launch { try { sendText?.invoke(text) } catch (_: Exception) {}; reload() }
        }
        if (readOnlyNote != null) Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFE1E9FB)).padding(14.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Lock, null, tint = Muted, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(7.dp))
            Text(readOnlyNote, color = Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    asking?.let { m ->
        AlertDialog(
            onDismissRequest = { asking = null }, containerColor = Color.White,
            title = { Title(L.t("confirmDelete")) }, text = { Text(m.body ?: m.fileName ?: "", maxLines = 4, overflow = TextOverflow.Ellipsis) },
            confirmButton = { TextButton(onClick = { asking = null; scope.launch { try { onDelete?.invoke(m) } catch (_: Exception) { err = L.t("netError") }; reload() } }) { Text(L.t("delete"), color = LiveRed) } },
            dismissButton = { TextButton(onClick = { asking = null }) { Text(L.t("cancel"), color = Muted) } }
        )
    }
}

/** Teacher and student chat. */
@Composable
fun ChatScreen(c: Contact, onBack: () -> Unit) {
    val me = Api.me
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(c.teacherId, c.studentId) {
        val ch = RtChannel("live-chat:${c.teacherId}:${c.studentId}", null,
            listOf(PgListen("live_messages", "INSERT", "teacher_id=eq.${c.teacherId}")), object : RtChannel.Listener {
                override fun onChange(table: String, type: String, record: JSONObject) { if (record.optString("student_id") == c.studentId) tick++ }
            })
        ch.connect()
        onDispose { ch.close() }
    }
    val mineOnly = me?.teacherId == c.teacherId || me?.studentId == c.studentId
    TalkScreen(
        title = if (me?.studentId == c.studentId) c.teacherName else c.studentName,
        subtitle = if (mineOnly) L.t("chat") else c.teacherName, onBack = onBack, signal = tick,
        load = { Api.messages(c.teacherId, c.studentId) }, voice = true,
        // the answer to a question asked from the book is homework, whatever the hour
        hintFor = { l -> me?.teacherId != c.teacherId || !Voice.asked(l) },
        names = buildMap { c.teacherProfile?.let { put(it, c.teacherName) }; c.studentProfile?.let { put(it, c.studentName) } },
        sendText = { Api.sendMessage(c.teacherId, c.studentId, it) },
        sendFile = { f ->
            val path = Api.uploadFile(c.teacherId, c.studentId, f.name, f.mime, f.bytes)
            Api.sendMessage(c.teacherId, c.studentId, null, path, f.name, f.mime, f.bytes.size.toLong())
        },
        hint = if (mineOnly && me?.isSuper != true && !isClassTime(c))
            tr("এখন ক্লাসের সময় নয়। এখন মেসেজ দিলে প্রধান অ্যাডমিন নোটিশ পাবেন।", "It is not class time. The main admin is told about messages sent now.") else null
    )
}

/** Private chat with the main admin; for the main admin, with one teacher or student. */
@Composable
fun OfficeChat(peer: String, name: String, kind: String, onBack: () -> Unit, onCall: (camera: Boolean) -> Unit) {
    val sup = Api.me?.isSuper == true
    val ctx = LocalContext.current
    var topic by remember { mutableStateOf("teacher") }
    val key = "office:$peer"
    DisposableEffect(key) { Live.openChat = key; Push.clearNote(ctx, key); onDispose { if (Live.openChat == key) Live.openChat = null } }
    TalkScreen(
        title = if (sup) name else tr("প্রধান অ্যাডমিন", "Main admin"),
        subtitle = if (sup) (if (kind == "student") L.t("student") else L.t("teacher")) else tr("TQII অফিস", "TQII office"),
        onBack = onBack, signal = Live.office, load = { (Site.thread(if (sup) peer else null) + Site.calls(peer)).sortedBy { it.createdAt } },
        sendText = { Site.write(if (sup) peer else null, it, if (!sup && kind == "student") topic else null) },
        sendFile = { Site.write(if (sup) peer else null, null, null, it) },
        lead = { if (sup) InitialAvatar(name, 40.dp) else MainAdminBadge(40) },
        actions = {
            HeadButton(Icons.Rounded.Call, L.t("call")) { onCall(false) }
            HeadButton(Icons.Rounded.Videocam, tr("ভিডিও কল", "Video call")) { onCall(true) }
        },
        above = if (sup || kind != "student") null else ({
            Text(tr("এই মেসেজ শুধু প্রধান অ্যাডমিন দেখবেন। শিক্ষক দেখতে পাবেন না।", "Only the main admin sees this message. The teacher can't see it."), color = Muted, fontSize = 12.sp)
            Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TOPICS.forEach { k -> Chip(topicName(k), topic == k) { topic = k } }
            }
        })
    )
}

@Composable
fun MainAdminBadge(size: Int) = Box(Modifier.size(size.dp).gloss(ToneGold, (size * 0.3f).dp, 4.dp), contentAlignment = Alignment.Center) {
    Text(tr("প্র", "A"), color = Color.White, fontFamily = Head, fontWeight = FontWeight.Bold, fontSize = (size * 0.42f).sp)
}

/** A group: only the main admin writes; the others read. */
@Composable
fun GroupChat(id: String, name: String, members: Int, onBack: () -> Unit) {
    val sup = Api.me?.isSuper == true
    val ctx = LocalContext.current
    var notice by remember { mutableStateOf(false) }
    val key = "group:$id"
    DisposableEffect(key) { Live.openChat = key; Push.clearNote(ctx, key); onDispose { if (Live.openChat == key) Live.openChat = null } }
    TalkScreen(
        title = name, subtitle = if (sup) num(members) + tr(" জন", " people") else tr("TQII অফিস", "TQII office"), onBack = onBack, signal = Live.group, load = { Site.posts(id) },
        names = mapOf("peer" to tr("প্রধান অ্যাডমিন", "Main admin")),
        sendText = if (!sup) null else ({ Site.post(id, it, notice); notice = false }), sendFile = if (!sup) null else ({ Site.post(id, null, false, it) }),
        lead = { Box(Modifier.size(40.dp).gloss(ToneBlue, 12.dp, 4.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Campaign, null, tint = Color.White, modifier = Modifier.size(22.dp)) } },
        actions = { Logo(38.dp) },
        readOnlyNote = if (sup) null else tr("শুধু প্রধান অ্যাডমিন লিখতে পারেন", "Only the main admin can write"),
        onDelete = if (sup) ({ Site.deletePost(it.studentId) }) else null,
        above = if (!sup) null else ({
            Row(verticalAlignment = Alignment.CenterVertically) {
                Chip(tr("নোটিশ", "Notice"), notice, tone = ToneGold) { notice = !notice }
                Spacer(Modifier.width(10.dp))
                Text(if (notice) tr("প্রথম লাইনটি নোটিশের শিরোনাম হবে", "The first line becomes the notice title") else tr("সবাই এই মেসেজ দেখবে", "Everyone sees this message"), color = Muted, fontSize = 12.sp)
            }
        })
    )
}

/** Shared message list and input, used in the chat pages and inside a class call. */
@Composable
fun ChatPanel(
    messages: List<ChatMsg>?, names: Map<String, String>, dark: Boolean, modifier: Modifier = Modifier, readOnly: Boolean = false, uploading: Boolean = false,
    onAttach: ((String) -> Unit)? = null, onLong: ((ChatMsg) -> Unit)? = null, above: (@Composable ColumnScope.() -> Unit)? = null,
    onVoice: ((ByteArray) -> Unit)? = null, onError: (String) -> Unit = {}, onSend: (String) -> Unit
) {
    var text by remember { mutableStateOf("") }
    var talking by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val newest = messages?.lastOrNull()
    LaunchedEffect(newest?.id) { if (newest != null && (list.firstVisibleItemIndex < 4 || newest.senderId == Api.userId)) list.animateScrollToItem(0) }
    Column(modifier) {
        if (messages == null) Loading(Modifier.weight(1f))
        else if (messages.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text(L.t("noMessages"), color = if (dark) Color(0xB3FFFFFF) else Muted) }
        else LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state = list, reverseLayout = true, contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Top)
        ) { items(messages.asReversed(), key = { it.id }) { Bubble(it, names, dark, onLong) } }
        if (readOnly) return@Column
        Column(Modifier.fillMaxWidth().background(if (dark) Navy2 else Color.White).padding(10.dp)) {
            if (above != null) { above(); Spacer(Modifier.height(8.dp)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onAttach != null && !talking) {
                    if (uploading) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), color = Blue, strokeWidth = 2.dp) }
                    else {
                        IconTile(Icons.Rounded.Image, L.t("photo"), size = 44.dp) { onAttach("image/*") }
                        Spacer(Modifier.width(6.dp))
                        IconTile(Icons.Rounded.AttachFile, L.t("document"), size = 44.dp) { onAttach("*/*") }
                    }
                    Spacer(Modifier.width(8.dp))
                }
                if (!talking) OutlinedTextField(
                    text, { text = it.take(2000) }, placeholder = { Text(if (uploading) L.t("uploading") else L.t("typeMessage"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.weight(1f), maxLines = 4, shape = RoundedCornerShape(22.dp),
                    colors = if (dark) OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Sky, unfocusedBorderColor = Navy3, cursorColor = Sky,
                        focusedPlaceholderColor = Color(0xB3FFFFFF), unfocusedPlaceholderColor = Color(0xB3FFFFFF)
                    ) else fieldColors()
                )
                if (!talking) Spacer(Modifier.width(8.dp))
                if (onVoice != null && text.isBlank() && !uploading) VoiceButton(if (talking) Modifier.weight(1f) else Modifier, onOpen = { talking = it }, onError = onError) { b, _ -> onVoice(b) }
                else IconTile(Icons.AutoMirrored.Rounded.Send, L.t("send"), ToneBlue, 48.dp) { if (text.isNotBlank()) { onSend(text.trim()); text = "" } }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Bubble(m: ChatMsg, names: Map<String, String>, dark: Boolean, onLong: ((ChatMsg) -> Unit)?) {
    if (m.tag == "call") {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(Modifier.panel(14.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val good = m.fileSize > 0
                Icon(if (good) Icons.Rounded.Call else Icons.Rounded.PhoneMissed, null, tint = if (good) Success else LiveRed, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                Text(m.body ?: "", color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold); Spacer(Modifier.width(8.dp))
                Text(stamp(m.createdAt), color = Muted, fontSize = 11.sp)
            }
        }
        return
    }
    val mine = m.senderId == Api.userId
    val notice = m.tag == "notice"
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        if (!mine) names[m.senderId]?.let { Text(it, Modifier.padding(start = 4.dp, bottom = 3.dp), fontSize = 12.sp, color = if (dark) Sky else BlueDeep, fontWeight = FontWeight.SemiBold) }
        val shape = RoundedCornerShape(18.dp, 18.dp, if (mine) 5.dp else 18.dp, if (mine) 18.dp else 5.dp)
        val light = mine || dark
        Column(
            Modifier.widthIn(max = 300.dp).clip(shape).then(
                if (mine) Modifier.background(BlueGradient) else if (dark) Modifier.background(Navy3) else Modifier.background(Color.White).border(1.dp, Line, shape)
            ).then(if (onLong != null) Modifier.combinedClickable(onLongClick = { onLong(m) }, onClick = {}) else Modifier).padding(horizontal = 11.dp, vertical = 9.dp)
        ) {
            if (m.tag != null && !notice) Text(m.tag, color = if (light) Sky else BlueDeep, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 2.dp))
            if (m.filePath != null) FileBubble(m, light)
            val body = m.body
            if (notice && body != null) {
                Box(Modifier.width(270.dp).clip(RoundedCornerShape(14.dp)).background(CardNavy)) {
                    Watermark(0.14f)
                    Column(Modifier.padding(14.dp)) {
                        Text(tr("নোটিশ", "Notice"), color = Sky, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Title(body.lines().first(), size = 19.sp, color = Color.White, maxLines = 4)
                    }
                }
                body.lines().drop(1).joinToString("\n").trim().takeIf { it.isNotEmpty() }?.let {
                    Text(it, color = if (light) Color.White else Ink, fontSize = 15.sp, modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 8.dp))
                }
            } else body?.let { Text(it, color = if (light) Color.White else Ink, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 2.dp)) }
        }
        Text(
            stamp(m.createdAt) + (if (m.seen >= 0) " · " + num(m.seen) + tr(" জন দেখেছেন", " have seen it") else ""),
            Modifier.padding(horizontal = 4.dp, vertical = 2.dp), fontSize = 11.sp, color = if (dark) Color(0xB3FFFFFF) else Muted
        )
    }
}

/** A file inside a chat bubble: photo preview or a file card; tap to open. */
@Composable
fun FileBubble(m: ChatMsg, light: Boolean) {
    if (Voice.isGone(m)) {
        Text((if (Voice.isVoice(m)) tr("ভয়েস", "Voice message") else tr("ছবি", "Picture")) + tr(": ${num(Voice.KEEP_DAYS)} দিন পর মুছে গেছে", ": ${num(Voice.KEEP_DAYS)} days are over, removed"), color = if (light) Sky else Muted, fontSize = 13.sp, modifier = Modifier.padding(2.dp))
        return
    }
    if (Voice.isVoice(m)) { VoiceNote(Modifier.padding(vertical = 2.dp), light) { Api.fileUrl(m.filePath!!) }; return }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isImage = m.fileMime?.startsWith("image/") == true
    val url by produceState<String?>(null, m.filePath) { value = try { Api.fileUrl(m.filePath!!) } catch (_: Exception) { null } }
    fun open() {
        scope.launch {
            val u = url ?: try { Api.fileUrl(m.filePath!!) } catch (_: Exception) { null } ?: return@launch
            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
    }
    if (isImage) {
        Box(Modifier.padding(bottom = 4.dp).size(220.dp, 180.dp).clip(RoundedCornerShape(12.dp)).background(Navy3).clickable { open() }, contentAlignment = Alignment.Center) {
            if (url != null) AsyncImage(model = url, contentDescription = m.fileName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else CircularProgressIndicator(Modifier.size(22.dp), color = Blue, strokeWidth = 2.dp)
        }
    } else {
        Row(
            Modifier.padding(bottom = 4.dp).widthIn(min = 200.dp).clip(RoundedCornerShape(12.dp))
                .background(if (light) Color(0x22FFFFFF) else BlueSoft).clickable { open() }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val icon = when {
                m.fileMime?.contains("pdf") == true -> Icons.Rounded.PictureAsPdf
                m.fileMime?.startsWith("audio/") == true -> Icons.Rounded.Audiotrack
                m.fileMime?.startsWith("video/") == true -> Icons.Rounded.Movie
                else -> Icons.Rounded.Description
            }
            Icon(icon, null, tint = if (light) Sky else BlueDeep, modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(m.fileName ?: "file", color = if (light) Mist else Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(sizeLabel(m.fileSize), color = if (light) Color(0x99FFFFFF) else Muted, fontSize = 11.sp)
            }
            Icon(Icons.Rounded.Download, L.t("open"), tint = if (light) Sky else BlueDeep)
        }
    }
}

fun sizeLabel(b: Long): String = when {
    b >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", b / 1048576.0)
    b >= 1024 -> "${b / 1024} KB"
    else -> "$b B"
}
