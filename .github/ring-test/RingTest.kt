package com.tqii.liveclass

import android.app.NotificationManager
import android.media.AudioManager
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RingTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext.applicationContext
    private fun sh(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(c)).bufferedReader().readText()
    private fun sounding(): Boolean {
        val l = sh("dumpsys audio").lines().filter { "USAGE_NOTIFICATION_RINGTONE" in it && "state:started" in it }
        Log.i("RingTest", "playing: $l"); return l.isNotEmpty()
    }
    private fun service() = sh("dumpsys activity services com.tqii.liveclass").let { "RingService" in it && "isForeground=true" in it }
    private fun notes() = ctx.getSystemService(NotificationManager::class.java).activeNotifications.size
    private fun call(id: String) = Push.showIncoming(ctx, IncomingCall(id, "", "", "Test", "", "", office = true))
    private fun report(what: String) = Log.i("RingTest", "$what: sound=${sounding()} service=${service()} notes=${notes()}")

    @Test fun ringing() {
        val am = ctx.getSystemService(AudioManager::class.java)
        sh("cmd notification allow_dnd com.tqii.liveclass"); Thread.sleep(500)
        am.ringerMode = AudioManager.RINGER_MODE_NORMAL
        val tones = android.media.RingtoneManager(ctx).apply { setType(android.media.RingtoneManager.TYPE_RINGTONE) }
        val n = try { tones.cursor.count } catch (e: Exception) { -1 }
        Log.i("RingTest", "phone has $n ringtones, set: ${sh("settings get system ringtone").trim()}")
        if (n > 0) { sh("settings put system ringtone ${tones.getRingtoneUri(0)}"); Thread.sleep(500) }
        assertFalse("app is not open", App.foreground)
        call("a"); Thread.sleep(4000); report("a rings")
        assertTrue("sound", sounding()); assertTrue("service", service()); assertTrue("note", notes() > 0)
        Thread.sleep(12000); assertTrue("still rings after 16 s", sounding())
        Push.cancelRing(ctx, "a"); Thread.sleep(1500); report("a over")
        assertFalse("sound off", sounding()); assertFalse("service off", service()); assertEquals("note gone", 0, notes())

        // over before it could ring: no crash, nothing left
        for (i in 1..6) { call("q$i"); Push.cancelRing(ctx, "q$i"); Thread.sleep(100L * i) }
        Thread.sleep(11000); report("quick ones")
        assertFalse(sounding()); assertFalse(service()); assertEquals(0, notes())

        // a second caller while the first one rings
        call("b"); Thread.sleep(1500); call("c"); Thread.sleep(1500)
        Push.cancelRing(ctx, "b"); Thread.sleep(1500); report("c still rings")
        assertTrue(sounding()); assertTrue(service())
        Ringer.mute(ctx); Thread.sleep(1000); report("volume key"); assertFalse(sounding()); assertTrue(service())
        Push.cancelRing(ctx, "c"); Thread.sleep(1500); assertFalse(service()); assertEquals(0, notes())

        // no ringtone chosen in the phone
        val old = sh("settings get system ringtone").trim(); Log.i("RingTest", "phone ringtone: $old")
        sh("settings delete system ringtone"); call("n"); Thread.sleep(2500); report("no ringtone set"); assertTrue(sounding())
        Push.cancelRing(ctx, "n"); Thread.sleep(1000)
        if (old != "null") sh("settings put system ringtone $old")

        am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        call("v"); Thread.sleep(2500); report("vibrate mode"); assertFalse(sounding()); assertTrue(service())
        Push.cancelRing(ctx, "v"); am.ringerMode = AudioManager.RINGER_MODE_NORMAL; Thread.sleep(1000)

        call("t"); Thread.sleep(3000); assertTrue(sounding()); Thread.sleep(50000); report("after 53 s")
        assertFalse(sounding()); assertFalse(service()); assertEquals(0, notes())
    }
}
