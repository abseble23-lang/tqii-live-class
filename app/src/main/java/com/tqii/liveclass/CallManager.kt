package com.tqii.liveclass

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.ExternalAudioProcessingFactory
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.AudioTrack
import org.webrtc.AudioSource
import org.webrtc.audio.JavaAudioDeviceModule
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class PeerState(val uid: String, name: String, role: String) {
    val name = mutableStateOf(name)
    val role = mutableStateOf(role)
    val video = mutableStateOf<VideoTrack?>(null)
    /** their face while [video] is their shared screen */
    val face = mutableStateOf<VideoTrack?>(null)
    val mic = mutableStateOf(true)
    val cam = mutableStateOf(true)
    val sharing = mutableStateOf(false)
    /** they are recording the class */
    val rec = mutableStateOf(false)
    /** the book open on their side, while they show it */
    val book = mutableStateOf<BookAt?>(null)
    val connected = mutableStateOf(false)
    /** "connecting" | "connected" | "failed" */
    val conn = mutableStateOf("connecting")
}

class CallManager(
    private val ctx: Context,
    val callId: String,
    val teacherId: String,
    val studentId: String,
    /** A call with the main admin (no class, no class report). */
    val office: Boolean = false,
    /** An interview: a guest came in by link. It stays open until the main admin ends it. */
    val meet: Boolean = false,
    withCamera: Boolean = true,
    me: String? = null,
    private val line: (String, JSONObject?, List<PgListen>, RtChannel.Listener) -> CallLine = ::RtChannel,
) : RtChannel.Listener {

    companion object {
        var current: CallManager? = null
        /** seconds between two rings */
        const val RING_PAUSE = 30
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val myId: String = me ?: Api.userId ?: ""
    val myName: String = Api.me?.name ?: ""
    val isTeacher: Boolean = if (office) Api.me?.isTeacher == true && Api.me?.isSuper != true else Api.me?.teacherId == teacherId
    val isStudent: Boolean = if (office) Api.me?.isStudent == true && Api.me?.isSuper != true else Api.me?.studentId == studentId
    /** what the server says about this call: ringing | active | ended | missed | declined | cancelled | full */
    val callStatus = mutableStateOf("ringing")
    var callerIsMe = false
    // ---- ringing again: only in a class, for its teacher and its student ----
    /** who should be here besides me: "teacher", "student", or nobody to ring for */
    val awaited: String? = if (office) null else if (isTeacher) "student" else if (isStudent) "teacher" else null
    /** when the other phone rang last (elapsedRealtime); 0: not known yet */
    val rungAt = mutableStateOf(0L)
    val ringCut = mutableStateOf(false)
    val ringBusy = mutableStateOf(false)
    val ringFailed = mutableStateOf(false)
    /** the other one has been in this class and is gone now */
    val wasHere = mutableStateOf(false)
    val awaitedHere: Boolean get() = awaited == null || peers.values.any { it.role.value == awaited }
    private fun rung(ago: Int, cut: Boolean) { rungAt.value = SystemClock.elapsedRealtime() - ago.coerceAtLeast(0) * 1000L; ringCut.value = cut }

    fun ringAgain() {
        if (ringBusy.value) return
        ringBusy.value = true; ringFailed.value = false
        scope.launch {
            try {
                val r = Api.ringAgain(callId)
                if (r.has("wait")) { rung(RING_PAUSE - r.optInt("wait"), !r.optBoolean("ok") && ringCut.value); if (r.optBoolean("ok")) callerIsMe = true }
                else r.optString("status").takeIf { it.isNotBlank() }?.let { onServerStatus(it) }
                Diag.log("ring again: ok ${r.optBoolean("ok")} wait ${r.optInt("wait")}")
            } catch (e: Exception) { Log.w("Call", "ring again", e); ringFailed.value = true }
            ringBusy.value = false
        }
    }
    val canEndAll: Boolean get() = if (office) meet && Api.me?.isSuper == true else isTeacher || Api.me?.canJoinAny == true

    // ---- UI state ----
    val peers = mutableStateMapOf<String, PeerState>()
    val messages = mutableStateListOf<ChatMsg>()
    val names = mutableStateMapOf<String, String>()
    val micOn = mutableStateOf(true)
    val camOn = mutableStateOf(withCamera)
    val sharing = mutableStateOf(false)
    /** the book I am showing */
    val book = mutableStateOf<BookBoard?>(null)
    val bookBusy = mutableStateOf<Pair<String, Int>?>(null)
    val bookFailed = mutableStateOf(false)
    /** the page the book opened on because the last class stopped there; 0: none */
    val bookFrom = mutableIntStateOf(0)
    private var bookViewSeq = 0L; private var bookViewBy = ""; private var viewJob: kotlinx.coroutines.Job? = null; private var stateJob: kotlinx.coroutines.Job? = null; private var viewDue: Triple<String, PageView, Long>? = null
    private var placeJob: Job? = null
    private var placeDue: BookAt? = null
    val bookPlace: String get() = studentId.ifBlank { teacherId.ifBlank { "call" } }
    val frontCamera = mutableStateOf(true)
    val connected = mutableStateOf(false)
    val ended = mutableStateOf(false)
    val unread = mutableStateOf(0)
    /** the noise around me is being taken out */
    val noiseOff = mutableStateOf(false)
    val canClean = mutableStateOf(false)
    /** soft light on my camera */
    val light = mutableStateOf(ctx.getSharedPreferences("call", Context.MODE_PRIVATE).getBoolean("light", true))
    /** when my recording began (elapsedRealtime), 0 when there is none */
    val recSince = mutableStateOf(0L)
    val recSaving = mutableStateOf(false)
    private var recorder: ClassRecorder? = null
    private var recWatch: Job? = null
    private val voices = HashMap<String, AudioTrack>() // what the others say, by person
    @Volatile private var tappedAt = 0L
    val bg = mutableStateOf(BG_OPTIONS[0])
    var chatOpen = false

    // ---- WebRTC ----
    val egl: EglBase = EglBase.create()
    private lateinit var factory: PeerConnectionFactory
    private var audioSource: AudioSource? = null
    private var adm: JavaAudioDeviceModule? = null
    private var cleaner: VoiceCleaner? = null
    private var audioTrack: AudioTrack? = null
    private var camCapturer: CameraVideoCapturer? = null
    private var camHelper: SurfaceTextureHelper? = null
    private var camSource: VideoSource? = null
    val localVideo = mutableStateOf<VideoTrack?>(null)
    private val bgProcessor = BackgroundProcessor(ctx)

    private var screenCapturer: ScreenCapturerAndroid? = null
    private var screenHelper: SurfaceTextureHelper? = null
    private var screenSource: VideoSource? = null
    private var screenTrack: VideoTrack? = null

    private var iceServers: List<PeerConnection.IceServer> = emptyList()
    private val pcs = HashMap<String, PeerConnection>()
    private val videoSenders = HashMap<String, RtpSender>()
    private val faceSenders = java.util.concurrent.ConcurrentHashMap<String, RtpSender>()          // my face next to my shared screen
    private val videoMids = java.util.concurrent.ConcurrentHashMap<String, List<String>>()        // the picture lines the other side offered, in order
    private val metas = HashMap<String, JSONObject>()
    private val made = HashMap<String, Long>()
    private val relayed = HashSet<String>()
    private val audioSenders = HashMap<String, RtpSender>()
    /** when the microphone last gave sound (silence counts too) */
    @Volatile internal var heardAt = 0L
    private var micWatch: Job? = null
    private val away = HashMap<String, Job>()
    private val early = HashMap<String, JSONObject>()              // what someone said before their name was in the list
    private val byes = HashSet<String>()                           // said goodbye, but may stay in the list a moment longer
    private val sid = java.util.UUID.randomUUID().toString().take(8)
    private var netWatch: ConnectivityManager.NetworkCallback? = null
    private val pendingIce = HashMap<String, MutableList<IceCandidate>>()
    private val iceReady = HashSet<String>()                       // we may send ICE to this peer
    private val outIce = HashMap<String, MutableList<JSONObject>>() // ICE waiting for our SDP to go out first
    private val retries = HashMap<String, Int>()
    private val watchdogs = HashMap<String, Job>()
    val speakerOn = mutableStateOf(true)
    private var channel: CallLine? = null
    private var heartbeatJob: Job? = null
    private val audioManager = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun start() {
        current = this
        ClassAlarm.begun(if (office) null else studentId)
        Diag.start(ctx, callId)
        Diag.log("start me=$myId teacher=$isTeacher sdk=${Build.VERSION.SDK_INT} model=${Build.MODEL}")
        Fall.tell(ctx)
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(ctx.applicationContext).createInitializationOptions()
        )
        // The voice cleaner replaces the phone's own noise filter; without it everything stays as it was.
        cleaner = VoiceCleaner.create { scope.launch { noiseOff.value = false; canClean.value = false; adm?.setNoiseSuppressorEnabled(true); Diag.log("voice cleaner: other sound format") } }
        val clean = cleaner
        canClean.value = clean != null
        noiseOff.value = clean != null
        val sound = JavaAudioDeviceModule.builder(ctx)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(clean == null)
            .setSamplesReadyCallback { s ->
                heardAt = SystemClock.elapsedRealtime()
                // for the recording, on a phone where the cleaned voice can't be had
                val r = recorder
                if (r != null && micOn.value && heardAt - tappedAt > 300 && s.audioFormat == android.media.AudioFormat.ENCODING_PCM_16BIT) try {
                    val n = s.data.size / 2 / s.channelCount; val x = java.nio.ByteBuffer.wrap(s.data).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    r.mine.push(ShortArray(n) { i -> x.get(i * s.channelCount) }, n, s.sampleRate)
                } catch (e: Throwable) { Log.w("Call", "sound for the recording", e) }
            }
            .createAudioDeviceModule()
        adm = sound
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .setAudioDeviceModule(sound)
            .apply { if (clean != null) setAudioProcessingFactory(ExternalAudioProcessingFactory().also { it.setCapturePostProcessing(clean) }) }
            .createPeerConnectionFactory()

        // audio
        audioSource = factory.createAudioSource(MediaConstraints().apply { if (clean != null) mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "false")) })
        audioTrack = factory.createAudioTrack("audio0", audioSource)
        setupAudioRouting()

        // camera
        startCamera(front = true)

        scope.launch {
            names[myId] = myName
            iceServers = Api.iceServers()
            Diag.log("ice servers: " + iceServers.joinToString { it.urls.joinToString("|") + (if (it.username.isNullOrEmpty()) "" else "(auth)") })
            if (!office) try {
                messages.addAll(Api.messages(teacherId, studentId))
            } catch (_: Exception) {}
            val role = if (isTeacher) "teacher" else if (isStudent) "student" else "admin"
            val presence = JSONObject().put("uid", myId).put("name", myName).put("role", role).put("sid", sid).put("faces", true)
            channel = line(
                if (office) "office-call:$callId" else "live-call:$callId", presence,
                if (office) emptyList() else listOf(PgListen("live_calls", "UPDATE", "id=eq.$callId"), PgListen("live_messages", "INSERT", "teacher_id=eq.$teacherId")),
                this@CallManager
            ).also { it.connect() }
            watchNetwork()
            watchMic()
            heartbeatJob = scope.launch {
                while (true) {
                    try {
                        val r = if (office) Site.heartbeat(callId) else Api.heartbeat(callId)
                        val st = r.optString("status")
                        if (st.isNotBlank()) onServerStatus(st)
                        if (r.has("rung") && !ringBusy.value) rung(r.optInt("rung"), r.optBoolean("cut"))
                    } catch (e: Exception) { Log.w("Call", "heartbeat", e) }
                    delay(12_000)
                }
            }
        }
    }

    /** A phone can fail to open its microphone, and then nobody hears this person. Open it again when no sound comes from it. */
    private fun watchMic() {
        scope.launch { while (true) { delay(4000); watchFlow() } }
        micWatch = scope.launch {
            var tries = 0; var next = 0L
            while (true) {
                delay(4000)
                val now = SystemClock.elapsedRealtime()
                if (peers.values.none { it.conn.value == "connected" }) { heardAt = now; tries = 0; continue }
                // Muted: the library itself closes the microphone then. That is no fault, and it must be left alone.
                if (!micOn.value) { heardAt = now; tries = 0; next = 0L; continue }
                if (now - heardAt <= 4000) { tries = 0; next = 0L; continue }
                // A phone that keeps failing is asked less and less often, and never while a recording is just beginning.
                if (now < next || (recSince.value != 0L && now - recSince.value < 6000)) continue
                tries++; next = now + minOf(60_000L, 4000L shl minOf(tries - 1, 4))
                Diag.log("microphone silent, opening again ($tries)"); openMicAgain()
            }
        }
    }

    internal suspend fun openMicAgain() {
        audioSenders.values.toList().forEach { try { it.setTrack(null, false) } catch (_: Exception) {} }
        delay(300)
        audioSenders.values.toList().forEach { try { it.setTrack(audioTrack, false) } catch (_: Exception) {} }
    }

    /** Wi-Fi to mobile data or back: the old line is dead, so do not wait for it. */
    private fun watchNetwork() {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val first = cm.activeNetwork
        netWatch = object : ConnectivityManager.NetworkCallback() {
            private var on: Network? = first
            override fun onAvailable(network: Network) {
                if (network == on) return
                on = network
                scope.launch { Diag.log("network changed"); channel?.again() }
            }
        }.also { try { cm.registerDefaultNetworkCallback(it) } catch (e: Exception) { Log.w("Call", "network watch", e); netWatch = null } }
    }

    private fun setupAudioRouting() {
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        applySpeaker()
    }

    private fun applySpeaker() {
        if (Build.VERSION.SDK_INT >= 31) {
            val devices = audioManager.availableCommunicationDevices
            val headset = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET }
                ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
            val target = headset
                ?: devices.firstOrNull { it.type == if (speakerOn.value) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            target?.let { audioManager.setCommunicationDevice(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = speakerOn.value && !audioManager.isWiredHeadsetOn
        }
    }

    fun toggleSpeaker() {
        speakerOn.value = !speakerOn.value
        applySpeaker()
    }

    private fun startCamera(front: Boolean) {
        val enumerator = Camera2Enumerator(ctx)
        val name = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) == front }
            ?: enumerator.deviceNames.firstOrNull() ?: return
        frontCamera.value = enumerator.isFrontFacing(name)
        val capturer = enumerator.createCapturer(name, null)
        val helper = SurfaceTextureHelper.create("camera", egl.eglBaseContext)
        val source = factory.createVideoSource(false)
        bgProcessor.light = FaceLight(helper.handler).also { it.on = light.value }
        source.setVideoProcessor(bgProcessor)
        capturer.initialize(helper, ctx, source.capturerObserver)
        if (camOn.value) capturer.startCapture(640, 480, 24)
        camCapturer = capturer; camHelper = helper; camSource = source
        val track = factory.createVideoTrack("video0", source)
        track.setEnabled(camOn.value)
        localVideo.value = track
    }

    // ---------------- controls ----------------
    fun toggleMic() {
        micOn.value = !micOn.value
        audioTrack?.setEnabled(micOn.value)
        sendState()
    }

    /** Fan, traffic and room noise out of my voice, or my voice as the phone gives it. */
    fun toggleNoise() {
        val c = cleaner ?: return
        noiseOff.value = !noiseOff.value
        c.on = noiseOff.value
        adm?.setNoiseSuppressorEnabled(!noiseOff.value)
    }

    fun toggleCam() {
        camOn.value = !camOn.value
        localVideo.value?.setEnabled(camOn.value)
        if (camOn.value) camCapturer?.startCapture(640, 480, 24) else try { camCapturer?.stopCapture() } catch (_: Exception) {}
        sendState()
    }

    fun flipCamera() {
        camCapturer?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFront: Boolean) { scope.launch { frontCamera.value = isFront } }
            override fun onCameraSwitchError(error: String?) {}
        })
    }

    fun setBackground(opt: BgOption) {
        bg.value = opt
        bgProcessor.option = opt
    }

    fun toggleLight() {
        light.value = !light.value
        bgProcessor.light?.on = light.value
        ctx.getSharedPreferences("call", Context.MODE_PRIVATE).edit().putBoolean("light", light.value).apply()
    }

    // ---------------- recording ----------------
    /** Records the class on this phone, or ends that; the video lies in the gallery then. */
    fun toggleRecord() {
        if (recorder != null) { recSaving.value = true; recorder?.stop(); return }
        if (ClassRecorder.room() < 300_000_000) { say(tr("ফোনে জায়গা কম। কিছু জায়গা খালি করে আবার চাপুন।", "Not enough space on the phone. Free some and try again.")); return }
        val with = peers.values.joinToString(", ") { it.name.value }
        val r = ClassRecorder(ctx, egl.eglBaseContext, with, Fall.gentle(ctx)) { saved, full -> recorded(saved, full) }
        Fall.step(ctx, null); Fall.step(ctx, "pressed, microphone ${if (micOn.value) "on" else "off"}, heard ${SystemClock.elapsedRealtime() - heardAt} ms ago, ${peers.size} others")
        recorder = r
        recSince.value = SystemClock.elapsedRealtime()
        cleaner?.tap = { x, n -> tappedAt = SystemClock.elapsedRealtime(); if (micOn.value) try { r.mine.push(x, n, 48000) } catch (e: Throwable) { Log.w("Call", "voice for the recording", e) } }
        r.start()
        scope.launch { Diag.flush() }
        recWatch = scope.launch { while (true) { r.show(recTiles()); voices.values.forEach { r.hear(it) }; delay(250) } }
        sendState()
    }

    private fun say(text: String) = android.widget.Toast.makeText(ctx, text, android.widget.Toast.LENGTH_LONG).show()

    private fun recorded(saved: Boolean, full: Boolean) {
        cleaner?.tap = null; recWatch?.cancel(); recWatch = null; recorder = null
        recSince.value = 0L; recSaving.value = false
        say(when {
            !saved -> tr("রেকর্ড করা যায়নি। আবার চেষ্টা করুন।", "The recording didn't work. Try again.")
            full -> tr("ফোনের জায়গা শেষ, তাই রেকর্ড থেমেছে। এ পর্যন্ত ভিডিও গ্যালারিতে আছে।", "The phone is full, so the recording stopped. What was recorded is in the gallery.")
            else -> tr("ভিডিওটা ফোনের গ্যালারিতে জমা হয়েছে", "The video is saved in the phone's gallery")
        })
        if (!ended.value) sendState()
    }

    /** Everyone as they should stand in the recording. */
    private fun recTiles(): List<RecTile> {
        val out = ArrayList<RecTile>(); val mineBig = sharing.value && screenTrack != null
        if (mineBig) {
            out += RecTile("me", myName, screenTrack, true, big = true, page = book.value != null)
            out += RecTile("me-face", myName, localVideo.value, camOn.value)
        } else out += RecTile("me", myName, localVideo.value, camOn.value)
        var bigTaken = mineBig
        peers.values.sortedBy { it.uid }.forEach { p ->
            val here = p.conn.value == "connected"; val big = p.sharing.value && here && !bigTaken; if (big) bigTaken = true
            out += RecTile(p.uid, p.name.value, p.video.value, here && (p.cam.value || p.sharing.value), big = big, page = big && p.book.value != null)
            if (big && p.cam.value && p.face.value != null) out += RecTile(p.uid + "-face", p.name.value, p.face.value, true)
        }
        return out.take(5)
    }

    fun startShare(projectionData: Intent) {
        if (book.value != null) stopShare()
        if (sharing.value) return
        CallService.instance?.promoteForProjection()
        val metrics = ctx.resources.displayMetrics
        var w = metrics.widthPixels; var h = metrics.heightPixels
        val scale = 1280f / maxOf(w, h)
        if (scale < 1f) { w = (w * scale).toInt(); h = (h * scale).toInt() }
        w = w and 1.inv(); h = h and 1.inv()
        val capturer = ScreenCapturerAndroid(projectionData, object : MediaProjection.Callback() {
            override fun onStop() { scope.launch { stopShare() } }
        })
        val helper = SurfaceTextureHelper.create("screen", egl.eglBaseContext)
        val source = factory.createVideoSource(true)
        capturer.initialize(helper, ctx, source.capturerObserver)
        try {
            capturer.startCapture(w, h, 15)
        } catch (e: Exception) {
            Log.w("Call", "screen capture failed", e)
            helper.dispose(); source.dispose(); return
        }
        val track = factory.createVideoTrack("screen0", source)
        screenCapturer = capturer; screenHelper = helper; screenSource = source
        showScreen(track)
    }

    /** Opens a book of the book store for everyone in the call. Returns whether it is open. */
    suspend fun openBook(b: Book, page: Int): Boolean {
        if (bookBusy.value != null) return false
        bookBusy.value = b.key to 0; bookFailed.value = false
        var helper: SurfaceTextureHelper? = null
        try {
            val file = Books.file(ctx, b, callId) { p -> scope.launch { if (bookBusy.value?.first == b.key) bookBusy.value = b.key to p } }
            if (current !== this || ended.value) return false
            val h = SurfaceTextureHelper.create("book", egl.eglBaseContext).also { helper = it }
            val board = BookBoard.open(b, file, page, h)
            if (current !== this || ended.value) { board.close(); h.dispose(); return false }
            if (sharing.value) stopShare()
            val source = factory.createVideoSource(true)
            source.capturerObserver.onCapturerStarted(true)
            h.startListening { frame -> source.capturerObserver.onFrameCaptured(frame) }
            screenHelper = h; screenSource = source
            bookFrom.intValue = if (peers.values.any { it.book.value != null }) 0 else page
            board.onView = { v -> bookViewSeq = System.currentTimeMillis(); bookViewBy = myId; stateJob?.cancel(); stateJob = scope.launch { delay(50); sendState() } }
            book.value = board
            showScreen(factory.createVideoTrack("book0", source))
            bookTurned()
            return true
        } catch (e: Exception) {
            if (screenHelper !== helper) helper?.dispose()
            e.pass(); Log.w("Call", "book", e); Diag.log("book error: ${e.message}"); bookFailed.value = true
            return false
        } finally { bookBusy.value = null }
    }

    /** Another page is open: remember it for the next class and tell the others. */
    fun bookTurned() {
        val b = book.value ?: return
        val at = BookAt(b.book.key, b.page, b.book.title)
        Books.remember(ctx, bookPlace, at)
        sendState()
        // page after page is written once the turning has stopped
        placeDue = at; placeJob?.cancel()
        placeJob = scope.launch { delay(1500); writePlace() }
    }
    /** The class's place in the book, for every device. */
    private fun writePlace() {
        val at = placeDue ?: return
        placeDue = null; placeJob?.cancel()
        if (office || meet) return
        CoroutineScope(Dispatchers.IO).launch { try { Site.keepPage("class", at.key, at.page, callId) } catch (e: Exception) { Log.w("Call", "page", e) } }
    }

    /** This picture goes out in place of my camera, and my face moves next to it. */
    internal fun showScreen(track: VideoTrack) {
        screenTrack = track
        sharing.value = true
        videoSenders.forEach { (uid, s) -> s.setTrack(track, false); tune(s, uid) }
        faceSenders.keys.forEach { sendFace(it) }
        sendState()
    }

    private fun sendFace(uid: String) {
        val s = faceSenders[uid] ?: return
        val t = if (sharing.value) localVideo.value else null
        s.setTrack(t, false)
        if (t != null) tune(s, uid, face = true)
    }

    /** what each line carries just now, when it is less than usual */
    private val caps = HashMap<String, Int>()
    private fun most(uid: String, face: Boolean) = if (face) (if (uid in relayed) 260_000 else 350_000) else if (uid in relayed) 600_000 else if (sharing.value) 1_500_000 else 900_000
    /** The voice goes before every picture. */
    private fun voiceFirst(s: RtpSender) {
        try {
            val p = s.parameters
            p.encodings.firstOrNull()?.let { it.bitratePriority = 4.0; it.networkPriority = org.webrtc.Priority.HIGH } ?: return
            s.parameters = p
        } catch (e: Exception) { Log.w("Call", "voice", e) }
    }
    /** Every few seconds: how much of what I send arrives? The picture takes less room when much is lost, so the voice stays whole. */
    private fun watchFlow() = pcs.toMap().forEach { (uid, pc) ->
        if (peers[uid]?.connected?.value != true) return@forEach
        pc.getStats { rep ->
            val lost = rep.statsMap.values.filter { it.type == "remote-inbound-rtp" }.mapNotNull { (it.members["fractionLost"] as? Number)?.toDouble() }.maxOrNull() ?: return@getStats
            scope.launch {
                if (pcs[uid] !== pc) return@launch
                val top = most(uid, false); val was = minOf(top, caps[uid] ?: top); val now = nextCap(was, lost, top)
                if (now >= top) caps.remove(uid) else caps[uid] = now
                if (now == was) return@launch
                Diag.log("flow: ${(lost * 100).toInt()}% lost, picture ${now / 1000} kbps")
                videoSenders[uid]?.let { tune(it, uid) }
                faceSenders[uid]?.takeIf { sharing.value }?.let { tune(it, uid, face = true) }
            }
        }
    }

    /** Through the relay server the picture is sent smaller, so that a month of classes stays in the free allowance. */
    private fun tune(s: RtpSender, uid: String, face: Boolean = false) {
        try {
            val p = s.parameters
            val e = p.encodings.firstOrNull() ?: return
            e.maxBitrateBps = minOf(if (face) (caps[uid] ?: 1_050_000) / 3 else caps[uid] ?: Int.MAX_VALUE, most(uid, face))
            // the small face next to a book is still 480 dots wide
            e.scaleResolutionDownBy = if (face) 4.0 / 3 else 1.0
            // a face keeps moving and gets softer on a weak line; a page or a screen stays sharp and moves less
            p.degradationPreference = if (sharing.value && !face) RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION else RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
            s.parameters = p
        } catch (e: Exception) { Log.w("Call", "tune", e) }
    }

    /** Is this side reached directly or through the relay server? */
    private fun checkRoute(uid: String, pc: PeerConnection) {
        audioSenders[uid]?.let(::voiceFirst)
        pc.getStats { rep ->
            val all = rep.statsMap
            val pair = all.values.firstOrNull { it.type == "transport" }?.members?.get("selectedCandidatePairId")?.let { all[it.toString()] } ?: return@getStats
            val relay = listOf("localCandidateId", "remoteCandidateId").any { k -> all[pair.members[k].toString()]?.members?.get("candidateType") == "relay" }
            scope.launch {
                if (pcs[uid] !== pc) return@launch
                Diag.log("route: " + if (relay) "relay" else "direct")
                if (relay) relayed += uid else relayed -= uid
                videoSenders[uid]?.let { tune(it, uid) }
            }
        }
    }

    fun stopShare() {
        if (!sharing.value) return
        sharing.value = false
        videoSenders.forEach { (uid, s) -> s.setTrack(localVideo.value, false); tune(s, uid) }
        faceSenders.keys.forEach { sendFace(it) }
        val wasBook = book.value
        if (wasBook != null) writePlace()
        book.value = null; wasBook?.close()
        if (wasBook != null) screenHelper?.stopListening()
        recorder?.forget(screenTrack)
        try { screenCapturer?.stopCapture() } catch (_: Exception) {}
        screenCapturer?.dispose(); screenCapturer = null
        screenTrack?.dispose(); screenTrack = null
        screenSource?.dispose(); screenSource = null
        screenHelper?.dispose(); screenHelper = null
        sendState()
    }

    fun sendChat(text: String) {
        val body = text.trim()
        if (body.isEmpty()) return
        scope.launch {
            try {
                Api.sendMessage(teacherId, studentId, body)
                val latest = Api.messages(teacherId, studentId)
                latest.forEach { m -> if (messages.none { it.id == m.id }) messages.add(m) }
            } catch (e: Exception) { Log.w("Call", "chat", e) }
        }
    }

    fun endForAll() {
        scope.launch {
            channel?.broadcast("end", JSONObject().put("from", myId))
            try { if (meet) Site.meetEndByCall(callId) else Api.endCall(callId) } catch (e: Exception) { Log.w("Call", "end", e) }
            ended.value = true
        }
    }

    private fun sendState() {
        channel?.broadcast("state", JSONObject().put("from", myId)
            .put("mic", micOn.value).put("cam", camOn.value).put("sharing", sharing.value).put("rec", recSince.value != 0L).put("book", book.value?.let { BookAt(it.book.key, it.page, it.book.title, draw = true, view = it.view, vs = bookViewSeq, vb = bookViewBy).json() } ?: JSONObject.NULL))
    }

    /** I draw on the page that [to] shows. */
    fun mark(to: String, m: JSONObject) { channel?.broadcast("mark", m.put("from", myId).put("to", to)) }

    /** I enlarged/moved the page that [to] shows: their screen looks at the same part. A few times a second, last one always sent. */
    fun view(to: String, v: PageView, vs: Long) {
        viewDue = Triple(to, v, vs)
        if (viewJob?.isActive == true) return
        viewJob = scope.launch { delay(50); val d = viewDue; viewDue = null
            if (d != null) channel?.broadcast("view", JSONObject().put("from", myId).put("to", d.first)
                .put("v", org.json.JSONArray().put(d.second.k.toDouble()).put(d.second.cx.toDouble()).put(d.second.cy.toDouble())).put("vs", d.third)) }
    }

    // ---------------- signaling ----------------
    override fun onConnection(connected: Boolean) { this.connected.value = connected; Diag.log("channel connected=$connected") }

    override fun onJoined() {
        sendState()
        // the line is back: join the broken pictures again at once
        peers.keys.toList().forEach { uid -> if (pcs[uid]?.connectionState().let { it == PeerConnection.PeerConnectionState.FAILED || it == PeerConnection.PeerConnectionState.DISCONNECTED }) onPeerFailed(uid) }
    }

    override fun onPresence(online: Map<String, JSONObject>) {
        val others = online.filterKeys { it != myId && it.isNotBlank() }.filter { (uid, m) -> "$uid:${m.optString("sid")}" !in byes }
        Diag.log("presence: ${online.keys}")
        peers.keys.filter { it !in others }.forEach { maybeGone(it) }
        others.forEach { (uid, meta) ->
            val back = away.remove(uid)?.also { it.cancel() } != null
            val was = metas.put(uid, meta)?.optString("sid")
            val now = meta.optString("sid")
            // new here, or opened the class again (another sid; older apps have none and are new each time they come back)
            if (!peers.containsKey(uid) || (was != null && was != now) || (back && now.isEmpty())) {
                val nm = meta.optString("name").ifBlank { names[uid] ?: "?" }
                // their offer can be here before their name is in the list
                if (SystemClock.elapsedRealtime() - (made[uid] ?: 0L) > 5000) closePc(uid)
                val p = peers.getOrPut(uid) { PeerState(uid, nm, "") }
                p.name.value = nm; p.role.value = meta.optString("role"); if (p.role.value == awaited) wasHere.value = true
                names[uid] = nm
                retries[uid] = 0
                early.remove(uid)?.let { onBroadcast("state", it) }
                if (myId < uid) createPeer(uid, makeOffer = true) else watch(uid)
                sendState()
            }
        }
    }

    /** The list lost this person. A short network cut does that too, so a picture that still runs is left alone. */
    private fun maybeGone(uid: String) {
        if (away.containsKey(uid)) return
        away[uid] = scope.launch {
            delay(3000)
            while (pcs[uid]?.connectionState() == PeerConnection.PeerConnectionState.CONNECTED) delay(2000)
            away.remove(uid)
            closePeer(uid)
        }
    }

    override fun onBroadcast(event: String, payload: JSONObject) {
        when (event) {
            "signal" -> {
                if (payload.optString("to") != myId) return
                val from = payload.optString("from")
                val tp = payload.optString("type")
                if (tp == "ice") Diag.log("recv ice from $from: " + candType(payload.optJSONObject("candidate")?.optString("candidate")))
                else Diag.log("recv $tp from $from")
                when (tp) {
                    "offer" -> handleOffer(from, payload.getString("sdp"))
                    "answer" -> handleAnswer(from, payload.getString("sdp"))
                    "ice" -> handleIce(from, payload.getJSONObject("candidate"))
                    "restart" -> if (myId < from && peers.containsKey(from) && SystemClock.elapsedRealtime() - (made[from] ?: 0L) > 4000) createPeer(from, makeOffer = true)
                    "bye" -> { byes += "$from:${metas[from]?.optString("sid") ?: ""}"; closePeer(from) }
                }
            }
            "state" -> {
                val from = payload.optString("from")
                val p = peers[from] ?: run { early[from] = payload; return }
                p.mic.value = payload.optBoolean("mic", true)
                p.cam.value = payload.optBoolean("cam", true)
                p.sharing.value = payload.optBoolean("sharing", false)
                p.rec.value = payload.optBoolean("rec", false)
                val theirs = if (p.sharing.value) BookAt.of(payload.optJSONObject("book")) else null
                // whoever opens a book last shows it: mine closes
                if (theirs != null && p.book.value == null && book.value != null) stopShare()
                p.book.value = theirs
            }
            // someone who looks on draws on the page I show
            "mark" -> if (payload.optString("to") == myId) book.value?.theirs(payload)
            // someone looking at my book enlarged or moved it: my screen goes to the same part, everyone else hears it from me
            "view" -> if (payload.optString("to") == myId) {
                val a = payload.optJSONArray("v"); val vs = payload.optLong("vs")
                if (a != null && a.length() == 3 && vs > bookViewSeq && book.value != null) {
                    bookViewSeq = vs; bookViewBy = payload.optString("from")
                    book.value?.lookRemote(PageView(a.optDouble(0, 1.0).toFloat().coerceIn(1f, 4f), a.optDouble(1, 0.5).toFloat(), a.optDouble(2, 0.5).toFloat()))
                    sendState()
                }
            }
            "status" -> payload.optString("status").takeIf { it.isNotBlank() }?.let { onServerStatus(it) }
            "end" -> ended.value = true
        }
    }

    override fun onChange(table: String, type: String, record: JSONObject) {
        when (table) {
            "live_calls" -> record.optString("status").takeIf { it.isNotBlank() }?.let { onServerStatus(it) }
            "live_messages" -> {
                if (record.optString("student_id") != studentId) return
                val msg = try { Api.parseMsg(record) } catch (_: Exception) { return }
                if (messages.none { it.id == msg.id }) {
                    messages.add(msg)
                    if (!chatOpen && msg.senderId != myId) unread.value = unread.value + 1
                }
            }
        }
    }

    private fun onServerStatus(st: String) {
        if (callStatus.value == st) return
        callStatus.value = st
        Diag.log("call status -> $st")
        if (st in setOf("ended", "missed", "declined", "cancelled", "full")) ended.value = true
    }

    private fun signal(to: String, type: String, extra: JSONObject.() -> Unit) {
        val p = JSONObject().put("from", myId).put("to", to).put("type", type)
        p.extra()
        if (type != "ice") Diag.log("send $type to $to")
        channel?.broadcast("signal", p)
    }

    /** Our SDP went out: from now on ICE candidates can be sent directly. */
    private fun markIceReady(uid: String) {
        iceReady += uid
        outIce.remove(uid)?.forEach { c -> signal(uid, "ice") { put("candidate", c) } }
    }

    /** If a peer is not connected within 15 s, try again (offerer re-offers, answerer asks for a restart). */
    private fun watch(uid: String) {
        watchdogs.remove(uid)?.cancel()
        watchdogs[uid] = scope.launch {
            delay(15_000)
            if (peers[uid]?.conn?.value != "connected") onPeerFailed(uid)
        }
    }

    private fun onPeerFailed(uid: String) {
        val p = peers[uid] ?: return
        val n = (retries[uid] ?: 0) + 1
        retries[uid] = n
        Diag.log("peer failed $uid retry=$n")
        // never give up while the class is open: a long outage must heal by itself
        p.conn.value = if (n > 5) "failed" else "connecting"
        Log.i("Call", "retry $n with $uid")
        if (myId < uid) createPeer(uid, makeOffer = true)
        else { signal(uid, "restart") {}; watch(uid) }
    }

    private fun createPeer(uid: String, makeOffer: Boolean): PeerConnection? {
        closePc(uid)
        made[uid] = SystemClock.elapsedRealtime()
        val relayOnly = (retries[uid] ?: 0).let { it >= 2 && it % 3 != 1 }
        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            // after repeated failures, go through the relay server only (works on every network), now and then directly again
            if (relayOnly) iceTransportsType = PeerConnection.IceTransportsType.RELAY
        }
        Diag.log("create pc $uid offer=$makeOffer relayOnly=$relayOnly")
        val observer = PcObserver(uid)
        val pc = factory.createPeerConnection(config, observer) ?: return null
        observer.pc = pc
        pcs[uid] = pc
        peers[uid]?.conn?.value = "connecting"
        audioTrack?.let { t -> pc.addTrack(t, listOf("s0"))?.let { audioSenders[uid] = it } }
        val vt = if (sharing.value) screenTrack else localVideo.value
        if (vt != null) pc.addTrack(vt, listOf("s0"))?.let { videoSenders[uid] = it; tune(it, uid) }
        else if (makeOffer) pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY))
        if (makeOffer && metas[uid]?.optBoolean("faces") == true) {
            faceSenders[uid] = pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)).sender
            sendFace(uid)
        }
        if (makeOffer) {
            scope.launch {
                try {
                    val offer = pc.awaitCreate(true)
                    pc.awaitSetLocal(offer)
                    if (pcs[uid] !== pc) return@launch
                    signal(uid, "offer") { put("sdp", offer.description) }
                    markIceReady(uid)
                } catch (e: Exception) { Log.w("Call", "offer failed", e); Diag.log("offer error: ${e.message}") }
            }
        }
        watch(uid)
        return pc
    }

    private fun handleOffer(from: String, sdp: String) {
        if (!peers.containsKey(from)) {
            peers[from] = PeerState(from, names[from] ?: "?", "")
            retries[from] = 0
        }
        videoMids[from] = pictureLines(sdp)
        val queued = pendingIce.remove(from) // candidates that raced ahead of the offer
        val pc = createPeer(from, makeOffer = false) ?: return
        if (queued != null) pendingIce[from] = queued
        scope.launch {
            try {
                pc.awaitSetRemote(SessionDescription(SessionDescription.Type.OFFER, sdp))
                flushIce(from)
                sendFace(from)
                val answer = pc.awaitCreate(false)
                pc.awaitSetLocal(answer)
                if (pcs[from] !== pc) return@launch
                signal(from, "answer") { put("sdp", answer.description) }
                markIceReady(from)
            } catch (e: Exception) { Log.w("Call", "answer failed", e); Diag.log("answer error: ${e.message}") }
        }
    }

    private fun handleAnswer(from: String, sdp: String) {
        val pc = pcs[from] ?: return
        if (pc.signalingState() != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) { Diag.log("answer ignored, state=${pc.signalingState()}"); return }
        videoMids[from] = pictureLines(sdp)
        scope.launch {
            try {
                pc.awaitSetRemote(SessionDescription(SessionDescription.Type.ANSWER, sdp))
                flushIce(from)
            } catch (e: Exception) { Log.w("Call", "setRemote answer failed", e); Diag.log("setRemote answer error: ${e.message}") }
        }
    }

    private fun pictureLines(sdp: String): List<String> = sdp.split("\nm=").filter { it.startsWith("video") }.mapNotNull { Regex("a=mid:(\\S+)").find(it)?.groupValues?.get(1) }

    private fun handleIce(from: String, c: JSONObject) {
        val cand = IceCandidate(c.optString("sdpMid"), c.optInt("sdpMLineIndex"), c.optString("candidate"))
        val pc = pcs[from]
        if (pc?.remoteDescription != null) pc.addIceCandidate(cand)
        else pendingIce.getOrPut(from) { mutableListOf() }.add(cand)
    }

    private fun flushIce(uid: String) {
        val pc = pcs[uid] ?: return
        pendingIce.remove(uid)?.forEach { pc.addIceCandidate(it) }
    }

    /** Lines about to be closed. Leaving meanwhile must close them first: a line that outlives its factory brings the app down. */
    private val closing = mutableSetOf<PeerConnection>()

    private fun closePc(uid: String) {
        caps.remove(uid); videoSenders.remove(uid); audioSenders.remove(uid); faceSenders.remove(uid); relayed.remove(uid)
        iceReady.remove(uid)
        outIce.remove(uid)
        recorder?.let { r -> r.forget(peers[uid]?.video?.value); r.forget(peers[uid]?.face?.value); r.forget(voices[uid]) }
        voices.remove(uid)
        peers[uid]?.video?.value = null
        peers[uid]?.face?.value = null
        pcs.remove(uid)?.let { pc ->
            closing += pc
            scope.launch {
                delay(400) // let the UI detach renderers first
                if (closing.remove(pc)) try { pc.dispose() } catch (_: Exception) {}
            }
        }
    }

    private fun closePeer(uid: String) {
        watchdogs.remove(uid)?.cancel()
        away.remove(uid)?.cancel()
        metas.remove(uid)
        pendingIce.remove(uid)
        closePc(uid)
        peers.remove(uid)
    }

    private inner class PcObserver(val uid: String) : PeerConnection.Observer {
        var pc: PeerConnection? = null
        private fun current() = pc != null && pcs[uid] === pc

        override fun onIceCandidate(c: IceCandidate) {
            val json = JSONObject().put("sdpMid", c.sdpMid).put("sdpMLineIndex", c.sdpMLineIndex).put("candidate", c.sdp)
            scope.launch {
                if (!current()) return@launch
                Diag.log("local ice for $uid: " + candType(c.sdp))
                if (uid in iceReady) signal(uid, "ice") { put("candidate", json) }
                else outIce.getOrPut(uid) { mutableListOf() }.add(json)
            }
        }
        override fun onTrack(transceiver: RtpTransceiver) {
            val t = transceiver.receiver.track()
            if (t is AudioTrack) { scope.launch { if (current()) voices[uid] = t } }
            if (t !is VideoTrack) return
            // the second picture is the face of someone who is sharing a screen
            val face = (videoMids[uid]?.indexOf(transceiver.mid) ?: 0) > 0
            if (face && faceSenders[uid] == null && pc != null) { transceiver.direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV; faceSenders[uid] = transceiver.sender }
            scope.launch { if (current()) peers[uid]?.let { if (face) it.face.value = t else it.video.value = t } }
        }
        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
            scope.launch {
                if (!current()) return@launch
                val p = peers[uid] ?: return@launch
                Log.i("Call", "peer $uid -> $newState")
                Diag.log("pc $uid -> $newState")
                when (newState) {
                    PeerConnection.PeerConnectionState.CONNECTED -> {
                        p.connected.value = true; p.conn.value = "connected"
                        retries[uid] = 0
                        watchdogs.remove(uid)?.cancel()
                        pc?.let { checkRoute(uid, it) }
                    }
                    PeerConnection.PeerConnectionState.FAILED -> {
                        p.connected.value = false
                        onPeerFailed(uid)
                    }
                    PeerConnection.PeerConnectionState.DISCONNECTED -> {
                        p.connected.value = false; p.conn.value = "connecting"
                        val mine = pc
                        delay(2500)
                        if (pcs[uid] === mine && mine?.connectionState() != PeerConnection.PeerConnectionState.CONNECTED) onPeerFailed(uid)
                    }
                    else -> {}
                }
            }
        }
        override fun onSignalingChange(state: PeerConnection.SignalingState) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) { Diag.log("ice $uid -> $state") }
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) { Diag.log("gathering $uid -> $state") }
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
        override fun onAddStream(stream: MediaStream) {}
        override fun onRemoveStream(stream: MediaStream) {}
        override fun onDataChannel(dc: DataChannel) {}
        override fun onRenegotiationNeeded() {}
    }

    // ---------------- teardown ----------------
    private fun candType(sdp: String?): String {
        if (sdp == null) return "?"
        val typ = Regex("typ (\\w+)").find(sdp)?.groupValues?.get(1) ?: "?"
        val proto = if (sdp.contains(" udp ", true)) "udp" else if (sdp.contains(" tcp ", true)) "tcp" else "?"
        return "$typ/$proto"
    }

    fun leave() {
        Diag.log("leave")
        recWatch?.cancel(); cleaner?.tap = null
        recorder?.stop(wait = true)
        Diag.log("light: ${bgProcessor.light?.done ?: 0} pictures, ${"%.1f".format(bgProcessor.light?.cost ?: 0.0)} ms, ${bgProcessor.light?.left ?: 0} left out, kind ${bgProcessor.light?.kind ?: 0}")
        heartbeatJob?.cancel(); micWatch?.cancel()
        val id = callId
        val ringingByMe = callStatus.value == "ringing"
        CoroutineScope(Dispatchers.IO).launch {
            try { if (office) Site.leave(id) else if (ringingByMe) Api.rejectCall(id) else Api.leaveCall(id) } catch (_: Exception) {}
        }
        kotlinx.coroutines.runBlocking { try { kotlinx.coroutines.withTimeout(1500) { Diag.flush() } } catch (_: Exception) {} }
        if (current === this) current = null
        peers.keys.forEach { signal(it, "bye") {} }
        netWatch?.let { try { (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it) } catch (_: Exception) {} }; netWatch = null
        channel?.close(); channel = null
        away.values.forEach { it.cancel() }; away.clear(); faceSenders.clear(); audioSenders.clear()
        watchdogs.values.forEach { it.cancel() }; watchdogs.clear()
        pcs.keys.toList().forEach { uid -> videoSenders.remove(uid); pcs.remove(uid)?.let { try { it.dispose() } catch (_: Exception) {} } }
        closing.forEach { try { it.dispose() } catch (_: Exception) {} }; closing.clear()
        peers.clear()
        stopShare()
        try { camCapturer?.stopCapture() } catch (_: Exception) {}
        camCapturer?.dispose(); camCapturer = null
        localVideo.value?.dispose(); localVideo.value = null
        camSource?.dispose(); camSource = null
        bgProcessor.light?.release(); bgProcessor.light = null
        camHelper?.dispose(); camHelper = null
        audioTrack?.dispose(); audioTrack = null
        audioSource?.dispose(); audioSource = null
        bgProcessor.release()
        if (::factory.isInitialized) factory.dispose()
        Diag.log("voice cleaned: ${cleaner?.cleaned ?: -1}")
        // ExternalAudioProcessingFactory.destroy() crashes inside the library once the factory is gone; what it holds is tiny.
        adm = null
        cleaner?.release(); cleaner = null
        egl.release()
        audioManager.mode = AudioManager.MODE_NORMAL
        if (Build.VERSION.SDK_INT >= 31) audioManager.clearCommunicationDevice()
        scope.cancel()
    }
}

