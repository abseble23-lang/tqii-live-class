package com.tqii.liveclass

import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class FilesTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext.applicationContext
    private fun shot(n: String) { ins.uiAutomation.takeScreenshot()?.let { val b = it.copy(Bitmap.Config.ARGB_8888, false); File(ctx.filesDir, "shots").mkdirs(); File(ctx.filesDir, "shots/$n.jpg").outputStream().use { o -> Bitmap.createScaledBitmap(b, 540, b.height * 540 / b.width, true).compress(Bitmap.CompressFormat.JPEG, 82, o) } } }
    private val page = """<html><head><meta name=viewport content="width=device-width"><title>start</title><style>body{margin:0;min-height:100vh;background:#eceaf6;font:18px sans-serif}h1{margin:0;padding:18px;font-size:24px}.top,.pill{display:none}.room{background:#f3f6ff}.room .top{display:block;background:#1746c9;color:#fff;padding:16px}.room h1{display:none}.pill{display:block;position:fixed;right:14px;bottom:10px;background:#2563eb;color:#fff;border-radius:20px;padding:14px 20px}.room .pill{display:none}</style></head><body><div class=top>Room</div><h1>Page</h1><div class=pill>Menu</div><video id=v width=300 height=170 controls></video><script>
function sha(b){return new Response(b).arrayBuffer().then(function(a){return b.size+':'+new Uint8Array(a).reduce(function(s,x){return (s*31+x)>>>0},7)})}
function make(n,t){var u=new Uint8Array(n);for(var i=0;i<n;i++)u[i]=(i*7+(i>>8))&255;return new Blob([u],{type:t})}
async function go(){try{for(var i=0;i<100&&!window.TQIIFiles;i++)await new Promise(r=>setTimeout(r,100));
 var b=make(3000001,'video/mp4'),p=[];var r=await TQIIFiles.save(b,'TQII ব্রডকাস্ট - 2026/12 - নমুনা.mp4',false,x=>p.push(x));var s=await sha(b);
 var bad=TQIIFile.begin('wrong','x.mp4','video/mp4',10);
 var a=document.createElement('a');a.href=URL.createObjectURL(make(70000,'image/png'));a.download='chobi.png';document.body.appendChild(a);a.click();a.remove();
 var pdf=await TQIIFiles.save(make(500,'application/pdf'),'kagoj.pdf',false);
 await new Promise(r=>setTimeout(r,1500));
 document.title='R|'+r+'|'+s+'|'+bad+'|'+pdf+'|'+p.join(',')}catch(e){document.title='R|error '+e}}
go()</script></body></html>"""
    private fun web() { val ss = java.net.ServerSocket(8099, 50, java.net.InetAddress.getByName("127.0.0.1")); Thread { while (true) { val c = ss.accept(); Thread { try {
        val i = c.getInputStream(); val h = StringBuilder(); while (!h.endsWith("\r\n\r\n")) { val b = i.read(); if (b < 0) return@Thread; h.append(b.toChar()) }
        val out = page.toByteArray(); c.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }; c.close()
    } catch (_: Exception) {} }.start() } }.start() }
    private fun rows(uri: android.net.Uri, name: String): List<Triple<Long, Long, String>> { val l = ArrayList<Triple<Long, Long, String>>(); ctx.contentResolver.query(uri, arrayOf("_id", "_size", "_data"), "_display_name LIKE ?", arrayOf(name), "_id DESC")?.use { while (it.moveToNext()) l += Triple(it.getLong(0), it.getLong(1), it.getString(2) ?: "") }; return l }

    @Test fun files() {
        web(); val st = PanelState()
        ActivityScenario.launch(ComponentActivity::class.java).use { a ->
            a.onActivity { act -> androidx.core.view.WindowCompat.setDecorFitsSystemWindows(act.window, false); act.setContent { AppTheme {
                val items = listOf("live" to Icons.Rounded.Sensors, "talk" to Icons.Rounded.Groups, "manage" to Icons.Rounded.Dashboard, "calls" to Icons.Rounded.History, "more" to Icons.Rounded.Settings).map { (k, i) -> NavItem(k, if (k == "manage") L.t("manage") else k, i) }
                Shell(null, "manage", items, 2, {}, {}, "live", bar = !st.full, pageContent = {}) { AdminPanelTab(st, "প্রধান অ্যাডমিন") {} }
            } } }
            var t = ""; val from = System.currentTimeMillis()
            while (!t.startsWith("R|") && System.currentTimeMillis() - from < 60000) { Thread.sleep(400); ins.runOnMainSync { t = st.web?.title ?: "" } }
            android.util.Log.i("ClassTest", "title $t"); Thread.sleep(3800); shot("80-files")
            fun js(s: String) { ins.runOnMainSync { st.web!!.evaluateJavascript(s, null) }; Thread.sleep(1500) }
            js("TQIIApp.full(true);document.body.className='room';window.TQIIBack=function(){document.title='back';TQIIApp.full(false);document.body.className=''}"); assertTrue(st.full); shot("81-room")
            ins.uiAutomation.executeShellCommand("input keyevent 4").close(); Thread.sleep(2500)
            var now = ""; ins.runOnMainSync { now = st.web!!.title ?: "" }; assertEquals("back", now); assertFalse(st.full); shot("82-back")
            val p = t.split("|"); assertEquals("saved", p[1]); assertEquals("0", p[3]); assertEquals("saved", p[4]); assertTrue(p[5].endsWith("100"))
            Thread.sleep(1500)
            val v = rows(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "TQII ব্রডকাস্ট - 2026%"); android.util.Log.i("ClassTest", "video $v")
            assertTrue(v.isNotEmpty()); assertEquals(3000001L, v[0].second); assertTrue(v[0].third.contains("Movies/TQII"))
            val b = ctx.contentResolver.openInputStream(android.content.ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v[0].first))!!.readBytes()
            var s = 7L; for (x in b) s = (s * 31 + (x.toInt() and 255)) and 0xffffffffL
            assertEquals(p[2], "${b.size}:$s")
            val i = rows(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "chobi%"); android.util.Log.i("ClassTest", "image $i"); assertEquals(70000L, i[0].second)
            assertTrue(rows(MediaStore.Files.getContentUri("external"), "kagoj%").isNotEmpty())
        }
    }
}
