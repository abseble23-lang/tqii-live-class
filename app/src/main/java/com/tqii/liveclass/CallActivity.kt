package com.tqii.liveclass

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

class CallActivity : ComponentActivity() {
    companion object {
        fun intent(ctx: Context, callId: String, teacherId: String?, studentId: String?, title: String, outgoing: Boolean,
                   office: Boolean = false, meet: Boolean = false, camera: Boolean = true): Intent =
            Intent(ctx, CallActivity::class.java).putExtra("callId", callId).putExtra("teacherId", teacherId).putExtra("studentId", studentId)
                .putExtra("title", title).putExtra("outgoing", outgoing).putExtra("office", office).putExtra("meet", meet).putExtra("camera", camera)
    }

    private var manager: CallManager? = null
    private var showUi by mutableStateOf(true)

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.CAMERA] == true && res[Manifest.permission.RECORD_AUDIO] == true) begin()
        else { Toast.makeText(this, L.t("permsNeeded"), Toast.LENGTH_LONG).show(); finish() }
    }

    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) manager?.startShare(data)
    }

    private val galleryLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) manager?.toggleRecord() else Toast.makeText(this, tr("ভিডিও রাখার অনুমতি না দিলে রেকর্ড করা যাবে না", "Recording needs permission to save the video"), Toast.LENGTH_LONG).show()
    }
    /** Up to Android 9 the gallery needs a permission. */
    private fun record() {
        val m = manager ?: return
        if (Build.VERSION.SDK_INT < 29 && m.recSince.value == 0L && ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            galleryLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        else m.toggleRecord()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val existing = CallManager.current
        if (existing != null) {
            // returning to an ongoing call (e.g. from the notification)
            manager = existing
            showContent()
            return
        }
        val callId = intent.getStringExtra("callId")
        if (callId == null) { finish(); return }

        val needed = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) needed += Manifest.permission.POST_NOTIFICATIONS
        val missing = needed.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) begin() else permLauncher.launch(missing.toTypedArray())
    }

    private fun begin() {
        val callId = intent.getStringExtra("callId") ?: return finish()
        val office = intent.getBooleanExtra("office", false)
        val teacherId = intent.getStringExtra("teacherId") ?: if (office) "" else return finish()
        val studentId = intent.getStringExtra("studentId") ?: if (office) "" else return finish()
        val title = intent.getStringExtra("title") ?: ""
        Push.cancelRing(this, callId)
        CallService.start(this, title)
        manager = CallManager(applicationContext, callId, teacherId, studentId, office, intent.getBooleanExtra("meet", false), intent.getBooleanExtra("camera", true)).also {
            it.callerIsMe = intent.getBooleanExtra("outgoing", false)
            it.start()
        }
        showContent()
    }

    private fun showContent() {
        val m = manager ?: return
        val title = intent.getStringExtra("title") ?: ""
        setContent {
            AppTheme {
                if (showUi) CallScreen(
                    m, title,
                    onShare = {
                        if (m.sharing.value && m.book.value == null) m.stopShare()
                        else {
                            val mpm = getSystemService(MediaProjectionManager::class.java)
                            projectionLauncher.launch(mpm.createScreenCaptureIntent())
                        }
                    },
                    onLeave = { leave() },
                    onRecord = { record() }
                ) else Box(Modifier.fillMaxSize().background(Navy))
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
fun VideoView(track: VideoTrack?, egl: EglBase, mirror: Boolean, fit: Boolean, modifier: Modifier = Modifier, overlay: Boolean = false, onSize: ((Int, Int) -> Unit)? = null) {
    AndroidView(
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                init(egl.eglBaseContext, if (onSize == null) null else object : RendererCommon.RendererEvents {
                    override fun onFirstFrameRendered() {}
                    override fun onFrameResolutionChanged(w: Int, h: Int, turn: Int) { post { if (turn % 180 == 0) onSize(w, h) else onSize(h, w) } }
                })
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
    val sharing: Boolean, val local: Boolean, val teacher: Boolean, val conn: String
)

@Composable
fun Avatar(name: String, size: Int) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(BlueGradient), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase(), color = Color.White, fontSize = (size * 0.42f).sp, fontWeight = FontWeight.Bold, fontFamily = Head)
    }
}

@Composable
fun TileView(t: Tile, m: CallManager, modifier: Modifier, overlay: Boolean = false, compact: Boolean = false, named: Boolean = true) {
    Box(modifier.clip(RoundedCornerShape(if (compact) 12.dp else 16.dp)).background(Navy2)) {
        val connected = t.local || t.conn == "connected"
        val showVideo = t.track != null && (t.camOn || t.sharing) && connected
        if (showVideo) {
            VideoView(t.track, m.egl, mirror = t.local && !t.sharing && m.frontCamera.value, fit = t.sharing,
                modifier = Modifier.fillMaxSize(), overlay = overlay)
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Avatar(t.name, if (compact) 40 else 76)
                if (!connected && !compact) {
                    Spacer(Modifier.height(12.dp))
                    if (t.conn == "failed") {
                        Text(L.t("connFailed"), color = Color(0xFFFCA5A5), fontSize = 13.sp)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(14.dp), color = Sky, strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(L.t("connecting"), color = Color(0xCCFFFFFF), fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        if (named) Row(
            Modifier.align(Alignment.BottomStart).padding(if (compact) 5.dp else 8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x99000000))
                .padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!t.micOn) { Icon(Icons.Rounded.MicOff, null, tint = Color(0xFFFCA5A5), modifier = Modifier.size(13.dp)); Spacer(Modifier.width(3.dp)) }
            if (t.teacher) { Icon(Icons.Rounded.School, null, tint = Sky, modifier = Modifier.size(13.dp)); Spacer(Modifier.width(3.dp)) }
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

// ---------------- call screen ----------------
/** A page with the faces above it; on a wide screen the faces stand beside it. */
@Composable
private fun BookRoom(faces: List<Tile>, m: CallManager, page: @Composable (Modifier) -> Unit) {
    val c = LocalConfiguration.current
    if (c.screenWidthDp > c.screenHeightDp) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        page(Modifier.weight(1f).fillMaxHeight())
        Column(Modifier.width(150.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            faces.forEach { TileView(it, m, Modifier.weight(1f).fillMaxWidth(), compact = true) }
        }
    } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.height(96.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            faces.forEach { TileView(it, m, Modifier.weight(1f).fillMaxHeight(), compact = true) }
        }
        page(Modifier.weight(1f).fillMaxWidth())
    }
}

@Composable
fun CallScreen(m: CallManager, title: String, onShare: () -> Unit, onLeave: () -> Unit, onRecord: () -> Unit = { m.toggleRecord() }) {
    var chatOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
    var shelf by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current

    BackHandler {
        when {
            chatOpen -> { chatOpen = false; m.chatOpen = false }
            shelf -> shelf = false
            moreOpen -> moreOpen = false
            else -> confirmEnd = true
        }
    }

    if (m.ended.value) {
        LaunchedEffect(Unit) { delay(2500); onLeave() }
        Box(Modifier.fillMaxSize().background(Navy), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.CheckCircle, null, tint = Sky, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(12.dp))
                Text(
                    when (m.callStatus.value) {
                        "missed" -> L.t("noAnswer"); "declined" -> L.t("declined"); "cancelled" -> L.t("cancelled")
                        "full" -> L.t("callFull")
                        else -> if (m.meet) tr("মিটিং শেষ, সব মুছে গেছে", "Meeting ended, everything is deleted") else if (m.office) tr("কল শেষ", "Call ended") else L.t("classEnded")
                    }, color = Color.White, fontSize = 20.sp
                )
            }
        }
        return
    }

    val local = Tile("me", m.myName, m.localVideo.value, m.camOn.value, m.micOn.value, m.sharing.value, true, m.isTeacher, "connected")
    val remotes = m.peers.values.sortedByDescending { it.role.value == "teacher" }.map {
        Tile(it.uid, it.name.value, it.video.value, it.cam.value, it.mic.value, it.sharing.value, false, it.role.value == "teacher", it.conn.value)
    }
    val sharer = remotes.firstOrNull { it.sharing }
    val elapsed = ElapsedTimer()

    Column(Modifier.fillMaxSize().background(DeepGradient).systemBarsPadding()) {
        // header
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Logo(40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (m.connected.value) LiveRed else Color.Gray))
                    Spacer(Modifier.width(6.dp))
                    // whoever records it: everyone in the class sees that
                    if (m.recSince.value != 0L || m.peers.values.any { it.rec.value }) {
                        Text(tr("রেকর্ড হচ্ছে", "Recording"), color = Color(0xFFFFE0DC), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            modifier = Modifier.clip(CircleShape).background(Color(0x47E5383B)).border(1.dp, Color(0xFFFF7A70), CircleShape).padding(horizontal = 9.dp, vertical = 1.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(elapsed, color = Color(0xCCFFFFFF), fontSize = 12.sp, maxLines = 1)
                    } else Text(
                        when {
                            !m.connected.value -> L.t("connecting")
                            // with a book open the line below tells who is missing
                            remotes.isEmpty() && m.awaited != null && (m.book.value != null || m.sharing.value) -> elapsed
                            remotes.isEmpty() -> "$elapsed · " + when (m.awaited) { "teacher" -> tr("উস্তাদের জন্য অপেক্ষা", "Waiting for the teacher"); "student" -> tr("ছাত্রের জন্য অপেক্ষা", "Waiting for the student"); else -> L.t("waitingOthers") }
                            else -> "$elapsed · ${remotes.size + 1} ${L.t("joined")}"
                        },
                        color = Color(0x99FFFFFF), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            val open = m.book.value != null
            if (!m.meet) Row(
                Modifier.height(42.dp).clip(CircleShape).background(if (open) SolidColor(Color(0x29FFFFFF)) else ToneBlue).clickable { if (open) m.stopShare() else { m.bookFailed.value = false; shelf = true } }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(if (open) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.MenuBook, null, tint = Color.White, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
                Text(if (open) tr("বই বন্ধ", "Close book") else tr("বই", "Book"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }

        // the other one is missing while a book is open or the office looks in: a slim line, so nothing is covered
        if (!m.awaitedHere && (remotes.isNotEmpty() || m.book.value != null || m.sharing.value)) RingLine(m, title)

        // stage
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp)) {
            val mine = m.book.value
            when {
                mine != null -> {
                    LaunchedEffect(mine, mine.page) { m.bookTurned() }
                    BookRoom(remotes + local.copy(sharing = false), m) { BookStage(mine, it, m.bookFrom.intValue) }
                }
                sharer != null && m.peers[sharer.key]?.book?.value != null -> {
                    val face = m.peers[sharer.key]?.face?.value?.takeIf { sharer.camOn }
                    BookRoom(listOf(sharer.copy(key = sharer.key + "-face", track = face, sharing = false)) + remotes.filter { it !== sharer } + local, m) { place ->
                        val at = m.peers[sharer.key]?.book?.value
                        var pen by remember(sharer.key) { mutableStateOf(false) }
                        var pic by remember(sharer.key) { mutableStateOf(1018 to 1440) }
                        // one shared view: whoever enlarges or moves it, both screens look at the same part of the page
                        var shared by remember(sharer.key) { mutableStateOf(PageView()) }
                        var mineAt by remember(sharer.key) { mutableLongStateOf(0L) }
                        LaunchedEffect(at?.vs, at?.vb, at?.view) {
                            val v = at?.view
                            if (v != null && at.vb != m.myId && at.vs >= mineAt) shared = v
                        }
                        fun mine(v: PageView) { shared = v; mineAt = System.currentTimeMillis(); m.view(sharer.key, v, mineAt) }
                        Column(place.clip(RoundedCornerShape(16.dp)).background(Color.White)) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            // clipToBounds: older Android cuts the video's hole through everything around it otherwise
                            if (sharer.track != null && sharer.conn == "connected") {
                                BoxWithConstraints(Modifier.aspectRatio(0.707f).clipToBounds()
                                    .pointerInput(sharer.key, pen) { if (!pen) detectTransformGestures { centroid, pan, zoom, _ ->
                                        val w = size.width.toFloat(); val h = size.height.toFloat()
                                        var v = shared
                                        if (zoom != 1f) v = Zoom.at(v, v.k * zoom, v.cx + (centroid.x / w - 0.5f) / v.k, v.cy + (centroid.y / h - 0.5f) / v.k, w, h, pic.first.toFloat(), pic.second.toFloat())
                                        if (pan.x != 0f || pan.y != 0f) { val sc = Zoom.scale(v.k, w, h, pic.first.toFloat(), pic.second.toFloat())
                                            v = Zoom.hold(v.copy(cx = v.cx - pan.x / (pic.first * sc), cy = v.cy - pan.y / (pic.second * sc)), w, h, pic.first.toFloat(), pic.second.toFloat()) }
                                        mine(v)
                                    } }
                                    .pointerInput(sharer.key, pen) { if (!pen) detectTapGestures(onDoubleTap = { mine(shared.copy(k = if (shared.k > 1.05f) 1f else 2f, cx = if (shared.k > 1.05f) 0.5f else shared.cx, cy = if (shared.k > 1.05f) 0.5f else shared.cy)) }) }) {
                                    val wPx = with(LocalDensity.current) { maxWidth.toPx() }; val hPx = with(LocalDensity.current) { maxHeight.toPx() }
                                    VideoView(sharer.track, m.egl, mirror = false, fit = true,
                                        modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = shared.k, scaleY = shared.k,
                                            translationX = (0.5f - shared.cx) * wPx * shared.k, translationY = (0.5f - shared.cy) * hPx * shared.k),
                                        onSize = { w, h -> pic = w to h })
                                    if (at?.draw == true && pen) DrawOver("${at.key}:${at.page}", m.myId, pic, Modifier.fillMaxSize(), shared) { m.mark(sharer.key, it) }
                                }
                            }
                            else CircularProgressIndicator(color = Blue)
                            var said by remember(sharer.key) { mutableStateOf(true) }
                            LaunchedEffect(sharer.key) { delay(5000); said = false }
                            if (said) Text(tr("${sharer.name} বই দেখাচ্ছেন", "${sharer.name} is showing a book"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.align(Alignment.TopCenter).padding(10.dp).clip(CircleShape).background(BlueDeep).padding(horizontal = 14.dp, vertical = 6.dp))
                        }
                        if (at?.draw == true && sharer.conn == "connected") DrawTools(pen, { pen = !pen }, { m.mark(sharer.key, Marks.wipe()) }, shared.k) { mine(shared.copy(k = it)) }
                        }
                    }
                }
                sharer != null -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TileView(sharer, m, Modifier.weight(1f).fillMaxWidth())
                    Row(Modifier.height(104.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val face = m.peers[sharer.key]?.face?.value?.takeIf { sharer.camOn }?.let { listOf(sharer.copy(key = sharer.key + "-face", track = it, sharing = false)) } ?: emptyList()
                        (face + local + remotes.filter { it !== sharer }).forEach { TileView(it, m, Modifier.weight(1f).fillMaxHeight(), compact = true) }
                    }
                }
                remotes.isEmpty() -> Box(Modifier.fillMaxSize()) {
                    TileView(local, m, Modifier.fillMaxSize(), named = m.awaited == null) // the card lies where the name would be
                    if (m.awaited != null) RingCard(m, title, Modifier.align(Alignment.BottomCenter))
                    else if (m.callStatus.value == "ringing") {
                        if (m.callerIsMe) RingbackTone()
                        Column(
                            Modifier.align(Alignment.Center).clip(RoundedCornerShape(20.dp)).background(Color(0xAA000000)).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Avatar(title, 72)
                            Spacer(Modifier.height(10.dp))
                            Text(title, color = Mist, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text(L.t("ringing"), color = Sky, fontSize = 14.sp)
                        }
                    }
                }
                remotes.size == 1 -> Box(Modifier.fillMaxSize()) {
                    // one-to-one: other person full screen, yourself in a floating window
                    TileView(remotes[0], m, Modifier.fillMaxSize())
                    TileView(local, m, Modifier.align(Alignment.TopEnd).padding(10.dp).size(108.dp, 150.dp)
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
            if (m.sharing.value && mine == null) {
                Row(
                    Modifier.align(Alignment.TopCenter).padding(top = 8.dp).clip(RoundedCornerShape(10.dp))
                        .background(Blue).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.ScreenShare, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(L.t("sharingScreen"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (moreOpen) Box(Modifier.fillMaxSize().clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { moreOpen = false })
            // "more": it lies over the pictures, they stay as they are
            if (moreOpen) {
                Column(
                    Modifier.align(Alignment.BottomCenter).widthIn(max = 460.dp).fillMaxWidth().padding(6.dp).clip(RoundedCornerShape(20.dp))
                        .background(Navy2).border(1.dp, Color(0x33A0BEFF), RoundedCornerShape(20.dp)).clickable(enabled = false) {}.verticalScroll(rememberScrollState()).padding(12.dp)
                ) {
                    if (!m.office) {
                        MenuRow(Icons.AutoMirrored.Rounded.Chat, L.t("chat"), "", { moreOpen = false; chatOpen = true; m.chatOpen = true; m.unread.value = 0 }) {
                            if (m.unread.value > 0) Box(Modifier.defaultMinSize(minWidth = 24.dp).height(24.dp).clip(CircleShape).background(Color(0xFFFFB020)), contentAlignment = Alignment.Center) {
                                Text(if (m.unread.value > 9) "9+" else "${m.unread.value}", color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    MenuRow(Icons.Rounded.WbSunny, tr("ছবির আলো", "Soft light"), tr("কম আলোতেও চেহারা সুন্দর দেখাবে", "Your face looks good even in low light"), { m.toggleLight() }) {
                        Switch(m.light.value, { m.toggleLight() }, colors = SwitchDefaults.colors(checkedTrackColor = Blue, checkedThumbColor = Color.White, uncheckedTrackColor = Navy2))
                    }
                    Spacer(Modifier.height(8.dp))
                    if (m.canClean.value) {
                        MenuRow(Icons.Rounded.GraphicEq, tr("আশেপাশের শব্দ কমান", "Reduce background noise"), tr("ফ্যান ও গাড়ির মতো একটানা শব্দ কম যাবে", "Less fan and traffic noise"), { m.toggleNoise() }) {
                            Switch(m.noiseOff.value, { m.toggleNoise() }, colors = SwitchDefaults.colors(checkedTrackColor = Blue, checkedThumbColor = Color.White, uncheckedTrackColor = Navy2))
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillAction(Icons.Rounded.Cameraswitch, L.t("flip")) { m.flipCamera() }
                        PillAction(if (m.speakerOn.value) Icons.Rounded.VolumeUp else Icons.Rounded.Hearing,
                            L.t("speaker"), on = m.speakerOn.value) { m.toggleSpeaker() }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(L.t("background"), color = Color(0xCCFFFFFF), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        LangSwitch(dark = true)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BG_OPTIONS.forEach { opt ->
                            val sel = m.bg.value.key == opt.key
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { m.setBackground(opt) }) {
                                Box(
                                    Modifier.size(68.dp, 50.dp).clip(RoundedCornerShape(10.dp))
                                        .border(2.dp, if (sel) Sky else Color(0x22FFFFFF), RoundedCornerShape(10.dp))
                                        .background(Navy3),
                                    contentAlignment = Alignment.Center
                                ) {
                                    when (opt.resId) {
                                        null -> Icon(Icons.Rounded.Block, null, tint = Color.White)
                                        0 -> Icon(Icons.Rounded.BlurOn, null, tint = Color.White)
                                        else -> Image(painterResource(opt.resId), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    }
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(L.t(opt.key), color = if (sel) Sky else Color.White, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // the buttons: what every class needs stands in the row, the rest behind the three dots
        val q = minOf(50f, (LocalConfiguration.current.screenWidthDp - 40) / 8.2f).dp
        val screenOn = m.sharing.value && m.book.value == null
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 10.dp).widthIn(max = 520.dp).fillMaxWidth().align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(32.dp)).background(Color(0xBD091640)).border(1.dp, Color(0x33A0BEFF), RoundedCornerShape(32.dp)).padding(start = 8.dp, end = 8.dp, top = 11.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top
        ) {
            CtrlButton(q, L.t("mic"), if (m.micOn.value) Glass else Color.White, { m.toggleMic() }) { Icon(if (m.micOn.value) Icons.Rounded.Mic else Icons.Rounded.MicOff, null, tint = if (m.micOn.value) Color.White else Color(0xFFC02418), modifier = Modifier.size(q * .48f)) }
            CtrlButton(q, L.t("camera"), if (m.camOn.value) Glass else Color.White, { m.toggleCam() }) { Icon(if (m.camOn.value) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff, null, tint = if (m.camOn.value) Color.White else Color(0xFFC02418), modifier = Modifier.size(q * .48f)) }
            CtrlButton(q, if (screenOn) tr("থামান", "Stop") else tr("স্ক্রিন", "Screen"), if (screenOn) Blue else Glass, { onShare() }) { Icon(if (screenOn) Icons.Rounded.StopScreenShare else Icons.Rounded.ScreenShare, if (screenOn) L.t("stopShare") else L.t("share"), tint = Color.White, modifier = Modifier.size(q * .48f)) }
            val since = m.recSince.value
            CtrlButton(q, if (m.recSaving.value) tr("সেভ হচ্ছে", "Saving") else if (since != 0L) recClock(since) else tr("রেকর্ড", "Record"), if (since != 0L) Color(0xFFE5383B) else Glass, { if (!m.recSaving.value) onRecord() }, if (since != 0L) Color(0xFFFFC0B7) else Color(0xFFE8EFFF)) {
                if (since != 0L) Box(Modifier.size(q * .34f).clip(RoundedCornerShape(4.dp)).background(Color.White))
                else Box(Modifier.size(q * .66f).clip(CircleShape).background(Color.White).padding(2.dp).clip(CircleShape).background(Color(0xFF22407F)).padding(2.5.dp).clip(CircleShape).background(Color(0xFFF04438)))
            }
            Box {
                CtrlButton(q, L.t("more"), if (moreOpen) Blue else Glass, { moreOpen = !moreOpen }) { Icon(Icons.Rounded.MoreVert, null, tint = Color.White, modifier = Modifier.size(q * .52f)) }
                if (m.unread.value > 0 && !moreOpen) Box(Modifier.align(Alignment.TopEnd).size(14.dp).clip(CircleShape).background(Color(0xFF14275C)).padding(2.dp).clip(CircleShape).background(Color(0xFFFFB020)))
            }
            CtrlButton(q, m.endLabel(), LiveRed, { confirmEnd = true }, wide = 1.36f) { Icon(Icons.Rounded.CallEnd, null, tint = Color.White, modifier = Modifier.size(q * .58f)) }
        }
    }

    if (shelf) {
        val theirs = sharer?.let { m.peers[it.key]?.book?.value }
        BookShelf(if (m.meet || m.office) "" else m.callId, theirs ?: remember { Books.last(ctx, m.bookPlace) }, theirs != null, m.bookBusy.value, m.bookFailed.value,
            onOpen = { b, p -> scope.launch { if (m.openBook(b, p)) shelf = false } }, onClose = { shelf = false })
    }

    // chat overlay
    if (chatOpen) {
        Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable { chatOpen = false; m.chatOpen = false }) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.65f)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(Navy2)
                    .clickable(enabled = false) {}.imePadding()
            ) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(L.t("chat"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = { chatOpen = false; m.chatOpen = false }) { Icon(Icons.Rounded.Close, L.t("close"), tint = Color.White) }
                }
                ChatPanel(m.messages, m.names, dark = true, modifier = Modifier.weight(1f)) { m.sendChat(it) }
            }
        }
    }

    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            containerColor = Color.White,
            title = { Text(m.endLabel(), fontFamily = Head) },
            text = { if (m.canEndAll) Text(if (m.meet) tr("মিটিং শেষ হলে লিংক, নম্বর আর পাসওয়ার্ড সব মুছে যাবে।", "Ending the meeting deletes the link, number and password.") else L.t("endForAll")) },
            confirmButton = {
                TextButton(onClick = { confirmEnd = false; if (m.canEndAll) m.endForAll() else onLeave() }) {
                    Text(m.endLabel(), color = LiveRed)
                }
            },
            dismissButton = {
                Row {
                    if (m.canEndAll) TextButton(onClick = { confirmEnd = false; onLeave() }) { Text(L.t("leave")) }
                    TextButton(onClick = { confirmEnd = false }) { Text(L.t("no")) }
                }
            }
        )
    }
}

private fun CallManager.endLabel() = when {
    meet && canEndAll -> tr("মিটিং শেষ", "End meeting")
    office && !meet -> tr("কল শেষ", "End call")
    canEndAll -> L.t("endClass")
    else -> L.t("leave")
}

@Composable
fun PillAction(icon: ImageVector, label: String, on: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(20.dp)).background(if (on) Blue else Navy3).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = Color.White, fontSize = 13.sp)
    }
}

private val Glass = Color(0x24FFFFFF)

@Composable
fun CtrlButton(size: Dp, label: String, back: Color, onClick: () -> Unit, text: Color = Color(0xFFE8EFFF), wide: Float = 1f, face: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(size * (wide + .16f)).clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onClick)) {
        Box(Modifier.size(width = size * wide, height = size).clip(CircleShape).background(back), contentAlignment = Alignment.Center) { face() }
        Spacer(Modifier.height(4.dp))
        Text(label, color = text, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** How long the recording has run. */
@Composable
private fun recClock(since: Long): String {
    var now by remember(since) { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(since) { while (true) { now = android.os.SystemClock.elapsedRealtime(); delay(500) } }
    val n = ((now - since) / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(n / 60, n % 60)
}

@Composable
private fun MenuRow(icon: ImageVector, title: String, sub: String, onClick: () -> Unit, end: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Navy3).clickable(onClick = onClick).heightIn(min = 50.dp).padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            if (sub.isNotEmpty()) Text(sub, color = Color(0xB8FFFFFF), fontSize = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        end()
    }
}

/** Seconds since the other phone rang last, counted on screen; null while that is not known. */
@Composable
private fun rungAgo(m: CallManager): Int? {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    // whoever answers a call is alone for a moment too, until the other one is seen
    var alone by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(if (m.callerIsMe) 1200 else 4000); alone = true }
    LaunchedEffect(m.rungAt.value) { while (true) { now = SystemClock.elapsedRealtime(); delay(500) } }
    return if (m.rungAt.value == 0L || !alone) null else ((now - m.rungAt.value) / 1000).toInt().coerceAtLeast(0)
}

private fun missing(m: CallManager, name: String) = when {
    m.awaited == "teacher" -> if (m.wasHere.value) tr("উস্তাদ এখন ক্লাসে নেই", "The teacher is not in class now") else tr("উস্তাদ এখনো ঢোকেননি", "The teacher has not joined yet")
    m.wasHere.value -> tr("$name এখন ক্লাসে নেই", "$name is not in class now")
    else -> tr("$name এখনো ঢোকেনি", "$name has not joined yet")
}
private fun ringing(m: CallManager, name: String) = if (m.awaited == "teacher") tr("উস্তাদের ফোনে রিং হচ্ছে…", "The teacher's phone is ringing…") else tr("$name-এর ফোনে রিং হচ্ছে…", "$name's phone is ringing…")
private fun lastRing(m: CallManager, ago: Int) = when {
    m.ringFailed.value -> tr("রিং দেওয়া গেল না, ইন্টারনেট দেখে আবার চাপুন", "Could not ring, check the internet and try again")
    m.ringCut.value -> tr("কলটি কেটে দেওয়া হয়েছে", "The call was declined")
    ago < 60 -> tr("শেষ রিং দেওয়া হয়েছে ${num(ago)} সেকেন্ড আগে", "Last ring $ago seconds ago")
    else -> tr("শেষ রিং দেওয়া হয়েছে ${num(ago / 60)} মিনিট আগে", "Last ring ${ago / 60} min ago")
}
private fun ringWord(m: CallManager) = if (m.awaited == "teacher") tr("উস্তাদকে রিং দিন", "Ring the teacher") else tr("আবার রিং দিন", "Ring again")
private fun waitWord(left: Int) = tr("${num(left)} সেকেন্ড পর আবার", "Again in $left s")

/** I am alone in the class: who is missing, and the button that lets the other phone ring again. */
@Composable
fun RingCard(m: CallManager, name: String, modifier: Modifier) {
    val ago = rungAgo(m) ?: return
    val left = CallManager.RING_PAUSE - ago
    val rings = left > 0 && !m.ringCut.value
    if (rings && m.callerIsMe) RingbackTone()
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.padding(12.dp).widthIn(max = 420.dp).fillMaxWidth().clip(shape).background(Color(0xF0121F4C)).border(1.dp, Color(0x2BFFFFFF), shape).padding(horizontal = 18.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(if (rings) 92.dp else 66.dp), contentAlignment = Alignment.Center) {
            if (rings) {
                Box(Modifier.size(92.dp).border(1.5.dp, Color(0x668FB6FF), CircleShape)); Box(Modifier.size(78.dp).border(2.dp, Color(0xFF8FB6FF), CircleShape))
            }
            Avatar(name, if (rings) 64 else 66)
        }
        Spacer(Modifier.height(9.dp))
        Text(if (rings) ringing(m, name) else missing(m, name), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = Head, lineHeight = 27.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(if (rings && !m.ringFailed.value) tr("ঢুকলেই ক্লাস শুরু হয়ে যাবে", "The class starts as soon as they join") else lastRing(m, ago), color = Sky, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(13.dp))
        RingButton(m, left, Modifier.fillMaxWidth())
    }
}

@Composable
private fun RingButton(m: CallManager, left: Int, modifier: Modifier) {
    if (left > 0) Box(modifier.heightIn(min = 46.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF263B82)).padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(waitWord(left), color = Color(0xFFCFDCFB), fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = Head, maxLines = 1, overflow = TextOverflow.Ellipsis)
    } else MainButton(ringWord(m), modifier, loading = m.ringBusy.value, icon = Icons.Rounded.NotificationsActive) { m.ringAgain() }
}

/** The same in one line above the stage. */
@Composable
fun RingLine(m: CallManager, name: String) {
    val ago = rungAgo(m) ?: return
    val left = CallManager.RING_PAUSE - ago
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.padding(start = 10.dp, end = 10.dp, bottom = 8.dp).fillMaxWidth().clip(shape).background(Color(0x1FFFFFFF)).border(1.dp, Color(0x2BFFFFFF), shape).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(when { m.ringFailed.value || m.ringCut.value -> lastRing(m, ago); left > 0 -> tr("ফোনে রিং হচ্ছে…", "The phone is ringing…"); else -> missing(m, name) },
            color = Color.White, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        RingButton(m, left, Modifier)
    }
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
