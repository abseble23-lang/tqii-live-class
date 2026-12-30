package com.tqii.liveclass

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager

/** One opened page above the tabs. */
data class Go(val kind: String, val id: String = "", val sub: String = "")

class MainActivity : ComponentActivity() {
    /** Place asked for by a notification: "class:<teacher>:<student>", "office:<person>", "group:<id>", "alerts", "meet:<call>", "join:<teacher>:<student>" (class alarm). */
    var open by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.Transparent.toArgb()),
            navigationBarStyle = SystemBarStyle.light(Mist.toArgb(), Mist.toArgb())
        )
        super.onCreate(savedInstanceState)
        readOpen(intent)
        setContent { AppTheme { Root() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readOpen(intent)
    }

    private fun readOpen(i: Intent?) {
        val t = i?.getStringExtra("chatTeacher"); val s = i?.getStringExtra("chatStudent")
        if (t != null && s != null) open = "class:$t:$s"
        i?.getStringExtra("open")?.let {
            // "join" starts a class, so only right after the button was pressed
            val old = i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0 || System.currentTimeMillis() - i.getLongExtra("pressed", 0) > 3 * 60_000
            if (!it.startsWith("join:") || !old) open = it
            i.removeExtra("open")
        }
    }

    /** Opens the call screen for an existing class call. */
    fun openCall(callId: String, teacherId: String, studentId: String, title: String, outgoing: Boolean) =
        startActivity(CallActivity.intent(this, callId, teacherId, studentId, title, outgoing))

    /** Opens a call with the main admin (or, for the main admin, with anyone). */
    fun openOffice(callId: String, title: String, camera: Boolean, outgoing: Boolean = true, meet: Boolean = false) =
        startActivity(CallActivity.intent(this, callId, null, null, title, outgoing, office = true, meet = meet, camera = camera))
}

