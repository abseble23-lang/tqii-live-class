package com.tqii.liveclass

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Voice messages, and the names under which they and the page pictures lie in the chat storage (lib/voice.ts on the website). They leave it after 30 days. */
object Voice {
    const val SECONDS = 60
    const val KEEP_DAYS = 30
    const val PAGE_PICTURE = "boi.jpg"
    const val MIME = "audio/mp4"
    private val short = Regex("-(boi|boi-voice|voice)\\.[a-z0-9]{2,5}$")
    private val voice = Regex("-(boi-)?voice\\.[a-z0-9]+$")
    fun isVoice(m: ChatMsg) = m.filePath != null && (voice.containsMatchIn(m.filePath) || m.fileMime?.startsWith("audio/") == true)
    fun isGone(m: ChatMsg) = m.filePath != null && short.containsMatchIn(m.filePath) && System.currentTimeMillis() - m.createdAt > KEEP_DAYS * 86_400_000L
    /** The student asked about a page within the last day: the answer is homework, whatever the hour. */
    fun asked(l: List<ChatMsg>) = l.any { it.filePath?.endsWith("-$PAGE_PICTURE") == true && System.currentTimeMillis() - it.createdAt < 86_400_000L }
    fun clock(s: Int) = num(s / 60) + ":" + num(s % 60).let { if (s % 60 < 10) num(0) + it else it }
}

/** One recording into a small file of the app. */
class VoiceRec(ctx: Context) {
    private val file = File(ctx.cacheDir, "voice-${SystemClock.elapsedRealtime()}.m4a")
    private val from = SystemClock.elapsedRealtime()
    @Suppress("DEPRECATION")
    private val rec = (if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()).apply {
        try {
            setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION); setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioChannels(1); setAudioSamplingRate(44_100); setAudioEncodingBitRate(40_000)
            setOutputFile(file.path); prepare(); start()
        } catch (e: Exception) { release(); file.delete(); throw e }
    }
    val seconds get() = ((SystemClock.elapsedRealtime() - from) / 1000).toInt()
    fun level() = try { (rec.maxAmplitude / 12_000f).coerceIn(0f, 1f) } catch (_: Exception) { 0f }
    /** The voice, or null when nothing was said or it is thrown away. */
    fun stop(use: Boolean): ByteArray? {
        val ok = try { rec.stop(); true } catch (_: Exception) { false }
        rec.release()
        return (if (use && ok) file.readBytes().takeIf { it.size > 800 } else null).also { file.delete() }
    }
}

@Composable
private fun Wave(bars: List<Float>, color: Color, modifier: Modifier, part: Float = 1f) = Row(modifier.height(30.dp), Arrangement.spacedBy(2.5.dp), Alignment.CenterVertically) {
    bars.forEachIndexed { i, v -> Box(Modifier.weight(1f).fillMaxHeight(v.coerceIn(0.12f, 1f)).clip(CircleShape).background(if (i < part * bars.size) color else color.copy(alpha = 0.4f))) }
}

/** Press to begin, then send it or throw it away. [keep]: the finished voice goes to the form around it instead of being sent at once. */
@Composable
fun VoiceButton(modifier: Modifier = Modifier, keep: Boolean = false, size: Int = 48, onOpen: (Boolean) -> Unit = {}, onError: (String) -> Unit = {}, onVoice: (ByteArray, Int) -> Unit) {
    val ctx = LocalContext.current
    var rec by remember { mutableStateOf<VoiceRec?>(null) }
    var bars by remember { mutableStateOf(List(26) { 0f }) }
    var s by remember { mutableIntStateOf(0) }
    val done by rememberUpdatedState(onVoice); val open by rememberUpdatedState(onOpen)
    fun begin() { try { rec = VoiceRec(ctx); bars = List(26) { 0f }; s = 0; open(true) } catch (e: Exception) { onError(tr("মাইক চালু হয়নি। আবার চেষ্টা করুন।", "The microphone did not start. Try again.")) } }
    fun end(use: Boolean) { val r = rec ?: return; rec = null; val sec = maxOf(1, r.seconds); val b = r.stop(use); open(false); if (b != null) done(b, sec) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) begin() else onError(tr("মাইকের অনুমতি দিন, তাহলে ভয়েস পাঠানো যাবে।", "Allow the microphone to send a voice message.")) }
    DisposableEffect(Unit) { onDispose { rec?.stop(false); rec = null } }
    LaunchedEffect(rec) { while (rec != null) { delay(110); val r = rec ?: break; bars = bars.drop(1) + r.level(); s = r.seconds; if (s >= Voice.SECONDS) end(true) } }
    if (rec == null) Box(
        modifier.size(size.dp).clip(CircleShape).background(ToneBlue).clickable {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin() else ask.launch(Manifest.permission.RECORD_AUDIO)
        }, Alignment.Center
    ) { Icon(Icons.Rounded.Mic, tr("ভয়েস", "Voice message"), tint = Color.White, modifier = Modifier.size((size * 0.5f).dp)) }
    else Row(modifier.fillMaxWidth().clip(CircleShape).background(Color.White).border(2.dp, Color(0xFFF2A7AD), CircleShape).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(CircleShape).clickable { end(false) }, Alignment.Center) { Icon(Icons.Rounded.Delete, tr("বাতিল", "Cancel"), tint = LiveRed, modifier = Modifier.size(21.dp)) }
        Wave(bars, LiveRed, Modifier.weight(1f).padding(horizontal = 6.dp))
        Text(Voice.clock(s), color = LiveRed, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1); Spacer(Modifier.width(8.dp))
        Box(Modifier.size(44.dp).clip(CircleShape).background(ToneBlue).clickable { end(true) }, Alignment.Center) {
            Icon(if (keep) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.Send, if (keep) tr("রেকর্ড শেষ", "Stop") else L.t("send"), tint = Color.White, modifier = Modifier.size(21.dp))
        }
    }
}

