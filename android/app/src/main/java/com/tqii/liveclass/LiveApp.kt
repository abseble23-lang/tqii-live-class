package com.tqii.liveclass

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Everything the class app shows, loaded once and shared by its pages. */
class LiveData {
    var me by mutableStateOf(Api.me)
    var contacts by mutableStateOf<List<Contact>>(emptyList())
    var calls by mutableStateOf<List<CallInfo>>(emptyList())
    var talk by mutableStateOf(Talk(emptyList(), emptyList(), 0, null))
    /** The website's teacher page or student panel as data. */
    var panel by mutableStateOf<JSONObject?>(null)
    var panelError by mutableStateOf(false)
    /** Classes the main admin opened to me one by one. */
    var watch by mutableStateOf<List<WatchClass>>(emptyList())
    val report = ReportDraft()
    var loading by mutableStateOf(true)
    var error by mutableStateOf("")

    val kind get() = when { me?.isTeacher == true -> "teacher"; me?.isStudent == true -> "student"; else -> "other" }
    val active get() = calls.filter { it.status == "active" || it.status == "ringing" }
    fun mine(c: Contact) = me?.teacherId == c.teacherId || me?.studentId == c.studentId
    fun other(c: Contact) = if (me?.studentId == c.studentId) c.teacherName else c.studentName

    /** false = this login is no longer valid */
    suspend fun load(): Boolean {
        try {
            me = Api.loadMe()
            if (me == null || me?.active == false) { Api.logout(); return false }
            contacts = Api.contacts()
            calls = Api.recentCalls(40)
            ClassAlarm.save(me, contacts)
            if (kind != "student") watch = Site.watchList()
            error = ""
        } catch (e: Exception) {
            e.pass()
            if (!Api.loggedIn) return false
            error = L.t("netError")
        }
        loading = false
        return true
    }

    suspend fun loadTalk() { if (kind != "other") try { talk = Site.talk() } catch (e: Exception) { e.pass() } }

    suspend fun loadPanel() {
        if (kind == "other") return
        if (panel == null) panel = Site.last(kind)
        try { panel = Site.panel(kind); panelError = false } catch (e: Exception) { e.pass(); panelError = true }
    }
}

