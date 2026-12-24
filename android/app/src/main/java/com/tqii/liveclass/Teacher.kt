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

import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke

// The teacher's pages: the same content and words as the teacher page on the website.

fun reportsLeft(p: JSONObject?): Int = p?.optJSONObject("today")?.let { maxOf(0, it.optInt("due") - it.optInt("done")) } ?: 0

private fun payState(p: JSONObject): Pair<String, Tone> = when {
    p.optBoolean("paid") -> tr("পরিশোধিত", "Paid") to Tone.OK
    p.optBoolean("final") -> tr("চূড়ান্ত", "Final") to Tone.INFO
    p.optBoolean("current") -> tr("চলমান হিসাব", "Running") to Tone.WAIT
    else -> tr("খসড়া", "Draft") to Tone.GRAY
}
private fun people(n: Int) = num(n) + tr(" জন", if (n == 1) " person" else " people")

// ---------------- Home ----------------
@Composable
fun TeacherHome(d: LiveData, nav: Nav, busy: String?) {
    val p = d.panel
    val cur = p?.optJSONObject("current")
    val fb = p?.optJSONObject("feedback")
    val today = p?.optJSONObject("today")
    val holiday = today?.str("holiday")
    Column(Modifier.fillMaxSize().background(Mist)) {
        BrandHeader(
            ((p?.str("honor")?.plus(" ")) ?: "") + (d.me?.name ?: ""), p?.str("todayLabel"), above = L.t("hello"),
            actions = { LangSwitch(dark = true); HeadButton(Icons.AutoMirrored.Rounded.Logout, L.t("logout"), nav.logout) },
            below = {
                Spacer(Modifier.height(14.dp))
                val pay = cur?.optJSONObject("pay"); val score = cur?.optJSONObject("score")
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Kpi(Icons.Rounded.AccountBalanceWallet, tr("এ মাসের হাদিয়া", "Hadiya this month"), pay?.let { taka(it.dbl("total")) } ?: "—", pay?.let { payState(it).first }) { nav.open(Go("hadiya")) }
                    Kpi(Icons.Rounded.EmojiEvents, tr("এ মাসের মার্ক", "Marks this month"), score?.let { num(it.dbl("shown")) + "/" + num(it.optInt("outOf")) } ?: "—", score?.let { it.str("grade") ?: tr("এখনো হিসাব হয়নি", "Not counted yet") }) { nav.open(Go("marks")) }
                }
                Spacer(Modifier.height(9.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Kpi(Icons.Rounded.Star, tr("অভিভাবকের রেটিং", "Guardians' rating"), fb?.let { num(it.dbl("overall")) + "/" + num(5) } ?: "—", fb?.let { num(it.optInt("count")) + tr("টি মতামত", " reviews") }) { nav.open(Go("opinions")) }
                    Kpi(Icons.Rounded.AssignmentTurnedIn, tr("আজকের রিপোর্ট", "Today's report"), today?.let { num(it.optInt("done")) + "/" + num(it.optInt("due")) } ?: "—", p?.let { num(it.optInt("studentsCount")) + tr(" জন শিক্ষার্থী", " students") }) { nav.tab("report") }
                }
            }
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FullScreenBanner()
            AlarmBanner(nav)
            if (d.error.isNotEmpty()) Note(d.error, Tone.BAD)
            else if (d.panelError) Note(tr("কিছু তথ্য এখন আনা যাচ্ছে না। আগেরবারের তথ্য দেখানো হচ্ছে।", "Some information can't be loaded now. Showing what was saved last time."), Tone.WAIT)
            if (holiday != null) Note(tr("আজ ছুটি: ", "Holiday today: ") + holiday, Tone.WAIT)
            Row {
                val w = Modifier.weight(1f)
                GridTile(Icons.Rounded.AssignmentTurnedIn, tr("ক্লাস রিপোর্ট", "Class report"), ToneBlue, w, reportsLeft(p)) { nav.tab("report") }
                GridTile(Icons.Rounded.VolunteerActivism, tr("ছাত্রদের আমল", "Students' amal"), ToneGreen, w, p?.optJSONObject("amal")?.rows("alerts")?.size ?: 0) { nav.open(Go("amal")) }
                GridTile(Icons.Rounded.AccountBalanceWallet, tr("আমার হাদিয়া", "My hadiya"), ToneGold, w) { nav.open(Go("hadiya")) }
                GridTile(Icons.Rounded.EmojiEvents, tr("আমার মার্ক", "My marks"), ToneNavy, w) { nav.open(Go("marks")) }
            }
            Row {
                val w = Modifier.weight(1f)
                GridTile(Icons.Rounded.Star, tr("মতামত", "Feedback"), ToneViolet, w) { nav.open(Go("opinions")) }
                GridTile(Icons.Rounded.CalendarMonth, tr("রুটিন", "Routine"), ToneCyan, w) { nav.open(Go("routine")) }
                GridTile(Icons.Rounded.Schedule, tr("সময়সূচি", "Free hours"), ToneNavy, w) { nav.open(Go("schedule")) }
                GridTile(Icons.Rounded.CardGiftcard, tr("ট্রায়াল ক্লাস", "Trial class"), ToneBlue, w, p?.rows("trials")?.count { it.optBoolean("upcoming") } ?: 0) { nav.open(Go("trials")) }
            }
            val key = todayKey()
            val list = d.contacts.filter { d.mine(it) && ((it.status == "active" && key in it.classDays) || d.active.any { a -> a.studentId == it.studentId }) }.sortedBy { it.classTime ?: "99" }
            SectionTitle(L.t("todayClasses")) { if (list.isNotEmpty()) Pill(people(list.size)) }
            if (d.loading) Loading()
            else if (list.isEmpty()) AppCard {
                Text(tr("আজ কোনো নির্ধারিত ক্লাস নেই। “ক্লাস” বোতামে সব ছাত্র পাবেন।", "No class is set for today. All your students are under “Classes”."), color = Muted, fontSize = 14.sp)
            }
            list.forEach { PersonCard(it, d, nav, busy) }
        }
    }
}

