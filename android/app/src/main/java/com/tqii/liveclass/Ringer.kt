package com.tqii.liveclass

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log

/**
 * Rings for an incoming call with the ringtone chosen in the phone's own settings, again and again until
 * the call is answered, declined or over. The app plays it itself: many phones keep notification sounds off.
 * Silent and vibrate mode of the phone are respected.
 */
object Ringer {
    const val RING_MS = 50_000L
    private val worker by lazy { Handler(HandlerThread("ringer").apply { start() }.looper) }
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    /** The call that is ringing now. */
    @Volatile var callId: String? = null
        private set
    private var player: MediaPlayer? = null
    private var ringtone: Ringtone? = null
    private var focus: AudioFocusRequest? = null
    private var vibrator: Vibrator? = null
    private var timeout: Runnable? = null

    fun start(ctx: Context, id: String) {
        // a call goes before the class alarm
        if (ClassAlarm.hit != null) AlarmSound.stop(ctx)
        val app = ctx.applicationContext
        callId = id
        worker.post {
            quiet(app); timeout?.let { worker.removeCallbacks(it) }; timeout = null
            if (callId != id) return@post
            val mode = app.getSystemService(AudioManager::class.java).ringerMode
            // in a class or call already: only vibrate, the ringtone would drown the talk
            if (mode == AudioManager.RINGER_MODE_NORMAL && CallManager.current == null) play(app)
            if (mode != AudioManager.RINGER_MODE_SILENT) vibrate(app)
            timeout = Runnable { Push.cancelRing(app, id, closeScreen = false) }.also { worker.postDelayed(it, RING_MS) }
        }
    }

    fun stop(ctx: Context, id: String) {
        if (callId != id) return
        callId = null
        val app = ctx.applicationContext
        worker.post { if (callId == null) { quiet(app); timeout?.let { worker.removeCallbacks(it) }; timeout = null } }
        RingService.finish()
    }

    /** Stops the sound only; the call can still be answered (volume key, like any phone call). */
    fun mute(ctx: Context) { val app = ctx.applicationContext; worker.post { quiet(app) } }

    /** The phone's ringtone; if it cannot be opened or none is set, a plain bell of the app, so a call is always heard. */
    private fun play(ctx: Context) {
        val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs).build()
        ctx.getSystemService(AudioManager::class.java).requestAudioFocus(f)
        focus = f
        val chosen = try { RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_RINGTONE) } catch (_: Exception) { null }
        val how = when {
            chosen != null && open(ctx, Settings.System.DEFAULT_RINGTONE_URI) -> "phone"
            chosen != null && open(ctx, chosen) -> "phone file"
            chosen != null && bySystem(ctx, chosen) -> "phone system"
            else -> { open(ctx, Uri.parse("android.resource://${ctx.packageName}/${R.raw.ring}")); "own bell" }
        }
        Diag.log("ringtone: $how")
    }

    private fun open(ctx: Context, uri: Uri): Boolean {
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(attrs)
            mp.setDataSource(ctx, uri)
            mp.isLooping = true
            mp.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK)
            mp.prepare()
            mp.start()
            player = mp
            true
        } catch (e: Exception) {
            Log.w("Ringer", "open: ${e.message}")
            mp.release()
            false
        }
    }

    /** Some phones let only the system itself read the ringtone file. */
    private fun bySystem(ctx: Context, uri: Uri): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        return try {
            val r = RingtoneManager.getRingtone(ctx, uri) ?: return false
            r.audioAttributes = attrs
            r.isLooping = true
            r.play()
            Thread.sleep(300)
            if (r.isPlaying) { ringtone = r; true } else { r.stop(); false }
        } catch (e: Exception) { Log.w("Ringer", "system: ${e.message}"); false }
    }

    @Suppress("DEPRECATION")
    private fun vibrate(ctx: Context) {
        try {
            vibrator = ctx.getSystemService(Vibrator::class.java)
                ?.also { it.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 1200), 0), attrs) }
        } catch (e: Exception) { Log.w("Ringer", "vibrate", e) }
    }

    private fun quiet(ctx: Context) {
        player?.let { p -> try { p.stop() } catch (_: Exception) {}; p.release() }; player = null
        try { ringtone?.stop() } catch (_: Exception) {}; ringtone = null
        focus?.let { ctx.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }; focus = null
        try { vibrator?.cancel() } catch (_: Exception) {}; vibrator = null
    }
}

/** Keeps the app awake while it rings, also when it was closed. Shows the same notification as [Push.showIncoming]. */
class RingService : Service() {
    companion object {
        private val main = Handler(Looper.getMainLooper())
        private var instance: RingService? = null

        fun start(ctx: Context) {
            // refused by the phone (e.g. battery saver)? the notification and the ringtone are already there
            try { ctx.startForegroundService(Intent(ctx, RingService::class.java)) } catch (e: Exception) { Log.w("RingService", "start", e) }
        }

        fun finish() { main.post { instance?.let { if (it.shown && Ringer.callId == null) it.end() } } }
    }

    private var shown = false

    override fun onCreate() { super.onCreate(); instance = this }
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // a started foreground service must always show itself first, even if the call is already over
        val (id, n) = Push.ringing ?: (7999 to Push.quietNote(this))
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            else startForeground(id, n)
        } catch (e: Exception) { Log.w("RingService", "startForeground", e) }
        shown = true
        if (Ringer.callId == null) end()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) { end() }

    private fun end() { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }

    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }
}