@Composable
fun LiveRoot(onLogout: () -> Unit) {
    val d = remember { LiveData() }
    val act = LocalContext.current as MainActivity
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf("home") }
    var stack by remember { mutableStateOf(listOf<Go>()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var ask by remember { mutableStateOf<Contact?>(null) }
    var note by remember { mutableStateOf("") }
    val go: (Go) -> Unit = { stack = stack + it }
    val back: () -> Unit = { stack = stack.dropLast(1) }

    RingPermissions()
    Inbox { type, r ->
        if (type == "INSERT" && r.optString("status") == "ringing" && r.optString("caller_id") != Api.userId) {
            val t = r.optString("teacher_id"); val s = r.optString("student_id")
            if (Api.me?.teacherId == t || Api.me?.studentId == s) {
                val c = d.contacts.firstOrNull { it.teacherId == t && it.studentId == s }
                Push.showIncoming(act.applicationContext, IncomingCall(r.optString("id"), t, s, c?.teacherName ?: "", c?.teacherName ?: "", c?.studentName ?: ""))
            }
        }
    }
    suspend fun load() { if (!d.load()) onLogout() }
    LaunchedEffect(Live.calls) { if (Live.calls > 0) load() }
    WhileOpen(30_000) { load() }
    LaunchedEffect(d.kind, Live.office, Live.group, stack.isEmpty()) { d.loadTalk() }
    LaunchedEffect(d.kind) { d.loadPanel() }
    WhileOpen(180_000) { d.loadPanel() }
    LaunchedEffect(note) { if (note.isNotEmpty()) { kotlinx.coroutines.delay(3500); note = "" } }

    // a call from the main admin that was already ringing when the app opened
    LaunchedEffect(d.talk.call) {
        d.talk.call?.let { Push.showIncoming(act.applicationContext, IncomingCall(it.optString("id"), "", "", it.optString("name"), "", "", office = true)) }
    }
    fun start(c: Contact) {
        if (busy != null) return
        busy = c.studentId
        scope.launch {
            try { act.openCall(Api.startCall(c.teacherId, c.studentId), c.teacherId, c.studentId, d.other(c), outgoing = true) } catch (e: Exception) { note = L.t("netError") }
            busy = null
        }
    }
    fun call(c: Contact) {
        val live = d.active.firstOrNull { it.teacherId == c.teacherId && it.studentId == c.studentId }
        when {
            live != null -> act.openCall(live.id, c.teacherId, c.studentId, d.other(c), outgoing = false)
            d.mine(c) && d.me?.isSuper != true && !isClassTime(c) -> ask = c
            else -> start(c)
        }
    }
    fun office(camera: Boolean) {
        if (busy != null) return
        busy = "office"
        scope.launch {
            try { act.openOffice(Site.startCall(null), tr("প্রধান অ্যাডমিন", "Main admin"), camera) } catch (e: Exception) { note = L.t("netError") }
            busy = null
        }
    }
    // opened from a notification
    LaunchedEffect(act.open, d.contacts, d.talk, d.loading) {
        val o = act.open ?: return@LaunchedEffect
        val p = o.split(":")
        when (p[0]) {
            // the class alarm: straight into this student's class
            "join" -> if (!d.loading) { act.open = null; d.contacts.firstOrNull { it.teacherId == p[1] && it.studentId == p[2] }?.let(::call) }
            "class" -> if (d.contacts.any { it.teacherId == p[1] && it.studentId == p[2] }) { stack = listOf(Go("chat", p[1], p[2])); act.open = null }
            "office" -> if (d.kind != "other") { stack = listOf(Go("office")); act.open = null }
            "group" -> if (d.talk.groups.any { it.optString("id") == p[1] }) { stack = listOf(Go("group", p[1])); act.open = null }
            else -> act.open = null
        }
    }

    val logout: () -> Unit = { scope.launch { Api.logout(); onLogout() } }
    val nav = Nav(go, back, { tab = it; stack = emptyList() }, ::call, { go(Go("chat", it.teacherId, it.studentId)) }, ::office,
        { w, call -> act.openCall(call, w.teacherId, w.studentId, "${w.teacher}, ${w.student}", outgoing = false) }, logout)

    val items = when (d.kind) {
        "teacher" -> listOf(
            NavItem("home", tr("হোম", "Home"), Icons.Rounded.Home), NavItem("report", tr("রিপোর্ট", "Report"), Icons.Rounded.AssignmentTurnedIn, reportsLeft(d.panel)),
            NavItem("class", tr("ক্লাস", "Classes"), Icons.Rounded.Videocam, d.active.size), NavItem("talk", tr("মেসেজ", "Messages"), Icons.AutoMirrored.Rounded.Chat, d.talk.unread),
            NavItem("me", tr("প্রোফাইল", "Profile"), Icons.Rounded.Person))
        "student" -> listOf(
            NavItem("home", tr("হোম", "Home"), Icons.Rounded.Home, d.active.size), NavItem("amal", tr("আমল", "Amal"), Icons.Rounded.VolunteerActivism, if (d.panel != null && d.panel?.optJSONObject("amal") == null) 1 else 0),
            NavItem("chat", tr("চ্যাট", "Chat"), Icons.AutoMirrored.Rounded.Chat), NavItem("lessons", tr("পড়া", "Lessons"), Icons.AutoMirrored.Rounded.MenuBook),
            NavItem("fee", tr("হাদিয়া", "Hadiya"), Icons.Rounded.AccountBalanceWallet))
        else -> listOf(NavItem("class", tr("ক্লাস", "Classes"), Icons.Rounded.Videocam), NavItem("me", tr("প্রোফাইল", "Profile"), Icons.Rounded.Person))
    }
    val at = if (items.any { it.key == tab }) tab else items[0].key

    Box(Modifier.fillMaxSize()) {
        Shell(stack.lastOrNull(), at, items, 2, { k ->
            // the student's chat is a full page, so the keyboard has room
            if (d.kind == "student" && k == "chat") d.contacts.firstOrNull { it.studentId == d.me?.studentId }?.let(nav.chat) ?: run { note = tr("এখনো শিক্ষক দেওয়া হয়নি।", "No teacher yet.") }
            else tab = k
        }, back, items[0].key, pageContent = { p ->
            when (p.kind) {
                "chat" -> d.contacts.firstOrNull { it.teacherId == p.id && it.studentId == p.sub }?.let { ChatScreen(it, back) } ?: Loading()
                "office" -> OfficeChat(Api.userId ?: "", "", d.kind, back) { office(it) }
                "group" -> d.talk.groups.firstOrNull { it.optString("id") == p.id }.let { g -> GroupChat(p.id, g?.optString("name") ?: "", g?.optInt("members") ?: 0, back) }
                "feedback" -> FeedbackPage(d, nav)
                "card" -> CardPage(d, nav)
                "mybook" -> BookReader(d.contacts.firstOrNull { it.studentId == d.me?.studentId }, back)
                else -> TeacherPage(p.kind, d, nav)
            }
        }) { t ->
            when {
                t == "class" -> ClassTab(d, nav, busy)
                t == "talk" -> TalkTab(d, nav, busy)
                t == "me" -> ProfileTab(d, nav)
                t == "report" -> ReportTab(d)
                d.kind == "student" -> StudentTab(t, d, nav, busy)
                d.kind == "teacher" -> TeacherHome(d, nav, busy)
                else -> ClassTab(d, nav, busy)
            }
        }
        if (note.isNotEmpty()) Toast(note)
    }
    ask?.let { c -> OutOfTimeSheet(c, d.other(c), onCall = { ask = null; start(c) }, onTell = { ask = null; go(Go("office")) }, onClose = { ask = null }) }
}

/** What pages may ask the app to do. */
class Nav(val open: (Go) -> Unit, val back: () -> Unit, val tab: (String) -> Unit, val call: (Contact) -> Unit, val chat: (Contact) -> Unit,
          val office: (camera: Boolean) -> Unit, val watch: (WatchClass, String) -> Unit, val logout: () -> Unit)

@Composable
fun BoxScope.Toast(text: String) = Text(
    text, color = Color.White, fontSize = 14.sp, textAlign = TextAlign.Center,
    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 104.dp)
        .clip(RoundedCornerShape(14.dp)).background(Navy).padding(horizontal = 18.dp, vertical = 11.dp)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutOfTimeSheet(c: Contact, name: String, onCall: () -> Unit, onTell: () -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color.White) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 22.dp, end = 22.dp, bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(64.dp).gloss(ToneGold, 20.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.MoreTime, null, tint = Color.White, modifier = Modifier.size(32.dp)) }
            Spacer(Modifier.height(14.dp))
            Title(tr("এখন ক্লাসের সময় নয়", "It is not class time"), size = 21.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                name + tr(", ক্লাসের সময় ", ", class time ") + time12(c.classTime) + " (" + daysLabel(c.classDays) + ")। " +
                    tr("এখন কল দিলে প্রধান অ্যাডমিনের কাছে সাথে সাথে নোটিশ যাবে।", "If you call now, the main admin is told at once."),
                color = Muted, textAlign = TextAlign.Center, fontSize = 15.sp
            )
            Spacer(Modifier.height(18.dp))
            MainButton(tr("তবু কল দিন", "Call anyway"), Modifier.fillMaxWidth(), icon = Icons.Rounded.Videocam, onClick = onCall)
            Spacer(Modifier.height(10.dp))
            SoftButton(tr("প্রধান অ্যাডমিনকে জানান", "Tell the main admin"), Modifier.fillMaxWidth(), Icons.AutoMirrored.Rounded.Chat, onClick = onTell)
            TextButton(onClick = onClose) { Text(L.t("cancel"), color = Muted, fontSize = 15.sp) }
        }
    }
}