@Composable
private fun RowScope.Kpi(icon: ImageVector, label: String, value: String, small: String?, onClick: () -> Unit) {
    val s = RoundedCornerShape(16.dp)
    Column(Modifier.weight(1f).tap(onClick = onClick).clip(s).background(Color(0x24FFFFFF)).border(1.dp, Color(0x3DFFFFFF), s).padding(horizontal = 12.dp, vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Sky, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(5.dp))
            Text(label, color = Sky, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Title(value, size = 21.sp, color = Color.White, maxLines = 1)
        Text(small ?: " ", color = Color(0xCCFFFFFF), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------- Daily report ----------------
class ReportLine(o: JSONObject) {
    val studentId: String = o.optString("studentId")
    val name: String = o.optString("name")
    val info: String = o.optString("info")
    val makeup = o.optBoolean("isMakeup")
    val saved = o.optBoolean("saved")
    var status by mutableStateOf(o.optString("status"))
    var lesson by mutableStateOf(o.optString("lesson"))
    var performance by mutableStateOf(o.optString("performance"))
    var comment by mutableStateOf(o.optString("comment"))
}

/** Kept with the app's data, so half-written reports stay when another page is opened. */
class ReportDraft {
    var data by mutableStateOf<JSONObject?>(null)
    val lines = mutableStateListOf<ReportLine>()
    var busy by mutableStateOf(false)
    var error by mutableStateOf(false)
    var msg by mutableStateOf<Pair<Boolean, String>?>(null)

    fun use(p: JSONObject) {
        val r = p.sub("report")
        data = r; lines.clear(); lines.addAll(r.rows("initialRows").map(::ReportLine))
    }

    suspend fun load(date: String?) {
        busy = true; error = false
        try { use(Site.panel("teacher", if (date == null) "" else "?date=$date")) } catch (e: Exception) { e.pass(); error = true } finally { busy = false }
    }
}

private val STATUSES = listOf("held", "student_absent", "teacher_absent", "tech_issue", "leave_notice")
private fun statusName(s: String) = when (s) {
    "held" -> tr("ক্লাস হয়েছে", "Class held"); "student_absent" -> tr("শিক্ষার্থীর কারণে হয়নি", "Not held: student")
    "teacher_absent" -> tr("শিক্ষকের কারণে হয়নি", "Not held: teacher"); "tech_issue" -> tr("ইন্টারনেট/বিদ্যুৎ সমস্যা", "Internet/power problem")
    else -> tr("শিক্ষার্থী নোটিশ দিয়ে ছুটিতে", "Student on leave with notice")
}
private val PERF = listOf("excellent", "good", "average", "needs_attention")
private fun perfLabel(s: String) = when (s) {
    "excellent" -> tr("খুব ভালো", "Very good"); "good" -> tr("ভালো", "Good"); "average" -> tr("মোটামুটি", "Fair"); else -> tr("মনোযোগ দরকার", "Needs attention")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportTab(d: LiveData) {
    val r = d.report
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { if (r.data == null) r.load(null) }
    val data = r.data
    var adding by remember { mutableStateOf(false) }
    Page(tr("দৈনিক ক্লাস রিপোর্ট", "Daily class report"), d.me?.name) {
        if (data == null) {
            item {
                if (r.error) AppCard {
                    Text(L.t("netError"), color = Muted); Spacer(Modifier.height(10.dp))
                    SoftButton(L.t("tryAgain"), icon = Icons.Rounded.Refresh) { scope.launch { r.load(null) } }
                } else Loading()
            }
            return@Page
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                data.rows("days").forEach { x ->
                    val on = x.optString("date") == data.optString("reqDate")
                    val s = RoundedCornerShape(15.dp)
                    Column(
                        Modifier.widthIn(min = 74.dp).tap(!r.busy) { r.msg = null; scope.launch { r.load(x.optString("date")) } }
                            .then(if (on) Modifier.gloss(ToneBlue, 15.dp, 4.dp) else Modifier.clip(s).background(Color.White).border(1.dp, when (x.optString("tone")) { "ok" -> Color(0xFF9ADBB8); "due" -> Color(0xFFF2B8BC); else -> Line }, s))
                            .padding(horizontal = 11.dp, vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Title(x.optString("label"), size = 15.sp, color = if (on) Color.White else Ink, maxLines = 1)
                        Text(x.optString("small"), color = if (on) Color.White else Muted, fontSize = 12.sp, maxLines = 1)
                        Text(x.optString("count"), color = if (on) Color.White else when (x.optString("tone")) { "ok" -> Success; "due" -> LiveRed; else -> Muted }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
        if (r.busy) { item { Loading() }; return@Page }
        item { Text(tr("ক্লাসের দিন বা পরের দিনের মধ্যে রিপোর্ট দিলে মার্কে পূর্ণ নম্বর পাবেন।", "Reports sent on the class day or the next day get full marks."), color = Muted, fontSize = 13.sp) }
        if (r.error) item { Note(L.t("netError"), Tone.BAD) }
        data.str("holidayTitle")?.let { item { Note(tr("এই দিন প্রতিষ্ঠানের ছুটি: ", "Institute holiday: ") + it, Tone.WAIT) } }
        if (r.lines.isEmpty()) item { AppCard { Text(tr("এই দিনে আপনার কোনো নির্ধারিত ক্লাস নেই। মেকআপ বা অতিরিক্ত ক্লাস নিলে নিচে থেকে যোগ করুন।", "No class was set for you on this day. Add a makeup or extra class below."), color = Muted) } }
        items(r.lines, key = { it.studentId + it.makeup }) { x ->
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    InitialAvatar(x.name, 42.dp); Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) { Title(x.name, maxLines = 1); Text(x.info, color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    if (x.makeup) IconButton(onClick = { r.lines.remove(x) }) { Icon(Icons.Rounded.DeleteOutline, L.t("delete"), tint = LiveRed) }
                }
                if (x.makeup) Pill(tr("মেকআপ/অতিরিক্ত ক্লাস", "Makeup/extra class"), Tone.INFO, Modifier.padding(top = 8.dp))
                else {
                    if (x.saved) Pill(tr("জমা দেওয়া", "Sent"), Tone.OK, Modifier.padding(top = 8.dp))
                    Spacer(Modifier.height(10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        STATUSES.forEach { s -> Chip(statusName(s), x.status == s, tone = if (s == "held") ToneGreen else ToneBlue) { x.status = s } }
                    }
                }
                if (x.makeup || x.status == "held") {
                    Field(tr("আজকের পড়া", "Today's lesson"), x.lesson, 300, 1, tr("যেমন: সূরা আল-বাকারা ১–৫ আয়াত / নূরানী ৭ম পাঠ", "For example: Surah al-Baqarah 1–5 / Nurani lesson 7")) { x.lesson = it }
                    Text(tr("কেমন পড়ছে", "How is it going"), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 7.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        PERF.forEach { k -> Chip(perfLabel(k), x.performance == k) { x.performance = if (x.performance == k) "" else k } }
                    }
                }
                Field(tr("মন্তব্য", "Comment"), x.comment, 600, 2,
                    if (x.status.isNotEmpty() && x.status != "held" && !x.makeup) tr("কারণ বা বিস্তারিত লিখুন", "Write the reason") else tr("শিক্ষার্থীর অগ্রগতি, উচ্চারণ, মনোযোগ ইত্যাদি", "Progress, pronunciation, attention…")) { x.comment = it }
            }
        }
        if (data.rows("students").isNotEmpty()) item { SoftButton(tr("মেকআপ/অতিরিক্ত ক্লাস যোগ করুন", "Add a makeup/extra class"), Modifier.fillMaxWidth(), Icons.Rounded.Add) { adding = true } }
        r.msg?.let { (ok, t) -> item { Note(t, if (ok) Tone.OK else Tone.BAD) } }
        if (r.lines.isNotEmpty()) item {
            var sending by remember { mutableStateOf(false) }
            MainButton(tr("রিপোর্ট জমা দিন", "Send report"), Modifier.fillMaxWidth(), loading = sending, icon = Icons.AutoMirrored.Rounded.Send) {
                val left = r.lines.count { !it.makeup && it.status.isEmpty() }
                if (left > 0) { r.msg = false to num(left) + tr(" জন শিক্ষার্থীর ক্লাসের অবস্থা বাছাই করা বাকি।", " students still need a class status."); return@MainButton }
                sending = true; r.msg = null
                scope.launch {
                    val date = data.optString("reqDate")
                    val rows = JSONArray(r.lines.map { JSONObject().put("studentId", it.studentId).put("isMakeup", it.makeup).put("status", it.status).put("lesson", it.lesson).put("performance", it.performance).put("comment", it.comment) })
                    val res = try { Site.send("teacher", JSONObject().put("action", "report").put("date", date).put("rows", rows)) } catch (_: Exception) { false to L.t("netError") }
                    sending = false
                    if (res.first) { r.load(date); d.loadPanel() }
                    r.msg = res
                }
            }
        }
    }
    if (adding) PickDialog(tr("শিক্ষার্থী বাছাই করুন", "Choose a student"), data?.rows("students").orEmpty().map { it.optString("id") to it.optString("name") }, { adding = false }) { id ->
        adding = false
        val s = data?.rows("students")?.firstOrNull { it.optString("id") == id } ?: return@PickDialog
        if (r.lines.any { it.studentId == id && it.makeup }) r.msg = false to tr("এই শিক্ষার্থীর মেকআপ ক্লাস আগেই যোগ করা আছে।", "This student's makeup class is already added.")
        else r.lines.add(ReportLine(JSONObject().put("studentId", id).put("name", s.optString("name")).put("info", s.optString("info")).put("isMakeup", true).put("status", "held")))
    }
}

/** A named text box; the name stands above it, so long names never run into the text. */
@Composable
fun Field(label: String, value: String, max: Int, lines: Int, hint: String, keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    if (label.isNotEmpty()) Text(label, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
    OutlinedTextField(
        value, { onChange(it.take(max)) }, Modifier.fillMaxWidth(), minLines = lines, singleLine = lines == 1 && keyboard != KeyboardType.Text, shape = RoundedCornerShape(14.dp), colors = fieldColors(),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard), placeholder = { Text(hint, color = Muted, fontSize = 14.sp) }
    )
}

@Composable
fun PickDialog(title: String, options: List<Pair<String, String>>, onClose: () -> Unit, onPick: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onClose, containerColor = Color.White, title = { Title(title, size = 19.sp) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { (k, n) ->
                    Row(Modifier.fillMaxWidth().tap { onPick(k) }.panel(16.dp).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        InitialAvatar(n, 38.dp); Spacer(Modifier.width(10.dp)); Title(n, Modifier.weight(1f), size = 16.sp)
                    }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onClose) { Text(L.t("cancel"), color = Muted) } }
    )
}

// ---------------- Pages above the tabs ----------------
@Composable
fun TeacherPage(kind: String, d: LiveData, nav: Nav) {
    // kept on the phone, so these open without internet too
    if (kind == "alarms") { AlarmsPage(nav); return }
    if (kind == "alarmset") { AlarmSettingsPage(nav); return }
    val p = d.panel
    if (p == null) { Page(tr("শিক্ষক ড্যাশবোর্ড", "Teacher dashboard"), d.me?.name, onBack = nav.back) { item { PanelMissing(d) } }; return }
    when (kind) {
        "hadiya" -> HadiyaPage(p, nav)
        "marks" -> MarksPage(p, nav)
        "opinions" -> OpinionsPage(p, nav)
        "amal" -> AmalPage(p, d, nav)
        "trials" -> TrialsPage(p, nav)
        "schedule" -> SchedulePage(p, d, nav)
        else -> RoutinePage(p, nav)
    }
}

/** Month buttons; another month's sheet is fetched when tapped. */
private class MonthState(p: JSONObject) {
    var view by mutableStateOf(p.sub("selected"))
    var months by mutableStateOf(p.rows("months"))
    var on by mutableStateOf(p.rows("months").firstOrNull { it.optBoolean("on") }?.optString("month") ?: "")
    var busy by mutableStateOf(false)
    var error by mutableStateOf(false)
    suspend fun pick(month: String) {
        busy = true; error = false
        try { view = Site.panel("teacher", "?m=" + month.take(7)).sub("selected"); on = month } catch (_: Exception) { error = true }
        busy = false
    }
}

@Composable
private fun MonthRow(m: MonthState) {
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            m.months.forEach { x -> val k = x.optString("month"); Chip(x.optString("label"), m.on == k) { if (!m.busy && m.on != k) scope.launch { m.pick(k) } } }
        }
        if (m.error) Note(L.t("netError"), Tone.BAD)
    }
}

/** A line that opens to show rules. */
@Composable
private fun Rules(title: String, lines: List<String>) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().panel(18.dp)) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            Title(title, Modifier.weight(1f), size = 16.sp); Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = Muted)
        }
        if (open) Column(Modifier.padding(start = 15.dp, end = 15.dp, bottom = 15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            lines.forEach { Row { Box(Modifier.padding(top = 8.dp).size(6.dp).clip(CircleShape).background(Blue)); Spacer(Modifier.width(9.dp)); Text(it, color = Ink, fontSize = 14.sp) } }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HadiyaPage(p: JSONObject, nav: Nav) {
    val m = remember { MonthState(p) }
    val pay = m.view.sub("pay")
    val now = pay.optBoolean("current")
    Page(tr("আমার হাদিয়া", "My hadiya"), m.view.optString("label") + if (now) tr(", এ পর্যন্ত", ", so far") else "", onBack = nav.back) {
        item { MonthRow(m) }
        if (m.busy) { item { Loading() }; return@Page }
        item {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(CardNavy)) {
                Watermark(0.14f)
                Column(Modifier.padding(18.dp)) {
                    val (t, tone) = payState(pay); Pill(t, tone); Spacer(Modifier.height(6.dp))
                    Title(taka(pay.dbl("total")), size = 36.sp, color = Color.White, maxLines = 1)
                    Text(if (now) tr("এ মাসের হাদিয়া", "Hadiya this month") else m.view.optString("label"), color = Sky, fontSize = 14.sp)
                }
            }
        }
        val lines = pay.rows("lines"); val adj = pay.rows("adj")
        if (lines.isEmpty() && adj.isEmpty()) item { AppCard { Text(tr("এই মাসে কোনো হিসাব নেই।", "Nothing to count this month."), color = Muted) } }
        else item {
            AppCard {
                lines.forEachIndexed { i, l ->
                    if (i > 0) HorizontalDivider(color = Line, modifier = Modifier.padding(vertical = 12.dp))
                    Row { Title(l.optString("name"), Modifier.weight(1f)); Spacer(Modifier.width(10.dp)); Title(taka(l.dbl("amount")), size = 18.sp, maxLines = 1) }
                    Text(tr("মাসিক ", "Monthly ") + taka(l.dbl("rate")) + tr(", প্রতি ক্লাস ", ", per class ") + taka(l.dbl("perClass")), color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        fun n(k: String) = l.optInt(k)
                        Pill(tr("হয়েছে ", "Held ") + num(n("held")), Tone.OK)
                        if (n("studentAbsent") > 0) Pill(tr("শিক্ষার্থীর কারণে ", "Student ") + num(n("studentAbsent")), Tone.INFO)
                        if (n("leaveHalf") > 0) Pill(tr("নোটিশ-ছুটি ", "Notice leave ") + num(n("leaveHalf")) + " (½)", Tone.WAIT)
                        if (n("teacherMissed") > 0) Pill(tr("আপনার কারণে ", "You ") + num(n("teacherMissed")) + if (n("restored") > 0) tr(", মেকআপে ফেরত ", ", made up ") + num(n("restored")) else "", Tone.BAD)
                        if (n("unreported") > 0) Pill(tr("রিপোর্ট নেই ", "No report ") + num(n("unreported")), Tone.BAD)
                        if (n("waived") > 0) Pill(tr("প্রধান অ্যাডমিন দিয়েছেন ", "Given by main admin ") + num(n("waived")), Tone.OK)
                        if (n("cut") > 0) Pill(tr("প্রধান অ্যাডমিন কেটেছেন ", "Cut by main admin ") + num(n("cut")), Tone.BAD)
                        if (n("upcoming") > 0) Pill(tr("বাকি ", "To come ") + num(n("upcoming")), Tone.INFO)
                    }
                }
                adj.forEachIndexed { i, a ->
                    if (i > 0 || lines.isNotEmpty()) HorizontalDivider(color = Line, modifier = Modifier.padding(vertical = 12.dp))
                    val v = a.dbl("amount_bdt") ?: 0.0
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Title(a.optString("note"), size = 16.sp, maxLines = 4); Text(tr("অফিসের সমন্বয়", "Office adjustment"), color = Muted, fontSize = 13.sp) }
                        Spacer(Modifier.width(10.dp)); Title((if (v > 0) "+" else "−") + taka(Math.abs(v)), color = if (v > 0) Success else LiveRed, maxLines = 1)
                    }
                }
                HorizontalDivider(color = Line, modifier = Modifier.padding(vertical = 12.dp))
                Row { Title(tr("মোট", "Total"), Modifier.weight(1f)); Title(taka(pay.dbl("total")), size = 19.sp, color = BlueDeep, maxLines = 1) }
            }
        }
        if (pay.optInt("unreported") > 0) item { Note(num(pay.optInt("unreported")) + tr("টি ক্লাসের রিপোর্ট নেই। রিপোর্ট দিলে হাদিয়া যোগ হবে।", " classes have no report. Hadiya is added once you report them."), Tone.WAIT) }
        val hist = p.rows("history")
        if (hist.isNotEmpty()) {
            item { SectionTitle(tr("গত মাসগুলো", "Past months")) }
            item {
                val top = hist.maxOf { it.sub("pay").dbl("total") ?: 0.0 }.coerceAtLeast(1.0)
                AppCard {
                    hist.forEachIndexed { i, h ->
                        if (i > 0) HorizontalDivider(color = Line, modifier = Modifier.padding(vertical = 10.dp))
                        val q = h.sub("pay"); val (t, tone) = payState(q)
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(h.optString("label"), Modifier.weight(1f), color = Ink, fontSize = 14.sp); Title(taka(q.dbl("total")), size = 16.sp, maxLines = 1); Spacer(Modifier.width(8.dp)); Pill(t, tone) }
                        Spacer(Modifier.height(7.dp)); Bar(((q.dbl("total") ?: 0.0) / top).toFloat(), Modifier.fillMaxWidth())
                    }
                }
            }
        }
        item {
            Rules(tr("প্রতিষ্ঠানের হাদিয়ার নিয়ম", "Institute hadiya rules"), listOf(
                tr("প্রতিটি শিক্ষার্থীর জন্য কোর্স অনুযায়ী মাসিক হাদিয়া নির্ধারিত (সাধারণত ৳১,৩৫০)।", "Each student has a fixed monthly hadiya by course (usually ৳1,350)."),
                tr("প্রতি ক্লাসের মূল্য = মাসিক হাদিয়া ÷ ওই মাসে শিক্ষার্থীর মোট নির্ধারিত ক্লাস (ছুটির দিন বাদে)।", "Value of one class = monthly hadiya ÷ the student's planned classes that month (without holidays)."),
                tr("ক্লাস হলে বা শিক্ষার্থীর কারণে না হলে পূর্ণ মূল্য। নোটিশসহ ছুটিতে অর্ধেক।", "Full value if held or missed by the student. Half for leave with notice."),
                tr("আপনার কারণে বা টেকনিক্যাল সমস্যায় ক্লাস না হলে মূল্য নেই, তবে ওই মাসে মেকআপ ক্লাস নিলে প্রতিটি মেকআপে একটি ফেরত।", "Nothing if missed by you or a technical problem, but each makeup class that month gives one back."),
                tr("রিপোর্ট না দেওয়া ক্লাসের হাদিয়া রিপোর্ট দেওয়ার পর যোগ হয়।", "Classes without a report are added after you report them."),
                tr("ক্লাস না হলে হাদিয়া পাবেন কি না, মাস শেষে প্রধান অ্যাডমিন বিবেচনা করে বদলাতে পারেন।", "At month end the main admin can decide to give or cut the hadiya of a class that was not held."),
                tr("মাস শেষে অফিস হিসাব চূড়ান্ত করে, তারপর পরিশোধ করে। চূড়ান্ত হিসাবই চূড়ান্ত পরিমাণ।", "At month end the office makes the sheet final, then pays. The final sheet is the final amount.")))
        }
    }
}

@Composable
private fun MarkLine(label: String, value: Double?, max: Int, detail: String) {
    Column(Modifier.padding(vertical = 7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold); Title(num(value) + "/" + num(max), size = 16.sp, maxLines = 1) }
        Spacer(Modifier.height(5.dp)); Bar(((value ?: 0.0) / max).toFloat(), Modifier.fillMaxWidth())
        if (detail.isNotBlank()) Text(detail, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun MarksPage(p: JSONObject, nav: Nav) {
    val m = remember { MonthState(p) }
    val s = m.view.sub("score")
    Page(tr("আমার মার্ক", "My marks"), m.view.optString("label"), onBack = nav.back) {
        item { MonthRow(m) }
        if (m.busy) { item { Loading() }; return@Page }
        item {
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val out = s.optInt("outOf", 100).coerceAtLeast(1)
                    val part = ((s.dbl("shown") ?: 0.0) / out).toFloat().coerceIn(0f, 1f)
                    Box(Modifier.size(118.dp), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.fillMaxSize().padding(7.dp)) {
                            val w = Stroke(12.dp.toPx(), cap = StrokeCap.Round)
                            drawArc(Color(0xFFE1E9FB), 0f, 360f, false, style = w)
                            if (part > 0) drawArc(Brush.verticalGradient(listOf(Color(0xFF5AA2FF), Color(0xFF1D4ED8))), -90f, 360f * part, false, style = w)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) { Title(num(s.dbl("shown")), size = 30.sp, maxLines = 1); Text("/ " + num(out), color = Muted, fontSize = 13.sp) }
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        s.str("grade")?.let { Pill(it, Tone.OK); Spacer(Modifier.height(6.dp)) }
                        Text(if (s.dbl("shown") == null) tr("এখনো মার্ক নেই", "No marks yet") else if (s.dbl("office") == null && s.dbl("auto") != null) tr("অফিসের ৪০ নম্বর যোগ হলে মোট মার্ক ১০০-এর মধ্যে দেখাবে।", "Once the office adds its 40 marks, the total shows out of 100.") else tr("মোট ১০০ নম্বর।", "100 marks in all."), color = Muted, fontSize = 13.sp)
                    }
                }
            }
        }
        item {
            AppCard {
                s.rows("parts").forEach { MarkLine(it.optString("label"), it.dbl("value"), it.optInt("max", 1), it.optString("detail")) }
                val ev = s.optJSONObject("evaluation")
                MarkLine(tr("অফিসের মূল্যায়ন", "Office evaluation"), s.dbl("office"), 40, if (ev != null) tr("প্রধান অ্যাডমিন দিয়েছেন", "Given by the main admin") else tr("প্রধান অ্যাডমিন এখনো দেননি", "The main admin hasn't given it yet"))
                if (ev != null) {
                    EVAL.forEach { (k, l) -> Pair2(l(), num(ev.optInt(k)) + "/" + num(10)) }
                    ev.str("note")?.let { Spacer(Modifier.height(8.dp)); Note("“$it”\n" + tr("অফিসের মন্তব্য", "Office comment")) }
                }
            }
        }
        val hist = p.rows("history").reversed()
        if (hist.isNotEmpty()) item {
            AppCard {
                Title(tr("গত মাসগুলো", "Past months")); Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                    hist.forEach { h ->
                        val q = h.sub("score"); val pct = q.dbl("shown")?.let { it / q.optInt("outOf", 100).coerceAtLeast(1) }
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(pct?.let { num(Math.round(it * 100).toInt()) + "%" } ?: "—", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Box(Modifier.padding(vertical = 4.dp).height(90.dp).width(24.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFE8EEFB)), contentAlignment = Alignment.BottomCenter) {
                                if (pct != null) Box(Modifier.fillMaxWidth().fillMaxHeight(pct.toFloat().coerceIn(0.04f, 1f)).clip(RoundedCornerShape(8.dp)).background(ToneBlue))
                            }
                            Text(h.optString("label").split(" ").first(), color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        item {
            Rules(tr("মার্ক কীভাবে হিসাব হয়?", "How are marks counted?"), listOf(
                tr("মোট ১০০ নম্বর। ৬০ নম্বর সাইট নিজে হিসাব করে, ৪০ নম্বর দেন প্রধান অ্যাডমিন।", "100 marks in all. The site counts 60, the main admin gives 40."),
                tr("ক্লাস নেওয়া (২৫): আপনার দায়িত্বের ক্লাসগুলোর কতটি হয়েছে (মেকআপসহ)।", "Classes held (25): how many of your classes took place (with makeups)."),
                tr("সময়মতো রিপোর্ট (১৫): ক্লাসের দিন বা পরের দিনের মধ্যে রিপোর্ট।", "Reports on time (15): on the class day or the next day."),
                tr("অভিভাবকের রেটিং (২০): এই মাসে অভিভাবকদের দেওয়া গড় তারকা।", "Guardians' rating (20): average stars this month."),
                tr("শিক্ষার্থীর কারণে বা নোটিশসহ ছুটিতে ক্লাস না হলে আপনার মার্ক কাটা যায় না। আপনার কারণে ক্লাস না হলে মেকআপ ক্লাস নিলে ফেরত পাবেন।", "No marks are cut when the student misses or takes leave with notice. If you miss a class, a makeup class gives the marks back."),
                tr("কোনো অংশের তথ্য না থাকলে (যেমন এ মাসে রেটিং আসেনি) বাকি অংশ থেকে ৬০-এর হিসাব হয়। তথ্য না থাকায় নম্বর কাটা যায় না।", "If a part has no data (no rating this month, for example), the 60 is counted from the other parts."),
                tr("অফিসের মূল্যায়ন (৪০): ", "Office evaluation (40): ") + EVAL.joinToString(", ") { it.second() } + tr("। প্রতিটি ১০।", ". 10 each."),
                tr("৯০%+ অসাধারণ, ৮০%+ চমৎকার, ৭০%+ খুব ভালো, ৬০%+ ভালো।", "90%+ outstanding, 80%+ excellent, 70%+ very good, 60%+ good.")))
        }
    }
}
private val EVAL: List<Pair<String, () -> String>> = listOf(
    "teaching" to { tr("পড়ানোর মান", "Teaching quality") }, "discipline" to { tr("নিয়মানুবর্তিতা ও সময়", "Discipline and time") },
    "conduct" to { tr("আচরণ ও দায়িত্ববোধ", "Conduct and responsibility") }, "progress" to { tr("শিক্ষার্থীর অগ্রগতি", "Students' progress") })

@Composable
private fun OpinionsPage(p: JSONObject, nav: Nav) {
    val fb = p.sub("feedback")
    val count = fb.optInt("count")
    var all by remember { mutableStateOf(false) }
    Page(tr("অভিভাবকদের মতামত", "Guardians' feedback"), num(count) + tr("টি মতামত", " reviews"), onBack = nav.back) {
        item { Text(tr("আপনার শিক্ষার্থীদের অভিভাবকরা যা বলেছেন। কে দিয়েছেন তা দেখানো হয় না।", "What your students' guardians said. Who wrote it is not shown."), color = Muted, fontSize = 13.sp) }
        if (count == 0) { item { AppCard { Text(tr("এখনো কোনো মতামত আসেনি। অফিস থেকে অভিভাবকদের কাছে মতামতের লিংক পাঠানো হয়।", "No feedback yet. The office sends guardians a feedback link."), color = Muted) } }; return@Page }
        item {
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Title(num(fb.dbl("overall")), size = 42.sp, color = BlueDeep, maxLines = 1); Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) { Stars(Math.round(fb.dbl("overall") ?: 0.0).toInt(), 25); Text(num(count) + tr("টি মতামতের গড়", " reviews on average"), color = Muted, fontSize = 13.sp) }
                }
                Spacer(Modifier.height(10.dp))
                val dist = fb.optJSONArray("dist") ?: JSONArray()
                val top = (0 until dist.length()).maxOfOrNull { dist.optInt(it) }?.coerceAtLeast(1) ?: 1
                (0 until dist.length()).forEach { i ->
                    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(num(5 - i) + "★", Modifier.width(32.dp), color = Muted, fontSize = 13.sp); Bar(dist.optInt(i) / top.toFloat(), Modifier.weight(1f)); Text(num(dist.optInt(i)), Modifier.width(32.dp), color = Ink, fontSize = 13.sp, textAlign = TextAlign.End)
                    }
                }
            }
        }
        val asp = fb.rows("aspects").filter { it.dbl("value") != null }
        if (asp.isNotEmpty()) item {
            AppCard { asp.forEach { a -> Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) { Text(a.optString("label"), Modifier.weight(1f), color = Ink, fontSize = 15.sp); Stars(Math.round(a.dbl("value")!!).toInt(), 18); Text(num(a.dbl("value")), Modifier.width(34.dp), color = Muted, fontSize = 13.sp, textAlign = TextAlign.End) } } }
        }
        val c = fb.rows("comments")
        if (c.isEmpty()) item { AppCard { Text(tr("অভিভাবকরা শুধু তারকা দিয়েছেন, লিখিত মন্তব্য এখনো নেই।", "Guardians gave only stars, no written comments yet."), color = Muted) } }
        items(if (all) c else c.take(8)) { x ->
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) { Stars(x.optInt("rating"), 17); Spacer(Modifier.weight(1f)); Text(x.optString("month"), color = Muted, fontSize = 12.sp) }
                Spacer(Modifier.height(7.dp)); Text(x.optString("text"), color = Ink, fontSize = 15.sp)
            }
        }
        if (!all && c.size > 8) item { SoftButton(tr("আরো ", "See ") + num(c.size - 8) + tr("টি মন্তব্য দেখুন", " more comments"), Modifier.fillMaxWidth()) { all = true } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AmalPage(p: JSONObject, d: LiveData, nav: Nav) {
    val a = p.sub("amal")
    Page(tr("ছাত্রদের আমল", "Students' amal"), tr("৭ দিন", "7 days"), onBack = nav.back) {
        items(a.rows("alerts")) { x ->
            AppCard(edge = Color(0xFFEFC466)) {
                Text(x.optString("name") + ", " + x.optString("day") + tr(" হয়নি: ", " missed: ") + x.optString("miss"), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                x.str("note")?.let { Text(tr("কারণ: ", "Reason: ") + "“$it”", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp)) }
                d.contacts.firstOrNull { it.studentId == x.optString("id") && d.mine(it) }?.let { c ->
                    Spacer(Modifier.height(10.dp)); SoftButton(tr("জিজ্ঞেস করুন", "Ask"), Modifier.fillMaxWidth(), Icons.AutoMirrored.Rounded.Chat) { nav.chat(c) }
                }
            }
        }
        val st = a.rows("students")
        if (st.isEmpty()) { item { AppCard { Text(L.t("none"), color = Muted) } }; return@Page }
        item {
            AppCard {
                st.forEachIndexed { i, s ->
                    if (i > 0) HorizontalDivider(color = Line, modifier = Modifier.padding(vertical = 12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Title(s.optString("name"), size = 16.sp)
                            if (s.optInt("missing") > 0) Text(num(s.optInt("missing")) + tr(" দিন রিপোর্ট নেই", " days without a report"), color = Muted, fontSize = 12.sp)
                        }
                        Spacer(Modifier.width(8.dp))
                        val days = s.optJSONArray("days") ?: JSONArray()
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { (0 until days.length()).forEach { Dot(days.optString(it)) } }
                    }
                }
                HorizontalDivider(color = Line, modifier = Modifier.padding(vertical = 12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf("ok" to tr("৫ ওয়াক্ত পড়েছে", "All five prayers"), "miss" to tr("কোনো ওয়াক্ত বাদ", "Missed a prayer"), "none" to tr("রিপোর্ট পাঠায়নি", "No report")).forEach { (k, l) ->
                        Row(verticalAlignment = Alignment.CenterVertically) { Dot(k); Spacer(Modifier.width(5.dp)); Text(l, color = Muted, fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Dot(k: String) = Box(Modifier.size(14.dp).clip(CircleShape).background(when (k) { "ok" -> Color(0xFF1C9E5F); "miss" -> Color(0xFFF0A020); else -> Color(0xFFD0D9EC) }))

@Composable
private fun TrialsPage(p: JSONObject, nav: Nav) {
    val (next, past) = p.rows("trials").partition { it.optBoolean("upcoming") }
    var showPast by remember { mutableStateOf(false) }
    Page(tr("ট্রায়াল ক্লাস", "Trial classes"), if (next.isNotEmpty()) num(next.size) + tr("টি আসন্ন", " coming") else null, onBack = nav.back) {
        if (next.isEmpty()) item { AppCard { Text(tr("এখন কোনো আসন্ন ট্রায়াল ক্লাস নেই। অফিস ঠিক করে দিলে এখানে দেখাবে।", "No trial class is coming. When the office sets one, it appears here."), color = Muted) } }
        items(next, key = { it.optString("id") }) { TrialCard(it) }
        if (past.isNotEmpty()) {
            item { SoftButton(tr("আগের ট্রায়াল ক্লাস (", "Past trial classes (") + num(past.size) + tr("টি)", ")"), Modifier.fillMaxWidth(), if (showPast) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore) { showPast = !showPast } }
            if (showPast) items(past, key = { it.optString("id") }) { TrialCard(it) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrialCard(t: JSONObject) = AppCard {
    Title(t.optString("name"), size = 18.sp)
    t.str("course")?.let { Text(it, color = Muted, fontSize = 13.sp) }
    Spacer(Modifier.height(7.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Pill(t.optString("status"), when (t.optString("tone")) { "green" -> Tone.OK; "amber" -> Tone.WAIT; "blue" -> Tone.INFO; else -> Tone.GRAY })
        t.str("result")?.let { Pill(it, Tone.INFO) }
    }
    Pair2(tr("বাংলাদেশ সময়", "Bangladesh time"), t.optString("when"), line = t.str("local") != null)
    t.str("local")?.let { Pair2(tr("ছাত্রের সময়", "Student's time"), it, line = false) }
    t.str("feedback")?.let { Note("“$it”") }
}

@Composable
private fun RoutinePage(p: JSONObject, nav: Nav) {
    val days = p.rows("routine")
    Page(tr("সাপ্তাহিক রুটিন", "Weekly routine"), tr("বাংলাদেশ সময়, ", "Bangladesh time, ") + people(p.optInt("studentsCount")), onBack = nav.back) {
        if (days.isEmpty()) item { AppCard { Text(tr("এখনো আপনার কোনো নির্ধারিত শিক্ষার্থী নেই। অফিস শিক্ষার্থী দিলে এখানে দেখাবে।", "You have no students yet. They appear here when the office gives you some."), color = Muted) } }
        items(days) { x ->
            val today = x.optBoolean("today")
            AppCard(edge = if (today) Color(0xFF7FA9F5) else Line) {
                Row(verticalAlignment = Alignment.CenterVertically) { Title(x.optString("day"), Modifier.weight(1f), size = 18.sp); if (today) Pill(L.t("today")) }
                x.rows("items").forEach { s ->
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(s.optString("time"), Modifier.width(96.dp).clip(RoundedCornerShape(11.dp)).background(BlueSoft).padding(horizontal = 6.dp, vertical = 8.dp), color = BlueDeep, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) { Title(s.optString("name"), size = 16.sp); Text(s.optString("info"), color = Muted, fontSize = 13.sp) }
                    }
                }
            }
        }
    }
}

// ---------------- Free hours ----------------
private val WEEKDAYS = listOf("sat", "sun", "mon", "tue", "wed", "thu", "fri")
private fun hourGroups() = listOf(tr("ভোর ও সকাল", "Morning") to (5..11).toList(), tr("দুপুর", "Noon") to (12..14).toList(), tr("বিকাল", "Afternoon") to (15..17).toList(),
    tr("সন্ধ্যা", "Evening") to (18..19).toList(), tr("রাত", "Night") to (20..23).toList())
private fun h12(h: Int) = num(if (h % 12 == 0) 12 else h % 12)
private fun hh(h: Int) = "%02d".format(java.util.Locale.US, h)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SchedulePage(p: JSONObject, d: LiveData, nav: Nav) {
    val first = remember { p.sub("schedule") }
    val locked = first.sub("locked")
    fun lock(day: String, h: Int) = locked.sub(day).str(hh(h))
    val start = remember { WEEKDAYS.associateWith { x -> first.sub("initial").sub(x).let { o -> (5..23).filter { o.optString(hh(it)) == "free" } } } }
    val startDays = WEEKDAYS.filter { start.getValue(it).isNotEmpty() }
    var days by remember { mutableStateOf(startDays) }
    var same by remember { mutableStateOf(startDays.all { start[it] == start[startDays[0]] }) }
    var common by remember { mutableStateOf(startDays.firstOrNull()?.let { start.getValue(it) } ?: emptyList()) }
    val per = remember { mutableStateMapOf<String, List<Int>>().apply { putAll(start) } }
    var at by remember { mutableStateOf(startDays.firstOrNull() ?: "sat") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val scope = rememberCoroutineScope()
    val now = if (same) common else per[at].orEmpty()
    fun set(v: List<Int>) { val s = v.distinct().sorted(); if (same) common = s else per[at] = s; msg = null }
    fun isLocked(h: Int) = if (same) days.isNotEmpty() && days.all { lock(it, h) != null } else lock(at, h) != null
    fun freeOf(x: String) = (if (same) common else per[x].orEmpty()).filter { lock(x, it) == null }

    Page(tr("সাপ্তাহিক সময়সূচি", "Weekly free hours"), tr("বাংলাদেশ সময়", "Bangladesh time"), onBack = nav.back) {
        item { Text(tr("কোন ঘণ্টায় নতুন শিক্ষার্থী নিতে পারবেন (“খালি”) তা হালনাগাদ রাখুন। TQII-র ক্লাসের ঘণ্টাগুলো নিজে থেকেই “ক্লাস” দেখায়।", "Keep the hours when you can take new students up to date. Your TQII class hours are marked by themselves."), color = Muted, fontSize = 13.sp) }
        item {
            AppCard {
                Title(tr("কোন কোন দিন পড়াতে পারবেন?", "Which days can you teach?")); Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    WEEKDAYS.forEach { x -> Chip(daysLabel(listOf(x)), x in days) { days = if (x in days) days - x else WEEKDAYS.filter { it == x || it in days }; if (x in days) at = x else if (at !in days && days.isNotEmpty()) at = days[0]; msg = null } }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoftButton(tr("সব দিন", "Every day")) { days = WEEKDAYS }
                    SoftButton(tr("শুক্রবার ছাড়া সব দিন", "All but Friday")) { days = WEEKDAYS - "fri"; if (at == "fri") at = "sat" }
                }
            }
        }
        if (days.isNotEmpty()) {
            item {
                AppCard {
                    Title(tr("প্রতিদিন কি একই সময়ে পড়াবেন?", "Same hours every day?")); Spacer(Modifier.height(10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip(tr("হ্যাঁ, প্রতিদিন একই সময়", "Yes, the same"), same) { if (!same) { common = per[at].orEmpty(); same = true } }
                        Chip(tr("না, একেক দিন একেক সময়", "No, different"), !same) { if (same) { WEEKDAYS.forEach { per[it] = common }; same = false } }
                    }
                }
            }
            item {
                AppCard {
                    Title(tr("কোন কোন সময় খালি আছেন?", "Which hours are you free?")); Text(tr("যতগুলো ইচ্ছা চাপুন", "Tap as many as you like"), color = Muted, fontSize = 13.sp)
                    if (!same) FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        days.forEach { x -> Chip(daysLabel(listOf(x)) + " " + (per[x].orEmpty().size.takeIf { it > 0 }?.let { num(it) } ?: "—"), at == x, tone = ToneNavy) { at = x } }
                    }
                    hourGroups().forEach { (label, hrs) ->
                        val open = hrs.filter { !isLocked(it) }
                        val full = open.isNotEmpty() && open.all { it in now }
                        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            if (open.isNotEmpty()) Text(if (full) tr("বাদ দিন", "Clear") else tr("পুরোটা", "All"), Modifier.clickable { set(if (full) now - open.toSet() else now + open) }.padding(6.dp), color = BlueDeep, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            hrs.forEach { h ->
                                if (isLocked(h)) Text(h12(h) + tr("টা, TQII ক্লাস", ":00, TQII class"), Modifier.clip(RoundedCornerShape(12.dp)).background(ToneNavy).padding(horizontal = 12.dp, vertical = 9.dp), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                else Chip(h12(h) + tr("টা – ", " – ") + h12(h + 1) + tr("টা", ""), h in now) { set(if (h in now) now - h else now + h) }
                            }
                        }
                        if (same) hrs.mapNotNull { h -> days.filter { lock(it, h) != null }.takeIf { it.isNotEmpty() && !isLocked(h) }?.let { h12(h) + tr("টায় ", ":00 ") + daysLabel(it) } }.takeIf { it.isNotEmpty() }?.let {
                            Text(tr("TQII ক্লাস আছে: ", "TQII class at: ") + it.joinToString("; "), color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
            }
        }
        item {
            AppCard {
                Title(tr("আপনার খালি সময়:", "Your free hours:")); Spacer(Modifier.height(5.dp))
                val rows = days.map { it to freeOf(it) }.filter { it.second.isNotEmpty() }
                if (rows.isEmpty()) Text(tr("এখনো কিছু বাছাই করা হয়নি।", "Nothing chosen yet."), color = Muted, fontSize = 14.sp)
                rows.groupBy({ it.second }, { it.first }).forEach { (hrs, ds) -> Pair2(if (ds.size == 7) tr("প্রতিদিন", "Every day") else daysLabel(ds), ranges(hrs)) }
            }
        }
        msg?.let { (ok, t) -> item { Note(t, if (ok) Tone.OK else Tone.BAD) } }
        item {
            MainButton(tr("সময়সূচি সংরক্ষণ করুন", "Save free hours"), Modifier.fillMaxWidth(), loading = busy, icon = Icons.Rounded.Check) {
                busy = true; msg = null
                val slots = JSONObject(); days.forEach { x -> freeOf(x).takeIf { it.isNotEmpty() }?.let { hrs -> slots.put(x, JSONObject().apply { hrs.forEach { put(hh(it), "free") } }) } }
                scope.launch {
                    msg = try { Site.send("teacher", JSONObject().put("action", "schedule").put("slots", slots)) } catch (_: Exception) { false to L.t("netError") }
                    if (msg?.first == true) d.loadPanel()
                    busy = false
                }
            }
        }
    }
}

/** 16,17,18 → "বিকাল ৪:০০ – সন্ধ্যা ৭:০০" */
private fun ranges(hrs: List<Int>): String {
    val out = mutableListOf<String>(); var s = hrs[0]; var e = s
    for (h in hrs.drop(1) + (-9)) { if (h == e + 1) e = h else { out += time12("$s:00") + " – " + time12("${(e + 1) % 24}:00"); s = h; e = h } }
    return out.joinToString(", ")
}
