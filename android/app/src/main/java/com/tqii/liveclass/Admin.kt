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
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

import kotlinx.coroutines.delay

/** Data shared by the admin screens (all from the website database). */
class AdminData {
    var contacts by mutableStateOf<List<Contact>>(emptyList())
    var calls by mutableStateOf<List<CallInfo>>(emptyList())
    var students by mutableStateOf<List<StudentRow>>(emptyList())
    var people by mutableStateOf<List<Person>>(emptyList())
    var access by mutableStateOf<Set<String>>(emptySet())
    var talk by mutableStateOf(Talk(emptyList(), emptyList(), 0, null))
    var loading by mutableStateOf(true)
    var error by mutableStateOf("")
    val live get() = calls.filter { it.status == "active" || it.status == "ringing" }

    suspend fun load() {
        try {
            if (Api.me == null) Api.loadMe()
            contacts = Api.contacts()
            calls = Api.recentCalls(100)
            students = Api.students()
            people = Api.people()
            access = try { Api.accessList() } catch (e: Exception) { e.pass(); emptySet() }
            error = ""
        } catch (e: Exception) { e.pass(); error = L.t("netError") }
        loading = false
    }

    suspend fun loadTalk() { if (Api.me?.isSuper == true) try { talk = Site.talk() } catch (e: Exception) { e.pass() } }
}

fun errText(e: Exception): String {
    val code = e.message ?: ""
    val t = L.t("err_$code")
    return if (t != "err_$code") t else if (e is ApiException) code.take(120) else L.t("netError")
}

/** What admin pages may ask the app to do. */
class AdminNav(val open: (Go) -> Unit, val back: () -> Unit, val panel: (String) -> Unit, val join: (CallInfo) -> Unit, val callClass: (Contact) -> Unit,
               val chat: (String, String) -> Unit, val callPerson: (id: String, name: String, camera: Boolean) -> Unit, val say: (String) -> Unit, val reload: () -> Unit, val logout: () -> Unit)