// ---------------- Classes: people to call, and call history ----------------
@Composable
fun ClassTab(d: LiveData, nav: Nav, busy: String?) {
    var part by remember { mutableIntStateOf(0) }
    val today = todayKey()
    val sorted = d.contacts.sortedWith(compareBy({ c -> d.active.none { it.studentId == c.studentId && it.teacherId == c.teacherId } }, { today !in it.classDays }, { it.classTime ?: "99" }))
    Page(tr("ক্লাস", "Classes"), d.me?.name) {
        item { FullScreenBanner() }
        if (d.error.isNotEmpty()) item { Note(d.error, Tone.BAD) }
        item { Segments(listOf(L.t("myStudents"), L.t("calls")), part) { part = it } }
        if (d.loading) item { Loading() }
        else if (part == 0) {
            if (sorted.isEmpty() && d.watch.isEmpty()) item { AppCard { Text(tr("এখনো আপনার কোনো ছাত্র নেই। অফিস ছাত্র দিলে এখানে ভিডিও কলের বোতাম আসবে।", "You have no students yet. When the office gives you a student, the video call button appears here."), color = Muted) } }
            items(sorted, key = { it.teacherId + it.studentId }) { PersonCard(it, d, nav, busy, full = true) }
            watchPart(d.watch, nav.watch)
        } else {
            if (d.calls.isEmpty()) item { AppCard { Text(L.t("none"), color = Muted) } }
            items(d.calls, key = { it.id }) { CallRow(it, d.me) }
        }
    }
}

