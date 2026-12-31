package com.tqii.liveclass

import android.graphics.*
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The student's home with sample names: the call card, and what its three buttons do. */
@RunWith(AndroidJUnit4::class)
class HomeTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext.applicationContext
    private fun sh(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(c)).bufferedReader().readText()
    private fun shot(n: String) { ins.uiAutomation.takeScreenshot()!!.copy(Bitmap.Config.ARGB_8888, false).let { b -> File(ctx.filesDir, "shots").mkdirs(); File(ctx.filesDir, "shots/$n.jpg").outputStream().use { Bitmap.createScaledBitmap(b, 720, b.height * 720 / b.width, true).compress(Bitmap.CompressFormat.JPEG, 88, it) } } }
    private fun find(t: String): AccessibilityNodeInfo? { fun all(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? { n ?: return null; if (n.text?.toString() == t) return n; for (i in 0 until n.childCount) all(n.getChild(i))?.let { return it }; return null }; return all(ins.uiAutomation.rootInActiveWindow) }
    private fun tap(t: String) { val end = System.currentTimeMillis() + 15000; var n = find(t); while (n == null && System.currentTimeMillis() < end) { Thread.sleep(200); n = find(t) }; assertNotNull(t, n); val r = Rect(); n!!.getBoundsInScreen(r); sh("input tap ${r.centerX()} ${r.centerY()}"); Thread.sleep(700) }

    @Test fun home() {
        val d = LiveData().apply {
            me = Me("u1", "আব্দুল্লাহ", "student", true, null, "s", false); loading = false
            contacts = listOf(Contact("t", "উস্তায আব্দুর রহমান", "u2", "s", "আব্দুল্লাহ", "u1", null, listOf("sat", "mon", "wed"), "20:00", "active"))
            panel = JSONObject("""{"course":"সহীহ কোরআন তিলাওয়াত","teacherName":"উস্তায আব্দুর রহমান","time":"20:00","days":["sat","mon","wed"],"amal":{},"reports":[],"pays":[],"office":[]}""")
        }
        val did = mutableListOf<String>(); val nav = Nav({ did += "open " + it.kind }, {}, {}, {}, {}, { did += "office $it" }, { _, _ -> }, {})
        for ((k, dens) in listOf("a" to 420, "b" to 540)) {
            sh("wm size 1080x2340"); sh("wm density $dens"); Thread.sleep(1500)
            ActivityScenario.launch(ComponentActivity::class.java).use { a ->
                a.onActivity { it.setContent { AppTheme { StudentTab("home", d, nav, null) } } }
                Thread.sleep(3000); shot("card-home-$k"); did.clear()
                tap("প্রধান অ্যাডমিনকে কল দিন"); tap("ভিডিও কল"); tap("মেসেজ"); assertEquals(listOf("office false", "office true", "open office"), did.toList())
            }
        }
    }
}
