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

/** The student's (and guardian's) pages: the same content as the student panel on the website. */
@Composable
fun StudentTab(tab: String, d: LiveData, nav: Nav, busy: String?) {
    val p = d.panel
    when (tab) {
        "amal" -> if (p == null) Page(tr("আজকের আমল রিপোর্ট", "Today's amal report")) { item { PanelMissing(d) } } else AmalForm(p, d)
        "lessons" -> Page(tr("পড়ার রিপোর্ট", "Lesson reports"), d.me?.name) {
            if (p == null) { item { PanelMissing(d) }; return@Page }
            val list = p.rows("reports")
            if (list.isEmpty()) item { AppCard { Text(tr("এখনো কোনো রিপোর্ট নেই।", "No reports yet."), color = Muted) } }
            items(list) { r ->
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Title(dayMonth(r.optString("class_date")), Modifier.weight(1f)); Pill(repName(r.optString("status")), if (r.optString("status") == "held") Tone.OK else Tone.BAD)
                    }
                    r.str("lesson")?.let { Spacer(Modifier.height(8.dp)); IconLine(Icons.AutoMirrored.Rounded.MenuBook, it) }
                    r.str("performance")?.let { Spacer(Modifier.height(4.dp)); IconLine(Icons.Rounded.Star, perfName(it)) }
                    r.str("comment")?.let { Spacer(Modifier.height(8.dp)); Note("“$it”") }
                }
            }
        }
        "fee" -> Page(tr("হাদিয়া", "Hadiya"), d.me?.name) {
            if (p == null) { item { PanelMissing(d) }; return@Page }
            val list = p.rows("pays")
            if (list.isEmpty()) item { AppCard { Text(tr("এখনো কোনো পেমেন্টের তথ্য নেই।", "No payment records yet."), color = Muted) } }
            items(list) { r ->
                Row(Modifier.fillMaxWidth().panel().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    RowIcon(Icons.AutoMirrored.Rounded.ReceiptLong); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) { Title(r.str("billing_month")?.let(::monthYear) ?: "—"); Text(taka(r.dbl("amount_bdt")), color = Muted, fontSize = 14.sp) }
                    when (r.optString("status")) {
                        "confirmed" -> Pill(tr("পরিশোধিত", "Paid"), Tone.OK)
                        "rejected" -> Pill(L.t("cancelled"), Tone.BAD)
                        else -> Pill(tr("যাচাই হচ্ছে", "Being checked"), Tone.WAIT)
                    }
                }
            }
        }
        else -> StudentHome(d, nav, busy)
    }
}

