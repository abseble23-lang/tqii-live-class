package com.alapon.meet

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CallActivity : ComponentActivity() {
    companion object {
        /** set by the join screen right before opening this activity */
        var pending: Triple<JoinInfo, Boolean, CallLink?>? = null

        fun open(ctx: Context, info: JoinInfo, video: Boolean, link: CallLink? = null) {
            pending = Triple(info, video, link)
            ctx.startActivity(Intent(ctx, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private var manager: CallManager? = null
    private var showUi by mutableStateOf(true)
    private var camAllowed = false

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.RECORD_AUDIO] == true) begin()
        else { Toast.makeText(this, L.t("permsNeeded"), Toast.LENGTH_LONG).show(); finish() }
    }

    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) manager?.startShare(data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val existing = CallManager.current
        if (existing != null) { manager = existing; showContent(); return }
        if (pending == null) { finish(); return }

        val needed = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) needed += Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT >= 31) needed += Manifest.permission.BLUETOOTH_CONNECT
        val missing = needed.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) begin() else permLauncher.launch(missing.toTypedArray())
    }

    private fun begin() {
        val (info, video, link) = pending ?: return finish()
        pending = null
        camAllowed = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        CallService.start(this, info.title.ifBlank { L.t("app") })
        manager = CallManager(applicationContext, info, video && camAllowed, link).also { it.start() }
        showContent()
    }

    private fun showContent() {
        val m = manager ?: return
        camAllowed = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        setContent {
            AppTheme {
                if (showUi) CallScreen(
                    m, camAllowed,
                    onShare = {
                        if (m.sharing.value) m.stopShare()
                        else {
                            val mpm = getSystemService(MediaProjectionManager::class.java)
                            projectionLauncher.launch(mpm.createScreenCaptureIntent())
                        }
                    },
                    onLeave = { leave() }
                ) else Box(Modifier.fillMaxSize().background(Night))
            }
        }
    }

    private var leaving = false
    private fun leave() {
        if (leaving) return
        leaving = true
        showUi = false // detach video renderers first
        window.decorView.postDelayed({
            manager?.leave()
            manager = null
            CallService.stop(this)
            finish()
        }, 250)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing && !leaving) {
            manager?.leave()
            CallService.stop(this)
        }
    }
}

// ---------------- video tile ----------------
@Composable
fun VideoView(track: VideoTrack?, egl: EglBase, mirror: Boolean, fit: Boolean, modifier: Modifier = Modifier, overlay: Boolean = false) {
    AndroidView(
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                init(egl.eglBaseContext, null)
                setEnableHardwareScaler(true)
                if (overlay) setZOrderMediaOverlay(true)
            }
        },
        update = { r ->
            r.setMirror(mirror)
            r.setScalingType(if (fit) RendererCommon.ScalingType.SCALE_ASPECT_FIT else RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            val old = r.tag as? VideoTrack
            if (old !== track) {
                try { old?.removeSink(r) } catch (_: Exception) {}
                try { track?.addSink(r) } catch (_: Exception) {}
                r.tag = track
                if (track == null) r.clearImage()
            }
        },
        onRelease = { r ->
            try { (r.tag as? VideoTrack)?.removeSink(r) } catch (_: Exception) {}
            r.tag = null
            r.release()
        },
        modifier = modifier
    )
}

data class Tile(
    val key: String, val name: String, val track: VideoTrack?, val camOn: Boolean, val micOn: Boolean,
    val sharing: Boolean, val local: Boolean, val host: Boolean, val hand: Boolean, val conn: String
)