/** One student (or teacher) with chat and video call. Turns navy while the class is on. */
@Composable
fun PersonCard(c: Contact, d: LiveData, nav: Nav, busy: String?, full: Boolean = false) {
    val live = d.active.firstOrNull { it.teacherId == c.teacherId && it.studentId == c.studentId }
    val name = d.other(c)
    if (live != null) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(CardNavy).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                InitialAvatar(name, 46.dp); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Title(name, color = Color.White, maxLines = 1)
                    Text(if (live.status == "ringing") L.t("ringing") else tr("ক্লাস চলছে", "Class is on"), color = Sky, fontSize = 13.sp)
                }
                IconTile(Icons.AutoMirrored.Rounded.Chat, L.t("chat")) { nav.chat(c) }
            }
            Spacer(Modifier.height(12.dp))
            MainButton(L.t("join"), Modifier.fillMaxWidth(), icon = Icons.Rounded.Videocam) { nav.call(c) }
        }
        return
    }
    val today = todayKey() in c.classDays
    BoxWithConstraints { val small = maxWidth < 320.dp
    Row(Modifier.fillMaxWidth().panel(edge = if (full && today) Color(0xFF9DBDF7) else Line).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        InitialAvatar(name, 46.dp); Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Title(name)
            if (c.classTime != null) Line2(Icons.Rounded.Schedule, time12(c.classTime))
            if (full && c.classDays.isNotEmpty()) Text(daysLabel(c.classDays), color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!d.mine(c)) Text(c.teacherName, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(6.dp))
        IconTile(Icons.AutoMirrored.Rounded.Chat, L.t("chat")) { nav.chat(c) }
        Spacer(Modifier.width(8.dp))
        if (busy == c.studentId) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp) }
        else if (small) IconTile(Icons.Rounded.Videocam, L.t("call"), ToneBlue) { nav.call(c) }
        else MainButton(tr("কল", "Call"), icon = Icons.Rounded.Videocam) { nav.call(c) }
    }
    }
}

@Composable
fun CallRow(c: CallInfo, me: Me?) {
    val mine = c.callerId == Api.userId
    val other = if (me?.studentId == c.studentId) c.teacherName else c.studentName
    val (icon, color, label) = when (c.status) {
        "missed", "declined" -> Triple(Icons.AutoMirrored.Rounded.CallMissed, LiveRed, L.t(if (c.status == "missed") "missed" else "declined"))
        "active", "ringing" -> Triple(Icons.Rounded.Videocam, LiveRed, L.t("live"))
        else -> Triple(if (mine) Icons.AutoMirrored.Rounded.CallMade else Icons.AutoMirrored.Rounded.CallReceived, Success,
            if (c.status == "cancelled") L.t("cancelled") else "${num(maxOf(c.teacherMinutes, c.studentMinutes))} ${L.t("minutesShort")}")
    }
    Row(Modifier.fillMaxWidth().panel(18.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        InitialAvatar(other, 42.dp); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Title(other, size = 16.sp, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = color, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(4.dp))
                Text("$label · ${fmtTime(c.createdAt)}", fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (c.reported) Icon(Icons.Rounded.TaskAlt, L.t("reported"), tint = Success, modifier = Modifier.size(19.dp))
    }
}

// ---------------- Messages: main admin, groups, students ----------------
/** With [onVideo] (the student's home) the call button is wide and says whom it calls; video and message stand below it. */
@Composable
fun MainAdminCard(unread: Int, busy: Boolean, onCall: () -> Unit, onVideo: (() -> Unit)? = null, onChat: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Box(Modifier.fillMaxWidth().clip(shape).background(CardNavy).border(1.5.dp, Brush.linearGradient(listOf(Color(0xFFFFE39A), Color(0xFFE5A21F), Color(0x66E5A21F))), shape)) {
        Watermark(0.12f)
        Column(Modifier.fillMaxWidth().padding(15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MainAdminBadge(50); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Title(tr("প্রধান অ্যাডমিন", "Main admin"), Modifier.weight(1f, fill = false), size = 18.sp, color = Color.White, maxLines = 1)
                        Spacer(Modifier.width(6.dp)); Icon(Icons.Rounded.Verified, null, tint = Color(0xFFFFCB5C), modifier = Modifier.size(18.dp))
                    }
                    Text(tr("যেকোনো সময় কল ও মেসেজ করুন", "Call or message any time"), color = Sky, fontSize = 13.sp)
                }
                if (unread > 0) Badge(unread)
            }
            Spacer(Modifier.height(14.dp))
            if (onVideo != null) { MainButton(tr("প্রধান অ্যাডমিনকে কল দিন", "Call the main admin"), Modifier.fillMaxWidth(), loading = busy, icon = Icons.Rounded.Call, onClick = onCall); Spacer(Modifier.height(10.dp)) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val s = RoundedCornerShape(16.dp)
                if (onVideo == null) MainButton(L.t("call"), Modifier.weight(1f), loading = busy, icon = Icons.Rounded.Call, onClick = onCall)
                else Row(Modifier.weight(1f).tap(enabled = !busy, onClick = onVideo).height(46.dp).clip(s).background(Color(0x26FFFFFF)).border(1.dp, Color(0x40FFFFFF), s),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Videocam, null, tint = Color.White, modifier = Modifier.size(19.dp)); Spacer(Modifier.width(7.dp))
                    Title(tr("ভিডিও কল", "Video call"), size = 16.sp, color = Color.White, maxLines = 1)
                }
                Row(Modifier.weight(1f).tap(onClick = onChat).height(46.dp).clip(s).background(Color(0x26FFFFFF)).border(1.dp, Color(0x40FFFFFF), s),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Rounded.Chat, null, tint = Color.White, modifier = Modifier.size(19.dp)); Spacer(Modifier.width(7.dp))
                    Title(tr("মেসেজ", "Message"), size = 16.sp, color = Color.White, maxLines = 1)
                }
            }
        }
    }
}