@Composable
private fun StudentHome(d: LiveData, nav: Nav, busy: String?) {
    val p = d.panel
    val c = d.contacts.firstOrNull { it.studentId == d.me?.studentId }
    val live = c?.let { x -> d.active.firstOrNull { it.teacherId == x.teacherId && it.studentId == x.studentId } }
    Column(Modifier.fillMaxSize().background(Mist)) {
        BrandHeader(ownName(d, d.me?.name ?: ""), p?.str("course"), above = L.t("hello"), lead = if (p?.optJSONObject("mine") != null) ({ OwnFace(d, d.me?.name ?: "", 44.dp) { nav.open(Go("card")) } }) else null, lines = 2, actions = { LangSwitch(dark = true); HeadButton(Icons.AutoMirrored.Rounded.Logout, L.t("logout"), nav.logout) })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
            FullScreenBanner()
            if (d.error.isNotEmpty()) Note(d.error, Tone.BAD)
            if (c != null) Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(if (live != null) CardNavy else HeaderGradient)) {
                Watermark(0.12f)
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        InitialAvatar(c.teacherName, 50.dp); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Title(when {
                                live == null -> c.teacherName
                                live.status == "ringing" && live.callerId != Api.userId -> c.teacherName + tr(" কল দিচ্ছেন", " is calling")
                                else -> c.teacherName + tr(" ক্লাসে আছেন", " is in class")
                            }, size = 18.sp, color = Color.White)
                            Text(if (live != null) tr("আজকের ক্লাস", "Today's class") else tr("উস্তায কল দিলে এখানে “ক্লাসে যোগ দিন” আসবে", "“Join class” appears here when the teacher calls"), color = Sky, fontSize = 13.sp)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    if (live != null) MainButton(L.t("join"), Modifier.fillMaxWidth(), icon = Icons.Rounded.Videocam) { nav.call(c) }
                    else MainButton(tr("উস্তাযকে কল দিন", "Call the teacher"), Modifier.fillMaxWidth(), loading = busy == c.studentId, icon = Icons.Rounded.Videocam, tone = ToneNavy) { nav.call(c) }
                }
            } else if (!d.loading) AppCard { Text(tr("এখনো শিক্ষক দেওয়া হয়নি।", "No teacher yet."), color = Muted) }

            MainAdminCard(d.talk.people.sumOf { it.optInt("unread") }, busy == "office", { nav.office(false) }, { nav.office(true) }) { nav.open(Go("office")) }

            MyBookCard(nav)

            if (p != null && p.optJSONObject("amal") == null) Row(Modifier.fillMaxWidth().tap { nav.tab("amal") }.gloss(ToneGreen, 20.dp).padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.VolunteerActivism, null, tint = Color.White, modifier = Modifier.size(32.dp)); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Title(tr("আজকের আমল রিপোর্ট পাঠান", "Send today's amal report"), color = Color.White)
                    Text(tr("প্রতিদিন ক্লাসের পর পাঠানো বাধ্যতামূলক", "Required every day after class"), color = Color.White, fontSize = 13.sp)
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = Color.White)
            }

            if (p == null) PanelMissing(d) else {
                AppCard {
                    Title(L.t("myClasses"), size = 18.sp)
                    Pair2(L.t("teacher"), p.str("teacherName") ?: "—")
                    Pair2(tr("সময়", "Time"), (p.str("time")?.let(::time12) ?: "—") + tr(" (বাংলাদেশ)", " (Bangladesh)"))
                    Pair2(tr("দিন", "Days"), daysLabel(p.optJSONArray("days")?.let { a -> (0 until a.length()).map(a::getString) } ?: emptyList()).ifBlank { "—" }, line = false)
                }
                p.rows("reports").firstOrNull()?.let { r ->
                    AppCard {
                        SectionTitle(tr("সর্বশেষ পড়া", "Last lesson")) { Text(tr("সব দেখুন", "See all"), Modifier.clickable { nav.tab("lessons") }.padding(6.dp), color = BlueDeep, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
                        Pair2(dayMonth(r.optString("class_date")), r.str("lesson") ?: repName(r.optString("status")), line = r.str("performance") != null)
                        r.str("performance")?.let { Pair2(tr("শিক্ষকের মন্তব্য", "Teacher's remark"), perfName(it), line = false) }
                    }
                }
            }
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (c != null) BigTile(Icons.Rounded.Star, tr("মতামত দিন", "Give feedback"), ToneGold, Modifier.weight(1f).fillMaxHeight()) { nav.open(Go("feedback")) }
                BigTile(Icons.Rounded.Shield, tr("প্রধান অ্যাডমিনকে জানান", "Tell the main admin"), ToneViolet, Modifier.weight(1f).fillMaxHeight(), d.talk.unread) { nav.open(Go("office")) }
            }
            d.talk.groups.forEachIndexed { i, g ->
                TalkRow({ GroupIcon(i) }, g.optString("name"), g.str("last_body"), whenOf(g), g.optInt("unread"), { nav.open(Go("group", g.optString("id"))) })
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
fun BigTile(icon: ImageVector, label: String, tone: Brush, modifier: Modifier, badge: Int = 0, onClick: () -> Unit) {
    Column(modifier.tap(onClick = onClick).gloss(tone, 20.dp).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(30.dp)); Spacer(Modifier.weight(1f))
            if (badge > 0) Badge(badge) else Icon(Icons.Rounded.ChevronRight, null, tint = Color.White)
        }
        Spacer(Modifier.height(12.dp))
        Title(label, size = 16.sp, color = Color.White)
    }
}

@Composable
private fun IconLine(icon: ImageVector, text: String) = Row {
    Icon(icon, null, tint = Blue, modifier = Modifier.padding(top = 2.dp).size(17.dp)); Spacer(Modifier.width(8.dp)); Text(text, color = Ink, fontSize = 14.sp)
}