@Composable
fun Avatar(name: String, size: Int) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(AccentGradient), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase(), color = Night, fontSize = (size * 0.42f).sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun TileView(t: Tile, m: CallManager, modifier: Modifier, overlay: Boolean = false, compact: Boolean = false) {
    Box(modifier.clip(RoundedCornerShape(if (compact) 12.dp else 16.dp)).background(Night2)) {
        val connected = t.local || t.conn == "connected"
        val showVideo = t.track != null && (t.camOn || t.sharing) && connected
        if (showVideo) {
            VideoView(t.track, m.egl, mirror = t.local && !t.sharing && m.frontCamera.value, fit = t.sharing,
                modifier = Modifier.fillMaxSize(), overlay = overlay)
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Avatar(t.name, if (compact) 40 else 68)
                if (!connected && !compact) {
                    Spacer(Modifier.height(10.dp))
                    if (t.conn == "failed") Text(L.t("connFailed"), color = Color(0xFFFCA5A5), fontSize = 12.sp)
                    else Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(13.dp), color = AccentLight, strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(L.t("connecting"), color = Color(0xCCFFFFFF), fontSize = 12.sp)
                    }
                }
            }
        }
        if (t.hand) {
            Box(Modifier.align(Alignment.TopEnd).padding(8.dp).clip(CircleShape).background(Amber).padding(6.dp)) {
                Icon(Icons.Filled.PanTool, L.t("handRaised"), tint = Night, modifier = Modifier.size(16.dp))
            }
        }
        Row(
            Modifier.align(Alignment.BottomStart).padding(if (compact) 5.dp else 8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x99000000))
                .padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!t.micOn) { Icon(Icons.Filled.MicOff, null, tint = Color(0xFFFCA5A5), modifier = Modifier.size(13.dp)); Spacer(Modifier.width(3.dp)) }
            if (t.host) { Icon(Icons.Filled.Star, null, tint = AccentLight, modifier = Modifier.size(13.dp)); Spacer(Modifier.width(3.dp)) }
            Text(if (t.local) L.t("you") else t.name, color = Color.White, fontSize = if (compact) 10.sp else 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ElapsedTimer(): String {
    var secs by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); secs++ } }
    val h = secs / 3600; val mm = (secs % 3600) / 60; val ss = secs % 60
    return if (h > 0) "%d:%02d:%02d".format(h, mm, ss) else "%02d:%02d".format(mm, ss)
}

fun formatCode(c: String) = if (c.length == 9) "${c.substring(0, 3)} ${c.substring(3, 6)} ${c.substring(6)}" else c