@Composable
fun AdminRoot(onLogout: () -> Unit) {
    val d = remember { AdminData() }
    val scope = rememberCoroutineScope()
    val act = LocalContext.current as MainActivity
    var tab by remember { mutableStateOf("live") }
    var stack by remember { mutableStateOf(listOf<Go>()) }
    var toast by remember { mutableStateOf("") }
    val web = remember { PanelState() }
    val sup = Api.me?.isSuper == true

    RingPermissions()
    Inbox { _, _ -> }
    WhileOpen(30_000) { d.load(); d.loadTalk() }
    LaunchedEffect(Live.calls) { if (Live.calls > 0) { delay(300); d.load() } }
    LaunchedEffect(Live.office, Live.group, Live.alerts, stack.isEmpty(), d.loading) { delay(150); d.loadTalk() }
    LaunchedEffect(toast) { if (toast.isNotEmpty()) { delay(2600); toast = "" } }
    LaunchedEffect(d.talk.call) {
        d.talk.call?.let { Push.showIncoming(act.applicationContext, IncomingCall(it.optString("id"), "", "", it.optString("name"), "", "", office = true)) }
    }
    LaunchedEffect(act.open, d.contacts, d.talk) {
        val p = (act.open ?: return@LaunchedEffect).split(":")
        when (p[0]) {
            "class" -> if (d.contacts.isNotEmpty()) { stack = listOf(Go("chat", p[1], p[2])); act.open = null }
            "office" -> if (d.talk.people.isNotEmpty()) { stack = listOf(Go("office", p[1])); act.open = null }
            "alerts" -> { stack = listOf(Go("alerts")); act.open = null }
            "meet" -> { stack = listOf(Go("interview")); act.open = null }
            else -> act.open = null
        }
    }

    val nav = AdminNav(
        open = { stack = stack + it }, back = { stack = stack.dropLast(1) },
        panel = { web.go(it); stack = emptyList(); tab = "manage" },
        join = { c -> act.openCall(c.id, c.teacherId, c.studentId, "${c.teacherName}, ${c.studentName}", outgoing = false) },
        callClass = { c -> scope.launch { try { act.openCall(Api.startCall(c.teacherId, c.studentId), c.teacherId, c.studentId, "${c.teacherName}, ${c.studentName}", outgoing = true) } catch (e: Exception) { toast = errText(e) } } },
        chat = { t, s -> stack = stack + Go("chat", t, s) },
        callPerson = { id, name, camera -> scope.launch { try { act.openOffice(Site.startCall(id), name, camera) } catch (e: Exception) { toast = errText(e) } } },
        say = { toast = it }, reload = { scope.launch { d.load(); d.loadTalk() } },
        logout = { scope.launch { Api.logout(); Panel.clearSession(); web.web?.destroy(); web.web = null; onLogout() } }
    )
    // a call started or joined on the panel's pages opens in the app's own call screen
    web.onRoom = { u ->
        val id = u.getQueryParameter("c") ?: ""
        scope.launch {
            try {
                val c = Site.room(u.getQueryParameter("k") ?: "", id)
                val mine = c?.optString("caller_id") == Api.userId && c?.optString("status") == "ringing"
                when {
                    c == null -> { toast = tr("কলটি আর চালু নেই।", "This call is no longer on."); web.stale = false; web.reload() }
                    c.has("guest_name") -> act.openOffice(id, c.optString("guest_name"), camera = true, outgoing = false, meet = true)
                    c.has("teacher_id") -> {
                        val t = c.optString("teacher_id"); val s = c.optString("student_id")
                        val p = d.contacts.firstOrNull { it.teacherId == t && it.studentId == s }
                        act.openCall(id, t, s, p?.let { "${it.teacherName}, ${it.studentName}" } ?: L.t("liveClasses"), outgoing = mine)
                    }
                    else -> act.openOffice(id, d.talk.people.firstOrNull { it.optString("id") == c.optString("peer_profile") }?.optString("name") ?: "",
                        camera = u.getQueryParameter("v") == "1", outgoing = mine)
                }
            } catch (e: Exception) { e.pass(); toast = errText(e); web.stale = false; web.reload() }
        }
    }
    val items = listOf(
        NavItem("live", L.t("liveClasses"), Icons.Rounded.Sensors, d.live.size),
        if (sup) NavItem("talk", tr("মেসেজ", "Messages"), Icons.AutoMirrored.Rounded.Chat, d.talk.unread) else NavItem("logins", L.t("studentLogins"), Icons.Rounded.Groups),
        NavItem("manage", L.t("manage"), Icons.Rounded.Dashboard), NavItem("calls", L.t("calls"), Icons.Rounded.History), NavItem("more", L.t("settings"), Icons.Rounded.Settings)
    )
    Box(Modifier.fillMaxSize()) {
        Shell(stack.lastOrNull(), tab, items, 2, { tab = it }, nav.back, "live", pageContent = { p ->
            when (p.kind) {
                "chat" -> d.contacts.firstOrNull { it.teacherId == p.id && it.studentId == p.sub }?.let { ChatScreen(it, nav.back) } ?: Page(L.t("chat"), onBack = nav.back) { item { if (d.loading) Loading() else EmptyCard() } }
                "office" -> d.talk.people.firstOrNull { it.optString("id") == p.id }.let { o ->
                    val name = o?.optString("name") ?: ""
                    OfficeChat(p.id, name, o?.optString("kind") ?: "teacher", nav.back) { nav.callPerson(p.id, name, it) }
                }
                "group" -> d.talk.groups.firstOrNull { it.optString("id") == p.id }.let { g -> GroupChat(p.id, g?.optString("name") ?: "", g?.optInt("members") ?: 0, nav.back) }
                "groupEdit" -> GroupEdit(d, p.id, nav)
                "alerts" -> AlertsPage(d, nav)
                "interview" -> InterviewPage(nav)
                "access" -> AdminAccess(d, nav)
                else -> AdminStudents(d, nav, back = true)
            }
        }) { t ->
            when (t) {
                "live" -> AdminLive(d, nav)
                "talk" -> AdminTalk(d, nav)
                "logins" -> AdminStudents(d, nav, back = false)
                "calls" -> AdminCalls(d, nav)
                "manage" -> Column(Modifier.fillMaxSize()) {
                    // drawn after the web page, so the page can never cover it
                    Box(Modifier.zIndex(1f)) {
                        BrandHeader(L.t("adminTagline"), adminRole(), actions = {
                            HeadButton(Icons.Rounded.OpenInBrowser, L.t("openInBrowser")) { web.openOutside(act) }
                            HeadButton(Icons.Rounded.Refresh, L.t("refresh")) { web.reload() }
                        })
                    }
                    AdminPanelWeb(web)
                }
                else -> AdminMore(d, nav)
            }
        }
        if (toast.isNotEmpty()) Toast(toast)
    }
}

private fun adminRole() = if (Api.me?.isSuper == true) tr("প্রধান অ্যাডমিন", "Main admin") else L.t("admins")

@Composable
fun EmptyCard(text: String = L.t("none")) = AppCard { Text(text, Modifier.fillMaxWidth(), color = Muted, textAlign = TextAlign.Center) }

