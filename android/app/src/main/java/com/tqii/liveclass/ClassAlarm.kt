package com.tqii.liveclass

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One student with days and time (Bangladesh time), kept on the phone so the alarm also works without internet. */
data class AlarmItem(val teacherId: String, val studentId: String, val name: String, val time: String, val days: List<String>)

/** What rings now: the class start and its student (more than one only if two classes start together). */
data class AlarmHit(val at: Long, val items: List<AlarmItem>, val turn: Int, val quiet: Boolean, val test: Boolean = false)

/**
 * Class alarm on the teacher's phone. The student names and times come from the institute's database.
 * Five minutes before: a small notice. At the start: alarm with the student's name, until the teacher joins, puts it off or silences it.
 */
object ClassAlarm {
    const val SOON = 5 * 60_000L
    private const val AGAIN = 5 * 60_000L
    private const val WINDOW = 60 * 60_000L
    private const val TURNS = 3
    const val NOTE = 8801
    const val NOTE_SOON = 8802
    private const val GO = "com.tqii.liveclass.ALARM_"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val zone = TimeZone.getTimeZone("Asia/Dhaka")
    private val week = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
    private lateinit var app: Context
    private lateinit var p: SharedPreferences

    var items by mutableStateOf<List<AlarmItem>>(emptyList()); private set
    /** Tell five minutes before. */
    var before by mutableStateOf(true); private set
    /** Say the student's name. */
    var speak by mutableStateOf(true); private set
    /** On screen now. */
    var hit by mutableStateOf<AlarmHit?>(null); private set

    fun init(ctx: Context) {
        app = ctx.applicationContext
        p = app.getSharedPreferences("class_alarm", Context.MODE_PRIVATE)
        before = p.getBoolean("before", true); speak = p.getBoolean("speak", true)
        items = read(p.getString("items", null))
    }

    fun tellBefore(on: Boolean) { before = on; p.edit().putBoolean("before", on).apply(); plan() }
    fun sayName(on: Boolean) { speak = on; p.edit().putBoolean("speak", on).apply(); if (on) scope.launch { AlarmVoice.prepare(app, items) } }

    // ---------- what is kept ----------
    private fun read(s: String?): List<AlarmItem> = try {
        JSONArray(s ?: "[]").rows().map { o -> AlarmItem(o.getString("t"), o.getString("s"), o.getString("n"), o.getString("at"), o.getString("d").split(",")) }
    } catch (_: Exception) { emptyList() }

    /** True when something changed. */
    private fun keep(teacher: String, list: List<Contact>): Boolean {
        val now = list.filter { it.teacherId == teacher && it.status == "active" && it.classDays.isNotEmpty() && Regex("\\d\\d:\\d\\d").matches(it.classTime ?: "") }
            .map { AlarmItem(it.teacherId, it.studentId, it.studentName.trim(), it.classTime!!, it.classDays) }
        val same = now == items; items = now
        val a = JSONArray(); now.forEach { a.put(JSONObject().put("t", it.teacherId).put("s", it.studentId).put("n", it.name).put("at", it.time).put("d", it.days.joinToString(","))) }
        if (!same || p.getString("teacher", null) != teacher) p.edit().putString("teacher", teacher).putString("items", a.toString()).apply()
        return !same
    }

    /** Fresh list from the open app. Only a teacher's phone rings. */
    fun save(me: Me?, contacts: List<Contact>) {
        if (BuildConfig.IS_ADMIN) return
        val t = me?.teacherId ?: return clear()
        // the open app loads every half minute; the alarms are set again only when needed
        val changed = keep(t, contacts)
        if (!changed && System.currentTimeMillis() - planned < 15 * 60_000) return
        planned = System.currentTimeMillis()
        plan()
        scope.launch {
            try { holidaysFromOffice(); plan() } catch (e: Exception) { e.pass() }
            AlarmVoice.prepare(app, items)
        }
    }