/** A row in a list of chats. */
@Composable
fun TalkRow(lead: @Composable () -> Unit, name: String, last: String?, at: String?, unread: Int, onClick: () -> Unit, side: (@Composable RowScope.() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).panel(18.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        lead(); Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Title(name, size = 16.sp, maxLines = if (side != null) 2 else 1)
            if (!last.isNullOrBlank()) Text(last.replace("\n", " "), color = if (unread > 0) Ink else Muted, fontSize = 13.sp, fontWeight = if (unread > 0) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (side != null && (at != null || unread > 0)) Row(verticalAlignment = Alignment.CenterVertically) {
                if (unread > 0) { Badge(unread, color = Blue); Spacer(Modifier.width(6.dp)) }
                if (at != null) Text(at, color = Muted, fontSize = 11.sp, maxLines = 1)
            }
        }
        Spacer(Modifier.width(8.dp))
        if (side == null) Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (at != null) Text(at, color = Muted, fontSize = 11.sp)
            if (unread > 0) Badge(unread, color = Blue)
        } else { Row(horizontalArrangement = Arrangement.spacedBy(6.dp), content = side) }
    }
}

fun whenOf(o: JSONObject): String? = o.str("last_at")?.let { fmtTime(Api.parseTime(it)) }

@Composable
fun GroupIcon(i: Int, size: Int = 46) = Box(Modifier.size(size.dp).gloss(listOf(ToneBlue, ToneViolet, ToneCyan)[i % 3], (size * 0.3f).dp, 4.dp), contentAlignment = Alignment.Center) {
    Icon(Icons.Rounded.Campaign, null, tint = Color.White, modifier = Modifier.size((size * 0.54f).dp))
}

@Composable
fun TalkTab(d: LiveData, nav: Nav, busy: String?) {
    Page(tr("মেসেজ", "Messages"), d.me?.name) {
        if (d.me?.isSuper != true) item {
            MainAdminCard(d.talk.people.sumOf { it.optInt("unread") }, busy == "office", { nav.office(false) }) { nav.open(Go("office")) }
        }
        if (d.talk.groups.isNotEmpty()) {
            item { SectionTitle(tr("গ্রুপ", "Groups")) }
            items(d.talk.groups, key = { it.optString("id") }) { g ->
                TalkRow({ GroupIcon(d.talk.groups.indexOf(g)) }, g.optString("name"), g.str("last_body"), whenOf(g), g.optInt("unread"), { nav.open(Go("group", g.optString("id"))) })
            }
        }
        item { SectionTitle(L.t("myStudents")) }
        val mine = d.contacts.filter { d.mine(it) }
        if (mine.isEmpty()) item { AppCard { Text(L.t("none"), color = Muted) } }
        items(mine, key = { "s" + it.studentId }) { c ->
            TalkRow({ InitialAvatar(c.studentName, 46.dp) }, c.studentName, (time12(c.classTime) + "  " + daysLabel(c.classDays)).trim(), null, 0, { nav.chat(c) }) {
                IconTile(Icons.Rounded.Videocam, L.t("call"), size = 40.dp) { nav.call(c) }
            }
        }
    }
}