/** Looks for a new version every time the app comes to the front (and every half hour while open), not only on a fresh start. */
@Composable
fun UpdateDialog() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<Updater.Update?>(null) }
    var hiddenAt by remember { mutableLongStateOf(0L) } // "Later" keeps the window away for an hour
    var progress by remember { mutableIntStateOf(-1) }
    var msg by remember { mutableStateOf("") }
    var waiting by remember { mutableStateOf(false) } // the person is in the phone's "allow installing" setting

    fun start(u: Updater.Update) {
        if (progress >= 0) return
        msg = ""
        if (!Updater.ensureInstallPermission(ctx)) { waiting = true; msg = L.t("allowInstall"); return }
        waiting = false
        progress = 0
        scope.launch {
            try { Updater.install(ctx, Updater.download(ctx, u) { progress = it }) } catch (e: Exception) { msg = L.t("updateFailed") }
            progress = -1
        }
    }

    WhileOpen(30 * 60_000L) {
        if (hiddenAt > 0 && android.os.SystemClock.elapsedRealtime() - hiddenAt > 60 * 60_000L) hiddenAt = 0
        val known = update
        // back from the setting with the permission given: go on without another press
        if (known != null && waiting && Updater.mayInstall(ctx)) { start(known); return@WhileOpen }
        if (progress >= 0) return@WhileOpen
        for (pause in listOf(5_000L, 20_000L, 60_000L, 0L)) {
            val f = Updater.check(ctx)
            if (f is Updater.Found.New) { if (progress < 0) update = f.update; break }
            if (f is Updater.Found.UpToDate) { update = null; break }
            delay(pause)
        }
    }
    LaunchedEffect(Updater.asked) {
        if (Updater.asked == 0) return@LaunchedEffect
        val text = when (val f = Updater.check(ctx)) {
            is Updater.Found.New -> { update = f.update; hiddenAt = 0; return@LaunchedEffect }
            Updater.Found.UpToDate -> tr("আপনার অ্যাপটি সর্বশেষ সংস্করণেই আছে", "You already have the latest version")
            Updater.Found.NoAnswer -> L.t("netError")
        }
        android.widget.Toast.makeText(ctx, text, android.widget.Toast.LENGTH_LONG).show()
    }

    val u = update ?: return
    if (hiddenAt > 0) return
    fun later() { hiddenAt = android.os.SystemClock.elapsedRealtime(); msg = ""; waiting = false }
    AlertDialog(
        onDismissRequest = { if (progress < 0) later() },
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        containerColor = Color.White,
        icon = { Logo(56.dp) },
        title = { Text(L.t("updateTitle"), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(L.t("updateMsg"), color = Muted)
                Text("${L.t("version")} ${num("1.0.${u.versionCode}")}", color = BlueDeep, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                if (progress >= 0) {
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(progress = { progress / 100f }, color = Blue, trackColor = BlueSoft, modifier = Modifier.fillMaxWidth())
                    Text(tr("ডাউনলোড হচ্ছে", "Downloading") + " ${num(progress)}%", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 4.dp))
                }
                if (msg.isNotEmpty()) Text(msg, color = LiveRed, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { MainButton(L.t("updateNow"), Modifier.width(150.dp), enabled = progress < 0) { start(u) } },
        dismissButton = { if (progress < 0) TextButton(onClick = { later() }) { Text(L.t("later"), color = Muted) } }
    )
}

/** "Version 1.0.31 · Check for update" at the foot of the settings. */
@Composable
fun VersionLine(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    Text("${L.t("version")} ${num("1.0." + Updater.currentVersion(ctx))} · " + tr("নতুন আপডেট দেখুন", "Check for update"), color = BlueDeep, fontSize = 13.sp,
        modifier = modifier.clickable { Updater.asked++ }.padding(vertical = 10.dp, horizontal = 6.dp))
}

@Composable
fun Root() {
    UpdateDialog()
    var loggedIn by remember { mutableStateOf(Api.loggedIn) }
    if (!loggedIn) { LoginScreen(admin = BuildConfig.IS_ADMIN) { loggedIn = true }; return }
    if (BuildConfig.IS_ADMIN) AdminRoot(onLogout = { loggedIn = false }) else LiveRoot(onLogout = { loggedIn = false })
}

@Composable
fun LangSwitch(dark: Boolean = false) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.clip(shape).background(if (dark) Color(0x26FFFFFF) else Color(0xFFE1E9FB))
            .border(1.dp, if (dark) Color(0x40FFFFFF) else Color(0xFFCBDAF8), shape).padding(3.dp)
    ) {
        listOf("bn" to "বাংলা", "en" to "EN").forEach { (k, label) ->
            val on = L.lang == k
            Box(
                Modifier.clip(RoundedCornerShape(9.dp)).clickable { L.set(k) }
                    .then(if (!on) Modifier else if (dark) Modifier.background(Color.White) else Modifier.background(BlueGradient))
                    .padding(horizontal = 9.dp, vertical = 6.dp), contentAlignment = Alignment.Center
            ) {
                Text(label, color = if (on) (if (dark) BlueDeep else Color.White) else if (dark) Color.White else Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = Head, maxLines = 1)
            }
        }
    }
}

