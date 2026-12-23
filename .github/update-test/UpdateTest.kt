package com.tqii.liveclass

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpdateTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext.applicationContext
    private val ui = ins.uiAutomation
    private fun sh(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(c)).bufferedReader().readText()
    private fun shot(n: String) { sh("screencap -p /data/local/tmp/$n.png") }
    private fun all(n: android.view.accessibility.AccessibilityNodeInfo?, out: MutableList<android.view.accessibility.AccessibilityNodeInfo>) {
        if (n == null) return; out += n; for (i in 0 until n.childCount) all(n.getChild(i), out)
    }
    private fun nodes() = mutableListOf<android.view.accessibility.AccessibilityNodeInfo>().also { l ->
        ui.rootInActiveWindow?.let { all(it, l) } }
    private fun find(t: String) = nodes().firstOrNull { it.text?.contains(t) == true }
    private fun see(t: String, s: Int = 30): Boolean { repeat(s * 2) { if (find(t) != null) return true; Thread.sleep(500) }; Log.i("UpdateTest", "not seen: $t; screen: ${nodes().mapNotNull { it.text }}"); return false }
    private fun tap(t: String) { val r = android.graphics.Rect(); nodes().last { it.text?.toString() == t }.getBoundsInScreen(r); sh("input tap ${r.centerX()} ${r.centerY()}"); Thread.sleep(1200) }
    private fun say(w: String) = Log.i("UpdateTest", "$w: may=${Updater.mayInstall(ctx)} ${nodes().mapNotNull { it.text }}")
    private fun home() { sh("input keyevent KEYCODE_HOME"); Thread.sleep(2500) }
    private fun open() { sh("monkey -p ${ctx.packageName} -c android.intent.category.LAUNCHER 1"); Thread.sleep(2500) }

    @Test fun update() {
        assertEquals(31, Updater.codeOf("v1.0.31")); assertNull(Updater.codeOf("qaida-v1.0.40")); assertNull(Updater.codeOf("latest"))
        val f = runBlocking { Updater.check(ctx) }; Log.i("UpdateTest", "found $f")
        assertTrue(f is Updater.Found.New)

        // no internet at the start: the window comes by itself once the net is back
        sh("svc wifi disable"); sh("svc data disable"); Thread.sleep(4000)
        assertTrue(runBlocking { Updater.check(ctx) } is Updater.Found.NoAnswer)
        open(); assertFalse("offline: no window", see("আপডেট করুন", 3))
        sh("svc wifi enable"); sh("svc data enable")
        assertTrue("after the net is back", see("আপডেট করুন", 100)); shot("1-window")

        // tap outside does not close it, later does
        sh("input tap 40 200"); Thread.sleep(800); assertNotNull(find("আপডেট করুন"))
        home(); open(); assertTrue("still there after return", see("আপডেট করুন", 10))
        tap("পরে"); assertFalse(see("আপডেট করুন", 2))

        // new start: shown again; permission missing → setting opens, giving it goes on by itself
        sh("am force-stop com.android.settings")
        ins.runOnMainSync { } ; sh("input keyevent KEYCODE_BACK"); Thread.sleep(1500); open()
        assertTrue("again on a new start", see("আপডেট করুন", 30))
        tap("আপডেট করুন"); Thread.sleep(2500); shot("2-setting"); say("setting")
        sh("appops set ${ctx.packageName} REQUEST_INSTALL_PACKAGES allow"); Thread.sleep(800)
        sh("input keyevent KEYCODE_BACK"); Thread.sleep(2000); shot("3-downloading"); say("after allowing")
        val dir = java.io.File(ctx.cacheDir, "updates")
        repeat(150) { if (dir.listFiles()?.any { it.name.endsWith(".apk") } != true) Thread.sleep(1000) }
        Log.i("UpdateTest", "files ${dir.listFiles()?.map { it.name + " " + it.length() }}")
        Thread.sleep(6000); shot("4-installer"); say("installer")
        val top = sh("dumpsys activity activities").lines().firstOrNull { "ResumedActivity" in it }.orEmpty(); Log.i("UpdateTest", "top $top")
        assertTrue("installer is open", "packageinstaller" in top)
    }
}