// ---------------- Profile ----------------
@Composable
fun ProfileTab(d: LiveData, nav: Nav) {
    val ctx = LocalContext.current
    val p = d.panel
    val count = p?.optInt("studentsCount") ?: 0
    Column(Modifier.fillMaxSize().background(Mist)) {
        val own = p?.optJSONObject("mine") != null
        BrandHeader(ownName(d, (p?.str("honor")?.plus(" ") ?: "") + (d.me?.name ?: "")), when (d.kind) {
            "teacher" -> L.t("teacher") + if (count > 0) ", " + num(count) + tr(" জন শিক্ষার্থী", " students") else ""
            "student" -> L.t("student"); else -> L.t("admins")
        }, lead = { OwnFace(d, d.me?.name ?: "", 52.dp, if (own) ({ nav.open(Go("card")) }) else null) }, actions = { Logo(38.dp) })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            FullScreenBanner()
            if (own) SettingRow(Icons.Rounded.Person, tr("আমার প্রোফাইল", "My profile")) { nav.open(Go("card")) }
            if (d.kind == "teacher") {
                SettingRow(Icons.Rounded.Alarm, tr("ক্লাসের অ্যালার্ম", "Class alarm")) { nav.open(Go("alarms")) }
                SettingRow(Icons.Rounded.CalendarMonth, tr("আমার সাপ্তাহিক রুটিন", "My weekly routine")) { nav.open(Go("routine")) }
                SettingRow(Icons.Rounded.Schedule, tr("আমার সময়সূচি", "My free hours")) { nav.open(Go("schedule")) }
                SettingRow(Icons.Rounded.AccountBalanceWallet, tr("আমার হাদিয়া", "My hadiya")) { nav.open(Go("hadiya")) }
                SettingRow(Icons.AutoMirrored.Rounded.MenuBook, tr("TQII কায়দা অ্যাপ", "TQII Qaida app")) { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("${Site.HOME}/qaida-app"))) }
            }
            LanguageRow()
            SettingRow(Icons.AutoMirrored.Rounded.Logout, L.t("logout"), danger = true, onClick = nav.logout)
            p?.str("whatsapp")?.let { Text(tr("প্রশ্ন বা পরিবর্তনের জন্য অফিস: ", "Questions or changes, office: ") + it, color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
            VersionLine()
        }
    }
}

@Composable
fun LanguageRow() = Row(Modifier.fillMaxWidth().panel(18.dp).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
    RowIcon(Icons.Rounded.Translate); Spacer(Modifier.width(12.dp))
    Title(L.t("language"), Modifier.weight(1f), size = 16.sp)
    LangSwitch()
}

@Composable
fun RowIcon(icon: ImageVector, danger: Boolean = false) = Box(
    Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(if (danger) Tone.BAD.bg else BlueSoft), contentAlignment = Alignment.Center
) { Icon(icon, null, tint = if (danger) LiveRed else BlueDeep, modifier = Modifier.size(22.dp)) }

@Composable
fun SettingRow(icon: ImageVector, label: String, danger: Boolean = false, badge: Int = 0, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).panel(18.dp).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
        RowIcon(icon, danger); Spacer(Modifier.width(12.dp))
        Title(label, Modifier.weight(1f), size = 16.sp, color = if (danger) LiveRed else Ink)
        if (badge > 0) { Badge(badge); Spacer(Modifier.width(6.dp)) }
        Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
    }
}

/** Label on the left, value on the right; the value wraps instead of running into the label. */
@Composable
fun Pair2(label: String, value: String, line: Boolean = true) {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Muted, fontSize = 14.sp); Spacer(Modifier.width(12.dp))
            Text(value, Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
        }
        if (line) HorizontalDivider(color = Line)
    }
}

/** Shown when the website part can't be reached and nothing was saved from before. */
@Composable
fun PanelMissing(d: LiveData) {
    val scope = rememberCoroutineScope()
    if (!d.panelError) { Loading(); return }
    AppCard {
        Text(tr("তথ্য আনা যায়নি। ইন্টারনেট দেখে আবার চেষ্টা করুন।", "Couldn't load. Check the internet and try again."), color = Muted)
        Spacer(Modifier.height(10.dp))
        SoftButton(L.t("tryAgain"), icon = Icons.Rounded.Refresh) { d.panelError = false; scope.launch { d.loadPanel() } }
    }
}
