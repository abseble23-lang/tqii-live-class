package com.tqii.liveclass

import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material.icons.automirrored.rounded.Chat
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
// a real tiny film and picture (old galleries refuse anything else), made as long as wanted with an empty box behind it
function make(n,t){var u=new Uint8Array(n),h=t[0]=='v'?MP4:t[0]=='i'?PNG:'';for(var i=0;i<n;i++)u[i]=(i*7+(i>>8))&255;var d=atob(h);for(i=0;i<d.length;i++)u[i]=d.charCodeAt(i);
if(t[0]=='v'){var r=n-d.length;[r>>>24,r>>>16&255,r>>>8&255,r&255,102,114,101,101].forEach((x,k)=>u[d.length+k]=x)}return new Blob([u],{type:t})}
var MP4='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',PNG='iVBORw0KGgoAAAANSUhEUgAAAAgAAAAICAIAAABLbSncAAAACXBIWXMAAAABAAAAAQBPJcTWAAAAEElEQVR4nGNgYPiHAw0pCQCQsD+BbU3KfAAAAABJRU5ErkJggg==';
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
            a.onActivity { act -> androidx.core.view.WindowCompat.setDecorFitsSystemWindows(act.window, false); act.window.statusBarColor = 0; act.window.navigationBarColor = 0; act.setContent { AppTheme {
                val items = listOf("live" to Icons.Rounded.Sensors, "talk" to Icons.AutoMirrored.Rounded.Chat, "manage" to Icons.Rounded.Dashboard, "calls" to Icons.Rounded.History, "more" to Icons.Rounded.Settings).map { (k, i) -> NavItem(k, when (k) { "live" -> L.t("liveClasses"); "talk" -> tr("মেসেজ", "Messages"); "manage" -> L.t("manage"); "calls" -> L.t("calls"); else -> L.t("settings") }, i) }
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
            if (android.os.Build.VERSION.SDK_INT >= 29) assertTrue(rows(MediaStore.Files.getContentUri("external"), "kagoj%").isNotEmpty())
            else { val f = java.io.File(android.os.Environment.getExternalStoragePublicDirectory("Download"), "TQII/kagoj.pdf"); android.util.Log.i("ClassTest", "pdf ${f.path} ${f.length()}"); assertEquals(500L, f.length()) }
        }
    }
}
