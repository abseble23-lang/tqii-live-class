package com.tqii.liveclass

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File

/**
 * When something goes wrong deep inside. A microphone that fails must not take the whole class with it: only its own
 * thread ends, and [CallManager] opens the microphone again. Why the app closed is kept, so that the next class tells it.
 */
object Fall {
    /** The threads of the call library that only carry sound; both are started anew when they are needed. */
    private val sound = setOf("AudioRecordJavaThread", "AudioTrackJavaThread")

    fun init(ctx: Context) {
        val app = ctx.applicationContext; val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            if (t.name in sound) { Diag.log("sound thread ended: ${t.name} ${short(e)}"); Log.w("Fall", t.name, e); return@setDefaultUncaughtExceptionHandler }
            try { note(app).writeText("${t.name}: ${short(e)}") } catch (_: Throwable) {}
            before?.uncaughtException(t, e)
        }
    }

    private fun note(ctx: Context) = File(ctx.filesDir, "fall.txt")
    /** What happened and where, without anything a person wrote. */
    private fun short(e: Throwable): String {
        var c: Throwable = e; while (true) c = c.cause ?: break
        return c.javaClass.simpleName + " at " + c.stackTrace.take(7).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
    }

    /** Tells once why the app closed the last time, if it did not close by itself. */
    fun tell(ctx: Context) = Thread {
        try {
            val f = note(ctx); if (f.exists()) { Diag.log("last fall: ${f.readText().take(900)}"); f.delete() }
            if (Build.VERSION.SDK_INT < 30) return@Thread
            val p = ctx.getSharedPreferences("fall", Context.MODE_PRIVATE); val seen = p.getLong("at", 0)
            val all = ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 5).filter { it.timestamp > seen }
            if (all.isEmpty()) return@Thread
            p.edit().putLong("at", all.maxOf { it.timestamp }).apply()
            val plain = setOf(ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED, ApplicationExitInfo.REASON_EXIT_SELF)
            all.filter { it.reason !in plain }.forEach {
                val ago = (System.currentTimeMillis() - it.timestamp) / 1000
                Diag.log("last exit: reason=${it.reason} status=${it.status} importance=${it.importance} rss=${it.rss / 1024}M ${ago}s ago ${it.description.orEmpty().take(200)}${crash(it)}")
            }
        } catch (e: Throwable) { Log.w("Fall", "tell", e) }
    }.start()

    private val place = Regex("[\\w:~<>.$/=*&, ()\\-]+(::|\\.so)[\\w:~<>.$/=*&, ()\\-]*")
    /** The names of the functions of a crash inside a library; nothing else of the report, which can hold other people's lines. */
    private fun crash(x: ApplicationExitInfo): String {
        if (Build.VERSION.SDK_INT < 31 || x.reason != ApplicationExitInfo.REASON_CRASH_NATIVE) return ""
        return try {
            val b = x.traceInputStream?.use { it.readBytes() } ?: return ""
            val out = ArrayList<String>(); val s = StringBuilder()
            for (c in b) { if (c in 32..126) s.append(c.toInt().toChar()) else { if (s.length > 5) out += s.toString(); s.setLength(0) }; if (out.size > 4000) break }
            " | " + out.filter { (it.startsWith("SIG") && it.length < 12) || it.contains("Check failed") || it.contains("JNI DETECTED") || place.matches(it) }.distinct().take(45).joinToString(" ; ") { it.take(110) }.take(2600)
        } catch (_: Throwable) { "" }
    }
}
