package com.tqii.liveclass

import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONObject

// Groups for one audience each: male teachers, female teachers, adult students, children. As many as wanted.
data class GroupRule(val audience: String, val gender: String?, val everyone: Boolean)
data class GroupPerson(val id: String, val name: String, val audience: String, val gender: String?, val age: Int?)
class GroupBook(val rules: Map<String, GroupRule>, val people: List<GroupPerson>)

private class Audience(val key: String, val student: Boolean, val tone: Brush, val icon: ImageVector, private val n: Pair<String, String>, private val s: Pair<String, String>) {
    val name get() = tr(n.first, n.second)
    val sub get() = tr(s.first, s.second)
}
private val AUDIENCES = listOf(
    Audience("men_teachers", false, ToneBlue, Icons.Rounded.Person, "উস্তায" to "Male teachers", "পুরুষ শিক্ষক" to "Men"),
    Audience("women_teachers", false, ToneViolet, Icons.Rounded.Person, "শিক্ষিকা" to "Female teachers", "মহিলা শিক্ষক" to "Women"),
    Audience("adults", true, ToneGreen, Icons.Rounded.Groups, "প্রাপ্তবয়স্ক" to "Adults", "১৮ বছর বা বেশি" to "18 or older"),
    Audience("children", true, ToneGold, Icons.Rounded.Groups, "ছোটদের" to "Children", "১৮ বছরের নিচে" to "Under 18"),
)

fun LazyListScope.groupsPart(d: AdminData, nav: AdminNav, at: String, onAt: (String) -> Unit) {
    val book = d.groups
    item {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(tr("সব", "All"), at.isEmpty()) { onAt("") }
            AUDIENCES.forEach { a -> Chip(a.name, at == a.key, tone = a.tone) { onAt(if (at == a.key) "" else a.key) } }
        }
    }
    item {
        Row(Modifier.fillMaxWidth().tap(book != null) { nav.open(Go("groupEdit", "", at)) }.panel(edge = Color(0xFF9DBDF7)).padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).gloss(ToneCyan, 14.dp, 3.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Add, null, tint = Color.White) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) { Title(tr("নতুন গ্রুপ খুলুন", "Open a new group")); Text(tr("যত খুশি খুলতে পারবেন", "As many as you like"), color = Muted, fontSize = 13.sp) }
        }
    }
    if (book == null) { item { if (d.error.isEmpty()) Loading() else Note(d.error, Tone.BAD) }; return }
    fun rule(g: JSONObject) = book.rules[g.optString("id")]
    fun kind(g: JSONObject) = rule(g)?.let { r -> AUDIENCES.firstOrNull { it.key == r.audience } }
    val shown = d.talk.groups.filter { at.isEmpty() || rule(it)?.audience == at }
    if (shown.isEmpty() && at.isNotEmpty()) item { EmptyCard(tr("এখানে এখনো কোনো গ্রুপ নেই।", "No group here yet.")) }
    listOf(false, true).forEach { student ->
        val part = shown.filter { (kind(it)?.student == true) == student }
        if (part.isEmpty()) return@forEach
        item(key = "part$student") { SectionTitle(if (student) tr("শিক্ষার্থী", "Students") else tr("শিক্ষক", "Teachers")) }
        items(part, key = { it.optString("id") }) { g ->
            val id = g.optString("id"); val a = kind(g); val r = rule(g)
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AudienceIcon(a, 46.dp); Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Title(g.optString("name"))
                        Line2(Icons.Rounded.Groups, num(g.optInt("members")) + tr(" জন", " people") + (a?.let { ", " + it.sub } ?: "") +
                            when (r?.gender) { "male" -> tr(", শুধু পুরুষ", ", men only"); "female" -> tr(", শুধু মহিলা", ", women only"); else -> "" })
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    MainButton(tr("মেসেজ পাঠান", "Send message"), Modifier.weight(2.2f), icon = Icons.AutoMirrored.Rounded.Send) { nav.open(Go("group", id)) }
                    SoftButton(tr("সদস্য", "Members"), Modifier.weight(1f)) { nav.open(Go("groupEdit", id)) }
                }
            }
        }
    }
}

@Composable
private fun AudienceIcon(a: Audience?, size: Dp) = Box(Modifier.size(size).gloss(a?.tone ?: ToneBlue, size * 0.3f, 3.dp), contentAlignment = Alignment.Center) {
    Icon(a?.icon ?: Icons.Rounded.Campaign, null, tint = Color.White, modifier = Modifier.size(size * 0.54f))
}

