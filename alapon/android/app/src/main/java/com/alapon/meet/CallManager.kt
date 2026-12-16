package com.alapon.meet

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class PeerState(val uid: String, name: String, host: Boolean) {
    val name = mutableStateOf(name)
    val host = mutableStateOf(host)
    val video = mutableStateOf<VideoTrack?>(null)
    val mic = mutableStateOf(true)
    val cam = mutableStateOf(true)
    val sharing = mutableStateOf(false)
    val hand = mutableStateOf(false)
    /** "connecting" | "connected" | "failed" */
    val conn = mutableStateOf("connecting")
}

/** One meeting session: up to 6 people, every phone connects directly to every other phone. */
class CallManager(private val ctx: Context, val info: JoinInfo, videoMode: Boolean, val link: CallLink? = null) : RtChannel.Listener {

    companion object { var current: CallManager? = null }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val myId: String = info.pid
    val myName: String = info.name
    val isHost: Boolean = info.isHost

    // ---- UI state ----
    val peers = mutableStateMapOf<String, PeerState>()
    val messages = mutableStateListOf<Msg>()
    val micOn = mutableStateOf(true)
    val camOn = mutableStateOf(videoMode)
    val sharing = mutableStateOf(false)
    val frontCamera = mutableStateOf(true)
    val connected = mutableStateOf(false)
    val locked = mutableStateOf(info.locked)
    val handUp = mutableStateOf(false)
    /** null while in the meeting; otherwise why it is over: "meetingEnded" | "removed" */
    val ended = mutableStateOf<String?>(null)
    val unread = mutableStateOf(0)
    val uploading = mutableStateOf(false)
    val bg = mutableStateOf(BG_OPTIONS[0])
    /** short notices shown at the top of the call screen */
    val notice = mutableStateOf<String?>(null)
    /** direct calls: server state of the ringing ("ringing" | "answered" | "declined" | "missed" …) */
    val callStatus = mutableStateOf(if (link != null) "ringing" else "")
    val ringingNames = mutableStateListOf<String>().apply { if (link?.outgoing == true) addAll(link.names) }
    private var hadPeers = false
    private var endJob: Job? = null
    var chatOpen = false

    // ---- WebRTC ----
    val egl: EglBase = EglBase.create()
    private lateinit var factory: PeerConnectionFactory
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var camCapturer: CameraVideoCapturer? = null
    private var camHelper: SurfaceTextureHelper? = null
    private var camSource: VideoSource? = null
    private var capturing = false
    val localVideo = mutableStateOf<VideoTrack?>(null)
    private val bgProcessor = BackgroundProcessor(ctx)

    private var screenCapturer: ScreenCapturerAndroid? = null
    private var screenHelper: SurfaceTextureHelper? = null
    private var screenSource: VideoSource? = null
    private var screenTrack: VideoTrack? = null

    private var iceServers: List<PeerConnection.IceServer> = info.ice
    private val pcs = HashMap<String, PeerConnection>()
    private val videoSenders = HashMap<String, RtpSender>()
    private val pendingIce = HashMap<String, MutableList<IceCandidate>>()
    private val iceReady = HashSet<String>()
    private val outIce = HashMap<String, MutableList<JSONObject>>()
    private val retries = HashMap<String, Int>()
    private val watchdogs = HashMap<String, Job>()
    val speakerOn = mutableStateOf(true)
    private var channel: RtChannel? = null
    private var heartbeatJob: Job? = null
    private var noticeJob: Job? = null
    private val audioManager = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun start() {
        current = this
        messages.addAll(info.messages)
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(ctx.applicationContext).createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .setAudioDeviceModule(
                JavaAudioDeviceModule.builder(ctx)
                    .setUseHardwareAcousticEchoCanceler(true)
                    .setUseHardwareNoiseSuppressor(true)
                    .createAudioDeviceModule()
            )
            .createPeerConnectionFactory()

        audioSource = factory.createAudioSource(MediaConstraints())
        audioTrack = factory.createAudioTrack("audio0", audioSource)
        speakerOn.value = camOn.value // audio calls start on the earpiece, video calls on the speaker
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        applySpeaker()
        startCamera(front = true)

        channel = RtChannel(info.room, myId, presenceMeta(), this).also { it.connect() }
        heartbeatJob = scope.launch {
            while (true) {
                // while a direct call is still ringing, check often so "declined" shows quickly
                delay(if (link != null && !hadPeers) 3_000 else 12_000)
                heartbeat()
            }
        }
        if (link?.outgoing == true) scope.launch {
            delay(55_000)
            if (!hadPeers && ended.value == null) {
                try { Api.cancelCall(link.callId, missed = true) } catch (_: Exception) {}
                ended.value = "noAnswer"
            }
        }
    }