// ---------------- Home: live now, tools, today ----------------
@Composable
private fun AdminLive(d: AdminData, nav: AdminNav) {
    val sup = Api.me?.isSuper == true
    val today = todayKey()
    val todays = d.contacts.filter { it.status == "active" && today in it.classDays }.sortedBy { it.classTime ?: "99" }
    Column(Modifier.fillMaxSize().background(Mist)) {
        BrandHeader("TQII Admin", adminRole(), actions = { HeadButton(Icons.Rounded.Refresh, L.t("refresh"), nav.reload) }, below = {
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Stat(Icons.Rounded.Sensors, d.live.size, L.t("liveNow")); Stat(Icons.Rounded.Today, todays.size, L.t("todayClasses")); Stat(Icons.Rounded.Groups, d.students.count { it.status == "active" }, L.t("totalStudents"))
            }
        })
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 14.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { FullScreenBanner() }
            if (d.error.isNotEmpty()) item { Note(d.error, Tone.BAD) }
            items(d.live, key = { "l" + it.id }) { c ->
                Row(Modifier.fillMaxWidth().panel(edge = Color(0xFFF2B8BC)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { StatusPill(c.status); Spacer(Modifier.width(8.dp)); Text(num(c.inCall) + " " + L.t("inCall"), color = Muted, fontSize = 12.sp) }
                        Spacer(Modifier.height(5.dp)); Title(c.teacherName, size = 18.sp, maxLines = 1)
                        Text("→ " + c.studentName, color = Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(10.dp)); MainButton(L.t("joinNow")) { nav.join(c) }
                }
            }
            item {
                Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    BigTile(Icons.Rounded.Dashboard, L.t("manage"), ToneBlue, Modifier.weight(1f).fillMaxHeight()) { nav.panel("") }
                    BigTile(Icons.Rounded.VerifiedUser, L.t("access"), ToneNavy, Modifier.weight(1f).fillMaxHeight()) { nav.open(Go("access")) }
                }
            }
            if (sup) item {
                Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    BigTile(Icons.Rounded.Visibility, tr("তদারকি", "Supervision"), ToneRed, Modifier.weight(1f).fillMaxHeight(), d.talk.alerts) { nav.open(Go("alerts")) }
                    BigTile(Icons.Rounded.VideoCall, tr("ইন্টারভিউ", "Interview"), ToneGold, Modifier.weight(1f).fillMaxHeight()) { nav.open(Go("interview")) }
                }
            }
            item {
                Row {
                    val w = Modifier.weight(1f)
                    GridTile(Icons.Rounded.AssignmentTurnedIn, tr("ক্লাস রিপোর্ট", "Class reports"), ToneBlue, w) { nav.panel("/reports") }
                    GridTile(Icons.Rounded.Groups, L.t("studentLogins"), ToneNavy, w) { nav.open(Go("logins")) }
                    GridTile(Icons.Rounded.GppMaybe, tr("চ্যাট সতর্কতা", "Chat warnings"), ToneGold, w) { nav.panel("/chat-alerts") }
                    GridTile(Icons.Rounded.MarkEmailUnread, tr("ছাত্রদের মেসেজ", "Students' messages"), ToneViolet, w) { nav.panel("/student-messages") }
                }
            }
            item {
                Row {
                    val w = Modifier.weight(1f)
                    GridTile(Icons.Rounded.VolunteerActivism, tr("আমল রিপোর্ট", "Amal reports"), ToneGreen, w) { nav.panel("/amal") }
                    GridTile(Icons.Rounded.EmojiEvents, tr("শিক্ষকের মার্ক", "Teacher marks"), ToneCyan, w) { nav.panel("/marks") }
                    GridTile(Icons.Rounded.AccountBalanceWallet, tr("শিক্ষকের হাদিয়া", "Teacher hadiya"), ToneNavy, w) { nav.panel("/payroll") }
                    GridTile(Icons.Rounded.Star, tr("অভিভাবক রিভিউ", "Guardian reviews"), ToneBlue, w) { nav.panel("/reviews") }
                }
            }
            item { SectionTitle(L.t("todayClasses")) }
            if (d.loading) item { Loading() } else if (todays.isEmpty()) item { EmptyCard() }
            items(todays, key = { "t" + it.teacherId + it.studentId }) { c ->
                Row(Modifier.fillMaxWidth().panel(18.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Title(c.studentName, maxLines = 1); Line2(Icons.Rounded.Person, c.teacherName); Line2(Icons.Rounded.Schedule, time12(c.classTime))
                    }
                    Spacer(Modifier.width(8.dp)); IconTile(Icons.AutoMirrored.Rounded.Chat, L.t("chat")) { nav.chat(c.teacherId, c.studentId) }
                    Spacer(Modifier.width(8.dp)); IconTile(Icons.Rounded.Videocam, L.t("call"), ToneBlue) { nav.callClass(c) }
                }
            }
        }
    }
}