// ---------------- Login ----------------
@Composable
fun LoginScreen(admin: Boolean, onDone: () -> Unit) {
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit() {
        if (busy || user.isBlank() || pass.isBlank()) return
        busy = true; err = ""
        scope.launch {
            try {
                Api.login(user, pass)
                val me = Api.loadMe()
                when {
                    me == null -> { Api.logout(); err = L.t("wrongLogin") }
                    !me.active -> { Api.logout(); err = L.t("disabled") }
                    admin && !me.isAdmin -> { Api.logout(); err = L.t("notAdmin") }
                    !admin && !me.isTeacher && !me.isStudent && !me.canJoinAny && Site.watchList().isEmpty() -> { Api.logout(); err = L.t("notLinked") }
                    else -> { Push.register(); onDone() }
                }
            } catch (e: ApiException) {
                err = L.t("wrongLogin")
            } catch (e: Exception) {
                err = L.t("netError")
            }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().background(Mist)) {
        Box(
            Modifier.fillMaxWidth().weight(0.9f).clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp))
                .background(HeaderGradient)
        ) {
            Watermark(0.09f)
            Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(14.dp)) { LangSwitch(dark = true) }
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Logo(116.dp)
                Spacer(Modifier.height(10.dp))
                Title(if (admin) "TQII Admin" else L.t("app"), size = 24.sp, color = Color.White)
                Text(if (admin) L.t("adminTagline") else L.t("tagline"), color = Sky, fontSize = 13.sp)
            }
        }
        Column(
            Modifier.fillMaxWidth().weight(1.2f).imePadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 22.dp)
        ) {
            Title(L.t("welcomeBack"), size = 23.sp)
            Text(L.t("loginHint"), fontSize = 13.sp, color = Muted)
            Spacer(Modifier.height(18.dp))
            OutlinedTextField(
                user, { user = it.trim() }, label = { Text(if (admin) L.t("loginIdAdmin") else L.t("loginId")) }, singleLine = true,
                leadingIcon = { Icon(if (admin) Icons.Rounded.Person else Icons.Rounded.Phone, null, tint = BlueDeep) },
                placeholder = { Text("01XXXXXXXXX") },
                keyboardOptions = KeyboardOptions(keyboardType = if (admin) KeyboardType.Email else KeyboardType.Phone, imeAction = ImeAction.Next),
                shape = RoundedCornerShape(14.dp), colors = fieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                pass, { pass = it }, label = { Text(L.t("password")) }, singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Lock, null, tint = BlueDeep) },
                trailingIcon = {
                    IconButton(onClick = { showPass = !showPass }) {
                        Icon(if (showPass) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, null, tint = Muted)
                    }
                },
                visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                shape = RoundedCornerShape(14.dp), colors = fieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            if (err.isNotEmpty()) Note(err, Tone.BAD, Modifier.padding(top = 12.dp))
            Spacer(Modifier.height(20.dp))
            MainButton(L.t("login"), Modifier.fillMaxWidth(), loading = busy) { submit() }
        }
    }
}

// ---------------- helpers ----------------
fun fmtTime(ms: Long): String {
    val loc = if (L.lang == "bn") Locale("bn", "BD") else Locale.ENGLISH
    val sameDay = SimpleDateFormat("yyyyMMdd", Locale.US).let { it.format(Date(ms)) == it.format(Date()) }
    return (if (sameDay) L.t("today") else SimpleDateFormat("d MMM", loc).format(Date(ms))) + ", " + clock(ms)
}

/** "রাত ৯:০৫" or "9:05 PM", in the phone's own time. */
fun clock(ms: Long): String = time12(SimpleDateFormat("HH:mm", Locale.US).format(Date(ms)))

private val DAY_KEYS = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
private val DAY_BN = mapOf("sun" to "রবি", "mon" to "সোম", "tue" to "মঙ্গল", "wed" to "বুধ", "thu" to "বৃহঃ", "fri" to "শুক্র", "sat" to "শনি")
private val DAY_EN = mapOf("sun" to "Sun", "mon" to "Mon", "tue" to "Tue", "wed" to "Wed", "thu" to "Thu", "fri" to "Fri", "sat" to "Sat")

fun daysLabel(days: List<String>): String =
    DAY_KEYS.filter { it in days }.joinToString(", ") { (if (L.lang == "bn") DAY_BN else DAY_EN)[it] ?: it }

/** Today's weekday key in Bangladesh time. */
fun todayKey(): String {
    val c = Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Dhaka"))
    return DAY_KEYS[c.get(Calendar.DAY_OF_WEEK) - 1]
}

private fun period(h: Int) = when {
    h < 4 -> "রাত"; h < 6 -> "ভোর"; h < 12 -> "সকাল"; h < 15 -> "দুপুর"; h < 18 -> "বিকাল"; h < 20 -> "সন্ধ্যা"; else -> "রাত"
}

/** "20:30" → "রাত ৮:৩০" / "8:30 PM", as on the website. */
fun time12(t: String?): String {
    val p = t?.split(":")?.mapNotNull { it.toIntOrNull() } ?: return ""
    if (p.size < 2) return t
    val h = if (p[0] % 12 == 0) 12 else p[0] % 12
    val clock = "%d:%02d".format(Locale.US, h, p[1])
    return if (L.lang == "bn") "${period(p[0])} ${num(clock)}" else "$clock ${if (p[0] < 12) "AM" else "PM"}"
}

