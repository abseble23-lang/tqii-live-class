package com.tqii.liveclass

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** Incoming call data, from a push or from the realtime inbox. */
data class IncomingCall(
    val callId: String, val teacherId: String, val studentId: String,
    val callerName: String, val teacherName: String, val studentName: String,
    /** A call with the main admin, not a class. */
    val office: Boolean = false,
    /** Rung again from inside the class: which ring this is, and who waits there ("teacher" or "student"). */
    val ring: String = "", val waiting: String = ""
) {
    val waits: String get() = when (waiting) {
        "teacher" -> tr("উস্তাদ ক্লাসে আপনার জন্য অপেক্ষা করছেন", "The teacher is waiting for you in class")
        "student" -> tr("ছাত্র ক্লাসে আপনার জন্য অপেক্ষা করছে", "The student is waiting for you in class")
        else -> ""
    }
}

object Push {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ready = false
    private val shown = mutableSetOf<String>()

    /** Id and notification of the call that rings now, shared with [RingService]. */
    @Volatile var ringing: Pair<Int, Notification>? = null
        private set

    fun init(ctx: Context) {
        try {
            if (FirebaseApp.getApps(ctx).isEmpty()) {
                FirebaseApp.initializeApp(
                    ctx, FirebaseOptions.Builder()
                        .setApplicationId("1:594229143906:android:e1d58a5d176fe5ed69a43b")
                        .setApiKey("AIzaSyAKVaHxamqL-DlOEn6gvyNAYhWu24fu2lw")
                        .setProjectId("tqii-live")
                        .setGcmSenderId("594229143906")
                        .setStorageBucket("tqii-live.firebasestorage.app")
                        .build()
                )
            }
            ready = true
        } catch (e: Exception) {
            Log.w("Push", "firebase init", e)
        }
    }

    /** Send this phone's push token to the server (call after login and on app start). */
    fun register() {
        if (!ready || !Api.loggedIn) return
        scope.launch {
            try {
                val t = FirebaseMessaging.getInstance().token.await()
                Api.savePushToken(t)
                Diag.log("push token saved")
            } catch (e: Exception) { Log.w("Push", "register", e); Diag.log("push register failed: ${e.message}") }
        }
    }

    suspend fun unregister() {
        if (!ready) return
        try {
            val t = FirebaseMessaging.getInstance().token.await()
            Api.deletePushToken(t)
        } catch (_: Exception) {}
    }

    private fun ringId(callId: String) = 7000 + (callId.hashCode() and 0xFFF)

    /** Shows the ringing, full-screen incoming call (like WhatsApp). */
    fun showIncoming(ctx: Context, c: IncomingCall) {
        // already in this class: nothing to answer
        if (CallManager.current?.callId == c.callId) return
        synchronized(shown) { if (!shown.add(c.callId + "#" + c.ring)) return }
        val me = Api.me
        val other = when {
            c.office && me?.isSuper != true -> tr("প্রধান অ্যাডমিন", "Main admin")
            c.office -> c.callerName
            me?.studentId == c.studentId -> c.teacherName
            me?.teacherId == c.teacherId -> c.studentName
            else -> c.callerName
        }.ifBlank { c.callerName }
        fun intent(action: String) = Intent(ctx, IncomingCallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("action", action).putExtra("callId", c.callId).putExtra("teacherId", c.teacherId)
            .putExtra("studentId", c.studentId).putExtra("name", other).putExtra("office", c.office).putExtra("waits", c.waits)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val full = PendingIntent.getActivity(ctx, ringId(c.callId), intent("show"), flags)
        val accept = PendingIntent.getActivity(ctx, ringId(c.callId) + 1, intent("accept"), flags)
        val decline = PendingIntent.getActivity(ctx, ringId(c.callId) + 2, intent("decline"), flags)

        val n = Notification.Builder(ctx, Config.RING_CHANNEL)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(other)
            .setContentText(c.waits.ifEmpty { if (c.office) tr("কল আসছে", "Incoming call") else L.t("incomingCall") })
            .setColor(0xFF2563EB.toInt())
            .setCategory(Notification.CATEGORY_CALL)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .setOngoing(true)
            .setAutoCancel(false)
            .setTimeoutAfter(Ringer.RING_MS + 5_000)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(Notification.Action.Builder(null, L.t("decline"), decline).build())
            .addAction(Notification.Action.Builder(null, L.t("accept"), accept).build())
            .build()
        val nm = ctx.getSystemService(NotificationManager::class.java)
        // the same notice again would not wake the screen: the first one goes, this one is new
        if (c.ring.isNotEmpty()) nm.cancel(ringId(c.callId))
        try { nm.notify(ringId(c.callId), n) } catch (e: SecurityException) { Log.w("Push", "notify", e) }
        // without notifications nothing would show the call while the app is closed, so nothing rings either
        if (nm.areNotificationsEnabled() || App.foreground) {
            ringing = ringId(c.callId) to n
            Ringer.start(ctx, c.callId)
            RingService.start(ctx)
        }
        // if the app is in front, open the call screen right away too
        if (App.foreground) try { ctx.startActivity(intent("show")) } catch (_: Exception) {}
    }

    fun cancelRing(ctx: Context, callId: String, closeScreen: Boolean = true) {
        Ringer.stop(ctx, callId)
        ctx.getSystemService(NotificationManager::class.java).cancel(ringId(callId))
        if (closeScreen) IncomingCallActivity.closeFor(callId)
    }

    /** Shown for a moment only when a call ended before the phone could ring. */
    fun quietNote(ctx: Context): Notification = Notification.Builder(ctx, Config.CALL_CHANNEL)
        .setSmallIcon(android.R.drawable.sym_call_incoming).setContentTitle(L.t("app")).build()

    fun showMessage(ctx: Context, data: Map<String, String>) {
        val open = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("chatTeacher", data["teacher_id"]).putExtra("chatStudent", data["student_id"]),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(ctx, Config.MSG_CHANNEL)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(data["sender_name"] ?: "TQII")
            .setContentText(data["text"] ?: "")
            .setStyle(Notification.BigTextStyle().bigText(data["text"] ?: ""))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            ctx.getSystemService(NotificationManager::class.java)
                .notify(9000 + ((data["teacher_id"] + data["student_id"]).hashCode() and 0xFFF), n)
        } catch (_: SecurityException) {}
    }