@Composable
private fun RowScope.Stat(icon: ImageVector, n: Int, label: String) {
    val s = RoundedCornerShape(16.dp)
    Column(Modifier.weight(1f).clip(s).background(Color(0x24FFFFFF)).border(1.dp, Color(0x3DFFFFFF), s).padding(horizontal = 11.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Title(num(n), Modifier.weight(1f), size = 25.sp, color = Color.White, maxLines = 1); Icon(icon, null, tint = Sky, modifier = Modifier.size(18.dp)) }
        Text(label, color = Sky, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------- Supervision: calls and messages outside class time ----------------
@Composable
private fun AlertsPage(d: AdminData, nav: AdminNav) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<JSONObject>?>(null) }
    suspend fun load() { try { list = Site.alerts() } catch (e: Exception) { e.pass(); if (list == null) list = emptyList(); nav.say(errText(e)) } }
    LaunchedEffect(Live.alerts, Live.calls) { load() }
    fun seen(id: String?) = scope.launch { try { Site.reviewed(id); load(); d.loadTalk() } catch (e: Exception) { nav.say(errText(e)) } }
    val fresh = list.orEmpty().count { !it.optBoolean("reviewed") }
    Page(tr("তদারকি", "Supervision"), tr("ক্লাসের সময়ের বাইরের কল ও মেসেজ", "Calls and messages outside class time"), onBack = nav.back, actions = { if (fresh > 0) Badge(fresh) }) {
        item { Text(tr("ক্লাসের সময়: শুরুর ১৫ মিনিট আগে থেকে ১ ঘণ্টা পর পর্যন্ত। কল বা মেসেজ আটকায় না, শুধু আপনাকে জানায়।", "Class time is from 15 minutes before to 1 hour after the start. Nothing is blocked, you are only told."), color = Muted, fontSize = 13.sp) }
        if (fresh > 1) item { SoftButton(tr("সবগুলো দেখা হয়েছে", "Mark all as seen"), Modifier.fillMaxWidth(), Icons.Rounded.DoneAll) { seen(null) } }
        if (list == null) { item { Loading() }; return@Page }
        if (list!!.isEmpty()) item { EmptyCard(tr("নতুন কিছু নেই", "Nothing new")) }
        items(list!!, key = { it.optString("id") }) { a ->
            val call = a.optString("kind") == "call"
            val on = a.optString("call_status") in setOf("active", "ringing")
            val done = a.optBoolean("reviewed")
            AppCard(edge = if (done) Line else Color(0xFFEFC466)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).gloss(if (call) ToneRed else ToneGold, 14.dp, 3.dp), contentAlignment = Alignment.Center) { Icon(if (call) Icons.Rounded.Call else Icons.AutoMirrored.Rounded.Chat, null, tint = Color.White, modifier = Modifier.size(23.dp)) }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Title(if (call) tr("ক্লাসের সময়ের বাইরে কল", "Call outside class time") else tr("ক্লাসের সময়ের বাইরে মেসেজ", "Message outside class time"), size = 16.sp)
                        Text(fmtTime(Api.parseTime(a.optString("last_at"))), color = Muted, fontSize = 12.sp)
                    }
                    if (on) Pill(tr("চলছে", "On now"), Tone.BAD) else if (done) Pill(tr("দেখা হয়েছে", "Seen"), Tone.OK)
                }
                Spacer(Modifier.height(10.dp))
                val t = a.optString("teacher_name"); val s = a.optString("student_name")
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Mist).padding(12.dp)) {
                    Text(if (a.optString("by_role") == "teacher") "$t → $s" else "$s → $t", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    a.str("class_time")?.let { Text(tr("ক্লাসের সময় ", "Class time ") + time12(it) + " (" + daysLabel(a.optJSONArray("class_days")?.let { x -> (0 until x.length()).map(x::getString) } ?: emptyList()) + ")", color = Muted, fontSize = 13.sp) }
                    if (a.optInt("times") > 1) Text(num(a.optInt("times")) + if (call) tr("টি কল", " calls") else tr("টি মেসেজ", " messages"), color = Muted, fontSize = 13.sp)
                }
                Spacer(Modifier.height(10.dp))
                if (on) MainButton(tr("ঢুকে দেখুন", "Go in and see"), Modifier.fillMaxWidth(), icon = Icons.Rounded.Visibility) {
                    d.calls.firstOrNull { it.id == a.optString("call_id") }?.let(nav.join) ?: nav.reload()
                } else Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    SoftButton(tr("মেসেজ দেখুন", "See messages"), Modifier.weight(1f)) {
                        scope.launch { try { Site.alertPair(a.optString("id"))?.let { nav.chat(it.first, it.second) } } catch (e: Exception) { nav.say(errText(e)) } }
                    }
                    if (!done) SoftButton(tr("দেখা হয়েছে", "Seen"), Modifier.weight(1f)) { seen(a.optString("id")) }
                }
            }
        }
    }
}

// ---------------- Messages: anyone, any time; groups ----------------
@Composable
private fun AdminTalk(d: AdminData, nav: AdminNav, first: Int = 0) {
    var part by remember { mutableIntStateOf(first) }
    var q by remember { mutableStateOf("") }
    Page(tr("মেসেজ", "Messages"), adminRole()) {
        item { Segments(listOf(L.t("teacher"), L.t("student"), tr("গ্রুপ", "Groups")), part) { part = it } }
        if (part == 2) {
            items(d.talk.groups, key = { it.optString("id") }) { g ->
                val id = g.optString("id")
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GroupIcon(d.talk.groups.indexOf(g)); Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) { Title(g.optString("name")); Line2(Icons.Rounded.Groups, num(g.optInt("members")) + tr(" জন", " people")) }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        MainButton(tr("মেসেজ পাঠান", "Send message"), Modifier.weight(2.2f), icon = Icons.AutoMirrored.Rounded.Send) { nav.open(Go("group", id)) }
                        SoftButton(tr("সদস্য", "Members"), Modifier.weight(1f)) { nav.open(Go("groupEdit", id)) }
                    }
                }
            }
            item {
                val n = d.talk.groups.size
                if (n < 3) Row(Modifier.fillMaxWidth().tap { nav.open(Go("groupEdit")) }.panel(edge = Color(0xFF9DBDF7)).padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).gloss(ToneCyan, 14.dp, 3.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Add, null, tint = Color.White) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) { Title(tr("নতুন গ্রুপ খুলুন", "Open a new group")); Text(tr("৩টির মধ্যে ${num(n)}টি খোলা আছে", "$n of 3 are open"), color = Muted, fontSize = 13.sp) }
                } else Note(tr("সর্বোচ্চ ৩টি গ্রুপ খোলা আছে। নতুন খুলতে হলে আগে একটি মুছুন।", "All 3 groups are in use. Delete one to open another."))
            }
            return@Page
        }
        item { SearchField(q) { q = it } }
        val kind = if (part == 0) "teacher" else "student"
        val list = d.talk.people.filter { it.optString("kind") == kind && (q.isBlank() || it.optString("name").contains(q.trim(), true)) }
        if (list.isEmpty()) item { EmptyCard(if (q.isBlank()) tr("লগইন আছে এমন কেউ এখনো নেই।", "Nobody here has a login yet.") else L.t("none")) }
        items(list, key = { it.optString("id") }) { o ->
            val id = o.optString("id"); val name = o.optString("name")
            TalkRow({ InitialAvatar(name, 46.dp) }, name, o.str("last_body"), whenOf(o), o.optInt("unread"), { nav.open(Go("office", id)) }) {
                IconTile(Icons.Rounded.Call, L.t("call"), size = 40.dp) { nav.callPerson(id, name, false) }
                IconTile(Icons.Rounded.Videocam, tr("ভিডিও কল", "Video call"), size = 40.dp) { nav.callPerson(id, name, true) }
            }
        }
    }
}

