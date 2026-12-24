package com.tqii.liveclass

import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.media.AudioManager
import android.os.PowerManager
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.*

@RunWith(AndroidJUnit4::class)
class AlarmTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext.applicationContext
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private fun say(s: String) { Log.i("AlarmTest", s) }
    private fun sh(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(c)).bufferedReader().readText()
    private fun sounding() = sh("dumpsys audio").lines().any { "USAGE_ALARM" in it && "state:started" in it }
    private fun service() = sh("dumpsys activity services com.tqii.liveclass").let { "AlarmService" in it && "isForeground=true" in it }
    private fun top() = sh("dumpsys activity activities").lines().filter { "ResumedActivity" in it }.joinToString { it.trim() }
    private fun set(kind: String) = sh("dumpsys alarm").contains("com.tqii.liveclass.ALARM_$kind")
    private fun post(o: JSONObject): JSONObject = (URL("http://10.0.2.2:8099/set").openConnection() as HttpURLConnection).run {
        requestMethod = "POST"; doOutput = true; outputStream.write(o.toString().toByteArray()); JSONObject(inputStream.bufferedReader().readText())
    }
    private fun until(sec: Int, what: String, ok: () -> Boolean): Boolean { val end = System.currentTimeMillis() + sec * 1000; while (System.currentTimeMillis() < end) { if (ok()) return true; Thread.sleep(400) }; say("not in time: $what"); return false }
    private fun shot(n: String) {
        val b = ins.uiAutomation.takeScreenshot() ?: return
        val w = 540; File(ctx.filesDir, "shots").apply { mkdirs() }
        File(ctx.filesDir, "shots/$n.jpg").outputStream().use { Bitmap.createScaledBitmap(b, w, b.height * w / b.width, true).compress(Bitmap.CompressFormat.JPEG, 80, it) }
    }
    private fun find(n: AccessibilityNodeInfo?, t: String): AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.text?.contains(t) == true || n.contentDescription?.contains(t) == true) return n
        for (i in 0 until n.childCount) find(n.getChild(i), t)?.let { return it }
        return null
    }
    /** What is on the screen for a screen reader; written down when something is not found. */
    private fun tree(): String { val o = ArrayList<String>(); fun go(n: AccessibilityNodeInfo?) { if (n == null) return; val t = n.text ?: n.contentDescription; if (t != null || n.isClickable) o += "$t${if (n.isClickable) "*" else ""}"; for (i in 0 until n.childCount) go(n.getChild(i)) }
        ins.uiAutomation.windows.forEach { go(it.root) }; return o.joinToString(" | ") }
    private fun gear() { val w = Rect(); val b = ins.uiAutomation.takeScreenshot()!!; w.set(0, 0, b.width, b.height); sh("input tap ${w.width() * 897 / 1000} ${w.width() * 178 / 1000}"); Thread.sleep(1500) }
    /** The phone keeps an old copy of the screen for readers; setting the info again throws it away. */
    private fun fresh() { ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo }
    private fun tap(t: String): Boolean {
        val ok = until(12, "text $t") {
            fresh(); val n = ins.uiAutomation.windows.firstNotNullOfOrNull { find(it.root, t) }
            if (n != null) { val r = Rect(); n.getBoundsInScreen(r); sh("input tap ${r.centerX()} ${r.centerY()}") }
            n != null
        }
        if (!ok) say("on screen: " + tree()); Thread.sleep(1500); return ok
    }
    private val zone = TimeZone.getTimeZone("Asia/Dhaka")
    private fun hhmm(ms: Long) = Calendar.getInstance(zone).run { timeInMillis = ms; "%02d:%02d".format(Locale.US, get(Calendar.HOUR_OF_DAY), get(Calendar.MINUTE)) }
    /** The next full minute that is at least [s] seconds away. */
    private fun minute(s: Int) = (System.currentTimeMillis() + s * 1000 + 59_999) / 60_000 * 60_000
    private val all = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
    private fun pupil(id: String, name: String, at: Long, status: String = "active", days: List<String> = all, teacher: String = "t1") = JSONObject()
        .put("teacher_id", teacher).put("teacher_name", "সালমান").put("student_id", id).put("student_name", name).put("class_days", JSONArray(days)).put("class_time", hhmm(at) + ":00").put("student_status", status)
    private fun db(vararg p: JSONObject, calls: JSONArray = JSONArray(), holidays: List<String> = emptyList()) = post(JSONObject().put("contacts", JSONArray(p.toList())).put("calls", calls).put("holidays", JSONArray(holidays)))
    private fun sync() = runBlocking { ClassAlarm.sync() }
    private fun voices() = File(ctx.filesDir, "alarm-voice").listFiles().orEmpty().map { it.name to it.length() }

    @Before fun login() {
        ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        ctx.getSharedPreferences("session_web", Context.MODE_PRIVATE).edit().putString("at", "x").putString("rt", "y").putLong("exp", System.currentTimeMillis() + 86_400_000).putString("uid", "u1").commit()
        Api.init(ctx)
        sh("cmd notification allow_dnd com.tqii.liveclass")
    }

    @Test fun a1_data() {
        // ---- database → alarms
        val later = System.currentTimeMillis() + 3 * 3600_000
        db(pupil("s1", "আব্দুল্লাহ", later), pupil("s2", "Maryam Islam", later, "paused"), pupil("s3", "Other", later, teacher = "t2")); sync()
        assertEquals("only the active own student", listOf("আব্দুল্লাহ"), ClassAlarm.items.map { it.name })
        assertTrue("alarm set", set("NOW")); assertTrue("notice set", set("SOON")); assertTrue("sync set", set("SYNC"))
        val first = ClassAlarm.next(ClassAlarm.items[0], System.currentTimeMillis())!!
        assertEquals(hhmm(later), hhmm(first))
        db(pupil("s1", "আব্দুল্লাহ", later + 1800_000)); sync()
        assertEquals("a changed time moves the alarm", hhmm(later + 1800_000), hhmm(ClassAlarm.next(ClassAlarm.items[0], System.currentTimeMillis())!!))
        val d = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = zone }
        val nx = ClassAlarm.next(ClassAlarm.items[0], System.currentTimeMillis())!!
        db(pupil("s1", "আব্দুল্লাহ", later + 1800_000), holidays = listOf(d.format(Date(nx)))); sync()
        assertEquals("a holiday is skipped", nx + 86_400_000, ClassAlarm.next(ClassAlarm.items[0], System.currentTimeMillis()))
        say("voices: " + voices())

    }

    @Test fun a2_pages() {
        val n = System.currentTimeMillis()
        db(pupil("s1", "আব্দুল্লাহ", n + 31 * 60_000), pupil("s2", "মারইয়াম জান্নাতুল ফেরদৌস", n + 121 * 60_000), pupil("s3", "Yusuf Ahmad", n + 200 * 60_000)); sync()
        sh("am start -n com.tqii.liveclass/com.tqii.liveclass.MainActivity"); Thread.sleep(7000); shot("1-home")
        assertTrue(tap("প্রোফাইল")); shot("2-profile")
        assertTrue(tap("ক্লাসের অ্যালার্ম")); Thread.sleep(800); shot("3-today")
        if (!tap("সেটিংস")) gear(); Thread.sleep(800); shot("4-settings")
        // the test button, app in front
        assertTrue(tap("অ্যালার্ম পরীক্ষা করুন")); shot("5-waiting")
        assertTrue("test rings", until(20, "test") { sounding() }); Thread.sleep(2500); say("test: top=${top()}"); shot("6-test")
        assertTrue(tap("ক্লাসে জয়েন করুন")); assertFalse("test off", sounding()); assertNull(ClassAlarm.hit)
        assertEquals("a test starts no class", 0, post(JSONObject()).getInt("started"))
        sh("input keyevent 3"); Thread.sleep(1500)

    }

    /** Phone in the hand, silent, another app in front: notice at the top. */
    @Test fun a3_hand() {
        am.ringerMode = AudioManager.RINGER_MODE_SILENT
        val vol = am.getStreamVolume(AudioManager.STREAM_ALARM); am.setStreamVolume(AudioManager.STREAM_ALARM, 1, 0)
        val at = minute(12); db(pupil("s1", "আব্দুল্লাহ", at)); sync(); assertFalse(App.foreground)
        assertTrue("rings on a silent phone", until(75, "hand") { sounding() }); val late = System.currentTimeMillis() - at
        say("rang ${late} ms after the start, volume ${am.getStreamVolume(AudioManager.STREAM_ALARM)}/${am.getStreamMaxVolume(AudioManager.STREAM_ALARM)} service=${service()} top=${top()}")
        assertTrue("in time", late < 9000); assertTrue("service", service()); Thread.sleep(1500); shot("7-hand")
        assertTrue("speaks", until(15, "voice") { AlarmSound.spoken > 0 }); say("spoken ${AlarmSound.spoken} clip=${AlarmSound.clip?.length()}")
        assertTrue(tap("৫ মিনিট পরে")); say("later: sound=${sounding()} hit=${ClassAlarm.hit}")
        assertFalse("sound off", sounding()); assertNull(ClassAlarm.hit); assertTrue("again set", set("AGAIN")); Thread.sleep(800); assertFalse(service()); assertEquals("volume back", 1, am.getStreamVolume(AudioManager.STREAM_ALARM))
        am.setStreamVolume(AudioManager.STREAM_ALARM, vol, 0); am.ringerMode = AudioManager.RINGER_MODE_NORMAL

    }

    /** Already in class, or in another class. */
    @Test fun a4_busy() {
        var at = minute(8); val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'+00:00'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        db(pupil("s4", "ইউসুফ", at), calls = JSONArray().put(JSONObject().put("id", "c9").put("teacher_id", "t1").put("student_id", "s4").put("status", "active").put("created_at", iso.format(Date(at - 180_000))).put("answered_at", iso.format(Date(at - 170_000))))); sync()
        Thread.sleep(maxOf(0, at - System.currentTimeMillis()) + 7000); say("already in class: hit=${ClassAlarm.hit} sound=${sounding()}"); assertNull(ClassAlarm.hit); assertFalse(sounding()); assertFalse(service())
        at = minute(8); db(pupil("s5", "মারইয়াম", at)); sync()
        // a real call plays all the time; without sound the phone ends the call mode after some seconds
        val voice = android.media.AudioTrack.Builder().setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION).build())
            .setAudioFormat(android.media.AudioFormat.Builder().setSampleRate(16000).setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build()).setBufferSizeInBytes(32000).setTransferMode(android.media.AudioTrack.MODE_STATIC).build()
        voice.write(ShortArray(16000), 0, 16000); voice.setLoopPoints(0, 16000, -1); voice.play(); am.mode = AudioManager.MODE_IN_COMMUNICATION
        assertTrue("notice", until(75, "quiet") { ClassAlarm.hit != null }); Thread.sleep(1500); shot("8-other-class"); assertTrue("quiet notice shown", nm.activeNotifications.any { it.id == ClassAlarm.NOTE && it.notification.channelId == Config.ALARM_CHANNEL }); say("mode ${am.mode}"); say("in a call: sound=${sounding()} quiet=${ClassAlarm.hit?.quiet}")
        assertTrue(ClassAlarm.hit!!.quiet); assertFalse("no sound in a call", sounding()); am.mode = AudioManager.MODE_NORMAL; voice.release(); ClassAlarm.finish()

    }

    /** No internet, screen off and locked, nobody answers. */
    @Test fun a5_locked() {
        val at = minute(20); db(pupil("s1", "আব্দুল্লাহ", at), pupil("s6", "Yusuf Ahmad", at)); sync(); say("voices: " + voices())
        sh("input keyevent 223"); sh("svc wifi disable"); sh("svc data disable")
        assertTrue("rings locked and offline", until(85, "locked") { sounding() }); Thread.sleep(3000)
        say("locked: after ${System.currentTimeMillis() - at} on=${ctx.getSystemService(PowerManager::class.java).isInteractive} top=${top()}"); shot("9-locked-two")
        assertTrue("screen on", ctx.getSystemService(PowerManager::class.java).isInteractive); assertTrue("alarm shown", "AlarmActivity" in top())
        assertTrue("stops after a minute", until(70, "a minute") { ClassAlarm.hit == null }); Thread.sleep(800); assertFalse(sounding()); assertTrue("again set", set("AGAIN"))
        sh("svc wifi enable"); sh("svc data enable"); assertTrue("online", until(60, "net") { try { post(JSONObject()); true } catch (_: Exception) { false } })

    }

    /** Locked: join. */
    @Test fun a6_join() {
        val at = minute(10); db(pupil("s1", "আব্দুল্লাহ", at)); sync(); sh("input keyevent 223")
        assertTrue("rings", until(80, "join") { sounding() }); Thread.sleep(4000); shot("10-locked")
        assertTrue(tap("ক্লাসে জয়েন করুন")); assertTrue("class started", until(25, "class") { post(JSONObject()).getInt("started") == 1 })
        assertFalse("sound off", sounding()); Thread.sleep(3000); shot("11-class"); say("after join: ${top()}"); assertTrue("CallActivity" in top())
        val o = File(ctx.filesDir, "shots"); File(ctx.filesDir, "alarm-voice").listFiles()?.forEach { it.copyTo(File(o, it.name), true) }
    }

    /** Leaves an alarm behind for the closed app. */
    @Test fun b_seed() { val at = minute(45); db(pupil("s1", "আব্দুল্লাহ", at)); sync(); say("seed ${hhmm(at)}"); assertTrue(set("NOW")) }
    @Test fun c_seed() { val at = minute(240); db(pupil("s1", "আব্দুল্লাহ", at)); sync(); say("seed ${hhmm(at)}"); assertTrue(set("NOW")) }
}