@Composable
fun GroupEdit(d: AdminData, id: String, start: String, nav: AdminNav) {
    val scope = rememberCoroutineScope()
    val g = remember { d.talk.groups.firstOrNull { it.optString("id") == id } }
    LaunchedEffect(Unit) { if (d.groups == null) d.loadGroups() }
    val book = d.groups
    if (book == null) { Page(tr("গ্রুপের সদস্য", "Group members"), onBack = nav.back) { item { if (d.error.isEmpty()) Loading() else Note(d.error, Tone.BAD) } }; return }
    val rule = remember { book.rules[id] }
    val old = g != null && rule == null // a group from before: all teachers, or some of them
    var who by remember { mutableStateOf(if (old) "teachers" else rule?.audience ?: start.ifEmpty { "men_teachers" }) }
    var gender by remember { mutableStateOf(rule?.gender) }
    var all by remember { mutableStateOf(if (old) g?.optBoolean("all_teachers") == true else rule?.everyone ?: true) }
    var name by remember { mutableStateOf(g?.optString("name") ?: "") }
    var picked by remember { mutableStateOf<Set<String>?>(if (g == null) emptySet() else null) }
    var q by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var ask by remember { mutableStateOf(false) }
    LaunchedEffect(id) { if (g != null) try { picked = Site.members(id) } catch (e: Exception) { e.pass(); err = errText(e) } }
    val a = AUDIENCES.firstOrNull { it.key == who }
    val student = a?.student == true
    val list = book.people.filter { p -> if (old) p.audience == "men_teachers" || p.audience == "women_teachers" else p.audience == who && (!student || gender == null || p.gender == gender) }
    val chosen = picked.orEmpty().filter { k -> list.any { it.id == k } }
    fun save(work: suspend () -> Unit) {
        busy = true; err = ""
        scope.launch {
            try { work(); d.loadTalk(); d.loadGroups(); nav.say(L.t("saved")); nav.back() } catch (e: Exception) { e.pass(); err = errText(e) }
            busy = false
        }
    }
    Page(if (g == null) tr("নতুন গ্রুপ", "New group") else tr("গ্রুপের সদস্য", "Group members"), tr("শুধু আপনি লিখতে পারবেন, সদস্যরা পড়বেন", "Only you write, members read"), onBack = nav.back) {
        if (old) item {
            Row(Modifier.fillMaxWidth().panel().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                AudienceIcon(null, 46.dp); Spacer(Modifier.width(11.dp))
                Column { Title(tr("সকল শিক্ষক", "All teachers")); Text(tr("উস্তায ও শিক্ষিকা একসাথে", "Men and women together"), color = Muted, fontSize = 13.sp) }
            }
        } else {
            item { Title(tr("কাদের জন্য?", "For whom?")) }
            items(AUDIENCES.chunked(2), key = { it[0].key }) { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { x ->
                        val on = who == x.key
                        Column(
                            Modifier.weight(1f).tap { who = x.key }.panel(18.dp, if (on) Blue else Line).then(if (on) Modifier.border(2.dp, Blue, RoundedCornerShape(18.dp)) else Modifier).padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            AudienceIcon(x, 44.dp); Spacer(Modifier.height(7.dp)); Title(x.name, size = 16.sp, maxLines = 1); Text(x.sub, color = Muted, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        item { AppCard { Field(tr("গ্রুপের নাম", "Group name"), name, 60, 1, if (old) tr("যেমন: সকল শিক্ষক", "For example: All teachers") else tr("যেমন: ${a?.name} গ্রুপ", "For example: ${a?.name}")) { name = it } } }
        item { Title(tr("কারা থাকবেন?", "Who is in it?")) }
        if (student) item {
            Segments(if (who == "children") listOf(tr("ছেলে ও মেয়ে", "Both"), tr("শুধু ছেলে", "Boys only"), tr("শুধু মেয়ে", "Girls only")) else listOf(tr("সবাই একসাথে", "Both"), tr("শুধু পুরুষ", "Men only"), tr("শুধু মহিলা", "Women only")),
                when (gender) { "male" -> 1; "female" -> 2; else -> 0 }) { gender = listOf(null, "male", "female")[it] }
        }
        item { Segments(listOf(tr("সবাই", "Everyone"), tr("নিজে বেছে নেব", "I choose")), if (all) 0 else 1) { all = it == 0 } }
        if (all) item {
            Row(Modifier.fillMaxWidth().panel(edge = Color(0xFF7FD9A9)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null, tint = Success, modifier = Modifier.size(28.dp)); Spacer(Modifier.width(11.dp))
                Column {
                    Title(tr("এখন ${num(list.size)} জন থাকবেন", "${list.size} people now"))
                    Text(if (student) tr("নতুন কেউ ভর্তি হলে বয়স দেখে নিজে থেকেই যোগ হবেন।", "New students join by themselves, by age.") else tr("নতুন কেউ এলে নিজে থেকেই যোগ হবেন।", "New ones join by themselves."), color = Muted, fontSize = 13.sp)
                }
            }
        } else if (picked == null) { if (err.isEmpty()) item { Loading() } }
        else {
            if (list.size > 8) item { SearchField(q) { q = it } }
            if (list.isEmpty()) item { EmptyCard(tr("লগইন আছে এমন কেউ এখনো নেই।", "Nobody here has a login yet.")) }
            items(list.filter { it.name.contains(q.trim(), true) }, key = { it.id }) { p ->
                val on = p.id in picked!!
                Row(Modifier.fillMaxWidth().tap { picked = if (on) picked!! - p.id else picked!! + p.id }.panel(18.dp, if (on) Color(0xFF7FA9F5) else Line).padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                    InitialAvatar(p.name, 42.dp); Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) { Title(p.name, size = 16.sp); if (p.age != null) Text(num(p.age) + tr(" বছর", " years"), color = Muted, fontSize = 13.sp) }
                    Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, tint = if (on) Blue else Color(0xFFB9C6E2))
                }
            }
        }
        if (err.isNotEmpty()) item { Note(err, Tone.BAD) }
        item {
            MainButton(if (g == null) tr("গ্রুপ খুলুন", "Open group") else L.t("save"), Modifier.fillMaxWidth(), enabled = all || picked != null, loading = busy, icon = Icons.Rounded.Check) {
                when {
                    name.trim().length < 2 -> err = tr("গ্রুপের নাম লিখুন", "Write a group name")
                    !all && chosen.isEmpty() -> err = tr("অন্তত একজন সদস্য বাছুন", "Choose at least one member")
                    old -> save { Site.saveGroup(id, name.trim(), all, if (all) emptyList() else chosen) }
                    else -> save { Site.saveGroupFor(g?.optString("id"), name.trim(), who, if (student) gender else null, all, if (all) emptyList() else chosen) }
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