@Composable
private fun SearchField(q: String, onChange: (String) -> Unit) = OutlinedTextField(
    q, onChange, Modifier.fillMaxWidth(), placeholder = { Text(L.t("search"), color = Muted) }, singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null, tint = Blue) }, shape = RoundedCornerShape(16.dp), colors = fieldColors()
)

@Composable
private fun GroupEdit(d: AdminData, id: String, nav: AdminNav) {
    val scope = rememberCoroutineScope()
    val g = remember { d.talk.groups.firstOrNull { it.optString("id") == id } }
    var name by remember { mutableStateOf(g?.optString("name") ?: "") }
    var all by remember { mutableStateOf(g?.optBoolean("all_teachers") ?: true) }
    var picked by remember { mutableStateOf<Set<String>?>(if (g == null) emptySet() else null) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var ask by remember { mutableStateOf(false) }
    LaunchedEffect(id) { if (g != null) picked = try { Site.members(id) } catch (e: Exception) { e.pass(); err = errText(e); emptySet() } }
    fun save(work: suspend () -> Unit) {
        busy = true; err = ""
        scope.launch {
            try { work(); d.loadTalk(); nav.say(L.t("saved")); nav.back() }
            catch (e: Exception) { e.pass(); err = if (e.message.orEmpty().contains("max_groups")) tr("সর্বোচ্চ ৩টি গ্রুপ খোলা যায়।", "At most 3 groups can be open.") else errText(e) }
            busy = false
        }
    }
    Page(if (g == null) tr("নতুন গ্রুপ", "New group") else tr("গ্রুপের সদস্য", "Group members"), tr("শুধু আপনি লিখতে পারবেন, সদস্যরা পড়বেন", "Only you write, members read"), onBack = nav.back) {
        item { AppCard { Field(tr("গ্রুপের নাম", "Group name"), name, 60, 1, tr("যেমন: সকল শিক্ষক", "For example: All teachers")) { name = it } } }
        item {
            Row(Modifier.fillMaxWidth().panel().padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Title(tr("সকল শিক্ষক", "All teachers")); Text(tr("নতুন শিক্ষক এলে নিজে থেকেই যুক্ত হবেন", "New teachers are added by themselves"), color = Muted, fontSize = 13.sp) }
                BlueSwitch(all) { all = it }
            }
        }
        if (!all) {
            if (picked == null) item { Loading() }
            else items(d.talk.people.filter { it.optString("kind") == "teacher" }, key = { it.optString("id") }) { o ->
                val k = o.optString("id"); val on = k in picked!!
                Row(Modifier.fillMaxWidth().tap { picked = if (on) picked!! - k else picked!! + k }.panel(18.dp, if (on) Color(0xFF7FA9F5) else Line).padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                    InitialAvatar(o.optString("name"), 42.dp); Spacer(Modifier.width(11.dp)); Title(o.optString("name"), Modifier.weight(1f), size = 16.sp)
                    Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, tint = if (on) Blue else Color(0xFFB9C6E2))
                }
            }
        }
        if (err.isNotEmpty()) item { Note(err, Tone.BAD) }
        item {
            MainButton(if (g == null) tr("গ্রুপ খুলুন", "Open group") else L.t("save"), Modifier.fillMaxWidth(), loading = busy, icon = Icons.Rounded.Check) {
                when {
                    name.trim().length < 2 -> err = tr("গ্রুপের নাম লিখুন", "Write a group name")
                    !all && picked.isNullOrEmpty() -> err = tr("অন্তত একজন সদস্য বাছুন", "Choose at least one member")
                    else -> save { Site.saveGroup(g?.optString("id"), name.trim(), all, if (all) emptyList() else picked!!) }
                }
            }
        }
        if (g != null) item { SoftButton(tr("গ্রুপ মুছুন", "Delete group"), Modifier.fillMaxWidth(), Icons.Rounded.DeleteOutline, LiveRed) { ask = true } }
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false }, containerColor = Color.White, title = { Title(L.t("confirmDelete")) },
        text = { Text(tr("গ্রুপের সব মেসেজ ও ছবি মুছে যাবে।", "All messages and photos of the group will be deleted.")) },
        confirmButton = { TextButton(onClick = { ask = false; save { Site.deleteGroup(id) } }) { Text(L.t("delete"), color = LiveRed) } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text(L.t("cancel"), color = Muted) } }
    )
}

