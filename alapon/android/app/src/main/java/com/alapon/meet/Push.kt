package com.alapon.meet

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

data class IncomingCall(val callId: String, val callerName: String, val video: Boolean, val group: Boolean)

/** Firebase push: rings this phone for incoming calls even when the app is closed. */
object Push {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ready = false
    private val shown = mutableSetOf<String>()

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
        } catch (e: Exception) { Log.w("Push", "firebase init", e) }
    }

    /** Tell the server where to ring this member (after login and on every app start). */
    fun register() {
        if (!ready || Prefs.hostToken == null) return
        scope.launch {
            try { Api.savePushToken(FirebaseMessaging.getInstance().token.await()) }
            catch (e: Exception) { Log.w("Push", "register", e) }
        }
    }

    suspend fun unregister() {
        if (!ready) return
        try { Api.removePushToken(FirebaseMessaging.getInstance().token.await()) } catch (_: Exception) {}
    }

    private fun ringId(callId: String) = 7000 + (callId.hashCode() and 0xFFF)

    fun showIncoming(ctx: Context, c: IncomingCall) {
        synchronized(shown) { if (!shown.add(c.callId)) return }
        // already in a call: don't ring over it
        if (CallManager.current != null) return
        fun intent(action: String) = Intent(ctx, IncomingCallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("action", action).putExtra("callId", c.callId).putExtra("name", c.callerName)
            .putExtra("video", c.video).putExtra("group", c.group)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val full = PendingIntent.getActivity(ctx, ringId(c.callId), intent("show"), flags)
        val accept = PendingIntent.getActivity(ctx, ringId(c.callId) + 1, intent("accept"), flags)
        val decline = PendingIntent.getActivity(ctx, ringId(c.callId) + 2, intent("decline"), flags)
        val n = Notification.Builder(ctx, Config.RING_CHANNEL)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(c.callerName)
            .setContentText(L.t(if (c.video) "incomingVideo" else "incomingAudio"))
            .setCategory(Notification.CATEGORY_CALL)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .setOngoing(true)
            .setAutoCancel(false)
            .setTimeoutAfter(60_000)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(Notification.Action.Builder(null, L.t("decline"), decline).build())
            .addAction(Notification.Action.Builder(null, L.t("accept"), accept).build())
            .build()
        n.flags = n.flags or Notification.FLAG_INSISTENT // keep ringing until answered or cancelled
        try { ctx.getSystemService(NotificationManager::class.java).notify(ringId(c.callId), n) } catch (e: SecurityException) { Log.w("Push", "notify", e) }
        // open the full incoming screen directly when we may (app open, or phone allows it)
        if (App.foreground || !isScreenInteractive(ctx)) try { ctx.startActivity(intent("show")) } catch (_: Exception) {}
    }

    /** Stops the ringing notification (the incoming screen stays open). */
    fun stopRinging(ctx: Context, callId: String) {
        synchronized(shown) { shown.add(callId) }
        ctx.getSystemService(NotificationManager::class.java).cancel(ringId(callId))
    }

    /** The caller gave up: stop ringing and close the incoming screen. */
    fun cancelRing(ctx: Context, callId: String) {
        stopRinging(ctx, callId)
        IncomingCallActivity.closeFor(callId)
    }

    fun showMissed(ctx: Context, callId: String, name: String) {
        cancelRing(ctx, callId)
        val open = PendingIntent.getActivity(
            ctx, 3, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("tab", "calls"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(ctx, Config.MISSED_CHANNEL)
            .setSmallIcon(android.R.drawable.sym_call_missed)
            .setContentTitle(L.t("missedCall"))
            .setContentText(name)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(ringId(callId) + 3, n) } catch (_: SecurityException) {}
    }

    private fun isScreenInteractive(ctx: Context) = ctx.getSystemService(android.os.PowerManager::class.java).isInteractive

    fun canFullScreen(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 34 || ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
}

/** Receives pushes from Firebase (works even when the app is closed). */
class PushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        if (Prefs.hostToken == null) return
        CoroutineScope(Dispatchers.IO).launch { try { Api.savePushToken(token) } catch (_: Exception) {} }
    }

    override fun onMessageReceived(msg: RemoteMessage) {
        val d = msg.data
        val id = d["call_id"] ?: return
        when (d["type"]) {
            "call" -> Push.showIncoming(applicationContext, IncomingCall(id, d["caller_name"] ?: "", d["video"] != "false", d["group"] == "true"))
            "call_end" -> if (d["missed"] == "1") Push.showMissed(applicationContext, id, d["caller_name"] ?: "") else Push.cancelRing(applicationContext, id)
        }
    }
}
