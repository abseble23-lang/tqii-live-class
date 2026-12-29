package com.tqii.liveclass

import android.content.Context
import android.graphics.*
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AdminTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext.applicationContext
    private fun nodes(): List<AccessibilityNodeInfo> { ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo; val l = mutableListOf<AccessibilityNodeInfo>(); fun all(n: AccessibilityNodeInfo?) { n ?: return; l += n; for (i in 0 until n.childCount) all(n.getChild(i)) }; all(ins.uiAutomation.rootInActiveWindow); return l }
    private fun find(t: String) = nodes().firstOrNull { it.text?.toString()?.contains(t) == true || it.contentDescription?.toString() == t }
    private fun until(what: String, ms: Long, ok: () -> Boolean) { val t = System.currentTimeMillis(); while (!ok()) { if (System.currentTimeMillis() - t > ms) { shot("fail-admin"); throw AssertionError("not in $ms ms: $what") }; Thread.sleep(100) } }
    private fun shot(n: String) { Thread.sleep(700); ins.uiAutomation.takeScreenshot()?.let { val b = it.copy(Bitmap.Config.ARGB_8888, false); File(ctx.filesDir, "shots").mkdirs(); File(ctx.filesDir, "shots/$n.jpg").outputStream().use { o -> Bitmap.createScaledBitmap(b, 540, b.height * 540 / b.width, true).compress(Bitmap.CompressFormat.JPEG, 82, o) } } }
    private fun sh(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(c)).bufferedReader().readText()
    /** A small screen shows only a part of a page: move it until the words are well inside. */
    private fun seek(t: String): Boolean {
        val m = ctx.resources.displayMetrics; val w = m.widthPixels / 2; val h = m.heightPixels; val r = Rect()
        fun seen() = find(t)?.let { it.getBoundsInScreen(r); r.height() > 4 && r.bottom < h * 0.97 && r.top > h * 0.14 } == true
        for (up in listOf(true, false)) for (n in 0..6) { if (seen()) return true; sh(if (up) "input swipe $w ${h * 7 / 10} $w ${h * 4 / 10} 500" else "input swipe $w ${h * 4 / 10} $w ${h * 7 / 10} 500"); Thread.sleep(700) }
        return find(t) != null
    }
    private fun tap(t: String) { until("text $t", 25000) { find(t) != null || seek(t) }; seek(t); val r = Rect(); find(t)!!.getBoundsInScreen(r); sh("input tap ${r.centerX()} ${r.centerY()}"); Thread.sleep(800) }

    private val sent = java.util.Collections.synchronizedList(ArrayList<Pair<String, JSONObject>>())
    private fun o(vararg p: Pair<String, Any?>) = JSONObject().apply { p.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }
    private val kids = listOf("আব্দুল্লাহ", "ইউসুফ", "মারইয়াম", "হামজা", "আয়েশা", "যায়েদ")
    private fun answer(path: String, body: String): String {
        val f = path.substringAfter("/rpc/", ""); if (f.isNotEmpty()) sent += f to (if (body.startsWith("{")) JSONObject(body) else JSONObject())
        return when (f) {
            "group_book" -> o("rules" to JSONArray(listOf(o("id" to "g2", "audience" to "children", "gender" to "male", "everyone" to true))),
                "people" to JSONArray(listOf("উস্তায রফিক", "উস্তায সালমান").mapIndexed { i, n -> o("id" to "t$i", "name" to n, "audience" to "men_teachers", "gender" to "male", "age" to null) } + o("id" to "w0", "name" to "উস্তাযা ফাতিমা", "audience" to "women_teachers", "gender" to "female", "age" to null) +
                    kids.mapIndexed { i, n -> o("id" to "k$i", "name" to n, "audience" to if (i == 5) "adults" else "children", "gender" to if (i == 2 || i == 4) "female" else "male", "age" to if (i == 5) 31 else 7 + i) })).toString()
            "live_access_book" -> o("people" to JSONArray(listOf(o("id" to "p1", "name" to "উস্তায রফিক", "kind" to "teacher", "gender" to "male", "teacher_id" to "t1", "every" to false, "students" to JSONArray(listOf("s1"))), o("id" to "p2", "name" to "সহকারী (নমুনা)", "kind" to "admin", "gender" to null, "teacher_id" to null, "every" to true, "students" to JSONArray()))),
                "classes" to JSONArray(kids.mapIndexed { i, n -> o("id" to "s$i", "name" to n, "age" to if (i == 5) 31 else 7 + i, "class_time" to "19:30:00", "teacher_id" to if (i == 0) "t1" else "t2", "teacher" to if (i == 0) "উস্তায রফিক" else "উস্তায সালমান") })).toString()
            "live_watch_list" -> JSONArray(listOf(o("student_id" to "s1", "student_name" to "ইউসুফ", "teacher_id" to "t2", "teacher_name" to "উস্তায সালমান", "class_days" to JSONArray(), "class_time" to "19:30:00", "call_id" to "c9"), o("student_id" to "s3", "student_name" to "হামজা", "teacher_id" to "t2", "teacher_name" to "উস্তায সালমান", "class_days" to JSONArray(listOf("sat", "mon")), "class_time" to "20:00:00", "call_id" to null))).toString()
            else -> if (f.startsWith("group_save") || f == "live_access_save") "null" else "[]"
        }
    }
    private fun web() { val ss = java.net.ServerSocket(8099, 50, java.net.InetAddress.getByName("127.0.0.1")); Thread { while (true) { val c = ss.accept(); Thread { try {
        val i = c.getInputStream(); val head = StringBuilder(); while (!head.endsWith("\r\n\r\n")) { val b = i.read(); if (b < 0) return@Thread; head.append(b.toChar()) }
        val n = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0; val b = ByteArray(n); var k = 0; while (k < n) { val r = i.read(b, k, n - k); if (r < 0) break; k += r }
        val out = answer(head.split(" ")[1], String(b)).toByteArray()
        c.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }; c.close()
    } catch (_: Exception) {} }.start() } }.start() }
    private fun last(f: String) = synchronized(sent) { sent.lastOrNull { it.first == f }?.second }

    @Test fun admin() {
        ctx.getSharedPreferences("session_web", Context.MODE_PRIVATE).edit().putString("at", "x").putString("rt", "y").putLong("exp", System.currentTimeMillis() + 86_400_000).putString("uid", "u1").commit(); Api.init(ctx); Site.init(ctx)
        ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        web(); val d = AdminData(); var page by mutableStateOf<Go?>(Go("groups")); var at by mutableStateOf(""); var said = ""; var joined = ""; var watch by mutableStateOf<List<WatchClass>>(emptyList())
        val nav = AdminNav({ page = it }, { page = Go("back") }, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, { _, c -> joined = c }, { said = it }, {}, {})
        val groups = listOf(o("id" to "g1", "name" to "শিক্ষক সার্কেল", "members" to 15, "all_teachers" to true), o("id" to "g2", "name" to "ছোটদের গ্রুপ", "members" to 3))
        ins.runOnMainSync { d.talk = Talk(emptyList(), groups, 0, null) }
        ActivityScenario.launch(ComponentActivity::class.java).use { a ->
            a.onActivity { it.setContent { AppTheme { val p = page; when (p?.kind) {
                "groups" -> { LaunchedEffect(Unit) { d.loadGroups() }; Page("গ্রুপ") { groupsPart(d, nav, at) { at = it } } }
                "groupEdit" -> key(p) { GroupEdit(d, p.id, p.sub, nav) }
                "access" -> AccessPage(nav); "accessEdit" -> AccessEdit(p.id, nav)
                "watch" -> { LaunchedEffect(Unit) { watch = Site.watchList() }; Page("ক্লাস") { watchPart(watch, nav.watch) } }
                "member" -> GroupChat("g2", "ছোটদের গ্রুপ", 0) {}
                else -> Page("ফিরে এসেছে") {} } } } }
            // groups
            until("list", 20000) { find("ছোটদের গ্রুপ") != null }; assertNotNull(find("যত খুশি খুলতে পারবেন")); shot("60-groups")
            tap("নতুন গ্রুপ খুলুন"); until("form", 9000) { find("কাদের জন্য?") != null }; shot("61-new"); tap("ছোটদের"); shot("62-children")
            tap("শুধু ছেলে"); tap("নিজে বেছে নেব"); until("boys", 25000) { seek("হামজা") }; assertNull("a girl in a boys' group", find("মারইয়াম")); shot("63-choose")
            tap("হামজা")
            tap("যেমন: ছোটদের গ্রুপ"); sh("input text Noor"); Thread.sleep(600); sh("input keyevent 111"); Thread.sleep(900); shot("64-named")
            tap("গ্রুপ খুলুন"); until("saved", 9000) { find("ফিরে এসেছে") != null }
            last("group_save_for")!!.let { assertEquals("children", it.getString("p_audience")); assertEquals("male", it.getString("p_gender")); assertEquals("[\"k3\"]", it.getJSONArray("p_members").toString()); assertTrue(it.isNull("p_id")); assertFalse(it.getBoolean("p_everyone")); assertEquals("Noor", it.getString("p_name")) }
            page = Go("groupEdit", "g1"); until("old group", 25000) { seek("উস্তায ও শিক্ষিকা একসাথে") }; shot("65-old"); assertNull(find("কাদের জন্য?"))
            // permission
            page = Go("access"); until("people", 9000) { find("সব ক্লাসে ঢুকতে পারবেন") != null }; assertNotNull(find("১টি ক্লাসে ঢুকতে পারবেন")); shot("66-access")
            page = Go("accessEdit", "p1"); until("names", 25000) { seek("হামজা") }; assertNull("own student", find("আব্দুল্লাহ")); shot("67-edit")
            tap("হামজা"); shot("68-picked"); tap("মারইয়াম"); tap("৩টি ক্লাসের অনুমতি দিন"); until("back", 9000) { find("ফিরে এসেছে") != null }
            last("live_access_save")!!.let { assertEquals("[\"s1\",\"s3\",\"s2\"]", it.getJSONArray("p_students").toString()); assertFalse(it.getBoolean("p_every")) }
            page = Go("accessEdit", "p2"); until("all", 25000) { seek("সব ক্লাসের অনুমতি দিন") }; assertNull(find("ইউসুফ")); shot("69-all")
            // the classes one may look into
            page = Go("watch"); until("watch", 9000) { find("ক্লাস চলছে") != null }; shot("70-watch"); tap("ঢুকুন"); assertEquals("c9", joined); assertEquals(L.t("saved"), said)
            // a member is never told how many people are in a group
            page = Go("member"); until("member", 9000) { find("ছোটদের গ্রুপ") != null }; shot("71-member"); assertNotNull(find("TQII অফিস")); assertNull(find("জন"))
        }
    }
}
