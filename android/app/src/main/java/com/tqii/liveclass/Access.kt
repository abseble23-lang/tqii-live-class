package com.tqii.liveclass

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

// Who may enter which classes: all of them, or only those of chosen students.
data class AccessPerson(val id: String, val name: String, val admin: Boolean, val gender: String?, val teacherId: String?, val every: Boolean, val students: List<String>) {
    val role get() = if (admin) tr("অ্যাডমিন", "Admin") else if (gender == "female") tr("শিক্ষিকা", "Teacher") else tr("শিক্ষক", "Teacher")
    val tone get() = if (gender == "female") ToneViolet else if (admin) ToneGreen else ToneBlue
}
data class AccessClass(val id: String, val name: String, val age: Int?, val time: String?, val teacherId: String, val teacher: String)
class AccessBook(val people: List<AccessPerson>, val classes: List<AccessClass>)

@Composable
fun AccessPage(nav: AdminNav) {
    var book by remember { mutableStateOf<AccessBook?>(null) }
    var err by remember { mutableStateOf("") }
    var part by remember { mutableIntStateOf(0) }
    WhileOpen(60_000) { try { book = Site.accessBook(); err = "" } catch (e: Exception) { e.pass(); err = L.t("netError") } }
    Page(L.t("access"), tr("কে কোন ক্লাসে ঢুকে দেখতে পারবেন", "Who may look into which class"), onBack = nav.back) {
        item { Segments(listOf(tr("সবাই", "Everyone"), tr("শিক্ষক", "Teachers"), tr("অ্যাডমিন", "Admins")), part) { part = it } }
        if (err.isNotEmpty()) item { Note(err, Tone.BAD) }
        val list = book?.people?.filter { part == 0 || (part == 2) == it.admin }
        if (list == null) { if (err.isEmpty()) item { Loading() }; return@Page }
        if (list.isEmpty()) item { EmptyCard() }
        items(list, key = { it.id }) { p ->
            val n = p.students.size; val on = p.every || n > 0
            Column(Modifier.fillMaxWidth().panel(18.dp, if (on) Color(0xFF7FA9F5) else Line).padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    InitialAvatar(p.name, 46.dp, p.tone); Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Title(p.name, size = 16.sp); Text(p.role, color = Muted, fontSize = 13.sp)
                        Text(if (p.every) tr("সব ক্লাসে ঢুকতে পারবেন", "May enter all classes") else if (n > 0) tr("${num(n)}টি ক্লাসে ঢুকতে পারবেন", "May enter $n classes") else tr("অনুমতি নেই", "No permission"),
                            color = if (on) BlueDeep else Muted, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (on) MainButton(tr("ক্লাস বদলান", "Change"), Modifier.fillMaxWidth(), icon = Icons.Rounded.Check) { nav.open(Go("accessEdit", p.id)) }
                else SoftButton(tr("ক্লাস বেছে দিন", "Choose"), Modifier.fillMaxWidth(), Icons.Rounded.Add) { nav.open(Go("accessEdit", p.id)) }
            }
        }
    }
}

/** Tap a student: the name leaves the list at once and glides to the chosen ones above. */
@Composable
fun AccessEdit(id: String, nav: AdminNav) {
    val scope = rememberCoroutineScope()
    var person by remember { mutableStateOf<AccessPerson?>(null) }
    var all by remember { mutableStateOf<List<AccessClass>>(emptyList()) }
    var every by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<List<String>>(emptyList()) }
    var q by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    LaunchedEffect(id) {
        try {
            val b = Site.accessBook(); val p = b.people.first { it.id == id }
            all = b.classes.filter { it.teacherId != p.teacherId } // the own classes are open to a teacher anyway
            every = p.every; picked = p.students.filter { s -> all.any { it.id == s } }; person = p
        } catch (e: Exception) { e.pass(); err = L.t("netError") }
    }
    Column(Modifier.fillMaxSize().background(Mist).imePadding()) {
        BrandHeader(person?.name ?: L.t("access"), person?.role, onBack = nav.back, actions = { Logo(38.dp) })
        val p = person
        if (p == null) { if (err.isEmpty()) Loading() else Note(err, Tone.BAD, Modifier.padding(16.dp)); return@Column }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "every") {
                Row(Modifier.fillMaxWidth().panel().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Title(tr("সব ক্লাসে", "All classes"))
                        Text(if (every) tr("যেকোনো লাইভ ক্লাসে ঢুকতে পারবেন। শিক্ষক ও ছাত্রের চ্যাটও দেখতে পারবেন।", "May enter any live class, and may see the chats of teacher and student.")
                            else tr("কোন কোন ক্লাসে ঢুকতে পারবেন, নামে চাপ দিয়ে বেছে দিন", "Tap the names of the classes this person may enter"), color = Muted, fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(8.dp)); BlueSwitch(every) { every = it }
                }
            }
            if (every) return@LazyColumn
            item(key = "to") { SectionTitle(tr("এই ক্লাসগুলোতে ঢুকতে পারবেন", "May enter these classes"), Modifier.animateItem()) { Pill(num(picked.size), Tone.OK) } }
            if (picked.isEmpty()) item(key = "none") { Note(tr("নিচের তালিকা থেকে নামে চাপ দিন", "Tap names in the list below"), modifier = Modifier.animateItem()) }
            items(picked.mapNotNull { s -> all.firstOrNull { it.id == s } }, key = { it.id }) { c -> ClassRow(c, true, flyIn()) { picked = picked - c.id } }
            val left = all.filter { it.id !in picked }
            item(key = "from") { SectionTitle(tr("শিক্ষার্থী", "Students"), Modifier.animateItem()) { Pill(num(left.size)) } }
            item(key = "find") { Box(Modifier.animateItem()) { SearchField(q) { q = it } } }
            val found = left.filter { "${it.name} ${it.teacher}".contains(q.trim(), true) }
            if (found.isEmpty()) item(key = "all") { EmptyCard(if (left.isEmpty()) tr("সবাইকে যোগ করা হয়েছে", "Everyone is added") else L.t("none")) }
            items(found, key = { it.id }) { c -> ClassRow(c, false, flyIn()) { picked = picked + c.id } }
        }
        Column(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(16.dp, 12.dp)) {
            if (err.isNotEmpty()) Note(err, Tone.BAD, Modifier.padding(bottom = 10.dp))
            MainButton(if (every) tr("সব ক্লাসের অনুমতি দিন", "Allow all classes") else if (picked.isEmpty()) tr("অনুমতি ছাড়া রাখুন", "Keep without permission") else tr("${num(picked.size)}টি ক্লাসের অনুমতি দিন", "Allow ${picked.size} classes"),
                Modifier.fillMaxWidth(), loading = busy, icon = Icons.Rounded.Check, tone = ToneGreen) {
                busy = true; err = ""
                scope.launch {
                    try { Site.saveAccess(p.id, every, picked); nav.say(L.t("saved")); nav.back() } catch (e: Exception) { e.pass(); err = tr("সেভ হয়নি। আবার চেষ্টা করুন।", "Not saved. Try again.") }
                    busy = false
                }
            }
        }
    }
}

private val GLIDE = spring<IntOffset>(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
@Composable
private fun androidx.compose.foundation.lazy.LazyItemScope.flyIn(): Modifier = Modifier.animateItem(fadeInSpec = tween(160), placementSpec = GLIDE, fadeOutSpec = tween(120))

@Composable
private fun ClassRow(c: AccessClass, on: Boolean, modifier: Modifier, onTap: () -> Unit) {
    Row(modifier.fillMaxWidth().tap(onClick = onTap).panel(17.dp, if (on) Color(0xFF7FD9A9) else Line).padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
        InitialAvatar(c.name, 42.dp, if (c.age != null && c.age < 18) ToneGold else ToneGreen); Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Title(c.name, size = 16.sp)
            Text(c.teacher + if (c.time != null) " · " + time12(c.time) else "", color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Icon(if (on) Icons.Rounded.Close else Icons.Rounded.AddCircle, if (on) tr("বাদ দিন", "Remove") else tr("যোগ করুন", "Add"), tint = if (on) Muted else Blue, modifier = Modifier.size(26.dp))
    }
}