@Composable
fun BlueSwitch(on: Boolean, onChange: (Boolean) -> Unit) = Switch(on, onChange, colors = SwitchDefaults.colors(
    checkedThumbColor = Color.White, checkedTrackColor = Blue, uncheckedThumbColor = Color.White, uncheckedTrackColor = Color(0xFFC6D1E8), uncheckedBorderColor = Color(0xFFC6D1E8)))

// ---------------- Interview: a private meeting by link ----------------
/** "০১৭…", "880 17…" or "+44 …" → "+…" for WhatsApp. */
fun intlPhone(s: String): String {
    val t = s.map { c -> if (c in '০'..'৯') '0' + (c - '০') else c }.filter { it.isDigit() || it == '+' }.joinToString("")
    val d = t.filter { it.isDigit() }
    return when { t.startsWith("+") -> "+$d"; d.startsWith("00") -> "+" + d.drop(2); d.startsWith("0") -> "+88$d"; else -> "+$d" }
}
private fun newPass() = (100000 + java.security.SecureRandom().nextInt(900000)).toString()

@Composable
private fun InterviewPage(nav: AdminNav) {
    val act = LocalContext.current as MainActivity
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<MeetSession>?>(null) }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf(newPass()) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var entered by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<MeetSession?>(null) }
    suspend fun load() {
        try {
            val l = Site.meets(); list = l
            if (entered != null && l.none { it.id == entered }) { entered = null; done = true } // ended from inside the meeting
        } catch (e: Exception) { e.pass(); if (list == null) list = emptyList(); err = errText(e) }
    }
    WhileOpen(30_000) { load() }
    LaunchedEffect(Live.calls) { if (Live.calls > 0) load() }

    Page(tr("ইন্টারভিউ", "Interview"), tr("জরুরি মিটিং, লিংক দিয়ে", "A private meeting by link"), onBack = nav.back) {
        items(list.orEmpty(), key = { it.id }) { m ->
            AppCard(edge = Color(0xFF9DBDF7)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).gloss(ToneGreen, 14.dp, 3.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Link, null, tint = Color.White) }
                    Spacer(Modifier.width(11.dp)); Column(Modifier.weight(1f)) { Title(tr("লিংক তৈরি হয়েছে", "Link is ready"), size = 18.sp); Text(m.name, color = Muted, fontSize = 14.sp) }
                }
                Spacer(Modifier.height(6.dp))
                Pair2(tr("নম্বর", "Number"), m.phone); Pair2(L.t("password"), m.pass); Pair2(tr("লিংক চলবে", "Link works until"), fmtTime(m.expires), line = false)
                Spacer(Modifier.height(6.dp))
                MainButton(tr("WhatsApp-এ পাঠান", "Send on WhatsApp"), Modifier.fillMaxWidth(), icon = Icons.AutoMirrored.Rounded.Send, tone = ToneGreen) {
                    openExternal(act, Uri.parse("https://wa.me/${m.phone.filter { it.isDigit() }}?text=${Uri.encode(inviteText(m))}"))
                }
                Spacer(Modifier.height(9.dp))
                MainButton(tr("মিটিংয়ে ঢুকুন", "Enter the meeting"), Modifier.fillMaxWidth(), icon = Icons.Rounded.Videocam) { entered = m.id; act.openOffice(m.callId, m.name, camera = true, outgoing = false, meet = true) }
                Spacer(Modifier.height(9.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    SoftButton(tr("লিংক কপি", "Copy link"), Modifier.weight(1f), Icons.Rounded.ContentCopy) {
                        (act.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("TQII", m.link))
                        nav.say(tr("লিংক কপি হয়েছে", "Link copied"))
                    }
                    SoftButton(tr("মুছুন", "Delete"), Modifier.weight(1f), Icons.Rounded.DeleteOutline, LiveRed) { ask = m }
                }
            }
        }
        if (list == null) { item { Loading() }; return@Page }
        item {
            AppCard {
                Title(tr("নতুন ইন্টারভিউ", "New interview"), size = 19.sp)
                Field(tr("যার ইন্টারভিউ, তাঁর নাম", "Name of the person"), name, 80, 1, tr("নাম লিখুন", "Write the name")) { name = it }
                Field(tr("WhatsApp নম্বর", "WhatsApp number"), phone, 20, 1, "01XXXXXXXXX", KeyboardType.Phone) { phone = it }
                Text(tr("বিদেশের নম্বর হলে + ও দেশের কোডসহ লিখুন", "For other countries write + and the country code"), color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) { Field(L.t("password"), pass, 8, 1, "", KeyboardType.Number) { pass = it } }
                    Spacer(Modifier.width(9.dp)); SoftButton(tr("নতুন", "New"), Modifier.padding(bottom = 6.dp), Icons.Rounded.Refresh) { pass = newPass() }
                }
                if (err.isNotEmpty()) Note(err, Tone.BAD, Modifier.padding(top = 10.dp))
                Spacer(Modifier.height(14.dp))
                MainButton(tr("লিংক তৈরি করুন", "Create link"), Modifier.fillMaxWidth(), loading = busy, icon = Icons.Rounded.Link) {
                    val p = intlPhone(phone)
                    err = when {
                        name.trim().length < 2 -> tr("নাম লিখুন", "Write the name")
                        !Regex("^\\+[0-9]{10,15}$").matches(p) -> tr("WhatsApp নম্বরটি ঠিক নয়", "The WhatsApp number is not right")
                        !Regex("^[0-9]{4,8}$").matches(pass) -> tr("পাসওয়ার্ড ৪ থেকে ৮ সংখ্যার হবে", "The password needs 4 to 8 digits")
                        else -> ""
                    }
                    if (err.isNotEmpty()) return@MainButton
                    busy = true
                    scope.launch {
                        try { Site.meetCreate(name.trim(), p, pass); name = ""; phone = ""; pass = newPass(); load() }
                        catch (e: Exception) { e.pass(); err = if (e.message.orEmpty().contains("max_sessions")) tr("একসাথে ৫টির বেশি সেশন খোলা যায় না। আগে একটি মুছুন।", "Only 5 sessions can be open. Delete one first.") else errText(e) }
                        busy = false
                    }
                }
                Spacer(Modifier.height(10.dp)); Note(tr("অতিথি শুধু এই কলেই ঢুকতে পারবেন। মিটিং শেষ হলে সব মুছে যাবে।", "The guest can enter only this call. Everything is deleted when the meeting ends."))
            }
        }
    }
    ask?.let { m ->
        AlertDialog(
            onDismissRequest = { ask = null }, containerColor = Color.White, title = { Title(tr("সেশন মুছে ফেলবেন?", "Delete this session?")) },
            text = { Text(m.name + tr(": লিংক, নম্বর ও পাসওয়ার্ড আর কাজ করবে না।", ": the link, number and password stop working.")) },
            confirmButton = { TextButton(onClick = { ask = null; scope.launch { try { Site.meetEnd(m.id); entered = null; load(); done = true } catch (e: Exception) { nav.say(errText(e)) } } }) { Text(L.t("delete"), color = LiveRed) } },
            dismissButton = { TextButton(onClick = { ask = null }) { Text(L.t("cancel"), color = Muted) } }
        )
    }
    if (done) AlertDialog(
        onDismissRequest = { done = false }, containerColor = Color.White, title = { Title(tr("মিটিং শেষ, সব মুছে গেছে", "Meeting over, all deleted"), size = 20.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                listOf(tr("লিংক আর কাজ করবে না", "The link no longer works"), tr("নম্বর ও পাসওয়ার্ড মুছে গেছে", "Number and password are deleted"), tr("মিটিংয়ের কোনো তথ্য জমা নেই", "Nothing of the meeting is stored")).forEach {
                    Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.CheckCircle, null, tint = Success, modifier = Modifier.size(21.dp)); Spacer(Modifier.width(9.dp)); Text(it, color = Ink, fontSize = 15.sp) }
                }
            }
        },
        confirmButton = { MainButton(tr("ঠিক আছে", "OK")) { done = false } }
    )
}