// ---------------- call screen ----------------
@Composable
fun CallScreen(m: CallManager, camAllowed: Boolean, onShare: () -> Unit, onLeave: () -> Unit) {
    var chatOpen by remember { mutableStateOf(false) }
    var peopleOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var infoOpen by remember { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
    val ctx = LocalContext.current

    BackHandler {
        when {
            chatOpen -> { chatOpen = false; m.chatOpen = false }
            peopleOpen -> peopleOpen = false
            moreOpen -> moreOpen = false
            infoOpen -> infoOpen = false
            else -> confirmEnd = true
        }
    }

    val reason = m.ended.value
    if (reason != null) {
        LaunchedEffect(Unit) { delay(2500); onLeave() }
        Box(Modifier.fillMaxSize().background(Night), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(if (reason == "removed") Icons.Filled.Block else Icons.Filled.CheckCircle, null, tint = AccentLight, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(12.dp))
                Text(L.t(reason), color = Color.White, fontSize = 20.sp)
            }
        }
        return
    }

    val local = Tile("me", m.myName, m.localVideo.value, m.camOn.value, m.micOn.value, m.sharing.value, true, m.isHost, m.handUp.value, "connected")
    val remotes = m.peers.values.sortedByDescending { it.host.value }.map {
        Tile(it.uid, it.name.value, it.video.value, it.cam.value, it.mic.value, it.sharing.value, false, it.host.value, it.hand.value, it.conn.value)
    }
    val sharer = remotes.firstOrNull { it.sharing }
    val elapsed = ElapsedTimer()

    Column(Modifier.fillMaxSize().background(Night).systemBarsPadding()) {
        // header
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Logo(36.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).clickable { infoOpen = true }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.info.title.ifBlank { formatCode(m.info.code) }, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (m.locked.value) { Spacer(Modifier.width(6.dp)); Icon(Icons.Filled.Lock, L.t("lockedLabel"), tint = Amber, modifier = Modifier.size(15.dp)) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (m.connected.value) Accent else Color.Gray))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when {
                            !m.connected.value -> L.t("connecting")
                            remotes.isEmpty() -> "$elapsed · ${L.t("waitingOthers")}"
                            else -> "$elapsed · ${remotes.size + 1} ${L.t("joined")}"
                        },
                        color = Color(0x99FFFFFF), fontSize = 12.sp
                    )
                }
            }
            IconButton(onClick = { infoOpen = true }) { Icon(Icons.Filled.Info, L.t("meetingInfo"), tint = Color.White) }
            Box {
                IconButton(onClick = { peopleOpen = true }) { Icon(Icons.Filled.Groups, L.t("people"), tint = Color.White) }
                Text("${remotes.size + 1}", color = Night, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 4.dp).clip(CircleShape).background(AccentLight).padding(horizontal = 5.dp))
            }
        }

        // stage
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp)) {
            when {
                sharer != null -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TileView(sharer, m, Modifier.weight(1f).fillMaxWidth())
                    Row(Modifier.height(96.dp).fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (listOf(local) + remotes.filter { it !== sharer }).forEach { TileView(it, m, Modifier.width(84.dp).fillMaxHeight(), compact = true) }
                    }
                }
                remotes.isEmpty() && m.link != null -> Box(Modifier.fillMaxSize()) {
                    TileView(local, m, Modifier.fillMaxSize())
                    if (m.link?.outgoing == true) RingbackTone()
                    val names = m.ringingNames.toList().ifEmpty { m.link?.names ?: emptyList() }
                    Column(
                        Modifier.align(Alignment.Center).clip(RoundedCornerShape(22.dp)).background(Color(0xB3000000)).padding(26.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Avatar(names.firstOrNull() ?: "?", 84)
                        Spacer(Modifier.height(12.dp))
                        Text(names.joinToString(", "), color = Ivory, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        Text(if (m.link?.outgoing == true) (if (m.callStatus.value == "ringing") L.t("ringing") else L.t("calling")) else L.t("connecting"),
                            color = AccentLight, fontSize = 15.sp)
                    }
                }
                remotes.isEmpty() -> Box(Modifier.fillMaxSize()) {
                    TileView(local, m, Modifier.fillMaxSize())
                    Column(
                        Modifier.align(Alignment.Center).clip(RoundedCornerShape(20.dp)).background(Color(0xAA000000)).padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(L.t("waitingOthers"), color = AccentLight, fontSize = 14.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(formatCode(m.info.code), color = Ivory, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text("${L.t("password")}: ${m.info.password}", color = Color(0xCCFFFFFF), fontSize = 14.sp)
                        Spacer(Modifier.height(10.dp))
                        TextButton(onClick = { shareInvite(ctx, m.info.code, m.info.password, m.info.title) }) {
                            Icon(Icons.Filled.Share, null, tint = AccentLight); Spacer(Modifier.width(6.dp))
                            Text(L.t("share"), color = AccentLight)
                        }
                    }
                }
                remotes.size == 1 -> Box(Modifier.fillMaxSize()) {
                    TileView(remotes[0], m, Modifier.fillMaxSize())
                    TileView(local, m, Modifier.align(Alignment.TopEnd).padding(10.dp).size(104.dp, 146.dp)
                        .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(12.dp)), overlay = true, compact = true)
                }
                else -> {
                    val all = remotes + local
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        all.chunked(2).forEach { row ->
                            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { TileView(it, m, Modifier.weight(1f).fillMaxHeight()) }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            if (m.sharing.value) {
                Row(
                    Modifier.align(Alignment.TopCenter).padding(top = 8.dp).clip(RoundedCornerShape(10.dp))
                        .background(Accent).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.ScreenShare, null, tint = Night, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(L.t("sharingScreen"), color = Night, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            m.notice.value?.let { n ->
                Text(n, color = Ivory, fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(12.dp)).background(Color(0xE6122A2D)).padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }

        // "more" panel
        if (moreOpen) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp))
                    .background(Night2).padding(12.dp)
            ) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (camAllowed) PillAction(Icons.Filled.Cameraswitch, L.t("flip")) { m.flipCamera() }
                    PillAction(if (m.speakerOn.value) Icons.Filled.VolumeUp else Icons.Filled.Hearing, L.t("speaker"), on = m.speakerOn.value) { m.toggleSpeaker() }
                    PillAction(Icons.Filled.PanTool, if (m.handUp.value) L.t("lowerHand") else L.t("raiseHand"), on = m.handUp.value) { m.toggleHand() }
                    if (m.isHost) PillAction(if (m.locked.value) Icons.Filled.LockOpen else Icons.Filled.Lock,
                        if (m.locked.value) L.t("unlockMeeting") else L.t("lockMeeting"), on = m.locked.value) { m.setLock(!m.locked.value) }
                }
                if (camAllowed) {
                    Spacer(Modifier.height(12.dp))
                    Text(L.t("background"), color = Color(0xCCFFFFFF), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BG_OPTIONS.forEach { opt ->
                            val sel = m.bg.value.key == opt.key
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { m.setBackground(opt) }) {
                                Box(
                                    Modifier.size(64.dp, 48.dp).clip(RoundedCornerShape(10.dp))
                                        .border(2.dp, if (sel) AccentLight else Color(0x22FFFFFF), RoundedCornerShape(10.dp))
                                        .background(Night3),
                                    contentAlignment = Alignment.Center
                                ) {
                                    when (opt.resId) {
                                        null -> Icon(Icons.Filled.Block, null, tint = Color.White)
                                        0 -> Icon(Icons.Filled.BlurOn, null, tint = Color.White)
                                        else -> Image(painterResource(opt.resId), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    }
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(L.t(opt.key), color = if (sel) AccentLight else Color.White, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // control bar
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Top
        ) {
            CtrlButton(if (m.micOn.value) Icons.Filled.Mic else Icons.Filled.MicOff, L.t("mic"), active = m.micOn.value) { m.toggleMic() }
            CtrlButton(if (m.camOn.value) Icons.Filled.Videocam else Icons.Filled.VideocamOff, L.t("camera"), active = m.camOn.value, enabled = camAllowed) { m.toggleCam() }
            CtrlButton(if (m.sharing.value) Icons.Filled.StopScreenShare else Icons.Filled.ScreenShare,
                if (m.sharing.value) L.t("stopShare") else L.t("shareScreen"), active = true, highlight = m.sharing.value) { onShare() }
            CtrlButton(Icons.AutoMirrored.Filled.Chat, L.t("chat"), active = true, badge = m.unread.value) {
                chatOpen = true; m.chatOpen = true; m.unread.value = 0
            }
            CtrlButton(Icons.Filled.MoreHoriz, L.t("more"), active = true, highlight = moreOpen) { moreOpen = !moreOpen }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(58.dp)) {
                Box(
                    Modifier.size(width = 56.dp, height = 46.dp).clip(RoundedCornerShape(23.dp)).background(LiveRed).clickable { confirmEnd = true },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Filled.CallEnd, L.t("leave"), tint = Color.White) }
                Spacer(Modifier.height(4.dp))
                Text(L.t("leave"), color = Color(0xCCFFFFFF), fontSize = 10.sp, maxLines = 1)
            }
        }
    }

    // chat sheet
    if (chatOpen) {
        BottomSheetBox(onDismiss = { chatOpen = false; m.chatOpen = false }, title = L.t("chat")) {
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? -> uri?.let { m.sendFile(it) } }
            ChatPanel(m, Modifier.weight(1f), onAttach = { picker.launch("*/*") })
        }
    }

    // people sheet
    if (peopleOpen) {
        var removeTarget by remember { mutableStateOf<PeerState?>(null) }
        var picking by remember { mutableStateOf(false) }
        BottomSheetBox(onDismiss = { peopleOpen = false }, title = "${L.t("people")} (${remotes.size + 1}/${Config.MAX_PEOPLE})") {
            if (Prefs.hostToken != null && remotes.size + 1 + m.ringingNames.size < Config.MAX_PEOPLE) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(Night3)
                    .clickable { picking = true }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PersonAdd, null, tint = AccentLight); Spacer(Modifier.width(10.dp))
                    Text(L.t("addToCall"), color = Ivory, fontWeight = FontWeight.SemiBold)
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                item { PersonRow(m.myName + " (${L.t("you")})", m.isHost, m.micOn.value, m.handUp.value) {} }
                items(m.ringingNames.toList()) { n ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(n, 40); Spacer(Modifier.width(12.dp))
                        Text(n, color = Color(0xAAFFFFFF), fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Text(L.t("ringing"), color = AccentLight, fontSize = 12.sp)
                    }
                }
                items(m.peers.values.toList(), key = { it.uid }) { p ->
                    PersonRow(p.name.value, p.host.value, p.mic.value, p.hand.value) {
                        if (m.isHost && !p.host.value) {
                            if (p.mic.value) IconButton(onClick = { m.askMute(p.uid) }) { Icon(Icons.Filled.MicOff, L.t("askMute"), tint = AccentLight) }
                            IconButton(onClick = { removeTarget = p }) { Icon(Icons.Filled.PersonRemove, L.t("remove"), tint = Color(0xFFFCA5A5)) }
                        }
                    }
                }
            }
        }
        if (picking) {
            val busy = remotes.size + 1 + m.ringingNames.size
            MemberPicker(maxPick = Config.MAX_PEOPLE - busy, exclude = m.peers.values.map { it.name.value }.toSet(),
                onDismiss = { picking = false }) { ids -> picking = false; m.invite(ids) }
        }
        removeTarget?.let { p ->
            AlertDialog(
                onDismissRequest = { removeTarget = null },
                title = { Text(p.name.value) },
                text = { Text(L.t("removeQ")) },
                confirmButton = { TextButton(onClick = { m.kick(p.uid); removeTarget = null }) { Text(L.t("remove"), color = LiveRed) } },
                dismissButton = { TextButton(onClick = { removeTarget = null }) { Text(L.t("cancel")) } }
            )
        }
    }

    // meeting info
    if (infoOpen) {
        AlertDialog(
            onDismissRequest = { infoOpen = false },
            title = { Text(m.info.title.ifBlank { L.t("meetingInfo") }) },
            text = {
                Column {
                    InfoLine(L.t("meetingNo"), formatCode(m.info.code))
                    InfoLine(L.t("password"), m.info.password)
                    InfoLine(L.t("host"), m.info.hostName)
                    if (m.locked.value) Text(L.t("lockedNow"), color = Color(0xFFB7791F), fontSize = 13.sp)
                }
            },
            confirmButton = { TextButton(onClick = { shareInvite(ctx, m.info.code, m.info.password, m.info.title); infoOpen = false }) { Text(L.t("share")) } },
            dismissButton = { TextButton(onClick = { infoOpen = false }) { Text(L.t("close")) } }
        )
    }

    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            title = { Text(L.t("leaveQ")) },
            text = { if (m.isHost) Text(L.t("endForAll")) },
            confirmButton = {
                Row {
                    if (m.isHost) TextButton(onClick = { confirmEnd = false; m.endForAll() }) { Text(L.t("endMeeting"), color = LiveRed) }
                    TextButton(onClick = { confirmEnd = false; onLeave() }) { Text(L.t("leave"), color = if (m.isHost) AccentDeep else LiveRed) }
                }
            },
            dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text(L.t("cancel")) } }
        )
    }
}