private fun prayers() = listOf("fajr" to tr("ফজর", "Fajr"), "dhuhr" to tr("যোহর", "Dhuhr"), "asr" to tr("আসর", "Asr"), "maghrib" to tr("মাগরিব", "Maghrib"), "isha" to tr("এশা", "Isha"))
private fun deeds() = listOf("quran" to tr("কোরআন তিলাওয়াত", "Quran recitation"), "dua" to tr("সকাল-সন্ধ্যার দোয়া", "Morning and evening duas"),
    "revision" to tr("আজকের পড়া রিভিশন", "Revised today's lesson"), "parents" to tr("মা-বাবার কথা মেনেছি", "Obeyed my parents"))

@Composable
private fun AmalForm(p: JSONObject, d: LiveData) {
    val sent = p.optJSONObject("amal")
    val scope = rememberCoroutineScope()
    val v = remember(sent != null) { mutableStateMapOf<String, Boolean>().apply { (prayers() + deeds()).forEach { (k, _) -> put(k, sent?.optBoolean(k) == true) } } }
    var note by remember(sent != null) { mutableStateOf(sent?.str("note") ?: "") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    Page(tr("আজকের আমল রিপোর্ট", "Today's amal report"), d.me?.name) {
        item {
            AppCard {
                if (sent != null) { Pill(tr("পাঠানো হয়েছে", "Sent"), Tone.OK); Spacer(Modifier.height(8.dp)) }
                Text(tr("যা করেছ টিক দাও। সত্যি কথা লেখো — উস্তায ও অফিস তোমাকে সাহায্য করবেন।", "Tick what you did. Be honest: your teacher and the office will help you."), color = Muted, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp)); Title(tr("৫ ওয়াক্ত নামাজ", "Five daily prayers")); Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    prayers().forEach { (k, l) ->
                        val on = v[k] == true
                        val s = RoundedCornerShape(15.dp)
                        Column(
                            Modifier.weight(1f).tap { v[k] = !on }.then(if (on) Modifier.gloss(ToneGreen, 15.dp, 3.dp) else Modifier.clip(s).background(Color(0xFFEDF1FA)).border(1.dp, Line, s)).padding(vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(if (on) Icons.Rounded.Check else Icons.Rounded.Close, null, tint = if (on) Color.White else Muted, modifier = Modifier.size(22.dp))
                            Text(l, color = if (on) Color.White else Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = Head, maxLines = 1)
                        }
                    }
                }
            }
        }
        item {
            AppCard {
                Title(tr("অন্যান্য আমল", "Other good deeds"))
                deeds().forEach { (k, l) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(l, Modifier.weight(1f), color = Ink, fontSize = 15.sp); Spacer(Modifier.width(8.dp))
                        Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xFFE1E9FB)).padding(3.dp)) {
                            listOf(true to L.t("yes"), false to L.t("no")).forEach { (yes, t) ->
                                val on = (v[k] == true) == yes
                                Box(Modifier.clickable { v[k] = yes }.then(if (!on) Modifier else if (yes) Modifier.gloss(ToneGreen, 10.dp, 2.dp) else Modifier.clip(RoundedCornerShape(10.dp)).background(Color.White)).padding(horizontal = 14.dp, vertical = 7.dp)) {
                                    Text(t, color = if (on && yes) Color.White else if (on) Ink else Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            AppCard {
                Title(tr("কিছু বলতে চাও? (না পারলে কেন)", "Anything to say? (if you couldn't, why)")); Spacer(Modifier.height(8.dp))
                OutlinedTextField(note, { note = it.take(1000) }, Modifier.fillMaxWidth(), minLines = 3, shape = RoundedCornerShape(14.dp), colors = fieldColors(),
                    placeholder = { Text(tr("যেমন: মাগরিবের সময় বাইরে ছিলাম…", "For example: I was outside at Maghrib…")) })
            }
        }
        msg?.let { (ok, t) -> item { Note(t, if (ok) Tone.OK else Tone.BAD) } }
        item {
            MainButton(if (sent != null) tr("রিপোর্ট ঠিক করে আবার পাঠান", "Correct and send again") else tr("রিপোর্ট পাঠান", "Send report"), Modifier.fillMaxWidth(), loading = busy, icon = Icons.AutoMirrored.Rounded.Send) {
                busy = true; msg = null
                scope.launch {
                    msg = try { Site.send("student", JSONObject().put("action", "amal").put("note", note).put("yes", JSONObject(v.toMap() as Map<*, *>))) } catch (_: Exception) { false to L.t("netError") }
                    if (msg?.first == true) d.loadPanel()
                    busy = false
                }
            }
        }
    }
}

@Composable
fun Stars(value: Int, size: Int, onPick: ((Int) -> Unit)? = null) {
    Row(horizontalArrangement = Arrangement.spacedBy(if (onPick != null) 2.dp else 1.dp)) {
        (1..5).forEach { i ->
            Icon(Icons.Rounded.Star, num(i), tint = if (i <= value) Color(0xFFF5AE1B) else Color(0xFFD5DEF0),
                modifier = Modifier.then(if (onPick != null) Modifier.clip(CircleShape).clickable { onPick(i) } else Modifier).size(size.dp))
        }
    }
}

private fun level(n: Int) = when (n) {
    1 -> tr("একদম ভালো নয়", "Not good at all"); 2 -> tr("উন্নতি দরকার", "Needs improvement"); 3 -> tr("মোটামুটি", "Fair")
    4 -> tr("ভালো", "Good"); 5 -> tr("খুব ভালো", "Very good"); else -> tr("চাপ দিন", "Tap")
}

@Composable
fun FeedbackPage(d: LiveData, nav: Nav) {
    val p = d.panel
    val title = tr("মতামত দিন", "Give feedback")
    if (p == null) { Page(title, onBack = nav.back) { item { PanelMissing(d) } }; return }
    val prev = remember { p.optJSONObject("feedback") }
    val asks = listOf("rating_teaching" to tr("পড়ানোর মান (বুঝিয়ে পড়ান কি না)", "Teaching (explains well)"), "rating_punctuality" to tr("সময়মতো ক্লাস (ঠিক সময়ে আসেন কি না)", "Punctual (comes on time)"),
        "rating_behavior" to tr("আচরণ ও ধৈর্য", "Manners and patience"), "rating_progress" to tr("শিক্ষার্থীর উন্নতি (পড়ায় অগ্রগতি)", "Student's progress"))
    val stars = remember { mutableStateMapOf<String, Int>().apply { (listOf("rating_overall") + asks.map { it.first }).forEach { put(it, prev?.optInt(it) ?: 0) } } }
    var comment by remember { mutableStateOf(prev?.str("comment") ?: "") }
    var giver by remember { mutableStateOf(prev?.str("giver_name") ?: "") }
    var self by remember { mutableStateOf(prev?.str("giver_relation") == "self") }
    var share by remember { mutableStateOf(prev?.optBoolean("share_public") == true) }
    var pub by remember { mutableStateOf(prev?.str("public_name") ?: "") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val scope = rememberCoroutineScope()
    @Composable fun field(v: String, max: Int, lines: Int, label: String, set: (String) -> Unit) =
        OutlinedTextField(v, { set(it.take(max)) }, Modifier.fillMaxWidth().padding(top = 8.dp), minLines = lines, label = { Text(label) }, shape = RoundedCornerShape(14.dp), colors = fieldColors())

    Page(title, p.str("teacherName"), onBack = nav.back) {
        if (prev != null && msg == null) item { Note(tr("এই মাসে আপনি আগেই মতামত দিয়েছেন। চাইলে বদলে আবার জমা দিন।", "You already gave feedback this month. You can change it and send again.")) }
        item {
            Column(Modifier.fillMaxWidth().panel().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Title(tr("সার্বিকভাবে শিক্ষক কেমন?", "How is the teacher overall?"), size = 18.sp); Spacer(Modifier.height(10.dp))
                Stars(stars["rating_overall"] ?: 0, 46) { stars["rating_overall"] = it }
                Spacer(Modifier.height(8.dp)); Pill(level(stars["rating_overall"] ?: 0), if ((stars["rating_overall"] ?: 0) > 0) Tone.OK else Tone.GRAY)
            }
        }
        item {
            AppCard {
                asks.forEachIndexed { i, (k, l) ->
                    if (i > 0) HorizontalDivider(color = Line, modifier = Modifier.padding(vertical = 10.dp))
                    Text(l, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold); Spacer(Modifier.height(5.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Stars(stars[k] ?: 0, 34) { stars[k] = it }; Spacer(Modifier.width(10.dp)); Text(level(stars[k] ?: 0), color = Muted, fontSize = 12.sp)
                    }
                }
            }
        }
        item {
            AppCard {
                field(comment, 800, 3, tr("আপনার মন্তব্য বা পরামর্শ (ঐচ্ছিক)", "Your comment or advice (optional)")) { comment = it }
                Spacer(Modifier.height(14.dp)); Title(tr("মতামত কে দিচ্ছেন?", "Who is giving feedback?"), size = 16.sp); Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip(tr("অভিভাবক", "Guardian"), !self) { self = false }; Chip(tr("শিক্ষার্থী নিজে", "The student"), self) { self = true }
                }
                field(giver, 120, 1, tr("আপনার নাম (ঐচ্ছিক)", "Your name (optional)")) { giver = it }
                Text(tr("আপনার তারকা ও মন্তব্য শিক্ষক দেখতে পাবেন, তবে কে দিয়েছেন তা দেখবেন না। নাম শুধু অফিস দেখবে।", "The teacher sees the stars and comment but not who gave them. Only the office sees the name."), color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
        item {
            AppCard {
                Row(Modifier.clickable { share = !share }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(share, { share = it }, colors = CheckboxDefaults.colors(checkedColor = Blue))
                    Column(Modifier.weight(1f)) {
                        Text(tr("আমার মন্তব্য TQII ওয়েবসাইটে প্রকাশ করা যাবে", "My comment may be shown on the TQII website"), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(tr("অফিস দেখে অনুমোদন করলে তবেই \"আমাদের সম্পর্কে\" পাতায় দেখাবে। শিক্ষকের নাম দেখানো হবে না।", "It appears on the About page only after the office approves it. The teacher's name is not shown."), color = Muted, fontSize = 13.sp)
                    }
                }
                if (share) field(pub, 120, 1, tr("ওয়েবসাইটে যে নাম দেখাবে (ঐচ্ছিক)", "Name to show on the website (optional)")) { pub = it }
            }
        }
        msg?.let { (ok, t) -> item { Note(t, if (ok) Tone.OK else Tone.BAD) } }
        item {
            MainButton(tr("মতামত জমা দিন", "Send feedback"), Modifier.fillMaxWidth(), loading = busy, icon = Icons.AutoMirrored.Rounded.Send) {
                if ((stars["rating_overall"] ?: 0) == 0) { msg = false to tr("সার্বিক মূল্যায়নে অন্তত একটি তারকা দিন।", "Give at least one star overall."); return@MainButton }
                busy = true; msg = null
                scope.launch {
                    val b = JSONObject(stars.toMap() as Map<*, *>).put("action", "feedback").put("comment", comment).put("giver_name", giver)
                        .put("giver_relation", if (self) "self" else "guardian").put("share_public", share).put("public_name", pub)
                    msg = try { Site.send("student", b) } catch (_: Exception) { false to L.t("netError") }
                    if (msg?.first == true) d.loadPanel()
                    busy = false
                }
            }
        }
    }
}

// ---- words used by the website for these values ----
fun repName(s: String) = when (s) {
    "held" -> tr("ক্লাস হয়েছে", "Class held"); "student_absent" -> tr("অনুপস্থিত", "Absent"); "teacher_absent" -> tr("শিক্ষক অনুপস্থিত", "Teacher absent")
    "tech_issue" -> tr("ইন্টারনেট/বিদ্যুৎ সমস্যা", "Internet/power problem"); "leave_notice" -> tr("নোটিশ দিয়ে ছুটি", "Leave with notice"); else -> s
}
fun perfName(s: String) = when (s) {
    "excellent" -> tr("চমৎকার", "Excellent"); "good" -> tr("ভালো হয়েছে", "Good"); "average" -> tr("মোটামুটি", "Fair")
    "weak", "needs_attention" -> tr("আরো চেষ্টা দরকার", "Needs more effort"); else -> s
}
private fun date(ymd: String, pattern: String): String = try {
    java.text.SimpleDateFormat(pattern, if (L.lang == "bn") java.util.Locale("bn", "BD") else java.util.Locale.ENGLISH).format(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(ymd.take(10))!!)
} catch (_: Exception) { ymd }
fun dayMonth(ymd: String) = num(date(ymd, "d MMMM"))
fun monthYear(ymd: String) = num(date(ymd, "MMMM yyyy"))
fun taka(n: Double?): String = "৳" + num(java.text.NumberFormat.getIntegerInstance(java.util.Locale.US).format(Math.round(n ?: 0.0)))