private fun inviteText(m: MeetSession) = "আসসালামু আলাইকুম ${m.name},\nতালিমুল কোরআন ইন্টারন্যাশনাল ইনস্টিটিউটের ইন্টারভিউতে যোগ দিতে এই লিংকে চাপুন:\n${m.link}\nনম্বর: ${m.phone}\nপাসওয়ার্ড: ${m.pass}"

// ---------------- Student logins ----------------
@Composable
private fun AdminStudents(d: AdminData, nav: AdminNav, back: Boolean) {
    var q by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<StudentRow?>(null) }
    val list = d.students.filter { it.status in setOf("active", "paused") && (q.isBlank() || (it.name + " " + (it.whatsapp ?: "")).contains(q.trim(), true)) }
    val teacher = d.contacts.associate { it.teacherId to it.teacherName }
    Page(L.t("studentLogins"), adminRole(), onBack = if (back) nav.back else null) {
        item { SearchField(q) { q = it } }
        if (d.loading) item { Loading() } else if (list.isEmpty()) item { EmptyCard() }
        items(list, key = { it.id }) { s ->
            val has = s.profileId != null
            Row(Modifier.fillMaxWidth().panel(18.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                InitialAvatar(s.name, 44.dp); Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Title(s.name, size = 16.sp)
                    s.whatsapp?.let { Text(it, color = Muted, fontSize = 12.sp, maxLines = 1) }
                    Line2(Icons.Rounded.Person, s.teacherId?.let { teacher[it] } ?: L.t("noTeacher"))
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(L.t(if (has) "hasLogin" else "noLogin"), if (has) Tone.OK else Tone.WAIT)
                    Text(L.t(if (has) "updateLogin" else "createLogin"), Modifier.tap { editing = s }.clip(RoundedCornerShape(12.dp)).background(BlueSoft).padding(horizontal = 11.dp, vertical = 8.dp), color = BlueDeep, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = Head)
                }
            }
        }
    }
    editing?.let { s -> StudentLoginDialog(s, onClose = { editing = null }, onDone = { editing = null; nav.say(L.t("saved")); nav.reload() }) }
}