    @Volatile private var planned = 0L

    fun clear() {
        if (!::p.isInitialized || p.getString("teacher", null) == null) return
        finish(); planned = 0
        items = emptyList(); p.edit().remove("teacher").remove("items").remove("again").apply()
        val am = app.getSystemService(AlarmManager::class.java)
        listOf("NOW", "SOON", "AGAIN", "SYNC").forEach { am.cancel(fire(it, 0)) }
        app.getSystemService(NotificationManager::class.java).cancel(NOTE_SOON)
        scope.launch { AlarmVoice.clear(app) }
    }

    // ---------- times ----------
    /** First start of this class after [after]. */
    fun next(i: AlarmItem, after: Long): Long? {
        val (h, m) = i.time.split(":").map { it.toIntOrNull() ?: 0 }
        val c = Calendar.getInstance(zone).apply { timeInMillis = after; set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        repeat(9) {
            if (c.timeInMillis > after && week[c.get(Calendar.DAY_OF_WEEK) - 1] in i.days && day(c.timeInMillis) !in holidays()) return c.timeInMillis
            c.add(Calendar.DATE, 1)
        }
        return null
    }

    fun startsAt(i: AlarmItem, at: Long) = next(i, at - 1) == at
    private fun day(ms: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = zone }.format(Date(ms))
    private fun holidays() = p.getStringSet("holidays", emptySet()) ?: emptySet()

    // ---------- the phone's alarms ----------
    private fun fire(kind: String, at: Long): PendingIntent = PendingIntent.getBroadcast(
        app, 8800 + kind.hashCode() % 90, Intent(app, AlarmReceiver::class.java).setAction(GO + kind).putExtra("at", at), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun mayBeExact(): Boolean = Build.VERSION.SDK_INT < 31 || app.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun arm(kind: String, at: Long, start: Long, clock: Boolean = false) {
        val am = app.getSystemService(AlarmManager::class.java); val pi = fire(kind, start)
        try {
            when {
                kind == "SYNC" || !mayBeExact() -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                clock -> am.setAlarmClock(AlarmManager.AlarmClockInfo(at, PendingIntent.getActivity(app, 8899, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)), pi)
                else -> am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (e: Exception) { Log.w("ClassAlarm", "arm $kind", e) }
    }

    /** Sets the next alarms. [late]: how old a missed start may be and still ring (after the phone was off). */
    @Synchronized
    fun plan(late: Long = 60_000L) {
        if (p.getString("teacher", null) == null) return
        val now = System.currentTimeMillis()
        val am = app.getSystemService(AlarmManager::class.java)
        // a clock that was set back must not keep the alarms away
        if (p.getLong("last", 0) > now + 60_000) p.edit().remove("last").apply()
        if (p.getLong("lastSoon", 0) > now + 2 * SOON) p.edit().remove("lastSoon").apply()
        val from = maxOf(p.getLong("last", 0), now - late)
        val start = items.mapNotNull { next(it, from) }.minOrNull()
        if (start != null) arm("NOW", start, start, clock = true) else am.cancel(fire("NOW", 0))
        val soon = if (before) items.mapNotNull { next(it, maxOf(p.getLong("lastSoon", 0), now + SOON)) }.minOrNull() else null
        if (soon != null) arm("SOON", soon - SOON, soon) else am.cancel(fire("SOON", 0))
        val (at, of) = p.getString("again", null)?.split("|")?.map { it.toLong() } ?: listOf(0L, 0L)
        if (at > now - late && now < of + WINDOW) arm("AGAIN", at, of)
        arm("SYNC", now + 60 * 60_000L, 0)
    }

    /** Asks the database again: times, holidays. Null when there is no internet; then the kept list counts. */
    private suspend fun refresh(): List<CallInfo>? {
        val teacher = p.getString("teacher", null) ?: return null
        if (!Api.loggedIn) { clear(); return null }
        return try {
            keep(teacher, Api.contacts())
            holidaysFromOffice()
            Api.recentCalls(40)
        } catch (e: Exception) { e.pass(); Log.w("ClassAlarm", "refresh: ${e.message}"); null }
    }

    private suspend fun holidaysFromOffice() {
        val days = JSONArray(Api.rest("GET", "institute_holidays?select=day&day=gte.${day(System.currentTimeMillis())}")).rows().map { it.getString("day") }
        p.edit().putStringSet("holidays", days.toSet()).apply()
    }

    /** Waits at most [ms] for the internet; a slow answer still arrives for the next time. */
    private suspend fun <T> within(ms: Long, work: suspend () -> T?): T? {
        val job = scope.async { try { work() } catch (e: Exception) { e.pass(); null } }
        return withTimeoutOrNull(ms) { job.await() }
    }

    suspend fun sync(late: Long = 60_000L) {
        // a phone that was updated or restarted before the list was ever kept
        if (p.getString("teacher", null) == null) {
            if (BuildConfig.IS_ADMIN || !Api.loggedIn) return
            val me = within(8_000) { Api.loadMe() }
            p.edit().putString("teacher", me?.teacherId ?: return).apply()
        }
        plan(late)
        if (within(9_000, ::refresh) != null) { plan(late); AlarmVoice.prepare(app, items) }
    }

    /** The class of [at] that still has to begin: right student, right time, not already held or running. */
    private suspend fun due(at: Long): List<AlarmItem> {
        val calls = within(4_500, ::refresh) ?: emptyList()
        return items.filter { i ->
            startsAt(i, at) && calls.none { c -> c.studentId == i.studentId && c.createdAt > at - 20 * 60_000 && (c.status == "active" || c.answeredAt > 0) }
        }
    }

    // ---------- when the time comes ----------
    fun onAlarm(ctx: Context, kind: String, at: Long, done: () -> Unit) {
        when (kind) {
            "SYNC" -> scope.launch { try { sync() } finally { done() } }
            "SOON" -> scope.launch {
                try {
                    p.edit().putLong("lastSoon", at).commit()
                    val list = due(at); plan()
                    if (list.isNotEmpty() && CallManager.current == null && at > System.currentTimeMillis()) noteSoon(at, list)
                } finally { done() }
            }
            "LATER" -> { again(); done() }
            else -> {
                if (kind == "NOW") {
                    if (at <= p.getLong("last", 0)) return done()
                    p.edit().putLong("last", at).commit()
                    plan()
                } else if (kind == "AGAIN") p.edit().remove("again").commit()
                AlarmService.start(ctx, kind, at)
                done()
            }
        }
    }

    /** Runs in [AlarmService]. False: nothing to ring. */
    suspend fun ring(kind: String, at: Long): Boolean {
        val test = kind == "TEST"
        val list = if (test) listOf(items.firstOrNull() ?: AlarmItem("", "", tr("আব্দুল্লাহ", "Abdullah"), clock24(at), emptyList())) else due(at)
        if (list.isEmpty()) return false
        val turn = if (kind == "NOW") 1 else p.getInt("turn", 1) + 1
        p.edit().putInt("turn", turn).apply()
        val mode = app.getSystemService(AudioManager::class.java).mode
        val quiet = CallManager.current != null || Ringer.callId != null || mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
        muted = false
        hit = AlarmHit(at, list, turn, quiet, test)
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.cancel(NOTE_SOON)
        Diag.log("class alarm: turn=$turn quiet=$quiet students=${list.size}")
        if (quiet) AlarmSound.shake(app) else {
            AlarmSound.start(app)
            if (speak) scope.launch { AlarmSound.clip = AlarmVoice.ready(app, list) }
        }
        return true
    }

    private fun clock24(ms: Long) = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = zone }.format(Date(ms))

    /** Nobody answered for a minute: rings again after five minutes, three times in all. */
    fun timeUp() {
        val h = hit ?: return
        val more = !h.test && h.turn < TURNS && !muted
        if (more) later(h)
        finish(keepNote = !h.test && !more)
    }

    @Volatile private var muted = false
    fun mute() { muted = true; AlarmSound.stop(app) }

    private fun later(h: AlarmHit) {
        val at = System.currentTimeMillis() + AGAIN
        if (at > h.at + WINDOW) return
        p.edit().putString("again", "$at|${h.at}").apply()
        arm("AGAIN", at, h.at)
    }

    /** "In 5 minutes" pressed. */
    fun again() {
        val h = hit ?: return
        if (!h.test) { p.edit().putInt("turn", 1).apply(); later(h) }
        finish()
    }

    /** The class (or a call with this student) has begun: no more ringing for it. */
    fun begun(studentId: String?) {
        if (BuildConfig.IS_ADMIN) return
        val h = hit
        if (h != null && h.items.any { it.studentId == studentId }) finish()
        else if (h != null) AlarmSound.stop(app)
        val of = p.getString("again", null)?.split("|")?.getOrNull(1)?.toLongOrNull() ?: return
        if (studentId != null && items.any { it.studentId == studentId && startsAt(it, of) }) {
            p.edit().remove("again").apply()
            app.getSystemService(AlarmManager::class.java).cancel(fire("AGAIN", 0))
        }
    }

    fun finish(keepNote: Boolean = false) {
        val h = hit
        hit = null; muted = false
        AlarmSound.stop(app)
        AlarmService.finish()
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.cancel(NOTE)
        if (keepNote && h != null) noteSoon(h.at, h.items, missed = true)
    }

    /** Rings in ten seconds, so the teacher can lock the phone and see. */
    fun test() { arm("TEST", System.currentTimeMillis() + 10_000, System.currentTimeMillis() + 10_000) }

    // ---------- notices ----------
    fun names(l: List<AlarmItem>) = l.joinToString(tr(" ও ", " and ")) { it.name }

    private fun open(ctx: Context, id: Int, action: String) = PendingIntent.getActivity(
        ctx, id, Intent(ctx, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("action", action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** [front]: the alarm screen itself is opened, so no notice may lie over it. */
    fun note(ctx: Context, h: AlarmHit, front: Boolean = false): Notification {
        val b = Notification.Builder(ctx, if (front) Config.CALL_CHANNEL else Config.ALARM_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setColor(0xFF2563EB.toInt())
            .setContentTitle(if (h.quiet) tr("পরের ক্লাসের সময় হয়েছে", "Time for the next class") else tr("ক্লাসের সময় হয়েছে", "It's class time"))
            .setContentText(names(h.items) + ", " + time12(h.items[0].time))
            .setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(true).setWhen(System.currentTimeMillis())
        // newer phones hold a service's notice back for ten seconds
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        // during another class only a line at the top, nothing may cover the class
        if (h.quiet) return b.setTimeoutAfter(60_000).build()
        val show = open(ctx, 8811, "show")
        if (!front) b.setFullScreenIntent(show, true)
        return b.setOngoing(true).setContentIntent(show)
            .addAction(Notification.Action.Builder(null, tr("৫ মিনিট পরে", "In 5 minutes"), fire("LATER", h.at)).build())
            .addAction(Notification.Action.Builder(null, tr("জয়েন করুন", "Join"), open(ctx, 8812, if (h.items.size == 1) "join" else "show")).build())
            .build()
    }

    private fun noteSoon(at: Long, l: List<AlarmItem>, missed: Boolean = false) {
        val tap = PendingIntent.getActivity(app, 8813, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(app, if (missed) Config.CALL_CHANNEL else Config.MSG_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setColor(0xFF2563EB.toInt())
            .setContentTitle(if (missed) tr("ক্লাসের সময় হয়েছে", "It's class time") else tr("৫ মিনিট পর ক্লাস", "Class in 5 minutes"))
            .setContentText(names(l) + ", " + time12(l[0].time)).setAutoCancel(true).setContentIntent(tap)
            .setTimeoutAfter(if (missed) 45 * 60_000 else maxOf(1000, at - System.currentTimeMillis())).build()
        try { app.getSystemService(NotificationManager::class.java).notify(NOTE_SOON, n) } catch (e: SecurityException) { Log.w("ClassAlarm", "note", e) }
    }

    fun quietNote(ctx: Context): Notification = Notification.Builder(ctx, Config.CALL_CHANNEL)
        .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle(tr("ক্লাসের সময় দেখা হচ্ছে", "Checking the class time")).build()

    fun intentKind(i: Intent) = i.action?.takeIf { it.startsWith(GO) }?.removePrefix(GO)
}

/** Called by the phone at the set times, and after a restart, an app update or a clock change. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (BuildConfig.IS_ADMIN) return
        val r = goAsync()
        val done = { try { r.finish() } catch (_: Exception) {} }
        val kind = ClassAlarm.intentKind(i)
        if (kind != null) return ClassAlarm.onAlarm(ctx.applicationContext, kind, i.getLongExtra("at", 0), done)
        val late = if (i.action == Intent.ACTION_BOOT_COMPLETED) 10 * 60_000L else 60_000L
        CoroutineScope(Dispatchers.IO).launch { try { ClassAlarm.sync(late) } finally { done() } }
    }
}

/** Keeps the app awake while the alarm rings, also when it was closed. */
class AlarmService : Service() {
    companion object {
        private var instance: AlarmService? = null
        fun start(ctx: Context, kind: String, at: Long) {
            try { ctx.startForegroundService(Intent(ctx, AlarmService::class.java).putExtra("kind", kind).putExtra("at", at)) }
            catch (e: Exception) {
                // refused by the phone: ring without it
                Log.w("AlarmService", "start", e)
                CoroutineScope(Dispatchers.Main).launch {
                    if (ClassAlarm.ring(kind, at)) ClassAlarm.hit?.let {
                        try { ctx.getSystemService(NotificationManager::class.java).notify(ClassAlarm.NOTE, ClassAlarm.note(ctx, it)) } catch (_: SecurityException) {}
                        delay(AlarmSound.RING_MS); ClassAlarm.timeUp()
                    }
                }
            }
        }
        fun finish() { instance?.end() }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var awake: PowerManager.WakeLock? = null

    override fun onCreate() { super.onCreate(); instance = this }
    override fun onBind(intent: Intent?): IBinder? = null

    private fun show(id: Int, n: Notification) = try {
        if (Build.VERSION.SDK_INT >= 34) startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE) else startForeground(id, n)
    } catch (e: Exception) { Log.w("AlarmService", "startForeground", e); Unit }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        show(8800, ClassAlarm.quietNote(this))
        val kind = intent?.getStringExtra("kind") ?: run { end(); return START_NOT_STICKY }
        val at = intent.getLongExtra("at", 0)
        awake = awake ?: getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tqii:alarm").also { it.acquire(100_000) }
        scope.launch {
            if (!ClassAlarm.ring(kind, at)) { ClassAlarm.hit?.let { show(ClassAlarm.NOTE, ClassAlarm.note(this@AlarmService, it)) } ?: end(); return@launch }
            val h = ClassAlarm.hit ?: return@launch end()
            // the app is in front: open the alarm at once
            val front = App.foreground && !h.quiet
            show(ClassAlarm.NOTE, ClassAlarm.note(this@AlarmService, h, front))
            if (front) try { startActivity(Intent(this@AlarmService, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("action", "show")) } catch (_: Exception) {}
            delay(AlarmSound.RING_MS)
            if (ClassAlarm.hit === h) ClassAlarm.timeUp()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) { ClassAlarm.timeUp(); end() }

    private fun end() {
        try { awake?.release() } catch (_: Exception) {}; awake = null
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        super.onDestroy()
    }
}