@Composable
fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, color = Muted, fontSize = 14.sp, modifier = Modifier.width(120.dp))
        Text(value, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun PersonRow(name: String, host: Boolean, mic: Boolean, hand: Boolean, actions: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(name, 40)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (host) Text(L.t("host"), color = AccentLight, fontSize = 12.sp)
        }
        if (hand) Icon(Icons.Filled.PanTool, null, tint = Amber, modifier = Modifier.size(18.dp).padding(end = 2.dp))
        Icon(if (mic) Icons.Filled.Mic else Icons.Filled.MicOff, null, tint = if (mic) Color(0x99FFFFFF) else Color(0xFFFCA5A5), modifier = Modifier.size(20.dp))
        actions()
    }
}

@Composable
fun BottomSheetBox(onDismiss: () -> Unit, title: String, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(onClick = onDismiss)) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.68f)
                .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)).background(Night2)
                .clickable(enabled = false) {}.navigationBarsPadding().imePadding()
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, L.t("close"), tint = Color.White) }
            }
            content()
        }
    }
}

@Composable
fun ChatPanel(m: CallManager, modifier: Modifier, onAttach: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val msgs = m.messages
    LaunchedEffect(msgs.size) { if (msgs.isNotEmpty()) listState.animateScrollToItem(msgs.size - 1) }
    Column(modifier) {
        if (msgs.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text(L.t("noMessages"), color = Color(0x99FFFFFF)) }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(msgs, key = { it.id }) { msg ->
                    val mine = msg.pid == m.myId
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                        if (!mine) Text(msg.name, fontSize = 12.sp, color = AccentLight, fontWeight = FontWeight.SemiBold)
                        val shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = if (mine) 16.dp else 4.dp, bottomEnd = if (mine) 4.dp else 16.dp)
                        Column(Modifier.widthIn(max = 290.dp).clip(shape).background(if (mine) AccentDeep else Night3).padding(horizontal = 10.dp, vertical = 8.dp)) {
                            if (msg.fileUrl != null) FileBubble(msg)
                            if (msg.body.isNotBlank()) Text(msg.body, color = Ivory, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 2.dp))
                        }
                        Text(SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date(msg.at)), fontSize = 10.sp, color = Color(0x88FFFFFF))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(Night2).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(46.dp).clip(CircleShape).background(Night3).clickable(enabled = !m.uploading.value, onClick = onAttach),
                contentAlignment = Alignment.Center
            ) {
                if (m.uploading.value) CircularProgressIndicator(Modifier.size(20.dp), color = Accent, strokeWidth = 2.dp)
                else Icon(Icons.Filled.AttachFile, L.t("attach"), tint = AccentLight)
            }
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                text, { text = it }, placeholder = { Text(if (m.uploading.value) L.t("uploading") else L.t("typeMessage")) },
                modifier = Modifier.weight(1f), maxLines = 4,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Ivory, unfocusedTextColor = Ivory, focusedBorderColor = Accent, unfocusedBorderColor = Night3, cursorColor = Accent
                ),
                shape = RoundedCornerShape(22.dp)
            )
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(AccentGradient)
                    .clickable { if (text.isNotBlank()) { m.sendChat(text); text = "" } },
                contentAlignment = Alignment.Center
            ) { Icon(Icons.AutoMirrored.Filled.Send, null, tint = Night) }
        }
    }
}

