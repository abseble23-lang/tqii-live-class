package com.alapon.meet

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import org.json.JSONObject

/**
 * "Ready for calls": keeps a live connection to this member's own inbox so a call rings
 * the moment it is placed, even when Firebase push is slow or blocked by the phone maker.
 */
class StandbyService : Service(), RtChannel.Listener {
    companion object {
        private const val ID = 4401

        fun start(ctx: Context) {
            if (Prefs.hostToken == null || Prefs.inbox.isBlank() || !Prefs.standby) return
            try { ctx.startForegroundService(Intent(ctx, StandbyService::class.java)) }
            catch (e: Exception) { Log.w("Standby", "start", e) } // background start not allowed right now; FCM still works
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, StandbyService::class.java)) }
    }

    private var channel: RtChannel? = null
    private var inbox = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, Config.READY_CHANNEL)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(L.t("app"))
            .setContentText(L.t("readyForCalls"))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ID, n)
        } catch (e: Exception) { Log.w("Standby", "foreground", e); stopSelf(); return START_NOT_STICKY }

        if (Prefs.hostToken == null || Prefs.inbox.isBlank() || !Prefs.standby) { stopSelf(); return START_NOT_STICKY }
        if (channel == null || inbox != Prefs.inbox) {
            channel?.close()
            inbox = Prefs.inbox
            channel = RtChannel("alapon-inbox:$inbox", Prefs.deviceId, JSONObject().put("device", Prefs.deviceId), this).also { it.connect() }
        }
        Push.register()
        return START_STICKY
    }

    override fun onBroadcast(event: String, payload: JSONObject) {
        val id = payload.optString("call_id").ifBlank { return }
        when (event) {
            "call" -> Push.showIncoming(applicationContext, IncomingCall(id, payload.optString("caller_name"),
                payload.optString("video") != "false", payload.optString("group") == "true"))
            "call_end" -> if (payload.optString("missed") == "1") Push.showMissed(applicationContext, id, payload.optString("caller_name"))
                else Push.cancelRing(applicationContext, id)
        }
    }

    override fun onDestroy() {
        channel?.close(); channel = null
        super.onDestroy()
    }
}

/** Starts the "ready for calls" service again after the phone restarts or the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Prefs.init(ctx)
        StandbyService.start(ctx)
    }
}
