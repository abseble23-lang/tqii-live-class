package com.tqii.liveclass

import android.content.Context
import android.graphics.Rect
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PanelTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext.applicationContext
    private fun say(s: String) { Log.i("PanelTest", s) }
    private fun sh(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(c)).bufferedReader().readText()
    private fun top() = sh("dumpsys activity activities").lines().filter { "ResumedActivity" in it }.joinToString { it.trim() }
    private fun until(sec: Int, what: String, ok: () -> Boolean): Boolean { val end = System.currentTimeMillis() + sec * 1000; while (System.currentTimeMillis() < end) { if (ok()) return true; Thread.sleep(400) }; say("not in time: $what; top=${top()}"); return false }
    private fun shot(n: String) { val b = ins.uiAutomation.takeScreenshot() ?: return; File(ctx.filesDir, "shots").mkdirs()
        File(ctx.filesDir, "shots/$n.jpg").outputStream().use { android.graphics.Bitmap.createScaledBitmap(b, 480, b.height * 480 / b.width, true).compress(android.graphics.Bitmap.CompressFormat.JPEG, 78, it) } }
    private fun find(n: AccessibilityNodeInfo?, ok: (String) -> Boolean): AccessibilityNodeInfo? {
        if (n == null) return null
        if (listOf(n.text, n.contentDescription).any { it != null && ok(it.toString()) }) return n
        for (i in 0 until n.childCount) find(n.getChild(i), ok)?.let { return it }
        return null
    }
    /** Presses "allow" in Android's own permission question, whatever its words are on this version. */
    private fun allow(): Boolean {
        ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo
        for (id in listOf("permission_allow_foreground_only_button", "permission_allow_button")) {
            var hit: AccessibilityNodeInfo? = null
            fun go(n: AccessibilityNodeInfo?) { if (n == null) return; if (n.viewIdResourceName?.endsWith(id) == true) hit = n; for (i in 0 until n.childCount) go(n.getChild(i)) }
            ins.uiAutomation.windows.forEach { go(it.root) }
            hit?.let { val r = Rect(); it.getBoundsInScreen(r); sh("input tap ${r.centerX()} ${r.centerY()}"); Thread.sleep(1200); return true }
        }
        return false
    }
    private fun tap(what: String, sec: Int = 15, ok: (String) -> Boolean): Boolean = until(sec, "text $what") {
        ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo
        val n = ins.uiAutomation.windows.firstNotNullOfOrNull { find(it.root, ok) }
        if (n != null) { val r = Rect(); n.getBoundsInScreen(r); sh("input tap ${r.centerX()} ${r.centerY()}") }
        n != null
    }.also { Thread.sleep(1200) }
    private fun js(code: String): String { var r: String? = null; ins.runOnMainSync { PanelState.last!!.web!!.evaluateJavascript(code) { r = it } }; until(10, "js") { r != null }; return r ?: "" }
    private fun url(): String { var u = ""; ins.runOnMainSync { u = PanelState.last?.web?.url ?: "" }; return u }

    /** Presses the last button of the "leave?" question. */
    private fun leave() {
        ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo
        val w = ins.uiAutomation.windows.filter { find(it.root) { t -> t == "না" } != null }
        for (label in listOf("বের হন", "কল শেষ", "মিটিং শেষ")) {
            var hit: AccessibilityNodeInfo? = null
            fun go(n: AccessibilityNodeInfo?) { if (n == null) return; if (n.text?.toString() == label) hit = n; for (i in 0 until n.childCount) go(n.getChild(i)) }
            w.forEach { go(it.root) }
            hit?.let { val r = Rect(); it.getBoundsInScreen(r); sh("input tap ${r.centerX()} ${r.centerY()}"); Thread.sleep(1200); return }
        }
    }

    @Test fun panel() {
        ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        ctx.getSharedPreferences("session_web", Context.MODE_PRIVATE).edit().putString("at", "x").putString("rt", "y").putLong("exp", System.currentTimeMillis() + 86_400_000).putString("uid", "u1").commit()
        Api.init(ctx)
        val pkg = ctx.packageName
        sh("am start -n $pkg/com.tqii.liveclass.MainActivity"); Thread.sleep(6000)
        until(25, "first permission questions") { !allow() && "MainActivity" in top() }
        shot("0-start"); assertTrue("panel tab", tap("manage") { it == "পরিচালনা" })
        assertTrue("page open", until(40, "page") { url().contains("/admin") && js("document.readyState") == "\"complete\"" })
        Thread.sleep(2500); say("page: ${url()}"); shot("1-panel")

        // the microphone and camera inside the page
        js("window.r='wait';navigator.mediaDevices.getUserMedia({audio:true,video:true}).then(s=>{r='ok '+s.getTracks().length;s.getTracks().forEach(t=>t.stop())},e=>{r='no '+e.name});1")
        Thread.sleep(2000); shot("2-ask")
        until(25, "answer") { js("r").let { it.startsWith("\"ok") || it.startsWith("\"no") } || run { allow(); false } }
        say("getUserMedia: ${js("r")}"); assertEquals("\"ok 2\"", js("r"))

        for ((k, id, name) in listOf(Triple("office", "00000000-0000-4000-8000-000000000001", "মাহমুদ"), Triple("class", "00000000-0000-4000-8000-000000000002", "সালমান"), Triple("meet", "00000000-0000-4000-8000-000000000003", "ইয়াসিন"))) {
            js("window.mark=1"); val before = url()
            js("location.assign('/admin/live-room?k=$k&c=$id&v=1');1")
            assertTrue("$k opens the app's call screen", until(12, k) { "CallActivity" in top() })
            Thread.sleep(3500); shot("3-$k"); say("$k: call screen up; name shown: ${ins.uiAutomation.windows.any { find(it.root) { t -> name in t } != null }}")
            sh("input keyevent 4"); Thread.sleep(800); shot("4-$k-back")
            until(12, "$k closes") { "MainActivity" in top() || run { leave(); false } }
            assertTrue("$k page fresh again", until(25, "$k reload") { "MainActivity" in top() && js("typeof window.mark") == "\"undefined\"" && js("document.readyState") == "\"complete\"" })
            assertEquals(before, url()); say("$k: back, page fresh")
        }
        // a call that is over
        js("window.mark=1;location.assign('/admin/live-room?k=office&c=00000000-0000-4000-8000-000000000009');1")
        Thread.sleep(1500); shot("5-over"); assertTrue("no call screen", "MainActivity" in top())
        say("done")
    }
}