// ---------- coroutine helpers for SDP ----------
private suspend fun PeerConnection.awaitCreate(offer: Boolean): SessionDescription =
    suspendCancellableCoroutine { cont ->
        val obs = object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription) { if (cont.isActive) cont.resume(sdp) }
            override fun onCreateFailure(error: String?) { if (cont.isActive) cont.resumeWithException(RuntimeException(error)) }
            override fun onSetSuccess() {}
            override fun onSetFailure(error: String?) {}
        }
        if (offer) createOffer(obs, MediaConstraints()) else createAnswer(obs, MediaConstraints())
    }

private suspend fun PeerConnection.awaitSetLocal(sdp: SessionDescription): Unit =
    suspendCancellableCoroutine { cont ->
        setLocalDescription(object : SdpObserver {
            override fun onCreateSuccess(p0: SessionDescription?) {}
            override fun onCreateFailure(p0: String?) {}
            override fun onSetSuccess() { if (cont.isActive) cont.resume(Unit) }
            override fun onSetFailure(error: String?) { if (cont.isActive) cont.resumeWithException(RuntimeException(error)) }
        }, sdp)
    }

private suspend fun PeerConnection.awaitSetRemote(sdp: SessionDescription): Unit =
    suspendCancellableCoroutine { cont ->
        setRemoteDescription(object : SdpObserver {
            override fun onCreateSuccess(p0: SessionDescription?) {}
            override fun onCreateFailure(p0: String?) {}
            override fun onSetSuccess() { if (cont.isActive) cont.resume(Unit) }
            override fun onSetFailure(error: String?) { if (cont.isActive) cont.resumeWithException(RuntimeException(error)) }
        }, sdp)
    }

/** How much picture a line carries (lib/flow.ts on the website). [lost]: the part of the packets that did not arrive. */
fun nextCap(now: Int, lost: Double, most: Int, least: Int = 120_000): Int =
    if (lost > 0.08) maxOf(least, (now * (if (lost > 0.2) 0.45 else 0.65)).toInt())
    else if (lost < 0.02) minOf(most, (now * 1.25).toInt())
    else minOf(most, now)