private var playing: MediaPlayer? by mutableStateOf(null)
private val SHAPE = List(22) { 0.24f + 0.76f * abs(sin(it * 1.7f) * cos(it * 0.6f)) }

/** Plays a voice message; the file is fetched only when it is pressed. */
@Composable
fun VoiceNote(modifier: Modifier = Modifier, light: Boolean = false, seconds: Int = 0, onRemove: (() -> Unit)? = null, load: suspend () -> String?) {
    val scope = rememberCoroutineScope()
    var p by remember { mutableStateOf<MediaPlayer?>(null) }
    var wait by remember { mutableStateOf(false) }; var bad by remember { mutableStateOf(false) }
    var at by remember { mutableIntStateOf(0) }; var long by remember { mutableIntStateOf(seconds * 1000) }
    val on = p != null && playing === p
    val color = if (light) Color.White else BlueDeep
    DisposableEffect(Unit) { onDispose { if (playing === p) playing = null; try { p?.release() } catch (_: Exception) {}; p = null } }
    LaunchedEffect(on) { while (on) { at = try { p?.currentPosition ?: 0 } catch (_: Exception) { 0 }; delay(100) } }
    LaunchedEffect(playing) { if (p != null && playing !== p) try { if (p?.isPlaying == true) p?.pause() } catch (_: Exception) {} }
    fun toggle() {
        val had = p
        if (had != null) { if (on) { had.pause(); playing = null } else { had.start(); playing = had }; return }
        if (wait) return
        wait = true
        scope.launch {
            val url = try { load() } catch (_: Exception) { null }
            if (url == null) { bad = true; wait = false; return@launch }
            val m = MediaPlayer()
            try {
                m.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                m.setDataSource(url)
                m.setOnPreparedListener { wait = false; if (it.duration > 0) long = it.duration; p = it; it.start(); playing = it }
                m.setOnCompletionListener { if (playing === it) playing = null; at = 0 }
                m.setOnErrorListener { x, _, _ -> wait = false; bad = true; if (playing === x) playing = null; true }
                m.prepareAsync()
            } catch (_: Exception) { m.release(); wait = false; bad = true }
        }
    }
    if (bad) { Text(tr("ভয়েসটি চালানো যাচ্ছে না।", "This voice message can't be played."), color = if (light) Mist else Muted, fontSize = 13.sp); return }
    Row(modifier.widthIn(min = 210.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(if (light) Color.White else Blue).clickable { toggle() }, Alignment.Center) {
            Icon(if (on) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (on) tr("থামান", "Pause") else tr("ভয়েস শুনুন", "Play"), tint = if (light) BlueDeep else Color.White, modifier = Modifier.size(24.dp))
        }
        Wave(SHAPE, color, Modifier.weight(1f).padding(horizontal = 9.dp), part = if (long > 0) at / long.toFloat() else 0f)
        if (long > 0) Text(Voice.clock((if (on || at > 0) at else long) / 1000), color = color, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        if (onRemove != null) Box(Modifier.size(42.dp).clip(CircleShape).clickable { onRemove() }, Alignment.Center) { Icon(Icons.Rounded.Delete, tr("মুছুন", "Remove"), tint = color, modifier = Modifier.size(20.dp)) }
    }
}
