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
            val steps = File(ctx.filesDir, "step.txt"); val cut = steps.exists()
            if (cut) { Diag.log("last recording ended at: ${steps.readText().trim().replace('\n', ' ').takeLast(600)}"); steps.delete() }
            if (Build.VERSION.SDK_INT < 30) { if (cut) gentler(ctx); return@Thread }
            val p = ctx.getSharedPreferences("fall2", Context.MODE_PRIVATE); val seen = p.getLong("at", 0); val first = seen == 0L
            val all = ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 5).filter { it.timestamp > seen }
            if (all.isEmpty()) return@Thread
            p.edit().putLong("at", all.maxOf { it.timestamp }).apply()
            // it fell while recording; or, when this version is new here, inside a library at a time nobody wrote down where
            val fell = setOf(ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_ANR)
            if (cut && all.any { it.reason in fell } || first && all.any { it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE }) gentler(ctx)
            val plain = setOf(ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED, ApplicationExitInfo.REASON_EXIT_SELF)
            all.filter { it.reason !in plain }.forEach {
                val ago = (System.currentTimeMillis() - it.timestamp) / 1000
                Diag.log("last exit: reason=${it.reason} status=${it.status} importance=${it.importance} rss=${it.rss / 1024}M ${ago}s ago ${it.description.orEmpty().take(200)}${crash(it)}")
            }
        } catch (e: Throwable) { Log.w("Fall", "tell", e) }
    }.start()

    // ---------------- the report of a crash inside a library ----------------
    /** Reads one level of the report: field number, and a number or a piece of it. */
    private fun fields(b: ByteArray, from: Int, to: Int, on: (Int, Long, Int, Int) -> Unit) {
        var i = from
        fun num(): Long { var v = 0L; var s = 0; while (i < to) { val c = b[i++].toInt(); v = v or ((c and 127).toLong() shl s); if (c and 128 == 0) break; s += 7 }; return v }
        while (i < to) {
            val key = num(); val f = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> on(f, num(), 0, 0)
                1 -> i += 8
                2 -> { val n = num().toInt(); if (n < 0 || i + n > to) return; on(f, 0, i, i + n); i += n }
                5 -> i += 4
                else -> return
            }
        }
    }
    private fun ByteArray.text(from: Int, to: Int) = String(this, from, to - from, Charsets.UTF_8)

    /** The thread that fell and where it stood: names of libraries and functions only, never what is in the memory. */
    internal fun fallen(b: ByteArray): String {
        var tid = 0L; var sig = ""; val why = ArrayList<String>(); val threads = HashMap<Long, Pair<String, List<String>>>()
        fields(b, 0, b.size) { f, n, p, q ->
            when (f) {
                6 -> tid = n
                10 -> { var name = ""; var code = ""; var at = 0L; fields(b, p, q) { g, m, x, y -> when (g) { 2 -> name = b.text(x, y); 4 -> code = b.text(x, y); 9 -> at = m } }; sig = "$name $code 0x${java.lang.Long.toHexString(at)}" }
                14 -> why += b.text(p, q).take(200)
                15 -> fields(b, p, q) { g, _, x, y -> if (g == 1) why += b.text(x, y).take(120) }
                16 -> fields(b, p, q) { g, _, x, y -> if (g == 2) {
                    var id = 0L; var name = ""; val at = ArrayList<String>()
                    fields(b, x, y) { h, m, u, v -> when (h) {
                        1 -> id = m
                        2 -> name = b.text(u, v)
                        4 -> if (at.size < 26) { var rel = 0L; var fn = ""; var lib = ""; fields(b, u, v) { k, o, c, d -> when (k) { 1 -> rel = o; 4 -> fn = b.text(c, d); 6 -> lib = b.text(c, d) } }
                            at += lib.substringAfterLast('/').substringAfterLast('!') + "+" + java.lang.Long.toHexString(rel) + (if (fn.isEmpty()) "" else " " + fn.substringBefore('(').takeLast(60)) }
                    } }
                    threads[id] = name to at
                } }
            }
        }
        val it = threads[tid]
        val rest = threads.filter { (k, v) -> k != tid && (v.first.startsWith("Audio") || v.first.startsWith("recorder") || v.first.startsWith("Encoder")) }.values.take(6).joinToString(" ; ") { (n, at) -> "$n: ${at.take(4).joinToString(" < ")}" }
        return "$sig ${why.joinToString(" / ")} in ${it?.first}: ${it?.second?.joinToString(" < ")} | others: $rest"
    }

    private fun crash(x: ApplicationExitInfo): String {
        if (Build.VERSION.SDK_INT < 31 || x.reason != ApplicationExitInfo.REASON_CRASH_NATIVE) return ""
        return try { " | " + fallen(x.traceInputStream?.use { it.readBytes() } ?: return "").take(3300) } catch (e: Throwable) { " | ${e.javaClass.simpleName}" }
    }

    // ---------------- the steps of a recording ----------------
    /** How carefully this phone must record: 0 as always, 1 with the phone's plain encoder and a smaller picture, 2 names and voices only. */
    fun gentle(ctx: Context) = ctx.getSharedPreferences("fall2", Context.MODE_PRIVATE).getInt("gentle", 0)
    internal fun gentler(ctx: Context) { val n = minOf(2, gentle(ctx) + 1); ctx.getSharedPreferences("fall2", Context.MODE_PRIVATE).edit().putInt("gentle", n).commit(); Diag.log("records more carefully from now on: $n") }
    /** Written down at once, so that the last one is still known when the app falls right after it. */
    fun step(ctx: Context, s: String?) = try { val f = File(ctx.filesDir, "step.txt"); if (s == null) f.delete() else f.appendText(s + "\n") } catch (_: Throwable) { false }
}