    /** A notification that opens one place of the app ("office:<person>", "group:<id>", "alerts", "meet:<call>"). */
    fun showNote(ctx: Context, open: String, title: String, text: String) {
        if (App.foreground && Live.openChat == open) return
        val id = 14000 + (open.hashCode() and 0xFFF)
        val tap = PendingIntent.getActivity(
            ctx, id, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("open", open),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(ctx, Config.MSG_CHANNEL)
            .setSmallIcon(android.R.drawable.sym_action_chat).setColor(0xFF2563EB.toInt())
            .setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(tap).build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(id, n) } catch (_: SecurityException) {}
    }

    fun clearNote(ctx: Context, open: String) = ctx.getSystemService(NotificationManager::class.java).cancel(14000 + (open.hashCode() and 0xFFF))

    fun canFullScreen(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 34 || ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
}

/** Receives pushes from Firebase (works even when the app is closed). */
class PushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        if (!Api.loggedIn) return
        CoroutineScope(Dispatchers.IO).launch { try { Api.savePushToken(token) } catch (_: Exception) {} }
    }

    override fun onMessageReceived(msg: RemoteMessage) {
        val d = msg.data
        when (d["type"]) {
            "call" -> if (d["status"] == "ringing") Push.showIncoming(
                applicationContext, IncomingCall(
                    d["call_id"] ?: return, d["teacher_id"] ?: return, d["student_id"] ?: return,
                    d["caller_name"] ?: "", d["teacher_name"] ?: "", d["student_name"] ?: "", ring = d["ring"] ?: "", waiting = d["waiting"] ?: ""
                )
            )
            "call_end" -> d["call_id"]?.let { Push.cancelRing(applicationContext, it) }
            "message" -> Push.showMessage(applicationContext, d)
            // the office changed a class time: the alarms follow at once ("test" is what older versions ignore)
            "schedule", "test" -> if (!BuildConfig.IS_ADMIN) CoroutineScope(Dispatchers.IO).launch { ClassAlarm.sync() }
            "office_call" -> if (d["status"] == "ringing" || d["status"] == null) Push.showIncoming(
                applicationContext, IncomingCall(d["call_id"] ?: return, "", "", d["name"] ?: "", "", "", office = true)
            )
            "office_call_end" -> d["call_id"]?.let { Push.cancelRing(applicationContext, it) }
            "office_message" -> {
                Live.office++
                Push.showNote(applicationContext, "office:" + (d["peer"] ?: ""),
                    if (d["from_office"] == "true") tr("প্রধান অ্যাডমিন", "Main admin") else d["sender_name"] ?: "TQII", d["text"] ?: "")
            }
            "group_post" -> {
                Live.group++
                Push.showNote(applicationContext, "group:" + (d["group"] ?: ""), d["group_name"] ?: "TQII",
                    (if (d["notice"] == "true") tr("নোটিশ: ", "Notice: ") else "") + (d["text"] ?: ""))
            }
            "class_alert" -> {
                Live.alerts++
                Push.showNote(applicationContext, "alerts",
                    if (d["kind"] == "call") tr("ক্লাসের সময়ের বাইরে কল", "Call outside class time") else tr("ক্লাসের সময়ের বাইরে মেসেজ", "Message outside class time"),
                    (d["teacher_name"] ?: "") + " ↔ " + (d["student_name"] ?: ""))
            }
            "meet_joined" -> {
                Live.calls++
                Push.showNote(applicationContext, "meet:" + (d["call_id"] ?: ""), tr("ইন্টারভিউ", "Interview"), (d["name"] ?: "") + tr(" মিটিংয়ে ঢুকেছেন", " joined the meeting"))
            }
        }
    }
}