    private fun presenceMeta() = JSONObject().put("uid", myId).put("name", myName).put("host", isHost).put("hand", handUp.value)

    private suspend fun heartbeat() {
        try {
            val r = Api.heartbeat(info)
            when {
                r.optBoolean("kicked") -> ended.value = "removed"
                r.optString("status") == "ended" -> ended.value = "meetingEnded"
            }
            locked.value = r.optBoolean("locked", locked.value)
            r.optJSONObject("call")?.let { c ->
                callStatus.value = c.optString("status")
                val names = c.optJSONArray("ringing_names")
                ringingNames.clear()
                if (names != null) for (i in 0 until names.length()) ringingNames += names.optString(i)
                if (link != null && peers.isEmpty() && !hadPeers && ended.value == null) {
                    when (callStatus.value) {
                        "declined" -> ended.value = "declined"
                        "missed", "cancelled" -> ended.value = "noAnswer"
                    }
                }
            }
            val last = r.optLong("last_msg", 0)
            if (last > (messages.maxOfOrNull { it.id } ?: 0)) fetchMessages()
        } catch (e: ApiError) {
            if (e.code == "auth") ended.value = "meetingEnded"
        } catch (e: Exception) { Log.w("Call", "heartbeat", e) }
    }

    private suspend fun fetchMessages() {
        try {
            val after = messages.maxOfOrNull { it.id } ?: 0
            Api.messages(info, after).forEach { addMsg(it) }
        } catch (_: Exception) {}
    }

    private fun addMsg(m: Msg) {
        if (messages.any { it.id == m.id }) return
        val i = messages.indexOfFirst { it.id > m.id }
        if (i < 0) messages.add(m) else messages.add(i, m)
        if (!chatOpen && m.pid != myId) unread.value = unread.value + 1
    }

    private fun showNotice(text: String) {
        notice.value = text
        noticeJob?.cancel()
        noticeJob = scope.launch { delay(3500); notice.value = null }
    }

    // ---------------- audio ----------------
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