/** Runs [onTick] when the app comes back to the front, and every [every] ms while it is in front. */
@Composable
fun WhileOpen(every: Long, onTick: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, ev -> if (ev == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(tick) { while (true) { if (App.foreground) onTick(); delay(every) } }
}

/** Live line of this person: ringing calls, new messages, posts and alerts, while the app is open. */
@Composable
fun Inbox(onCall: (type: String, record: JSONObject) -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val latest by rememberUpdatedState(onCall)
    DisposableEffect(Api.userId) {
        val ch = RtChannel("live-inbox:${Api.userId}", null, listOf(PgListen("live_calls")), object : RtChannel.Listener {
            override fun onChange(table: String, type: String, record: JSONObject) { Live.calls++; latest(type, record) }
            override fun onBroadcast(event: String, payload: JSONObject) {
                when (event) {
                    "office_call" -> Push.showIncoming(ctx, IncomingCall(payload.optString("call_id"), "", "", payload.optString("name"), "", "", office = true))
                    "class_ring" -> {
                        val t = payload.optString("teacher_name"); val s = payload.optString("student_name"); val by = payload.optString("waiting")
                        Push.showIncoming(ctx, IncomingCall(payload.optString("call_id"), payload.optString("teacher_id"), payload.optString("student_id"), if (by == "student") s else t, t, s, ring = payload.optString("ring"), waiting = by))
                    }
                    "office_call_end" -> { Push.cancelRing(ctx, payload.optString("call_id")); Live.office++ }
                    "office_message" -> Live.office++
                    "group_post" -> Live.group++
                    "class_alert" -> Live.alerts++
                    "meet_joined" -> Live.calls++
                }
            }
        })
        ch.connect()
        onDispose { ch.close() }
    }
}

/** Asks once for notifications and offers the lock-screen permission, both needed for calls to ring. */
@Composable
fun RingPermissions() {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        Push.register()
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

@Composable
fun FullScreenBanner() {
    val ctx = LocalContext.current
    if (Push.canFullScreen(ctx)) return
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Tone.WAIT.bg).clickable {
            if (Build.VERSION.SDK_INT >= 34) ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${ctx.packageName}")))
        }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.NotificationsActive, null, tint = Tone.WAIT.fg); Spacer(Modifier.width(10.dp))
        Text(L.t("allowFullScreen"), color = Ink, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(L.t("settingsBtn"), color = Tone.WAIT.fg, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

/** The tabs with their bottom bar, and pages that slide in above them. Each tab keeps its scroll place. */
@Composable
fun Shell(page: Go?, tab: String, items: List<NavItem>, center: Int, onTab: (String) -> Unit, onBack: () -> Unit,
          home: String, bar: Boolean = true, pageContent: @Composable (Go) -> Unit, tabContent: @Composable (String) -> Unit) {
    val keep = rememberSaveableStateHolder()
    BackHandler(enabled = page == null && tab != home) { onTab(home) }
    AnimatedContent(
        page, Modifier.fillMaxSize().background(Mist), label = "page",
        transitionSpec = {
            val dir = if (targetState != null) 1 else -1
            (fadeIn(tween(200)) + slideInHorizontally(tween(220)) { it / 8 * dir }) togetherWith fadeOut(tween(110))
        }
    ) { p ->
        if (p != null) {
            BackHandler(enabled = p == page, onBack = onBack)
            pageContent(p)
        } else Column(Modifier.fillMaxSize().background(Mist)) {
            Box(Modifier.weight(1f).fillMaxWidth()) { keep.SaveableStateProvider(tab) { tabContent(tab) } }
            if (bar && items.size > 1) BottomBar(items, tab, center, onTab)
        }
    }
}

/** A page: blue header and a scrolling list. */
@Composable
fun Page(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = { if (onBack != null) Logo(38.dp) },
         content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Mist).imePadding()) {
        BrandHeader(title, subtitle, onBack = onBack, actions = actions)
        LazyColumn(
            Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content
        )
    }
}

@Composable
fun StatusPill(status: String) = Pill(
    L.t(if (status == "active") "live" else status),
    when (status) { "live", "active", "ringing", "missed", "declined" -> Tone.BAD; else -> Tone.INFO }
)

@Composable
fun Line2(icon: ImageVector, text: String, color: Color = Muted, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Blue, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(5.dp))
        Text(text, color = color, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