@Composable
fun StudentLoginDialog(s: StudentRow, onClose: () -> Unit, onDone: () -> Unit) {
    var phone by remember { mutableStateOf(s.whatsapp ?: "") }
    var pw by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onClose, containerColor = Color.White,
        title = { Title(if (s.profileId != null) L.t("updateLogin") else L.t("createLogin"), size = 19.sp) },
        text = {
            Column {
                Text(s.name, color = Muted)
                Field(L.t("loginId"), phone, 40, 1, "") { phone = it }
                Field(L.t("newPw"), pw, 60, 1, "") { pw = it }
                if (err.isNotEmpty()) Note(err, Tone.BAD, Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            MainButton(L.t("save"), loading = busy) {
                busy = true; err = ""
                scope.launch {
                    try { Api.studentLogin(s.id, phone, pw); onDone() } catch (e: Exception) { err = errText(e) }
                    busy = false
                }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(L.t("cancel"), color = Muted) } }
    )
}

// ---------------- Call history with attendance ----------------
@Composable
private fun AdminCalls(d: AdminData, nav: AdminNav) = Page(L.t("calls"), adminRole(), actions = { HeadButton(Icons.Rounded.Refresh, L.t("refresh"), nav.reload) }) {
    if (d.loading) item { Loading() } else if (d.calls.isEmpty()) item { EmptyCard() }
    items(d.calls, key = { it.id }) { c ->
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Title(c.studentName, maxLines = 1); Line2(Icons.Rounded.Person, c.teacherName) }
                Spacer(Modifier.width(8.dp)); StatusPill(c.status)
            }
            Spacer(Modifier.height(9.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(L.t("teacher") to c.teacherMinutes, L.t("student") to c.studentMinutes).forEach { (l, n) ->
                    Text("$l ${num(n)} ${L.t("minutesShort")}", Modifier.weight(1f).clip(RoundedCornerShape(11.dp)).background(Mist).padding(horizontal = 11.dp, vertical = 7.dp), color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Line2(Icons.Rounded.Schedule, fmtTime(c.createdAt), modifier = Modifier.weight(1f))
                if (c.reported) { Icon(Icons.Rounded.TaskAlt, null, tint = Success, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(L.t("reported"), color = Success, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

// ---------------- Join access ----------------
@Composable
private fun AdminAccess(d: AdminData, nav: AdminNav) {
    val scope = rememberCoroutineScope()
    val staff = d.people.filter { it.role != null && it.role != "super_admin" && it.active }
    Page(L.t("access"), "TQII Admin", onBack = nav.back) {
        item { Text(L.t("accessHint"), color = Muted, fontSize = 13.sp) }
        if (d.loading) item { Loading() } else if (staff.isEmpty()) item { EmptyCard() }
        items(staff, key = { it.id }) { p ->
            val on = p.id in d.access
            Row(Modifier.fillMaxWidth().panel(18.dp, if (on) Color(0xFF7FA9F5) else Line).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                InitialAvatar(p.name, 44.dp); Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Title(p.name, size = 16.sp)
                    Text((if (p.role == "teacher") L.t("teacher") else L.t("admins")) + (p.phone?.let { ", $it" } ?: ""), fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                BlueSwitch(on) { v -> scope.launch { try { Api.setAccess(p.id, v); d.load() } catch (e: Exception) { nav.say(errText(e)) } } }
            }
        }
    }
}

// ---------------- Settings ----------------
@Composable
private fun AdminMore(d: AdminData, nav: AdminNav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sup = Api.me?.isSuper == true
    var changePw by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Mist)) {
        BrandHeader(Api.me?.name ?: "", adminRole(), lead = { if (sup) MainAdminBadge(52) else InitialAvatar(Api.me?.name ?: "", 52.dp) }, actions = { Logo(38.dp) })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            FullScreenBanner()
            SettingRow(Icons.Rounded.Groups, L.t("studentLogins")) { nav.open(Go("logins")) }
            SettingRow(Icons.Rounded.VerifiedUser, L.t("access")) { nav.open(Go("access")) }
            if (sup) {
                SettingRow(Icons.Rounded.Visibility, tr("তদারকি", "Supervision"), badge = d.talk.alerts) { nav.open(Go("alerts")) }
                SettingRow(Icons.Rounded.VideoCall, tr("ইন্টারভিউ", "Interview")) { nav.open(Go("interview")) }
            }
            SettingRow(Icons.Rounded.Key, L.t("changePw")) { changePw = true }
            LanguageRow()
            SettingRow(Icons.AutoMirrored.Rounded.Logout, L.t("logout"), danger = true, onClick = nav.logout)
            VersionLine(Modifier.align(Alignment.CenterHorizontally))
        }
    }
    if (changePw) {
        var pw by remember { mutableStateOf("") }
        var err by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { changePw = false }, containerColor = Color.White, title = { Title(L.t("changePw"), size = 19.sp) },
            text = { Column { Field(L.t("newPw"), pw, 60, 1, "") { pw = it }; if (err.isNotEmpty()) Note(err, Tone.BAD, Modifier.padding(top = 8.dp)) } },
            confirmButton = {
                MainButton(L.t("save")) {
                    if (pw.length < 8) { err = L.t("err_weak_password"); return@MainButton }
                    scope.launch { try { Api.changeMyPassword(pw); changePw = false; nav.say(L.t("saved")) } catch (e: Exception) { err = errText(e) } }
                }
            },
            dismissButton = { TextButton(onClick = { changePw = false }) { Text(L.t("cancel"), color = Muted) } }
        )
    }
}