    // ---------------- camera ----------------
    private fun startCamera(front: Boolean) {
        val enumerator = Camera2Enumerator(ctx)
        val name = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) == front }
            ?: enumerator.deviceNames.firstOrNull() ?: return
        frontCamera.value = enumerator.isFrontFacing(name)
        val capturer = enumerator.createCapturer(name, null)
        val helper = SurfaceTextureHelper.create("camera", egl.eglBaseContext)
        val source = factory.createVideoSource(false)
        source.setVideoProcessor(bgProcessor)
        capturer.initialize(helper, ctx, source.capturerObserver)
        camCapturer = capturer; camHelper = helper; camSource = source
        if (camOn.value) { capturer.startCapture(640, 480, 24); capturing = true }
        val track = factory.createVideoTrack("video0", source)
        track.setEnabled(camOn.value)
        localVideo.value = track
    }

    fun toggleMic() {
        micOn.value = !micOn.value
        audioTrack?.setEnabled(micOn.value)
        sendState()
    }

    fun toggleCam() {
        camOn.value = !camOn.value
        localVideo.value?.setEnabled(camOn.value)
        if (camOn.value && !capturing) { camCapturer?.startCapture(640, 480, 24); capturing = true }
        else if (!camOn.value && capturing) { try { camCapturer?.stopCapture() } catch (_: Exception) {}; capturing = false }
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

    // ---------------- screen share ----------------
    fun startShare(projectionData: Intent) {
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
        screenCapturer = capturer; screenHelper = helper; screenSource = source; screenTrack = track
        videoSenders.values.forEach { it.setTrack(track, false) }
        sharing.value = true
        sendState()
    }

    fun stopShare() {
        if (!sharing.value) return
        sharing.value = false
        localVideo.value?.let { cam -> videoSenders.values.forEach { it.setTrack(cam, false) } }
        try { screenCapturer?.stopCapture() } catch (_: Exception) {}
        screenCapturer?.dispose(); screenCapturer = null
        screenTrack?.dispose(); screenTrack = null
        screenSource?.dispose(); screenSource = null
        screenHelper?.dispose(); screenHelper = null
        sendState()
    }

    // ---------------- chat ----------------
    fun sendChat(text: String) {
        val body = text.trim()
        if (body.isEmpty()) return
        scope.launch {
            try {
                val m = Api.send(info, body)
                addMsg(m)
                channel?.broadcast("chat", Api.msgJson(m))
            } catch (e: Exception) { showNotice(L.t("error")) }
        }
    }

    fun sendFile(uri: Uri) {
        scope.launch {
            uploading.value = true
            try {
                val m = Api.sendFile(info, uri)
                addMsg(m)
                channel?.broadcast("chat", Api.msgJson(m))
            } catch (e: ApiError) { showNotice(L.t(e.code)) }
            catch (e: Exception) { showNotice(L.t("error")) }
            uploading.value = false
        }
    }

    fun toggleHand() {
        handUp.value = !handUp.value
        channel?.track(presenceMeta())
    }

    // ---------------- host controls ----------------
    fun kick(uid: String) {
        scope.launch {
            try {
                Api.kick(info, uid)
                channel?.broadcast("kick", JSONObject().put("to", uid))
                peers[uid]?.let { showNotice("${it.name.value}: ${L.t("leftToast")}") }
            } catch (e: Exception) { showNotice(L.t("error")) }
        }
    }

    /** Ring more members into this call/meeting. */
    fun invite(ids: List<String>) {
        scope.launch {
            try {
                Api.invite(info, ids)
                showNotice(L.t("invited"))
                heartbeat()
            } catch (e: ApiError) { showNotice(L.t(e.code)) }
            catch (e: Exception) { showNotice(L.t("error")) }
        }
    }

    fun askMute(uid: String) { channel?.broadcast("mute", JSONObject().put("to", uid).put("from", myId)) }

    fun setLock(lock: Boolean) {
        scope.launch {
            try {
                Api.lock(info, lock)
                locked.value = lock
                channel?.broadcast("lock", JSONObject().put("locked", lock))
                showNotice(L.t(if (lock) "lockedNow" else "unlockedNow"))
            } catch (e: Exception) { showNotice(L.t("error")) }
        }
    }

    fun endForAll() {
        scope.launch {
            try { Api.end(info) } catch (e: Exception) { Log.w("Call", "end", e) }
            channel?.broadcast("end", JSONObject().put("from", myId))
            ended.value = "meetingEnded"
        }
    }

    private fun sendState() {
        channel?.broadcast("state", JSONObject().put("from", myId)
            .put("mic", micOn.value).put("cam", camOn.value).put("sharing", sharing.value))
    }

    // ---------------- signaling ----------------
    override fun onConnection(connected: Boolean) { this.connected.value = connected }

    override fun onJoined() {
        sendState()
        scope.launch { fetchMessages() }
    }

    override fun onPresence(online: Map<String, JSONObject>) {
        val others = online.filterKeys { it != myId && it.isNotBlank() }
        peers.keys.filter { it !in others }.forEach { uid ->
            peers[uid]?.let { showNotice("${it.name.value} ${L.t("leftToast")}") }
            closePeer(uid)
        }
        if (others.isNotEmpty()) { hadPeers = true; endJob?.cancel(); endJob = null }
        // a direct call ends when everybody else has hung up (like a phone call)
        if (link != null && hadPeers && others.isEmpty() && endJob == null) {
            endJob = scope.launch {
                delay(4000)
                if (peers.isEmpty() && ringingNames.isEmpty() && ended.value == null) ended.value = "callEnded"
                endJob = null
            }
        }
        others.forEach { (uid, meta) ->
            val nm = meta.optString("name").ifBlank { "?" }
            val existing = peers[uid]
            if (existing == null) {
                val p = PeerState(uid, nm, meta.optBoolean("host"))
                p.hand.value = meta.optBoolean("hand")
                peers[uid] = p
                retries[uid] = 0
                if (connected.value) showNotice("$nm ${L.t("joinedToast")}")
                if (myId < uid) createPeer(uid, makeOffer = true) else watch(uid)
                sendState()
            } else {
                existing.name.value = nm
                existing.host.value = meta.optBoolean("host")
                val hand = meta.optBoolean("hand")
                if (hand && !existing.hand.value) showNotice("$nm ${L.t("handRaised")} ✋")
                existing.hand.value = hand
            }
        }
    }

    override fun onBroadcast(event: String, payload: JSONObject) {
        when (event) {
            "signal" -> {
                if (payload.optString("to") != myId) return
                val from = payload.optString("from")
                when (payload.optString("type")) {
                    "offer" -> handleOffer(from, payload.getString("sdp"))
                    "answer" -> handleAnswer(from, payload.getString("sdp"))
                    "ice" -> handleIce(from, payload.getJSONObject("candidate"))
                    "restart" -> if (myId < from && peers.containsKey(from)) createPeer(from, makeOffer = true)
                }
            }
            "state" -> {
                val p = peers[payload.optString("from")] ?: return
                p.mic.value = payload.optBoolean("mic", true)
                p.cam.value = payload.optBoolean("cam", true)
                p.sharing.value = payload.optBoolean("sharing", false)
            }
            "chat" -> addMsg(Api.parseMsg(payload))
            "mute" -> if (payload.optString("to") == myId && micOn.value && peers[payload.optString("from")]?.host?.value == true) {
                toggleMic(); showNotice(L.t("mutedByHost"))
            }
            // the server decides: only a real host can remove people or end the meeting
            "kick" -> if (payload.optString("to") == myId) scope.launch { heartbeat(); if (ended.value == null) { delay(2000); heartbeat() } }
            "lock" -> locked.value = payload.optBoolean("locked")
            "end" -> scope.launch { heartbeat(); if (ended.value == null) { delay(2000); heartbeat() } }
        }
    }

    private fun signal(to: String, type: String, extra: JSONObject.() -> Unit) {
        val p = JSONObject().put("from", myId).put("to", to).put("type", type)
        p.extra()
        channel?.broadcast("signal", p)
    }

    private fun markIceReady(uid: String) {
        iceReady += uid
        outIce.remove(uid)?.forEach { c -> signal(uid, "ice") { put("candidate", c) } }
    }

    /** If a peer is not connected within 20 s, try again (offerer re-offers, answerer asks for a restart). */
    private fun watch(uid: String) {
        watchdogs.remove(uid)?.cancel()
        watchdogs[uid] = scope.launch {
            delay(20_000)
            if (peers[uid]?.conn?.value != "connected") onPeerFailed(uid)
        }
    }

    private fun onPeerFailed(uid: String) {
        val p = peers[uid] ?: return
        val n = (retries[uid] ?: 0) + 1
        retries[uid] = n
        if (n > 6) { p.conn.value = "failed"; return }
        p.conn.value = "connecting"
        if (n == 2) scope.launch { try { iceServers = Api.freshIce(info) } catch (_: Exception) {} }
        if (myId < uid) createPeer(uid, makeOffer = true)
        else { signal(uid, "restart") {}; watch(uid) }
    }

    private fun createPeer(uid: String, makeOffer: Boolean): PeerConnection? {
        closePc(uid)
        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            // after repeated failures, go through the relay server only (works on every network)
            if ((retries[uid] ?: 0) >= 2) iceTransportsType = PeerConnection.IceTransportsType.RELAY
        }
        val observer = PcObserver(uid)
        val pc = factory.createPeerConnection(config, observer) ?: return null
        observer.pc = pc
        pcs[uid] = pc
        peers[uid]?.conn?.value = "connecting"
        audioTrack?.let { pc.addTrack(it, listOf("s0")) }
        val vt = if (sharing.value) screenTrack else localVideo.value
        vt?.let { t -> pc.addTrack(t, listOf("s0"))?.let { s -> videoSenders[uid] = s; limitBitrate(s) } }
        if (makeOffer) {
            scope.launch {
                try {
                    val offer = pc.awaitCreate(true)
                    pc.awaitSetLocal(offer)
                    if (pcs[uid] !== pc) return@launch
                    signal(uid, "offer") { put("sdp", offer.description) }
                    markIceReady(uid)
                } catch (e: Exception) { Log.w("Call", "offer failed", e) }
            }
        }
        watch(uid)
        return pc
    }

    /** With 6 people every phone uploads 5 video streams, so keep each one light. */
    private fun limitBitrate(sender: RtpSender) {
        try {
            val p = sender.parameters
            val n = maxOf(1, peers.size)
            val kbps = when { n <= 1 -> 900; n <= 2 -> 600; n <= 3 -> 450; else -> 350 }
            p.encodings.forEach { it.maxBitrateBps = kbps * 1000 }
            sender.parameters = p
        } catch (_: Exception) {}
    }

    private fun handleOffer(from: String, sdp: String) {
        if (!peers.containsKey(from)) {
            peers[from] = PeerState(from, "?", false)
            retries[from] = 0
        }
        val queued = pendingIce.remove(from)
        val pc = createPeer(from, makeOffer = false) ?: return
        if (queued != null) pendingIce[from] = queued
        scope.launch {
            try {
                pc.awaitSetRemote(SessionDescription(SessionDescription.Type.OFFER, sdp))
                flushIce(from)
                val answer = pc.awaitCreate(false)
                pc.awaitSetLocal(answer)
                if (pcs[from] !== pc) return@launch
                signal(from, "answer") { put("sdp", answer.description) }
                markIceReady(from)
            } catch (e: Exception) { Log.w("Call", "answer failed", e) }
        }
    }

    private fun handleAnswer(from: String, sdp: String) {
        val pc = pcs[from] ?: return
        if (pc.signalingState() != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) return
        scope.launch {
            try {
                pc.awaitSetRemote(SessionDescription(SessionDescription.Type.ANSWER, sdp))
                flushIce(from)
            } catch (e: Exception) { Log.w("Call", "setRemote answer failed", e) }
        }
    }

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

    private fun closePc(uid: String) {
        videoSenders.remove(uid)
        iceReady.remove(uid)
        outIce.remove(uid)
        peers[uid]?.video?.value = null
        pcs.remove(uid)?.let { pc ->
            scope.launch {
                delay(400) // let the UI detach renderers first
                try { pc.dispose() } catch (_: Exception) {}
            }
        }
    }

    private fun closePeer(uid: String) {
        watchdogs.remove(uid)?.cancel()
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
                if (uid in iceReady) signal(uid, "ice") { put("candidate", json) }
                else outIce.getOrPut(uid) { mutableListOf() }.add(json)
            }
        }
        override fun onTrack(transceiver: RtpTransceiver) {
            val t = transceiver.receiver.track()
            if (t is VideoTrack) scope.launch { if (current()) peers[uid]?.video?.value = t }
        }
        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
            scope.launch {
                if (!current()) return@launch
                val p = peers[uid] ?: return@launch
                when (newState) {
                    PeerConnection.PeerConnectionState.CONNECTED -> {
                        p.conn.value = "connected"
                        retries[uid] = 0
                        watchdogs.remove(uid)?.cancel()
                        videoSenders.values.forEach { limitBitrate(it) }
                    }
                    PeerConnection.PeerConnectionState.FAILED -> onPeerFailed(uid)
                    PeerConnection.PeerConnectionState.DISCONNECTED -> {
                        p.conn.value = "connecting"
                        val mine = pc
                        delay(6000)
                        if (pcs[uid] === mine && mine?.connectionState() != PeerConnection.PeerConnectionState.CONNECTED) onPeerFailed(uid)
                    }
                    else -> {}
                }
            }
        }
        override fun onSignalingChange(state: PeerConnection.SignalingState) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
        override fun onAddStream(stream: MediaStream) {}
        override fun onRemoveStream(stream: MediaStream) {}
        override fun onDataChannel(dc: DataChannel) {}
        override fun onRenegotiationNeeded() {}
    }

    // ---------------- teardown ----------------
    fun leave() {
        heartbeatJob?.cancel()
        val inf = info
        if (ended.value == null) CoroutineScope(Dispatchers.IO).launch { try { Api.leave(inf) } catch (_: Exception) {} }
        if (current === this) current = null
        channel?.close(); channel = null
        watchdogs.values.forEach { it.cancel() }; watchdogs.clear()
        pcs.keys.toList().forEach { uid -> videoSenders.remove(uid); pcs.remove(uid)?.let { try { it.dispose() } catch (_: Exception) {} } }
        peers.clear()
        stopShare()
        try { if (capturing) camCapturer?.stopCapture() } catch (_: Exception) {}
        camCapturer?.dispose(); camCapturer = null
        localVideo.value?.dispose(); localVideo.value = null
        camSource?.dispose(); camSource = null
        camHelper?.dispose(); camHelper = null
        audioTrack?.dispose(); audioTrack = null
        audioSource?.dispose(); audioSource = null
        bgProcessor.release()
        if (::factory.isInitialized) factory.dispose()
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
