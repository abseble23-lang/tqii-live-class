package com.tqii.liveclass

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import java.io.File
import kotlin.math.ceil

/** The phone's alarm tone with a voice in between, as loud as an alarm clock (also when the phone is silent). */
object AlarmSound {
    const val RING_MS = 60_000L
    private val worker by lazy { Handler(HandlerThread("alarm").apply { start() }.looper) }
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private val talk = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    private var tone: MediaPlayer? = null
    private var voice: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var vibrator: Vibrator? = null
    private var oldVolume = -1
    /** The sentence with the name; it may arrive while the tone already plays. Null: the general sentence. */
    @Volatile var clip: File? = null
    /** How often the voice has spoken since the start (for the log and the test). */
    @Volatile var spoken = 0; private set

    fun start(ctx: Context) {
        val app = ctx.applicationContext; clip = null
        worker.post {
            quiet(app); spoken = 0
            val am = app.getSystemService(AudioManager::class.java)
            // an alarm turned down to nothing helps nobody; the old volume comes back afterwards
            try {
                val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM); val v = am.getStreamVolume(AudioManager.STREAM_ALARM); val want = ceil(max * 0.7).toInt()
                if (v < want) { am.setStreamVolume(AudioManager.STREAM_ALARM, want, 0); oldVolume = v }
            } catch (e: Exception) { Log.w("AlarmSound", "volume", e) }
            focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs).build().also { am.requestAudioFocus(it) }
            val set = try { RingtoneManager.getActualDefaultRingtoneUri(app, RingtoneManager.TYPE_ALARM) } catch (_: Exception) { null }
            tone = set?.let { player(app, it, attrs) } ?: player(app, raw(app, R.raw.ring), attrs)
            tone?.apply { isLooping = true; setVolume(0.55f, 0.55f); start() }
            vibrate(app, longArrayOf(0, 700, 900), 0)
            worker.postDelayed({ say(app) }, 3_500)
            worker.postDelayed({ quiet(app) }, RING_MS)
        }
    }

    /** Two short shakes, for a teacher who is in another class. */
    fun shake(ctx: Context) { worker.post { quiet(ctx); vibrate(ctx, longArrayOf(0, 350, 250, 350), -1) } }

    fun stop(ctx: Context) { worker.post { quiet(ctx.applicationContext) } }

    private fun raw(ctx: Context, id: Int) = Uri.parse("android.resource://${ctx.packageName}/$id")

    private fun say(ctx: Context) {
        val v = clip?.takeIf { it.length() > 5_000 }?.let { player(ctx, Uri.fromFile(it), talk) } ?: player(ctx, raw(ctx, R.raw.class_time), talk) ?: return
        voice = v
        tone?.setVolume(0.06f, 0.06f)
        v.setOnCompletionListener {
            worker.post {
                if (voice !== v) return@post
                v.release(); voice = null
                tone?.setVolume(1f, 1f)
                worker.postDelayed({ say(ctx) }, 5_000)
            }
        }
        v.start(); spoken++
    }

    private fun player(ctx: Context, uri: Uri, a: AudioAttributes): MediaPlayer? {
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(a); mp.setDataSource(ctx, uri); mp.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK); mp.prepare(); mp
        } catch (e: Exception) { Log.w("AlarmSound", "open: ${e.message}"); mp.release(); null }
    }

    @Suppress("DEPRECATION")
    private fun vibrate(ctx: Context, times: LongArray, again: Int) {
        try { vibrator = ctx.getSystemService(Vibrator::class.java)?.also { it.vibrate(VibrationEffect.createWaveform(times, again), attrs) } } catch (e: Exception) { Log.w("AlarmSound", "vibrate", e) }
    }

    private fun quiet(ctx: Context) {
        worker.removeCallbacksAndMessages(null)
        listOfNotNull(tone, voice).forEach { try { it.stop() } catch (_: Exception) {}; it.release() }; tone = null; voice = null
        val am = ctx.getSystemService(AudioManager::class.java)
        focus?.let { am.abandonAudioFocusRequest(it) }; focus = null
        try { vibrator?.cancel() } catch (_: Exception) {}; vibrator = null
        if (oldVolume >= 0) { try { am.setStreamVolume(AudioManager.STREAM_ALARM, oldVolume, 0) } catch (_: Exception) {}; oldVolume = -1 }
    }
}