@Composable
fun FileBubble(msg: Msg) {
    val ctx = LocalContext.current
    val isImage = msg.fileType?.startsWith("image/") == true
    fun open() {
        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(msg.fileUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
    if (isImage) {
        AsyncImage(model = msg.fileUrl, contentDescription = msg.fileName, contentScale = ContentScale.Crop,
            modifier = Modifier.padding(bottom = 4.dp).size(220.dp, 180.dp).clip(RoundedCornerShape(12.dp)).background(Night2).clickable { open() })
    } else {
        Row(
            Modifier.padding(bottom = 4.dp).widthIn(min = 200.dp).clip(RoundedCornerShape(12.dp))
                .background(Color(0x22FFFFFF)).clickable { open() }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val icon = when {
                msg.fileType?.contains("pdf") == true -> Icons.Filled.PictureAsPdf
                msg.fileType?.startsWith("audio/") == true -> Icons.Filled.Audiotrack
                msg.fileType?.startsWith("video/") == true -> Icons.Filled.Movie
                else -> Icons.Filled.Description
            }
            Icon(icon, null, tint = AccentLight, modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(msg.fileName ?: "file", color = Ivory, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(sizeLabel(msg.fileSize), color = Color(0x99FFFFFF), fontSize = 11.sp)
            }
            Icon(Icons.Filled.Download, null, tint = AccentLight)
        }
    }
}

fun sizeLabel(b: Long): String = when {
    b >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", b / 1048576.0)
    b >= 1024 -> "${b / 1024} KB"
    else -> "$b B"
}

@Composable
fun PillAction(icon: ImageVector, label: String, on: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(20.dp)).background(if (on) Accent else Night3).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = if (on) Night else Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = if (on) Night else Color.White, fontSize = 13.sp)
    }
}

@Composable
fun CtrlButton(icon: ImageVector, label: String, active: Boolean, highlight: Boolean = false, badge: Int = 0, enabled: Boolean = true, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(54.dp)) {
        Box {
            Box(
                Modifier.size(46.dp).clip(CircleShape)
                    .background(if (!enabled) Night2 else if (highlight) Accent else if (active) Night3 else Ivory)
                    .clickable(enabled = enabled, onClick = onClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, label, tint = if (!enabled) Color(0x55FFFFFF) else if (highlight) Night else if (active) Color.White else Ink, modifier = Modifier.size(22.dp))
            }
            if (badge > 0) {
                Box(Modifier.align(Alignment.TopEnd).size(18.dp).clip(CircleShape).background(LiveRed), contentAlignment = Alignment.Center) {
                    Text(if (badge > 9) "9+" else "$badge", color = Color.White, fontSize = 10.sp)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(label, color = Color(0xCCFFFFFF), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Opens the share sheet with the meeting number, password and the app download link. */
fun shareInvite(ctx: Context, code: String, password: String, title: String) {
    val text = buildString {
        append("📞 ${L.t("inviteText")}")
        if (title.isNotBlank()) append(": $title")
        append("\n\n${L.t("meetingNo")}: ${formatCode(code)}\n${L.t("password")}: $password\n\n")
        append(L.t("inviteHow"))
        append("\n${L.t("noApp")} ${Config.DOWNLOAD_URL}")
    }
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), L.t("share"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}


/** Plays the "ringing" tone for the caller while waiting for an answer. */
@Composable
fun RingbackTone() {
    DisposableEffect(Unit) {
        val tg = try { android.media.ToneGenerator(android.media.AudioManager.STREAM_VOICE_CALL, 70) } catch (_: Exception) { null }
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val r = object : Runnable {
            override fun run() { try { tg?.startTone(android.media.ToneGenerator.TONE_SUP_RINGTONE, 1500) } catch (_: Exception) {}; handler.postDelayed(this, 4000) }
        }
        handler.post(r)
        onDispose { handler.removeCallbacks(r); try { tg?.release() } catch (_: Exception) {} }
    }
}

/** Pick members (checkboxes). Used for group calls and for adding people to a running call. */
@Composable
fun MemberPicker(maxPick: Int, exclude: Set<String> = emptySet(), onDismiss: () -> Unit, onPick: (List<String>) -> Unit) {
    var list by remember { mutableStateOf<List<Member>?>(null) }
    val picked = remember { mutableStateListOf<String>() }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { list = try { Api.members().filter { it.name !in exclude } } catch (_: Exception) { emptyList() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L.t("selectMembers")) },
        text = {
            Column(Modifier.heightIn(max = 420.dp)) {
                OutlinedTextField(query, { query = it }, placeholder = { Text(L.t("searchMembers")) }, singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null) }, modifier = Modifier.fillMaxWidth(), colors = fieldColors())
                Spacer(Modifier.height(8.dp))
                val l = list
                if (l == null) CircularProgressIndicator(color = AccentDeep)
                else LazyColumn {
                    items(l.filter { query.isBlank() || it.name.contains(query, true) || it.login.contains(query) }, key = { it.id }) { mem ->
                        val sel = mem.id in picked
                        Row(Modifier.fillMaxWidth().clickable {
                            if (sel) picked.remove(mem.id) else if (picked.size < maxPick) picked.add(mem.id)
                        }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(sel, null)
                            InitialAvatar(mem.name, 34.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(mem.name, color = Ink, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = picked.isNotEmpty(), onClick = { onPick(picked.toList()) }) { Text(L.t("addPeople"), fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L.t("cancel")) } }
    )
}
