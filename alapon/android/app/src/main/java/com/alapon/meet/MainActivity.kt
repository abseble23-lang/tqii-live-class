package com.alapon.meet

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AppTheme { Root() } }
    }

    override fun onResume() {
        super.onResume()
        StandbyService.start(this) // allowed now: the app is in the foreground
        // a meeting is still running in the background: go back to it
        if (CallManager.current != null) startActivity(Intent(this, CallActivity::class.java))
    }
}

private enum class Screen { Home, Login, Member, Hosts, Settings }

fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()

fun errText(e: Exception): String = if (e is ApiError) L.t(e.code) else L.t("error")

@Composable
private fun Root() {
    var screen by remember { mutableStateOf(Screen.Home) }
    var host by remember { mutableStateOf<Host?>(Api.me) }
    var update by remember { mutableStateOf<Updater.Update?>(null) }
    val ctx = LocalContext.current

    LaunchedEffect(Unit) {
        try { host = Api.loadMe() } catch (_: Exception) {}
        update = Updater.check(ctx)
    }

    // a logged-in member starts on the members / calls / meetings home
    LaunchedEffect(host) { if (host != null && screen == Screen.Home) screen = Screen.Member }

    BackHandler(enabled = screen == Screen.Login || screen == Screen.Hosts || screen == Screen.Settings) {
        screen = when (screen) { Screen.Hosts, Screen.Settings -> Screen.Member; else -> Screen.Home }
    }

    Column(Modifier.fillMaxSize().background(Ivory)) {
        when (screen) {
            Screen.Home -> HomeScreen(host, onHost = { screen = if (host != null) Screen.Member else Screen.Login })
            Screen.Login -> LoginScreen(onBack = { screen = Screen.Home }) { host = it; Push.register(); screen = Screen.Member }
            Screen.Member -> host?.let { MemberHome(it, onHosts = { screen = Screen.Hosts }, onSettings = { screen = Screen.Settings }) }
            Screen.Hosts -> HostsScreen(host!!, onBack = { screen = Screen.Member })
            Screen.Settings -> SettingsScreen(onBack = { screen = Screen.Member }) { host = null; screen = Screen.Home }
        }
    }

    update?.let { u -> UpdateDialog(u) { update = null } }
}

@Composable
fun LangSwitch() {
    Row(Modifier.clip(RoundedCornerShape(50)).background(Color(0x22FFFFFF)).padding(3.dp)) {
        listOf("bn" to "বাং", "en" to "EN").forEach { (k, label) ->
            val sel = L.lang == k
            Text(label, color = if (sel) Night else Ivory, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) AccentLight else Color.Transparent)
                    .clickable { L.set(k) }.padding(horizontal = 10.dp, vertical = 5.dp))
        }
    }
}

// ---------------- home: join a meeting ----------------
@Composable
private fun HomeScreen(host: Host?, onHost: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf(Prefs.lastCode) }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(Prefs.myName.ifBlank { host?.name ?: "" }) }
    var busy by remember { mutableStateOf<Boolean?>(null) } // null idle, true video, false audio
    var error by remember { mutableStateOf<String?>(null) }

    fun join(video: Boolean) {
        val digits = code.filter { it.isDigit() }
        if (digits.length < 9 || password.isBlank()) { error = L.t("bad_code"); return }
        if (name.isBlank()) { error = L.t("name"); return }
        busy = video; error = null
        scope.launch {
            try {
                val info = Api.join(digits, password.trim(), name.trim())
                Prefs.myName = name.trim(); Prefs.lastCode = digits
                CallActivity.open(ctx, info, video)
                password = ""
            } catch (e: Exception) { error = errText(e) }
            busy = null
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // hero
        Box(Modifier.fillMaxWidth().background(NightGradient).statusBarsPadding()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Logo(48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(L.t("app"), color = Ivory, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text(L.t("tagline"), color = AccentLight, fontSize = 13.sp)
                    }
                    LangSwitch()
                }
                Spacer(Modifier.height(26.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Feature(Icons.Filled.Videocam, L.t("camera"))
                    Feature(Icons.Filled.Call, L.t("audioOnly"))
                    Feature(Icons.Filled.Forum, L.t("chat"))
                    Feature(Icons.Filled.ScreenShare, L.t("shareScreen"))
                }
                Spacer(Modifier.height(30.dp))
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).background(AccentGradient))
        }

        Column(Modifier.padding(16.dp).offset(y = (-6).dp)) {
            AppCard {
                Text(L.t("joinMeeting"), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Ink)
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    code, { v -> code = v.filter { it.isDigit() }.take(9) }, label = { Text(L.t("meetingNo")) },
                    leadingIcon = { Icon(Icons.Filled.Tag, null) },
                    visualTransformation = CodeTransformation, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), colors = fieldColors(), shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(10.dp))
                PasswordField(password, { password = it }, L.t("password"))
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    name, { name = it.take(40) }, label = { Text(L.t("yourName")) }, leadingIcon = { Icon(Icons.Filled.Person, null) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors(), shape = RoundedCornerShape(14.dp)
                )
                error?.let { Spacer(Modifier.height(10.dp)); Text(it, color = LiveRed, fontSize = 14.sp) }
                Spacer(Modifier.height(16.dp))
                PrimaryButton(L.t("joinVideo"), Modifier.fillMaxWidth(), loading = busy == true, enabled = busy == null, icon = Icons.Filled.Videocam) { join(true) }
                Spacer(Modifier.height(10.dp))
                SecondaryButton(L.t("joinAudio"), Modifier.fillMaxWidth(), loading = busy == false, enabled = busy == null, icon = Icons.Filled.Call) { join(false) }
            }
            Spacer(Modifier.height(14.dp))
            AppCard(Modifier.clickable(onClick = onHost)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(AccentSoft), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.AdminPanelSettings, null, tint = AccentDeep)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (host != null) L.t("hostArea") else L.t("hostLogin"), fontWeight = FontWeight.Bold, color = Ink, fontSize = 16.sp)
                        Text(host?.name ?: L.t("hostsHint"), color = Muted, fontSize = 13.sp, maxLines = 2)
                    }
                    Icon(Icons.Filled.ChevronRight, null, tint = Muted)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Feature(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(72.dp)) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Color(0x1FFFFFFF)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = AccentLight)
        }
        Spacer(Modifier.height(5.dp))
        Text(label, color = Color(0xCCFFFFFF), fontSize = 11.sp, maxLines = 1)
    }
}

/** Shows a 9 digit meeting number as "123 456 789" while typing. */
private object CodeTransformation : VisualTransformation {
    override fun filter(text: androidx.compose.ui.text.AnnotatedString): androidx.compose.ui.text.input.TransformedText {
        val raw = text.text
        val out = buildString { raw.forEachIndexed { i, c -> if (i == 3 || i == 6) append(' '); append(c) } }
        val map = object : androidx.compose.ui.text.input.OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset + (if (offset > 6) 2 else if (offset > 3) 1 else 0)
            override fun transformedToOriginal(offset: Int) = (offset - (if (offset > 8) 2 else if (offset > 4) 1 else 0)).coerceIn(0, raw.length)
        }
        return androidx.compose.ui.text.input.TransformedText(androidx.compose.ui.text.AnnotatedString(out), map)
    }
}

@Composable
fun PasswordField(value: String, onChange: (String) -> Unit, label: String) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange, label = { Text(label) }, leadingIcon = { Icon(Icons.Filled.Lock, null) },
        trailingIcon = { IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, null) } },
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors(), shape = RoundedCornerShape(14.dp)
    )
}

// ---------------- host login ----------------
@Composable
private fun LoginScreen(onBack: () -> Unit, onDone: (Host) -> Unit) {
    val scope = rememberCoroutineScope()
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    BrandHeader(L.t("hostLogin"), L.t("app"), onBack = onBack)
    Column(Modifier.padding(16.dp)) {
        AppCard {
            OutlinedTextField(login, { login = it }, label = { Text(L.t("loginId")) }, leadingIcon = { Icon(Icons.Filled.Person, null) },
                singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors(), shape = RoundedCornerShape(14.dp))
            Spacer(Modifier.height(10.dp))
            PasswordField(password, { password = it }, L.t("password"))
            error?.let { Spacer(Modifier.height(10.dp)); Text(it, color = LiveRed) }
            Spacer(Modifier.height(16.dp))
            PrimaryButton(L.t("login"), Modifier.fillMaxWidth(), loading = busy, enabled = login.isNotBlank() && password.isNotBlank()) {
                busy = true; error = null
                scope.launch {
                    try { onDone(Api.login(login, password)) } catch (e: Exception) { error = errText(e) }
                    busy = false
                }
            }
        }
    }
}

// ---------------- host panel: meetings ----------------
@Composable
private fun MeetingsTab(host: Host) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Meeting>?>(null) }
    var editing by remember { mutableStateOf<Meeting?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Meeting?>(null) }
    var starting by remember { mutableStateOf<String?>(null) }

    suspend fun reload() { try { list = Api.meetings() } catch (e: Exception) { toast(ctx, errText(e)) } }
    LaunchedEffect(Unit) { while (true) { reload(); kotlinx.coroutines.delay(15_000) } }

    fun start(m: Meeting, video: Boolean) {
        starting = m.id
        scope.launch {
            try {
                val info = Api.join(m.code, "", host.name)
                CallActivity.open(ctx, info, video)
            } catch (e: Exception) { toast(ctx, errText(e)) }
            starting = null
        }
    }

    var joining by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            val l = list
            when {
                l == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = AccentDeep) }
                else -> LazyColumn(contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        AppCard(Modifier.clickable { joining = true }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(42.dp).clip(CircleShape).background(AccentSoft), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Tag, null, tint = AccentDeep) }
                                Spacer(Modifier.width(12.dp))
                                Text(L.t("joinWithCode"), fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
                                Icon(Icons.Filled.ChevronRight, null, tint = Muted)
                            }
                        }
                    }
                    item { Text(if (host.isAdmin) L.t("allMeetings") else L.t("myMeetings"), fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink) }
                    if (l.isEmpty()) item { Text(L.t("noMeetings"), color = Muted, modifier = Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center) }
                    items(l, key = { it.id }) { m ->
                        MeetingCard(m, showHost = host.isAdmin, starting = starting == m.id,
                            onStart = { start(m, it) },
                            onShare = { shareInvite(ctx, m.code, m.password, m.title) },
                            onEdit = { editing = m },
                            onLock = { scope.launch { try { Api.updateMeeting(m.id, locked = !m.locked); reload() } catch (e: Exception) { toast(ctx, errText(e)) } } },
                            onEndOrOpen = { scope.launch { try { Api.updateMeeting(m.id, status = if (m.status == "open") "ended" else "open"); reload() } catch (e: Exception) { toast(ctx, errText(e)) } } },
                            onDelete = { deleting = m })
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { creating = true }, containerColor = Night, contentColor = AccentLight,
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(18.dp),
            icon = { Icon(Icons.Filled.Add, null) }, text = { Text(L.t("newMeeting"), fontWeight = FontWeight.Bold) }
        )
    }

    if (joining) JoinDialog(host.name) { joining = false }
    if (creating || editing != null) {
        MeetingDialog(editing, onDismiss = { creating = false; editing = null }) { title, pw ->
            scope.launch {
                try {
                    val e = editing
                    if (e == null) {
                        val m = Api.createMeeting(title, pw)
                        shareInvite(ctx, m.code, m.password, m.title)
                    } else Api.updateMeeting(e.id, title = title, password = pw.ifBlank { null })
                    creating = false; editing = null
                    reload()
                } catch (ex: Exception) { toast(ctx, errText(ex)) }
            }
        }
    }
    deleting?.let { m ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(m.title.ifBlank { formatCode(m.code) }) },
            text = { Text(L.t("deleteMeeting")) },
            confirmButton = { TextButton(onClick = { deleting = null; scope.launch { try { Api.deleteMeeting(m.id); reload() } catch (e: Exception) { toast(ctx, errText(e)) } } }) { Text(L.t("delete"), color = LiveRed) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(L.t("cancel")) } }
        )
    }
}

@Composable
private fun MeetingCard(
    m: Meeting, showHost: Boolean, starting: Boolean, onStart: (Boolean) -> Unit, onShare: () -> Unit, onEdit: () -> Unit,
    onLock: () -> Unit, onEndOrOpen: () -> Unit, onDelete: () -> Unit
) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.title.ifBlank { L.t("app") }, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (showHost) Text("${L.t("host")}: ${m.hostName}", color = Muted, fontSize = 12.sp)
            }
            if (m.status == "open") StatusPill(L.t("open"), AccentDeep) else StatusPill(L.t("endedLabel"), Muted)
            if (m.locked) { Spacer(Modifier.width(6.dp)); StatusPill(L.t("lockedLabel"), Color(0xFFB7791F)) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, null, tint = Muted) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(L.t("edit")) }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text(if (m.locked) L.t("unlockMeeting") else L.t("lockMeeting")) },
                        leadingIcon = { Icon(if (m.locked) Icons.Filled.LockOpen else Icons.Filled.Lock, null) }, onClick = { menu = false; onLock() })
                    DropdownMenuItem(text = { Text(if (m.status == "open") L.t("endMeeting") else L.t("open")) },
                        leadingIcon = { Icon(if (m.status == "open") Icons.Filled.StopCircle else Icons.Filled.PlayCircle, null) }, onClick = { menu = false; onEndOrOpen() })
                    DropdownMenuItem(text = { Text(L.t("delete"), color = LiveRed) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = LiveRed) }, onClick = { menu = false; onDelete() })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AccentSoft).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(L.t("meetingNo"), color = Muted, fontSize = 11.sp)
                Text(formatCode(m.code), color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(0.8f)) {
                Text(L.t("password"), color = Muted, fontSize = 11.sp)
                Text(m.password, color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = {
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText("meeting", "${L.t("meetingNo")}: ${formatCode(m.code)}\n${L.t("password")}: ${m.password}"))
                toast(ctx, L.t("copied"))
            }) { Icon(Icons.Filled.ContentCopy, L.t("copy"), tint = AccentDeep) }
        }
        if (m.online > 0) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Accent))
                Spacer(Modifier.width(6.dp))
                Text("${m.online} ${L.t("online")}", color = AccentDeep, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(L.t("start"), Modifier.weight(1f), loading = starting, icon = Icons.Filled.Videocam) { onStart(true) }
            Box(Modifier.size(54.dp).clip(RoundedCornerShape(16.dp)).background(Night).clickable(enabled = !starting) { onStart(false) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Call, L.t("joinAudio"), tint = AccentLight)
            }
            Box(Modifier.size(54.dp).clip(RoundedCornerShape(16.dp)).background(AccentSoft).clickable(onClick = onShare), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Share, L.t("share"), tint = AccentDeep)
            }
        }
    }
}

@Composable
private fun MeetingDialog(m: Meeting?, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var title by remember { mutableStateOf(m?.title ?: "") }
    var pw by remember { mutableStateOf(m?.password ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (m == null) L.t("newMeeting") else L.t("edit")) },
        text = {
            Column {
                OutlinedTextField(title, { title = it.take(60) }, label = { Text(L.t("title")) }, placeholder = { Text(L.t("titleHint")) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors())
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(pw, { pw = it.take(20) }, label = { Text(if (m == null) L.t("passwordOptional") else L.t("password")) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors())
            }
        },
        confirmButton = { TextButton(onClick = { onSave(title.trim(), pw.trim()) }) { Text(if (m == null) L.t("create") else L.t("save"), fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L.t("cancel")) } }
    )
}

// ---------------- admin: hosts ----------------
@Composable
private fun HostsScreen(me: Host, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Host>?>(null) }
    var editing by remember { mutableStateOf<Host?>(null) }
    var adding by remember { mutableStateOf(false) }
    suspend fun reload() { try { list = Api.hosts() } catch (e: Exception) { toast(ctx, errText(e)) } }
    LaunchedEffect(Unit) { reload() }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            BrandHeader(L.t("manageHosts"), L.t("hostsHint"), onBack = onBack)
            val l = list
            if (l == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = AccentDeep) }
            else LazyColumn(contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(l, key = { it.id }) { h ->
                    AppCard(Modifier.clickable { editing = h }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            InitialAvatar(h.name, 42.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(h.name + if (h.id == me.id) " (${L.t("you")})" else "", fontWeight = FontWeight.Bold, color = Ink)
                                Text(h.login, color = Muted, fontSize = 13.sp)
                            }
                            if (h.isAdmin) StatusPill(L.t("admin"), AccentDeep)
                            else if (!h.active) StatusPill(L.t("inactive"), LiveRed)
                            else StatusPill(L.t("active"), AccentDeep)
                        }
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { adding = true }, containerColor = Night, contentColor = AccentLight,
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(18.dp),
            icon = { Icon(Icons.Filled.PersonAdd, null) }, text = { Text(L.t("addHost"), fontWeight = FontWeight.Bold) }
        )
    }

    if (adding || editing != null) {
        val h = editing
        var name by remember { mutableStateOf(h?.name ?: "") }
        var login by remember { mutableStateOf(h?.login ?: "") }
        var pw by remember { mutableStateOf("") }
        var active by remember { mutableStateOf(h?.active ?: true) }
        var isAdmin by remember { mutableStateOf(h?.isAdmin ?: false) }
        var confirmDelete by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { adding = false; editing = null },
            title = { Text(if (h == null) L.t("addHost") else h.name) },
            text = {
                Column {
                    OutlinedTextField(name, { name = it }, label = { Text(L.t("fullName")) }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(login, { login = it }, label = { Text(L.t("loginId")) }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(pw, { pw = it }, label = { Text(if (h == null) L.t("newPassword") else L.t("keepPassword")) }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors())
                    if (h?.id != me.id) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(active, { active = it }); Text(L.t("active"))
                            Spacer(Modifier.width(12.dp))
                            Checkbox(isAdmin, { isAdmin = it }); Text(L.t("admin"))
                        }
                        if (h != null) TextButton(onClick = { confirmDelete = true }) { Text(L.t("delete"), color = LiveRed) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try {
                            Api.saveHost(h?.id, name.trim(), login.trim(), pw, active, isAdmin)
                            adding = false; editing = null; toast(ctx, L.t("saved")); reload()
                        } catch (e: Exception) { toast(ctx, errText(e)) }
                    }
                }) { Text(L.t("save"), fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { adding = false; editing = null }) { Text(L.t("cancel")) } }
        )
        if (confirmDelete && h != null) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text(h.name) }, text = { Text("${L.t("delete")}?") },
                confirmButton = { TextButton(onClick = {
                    confirmDelete = false
                    scope.launch { try { Api.deleteHost(h.id); editing = null; reload() } catch (e: Exception) { toast(ctx, errText(e)) } }
                }) { Text(L.t("delete"), color = LiveRed) } },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(L.t("cancel")) } }
            )
        }
    }
}

// ---------------- settings ----------------
@Composable
private fun SettingsScreen(onBack: () -> Unit, onLoggedOut: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    BrandHeader(L.t("settings"), Api.me?.name, onBack = onBack)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        AppCard {
            Text(L.t("changePassword"), fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Ink)
            Spacer(Modifier.height(10.dp))
            PasswordField(old, { old = it }, L.t("oldPassword"))
            Spacer(Modifier.height(8.dp))
            PasswordField(new, { new = it }, L.t("newPassword"))
            Spacer(Modifier.height(12.dp))
            PrimaryButton(L.t("save"), Modifier.fillMaxWidth(), loading = busy, enabled = old.isNotBlank() && new.length >= 6) {
                busy = true
                scope.launch {
                    try { Api.changePassword(old, new); old = ""; new = ""; toast(ctx, L.t("saved")) } catch (e: Exception) { toast(ctx, errText(e)) }
                    busy = false
                }
            }
        }
        AppCard {
            var standby by remember { mutableStateOf(Prefs.standby) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(L.t("standbyTitle"), fontWeight = FontWeight.Bold, color = Ink)
                    Text(L.t("standbyHint"), color = Muted, fontSize = 12.sp)
                }
                Switch(standby, {
                    standby = it; Prefs.standby = it
                    if (it) StandbyService.start(ctx) else StandbyService.stop(ctx)
                }, colors = SwitchDefaults.colors(checkedTrackColor = AccentDeep))
            }
        }
        AppCard(Modifier.clickable { Prefs.setupDone = false; openAutostart(ctx) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.NotificationsActive, null, tint = AccentDeep); Spacer(Modifier.width(10.dp))
                Text(L.t("setupStep2"), fontWeight = FontWeight.Bold, color = Ink)
            }
        }
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L.t("language"), fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
                Row(Modifier.clip(RoundedCornerShape(50)).background(Night).padding(3.dp)) {
                    listOf("bn" to "বাংলা", "en" to "English").forEach { (k, label) ->
                        val sel = L.lang == k
                        Text(label, color = if (sel) Night else Ivory, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) AccentLight else Color.Transparent)
                                .clickable { L.set(k) }.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
            }
        }
        AppCard(Modifier.clickable {
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "${L.t("shareAppText")} ${Config.DOWNLOAD_URL}"), L.t("shareApp")))
        }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Share, null, tint = AccentDeep); Spacer(Modifier.width(10.dp))
                Text(L.t("shareApp"), fontWeight = FontWeight.Bold, color = Ink)
            }
        }
        SecondaryButton(L.t("logout"), Modifier.fillMaxWidth(), icon = Icons.Filled.Logout) {
            StandbyService.stop(ctx)
            scope.launch { Api.logout(); onLoggedOut() }
        }
        Text("${L.t("app")} v1.0.${Updater.currentVersion(ctx)}", color = Muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    }
}

// ---------------- update ----------------
@Composable
private fun UpdateDialog(u: Updater.Update, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Int?>(null) }
    AlertDialog(
        onDismissRequest = { if (progress == null) onDismiss() },
        title = { Text(L.t("update")) },
        text = {
            Column {
                Text("v1.0.${u.versionCode}")
                progress?.let { Spacer(Modifier.height(10.dp)); LinearProgressIndicator(progress = { it / 100f }, color = AccentDeep, modifier = Modifier.fillMaxWidth()); Text("${L.t("downloading")} $it%") }
            }
        },
        confirmButton = {
            TextButton(enabled = progress == null, onClick = {
                if (!Updater.ensureInstallPermission(ctx)) return@TextButton
                progress = 0
                scope.launch {
                    try { val f = Updater.download(ctx, u) { progress = it }; Updater.install(ctx, f); onDismiss() }
                    catch (e: Exception) { toast(ctx, L.t("error")); progress = null }
                }
            }) { Text(L.t("updateNow"), fontWeight = FontWeight.Bold) }
        },
        dismissButton = { if (progress == null) TextButton(onClick = onDismiss) { Text(L.t("later")) } }
    )
}


// ---------------- member home: members · calls · meetings ----------------
@Composable
private fun MemberHome(host: Host, onHosts: () -> Unit, onSettings: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val ctx = LocalContext.current
    // ask once for everything a call needs, so answering a call never stops at a permission question
    val perms = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) {
        StandbyService.start(ctx)
    }
    LaunchedEffect(Unit) {
        val need = mutableListOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.CAMERA)
        if (android.os.Build.VERSION.SDK_INT >= 33) need += android.Manifest.permission.POST_NOTIFICATIONS
        if (android.os.Build.VERSION.SDK_INT >= 31) need += android.Manifest.permission.BLUETOOTH_CONNECT
        val missing = need.filter { androidx.core.content.ContextCompat.checkSelfPermission(ctx, it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) perms.launch(missing.toTypedArray()) else StandbyService.start(ctx)
    }
    Column(Modifier.fillMaxSize()) {
        BrandHeader(L.t("app"), host.name) {
            LangSwitch()
            if (host.isAdmin) IconButton(onClick = onHosts) { Icon(Icons.Filled.ManageAccounts, L.t("manageHosts"), tint = Ivory) }
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, L.t("settings"), tint = Ivory) }
        }
        Box(Modifier.weight(1f)) {
            when (tab) {
                0 -> MembersTab()
                1 -> CallsTab()
                else -> MeetingsTab(host)
            }
        }
        NavigationBar(containerColor = Color.White) {
            listOf(Triple(Icons.Filled.People, "members", 0), Triple(Icons.Filled.History, "calls", 1), Triple(Icons.Filled.VideoCall, "meetings", 2)).forEach { (icon, key, i) ->
                NavigationBarItem(
                    selected = tab == i, onClick = { tab = i },
                    icon = { Icon(icon, null) }, label = { Text(L.t(key)) },
                    colors = NavigationBarItemDefaults.colors(selectedIconColor = AccentDeep, selectedTextColor = AccentDeep, indicatorColor = AccentSoft)
                )
            }
        }
    }
}

/** Starts a ringing call and opens the call screen. */
private suspend fun startCall(ctx: Context, ids: List<String>, video: Boolean) {
    try {
        val (info, link) = Api.startCall(ids, video)
        CallActivity.open(ctx, info, video, link)
    } catch (e: Exception) { toast(ctx, errText(e)) }
}

/** Opens the phone maker's "Autostart" page; falls back to the app's own settings page. */
fun openAutostart(ctx: Context) {
    val pkg = ctx.packageName
    val tries = listOf(
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.oplus.safecenter" to "com.oplus.safecenter.startupapp.StartupAppListActivity",
        "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity",
        "com.asus.mobilemanager" to "com.asus.mobilemanager.autostart.AutoStartActivity",
        "com.transsion.phonemaster" to "com.itel.autobootmanager.activity.AutoBootMgrActivity",
    )
    for ((p, c) in tries) {
        try {
            ctx.startActivity(Intent().setClassName(p, c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: Exception) {}
    }
    openAppSettings(ctx)
}

fun openAppSettings(ctx: Context) {
    try {
        ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {}
}

/** Xiaomi: "Show on lock screen" + "Display pop-up windows while running in background". */
fun openLockScreenPermissions(ctx: Context) {
    try {
        ctx.startActivity(Intent("miui.intent.action.APP_PERM_EDITOR")
            .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
            .putExtra("extra_pkgname", ctx.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) { openAppSettings(ctx) }
}

private val isXiaomi get() = android.os.Build.MANUFACTURER.lowercase().let { it.contains("xiaomi") || it.contains("redmi") || it.contains("poco") }

@Composable
private fun SetupStep(n: Int, text: String, ok: Boolean, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(if (ok) Accent else Color(0xFFF2C14E)), contentAlignment = Alignment.Center) {
            if (ok) Icon(Icons.Filled.Check, null, tint = Night, modifier = Modifier.size(16.dp))
            else Text("$n", color = Night, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        Spacer(Modifier.width(10.dp))
        Text(text, color = Ink, fontSize = 13.sp, modifier = Modifier.weight(1f))
        if (!ok) TextButton(onClick = onOpen) { Text(L.t("openSettings"), fontWeight = FontWeight.Bold, color = AccentDeep) }
    }
}

/** Step-by-step setup so calls always ring, with buttons that open each phone setting. */
@Composable
private fun RingSetupCard() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++ }
        lifecycle.lifecycle.addObserver(obs)
        onDispose { lifecycle.lifecycle.removeObserver(obs) }
    }
    val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
    val pm = ctx.getSystemService(android.os.PowerManager::class.java)
    val notifOk = remember(tick) { nm.areNotificationsEnabled() && Push.canFullScreen(ctx) }
    val batteryOk = remember(tick) { pm.isIgnoringBatteryOptimizations(ctx.packageName) }
    var autoOpened by remember { mutableStateOf(false) }
    var lockOpened by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(Prefs.setupDone) }
    if (done && notifOk && batteryOk) return
    Card(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF6E0))
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.NotificationsActive, null, tint = Color(0xFFB7791F)); Spacer(Modifier.width(8.dp))
                Text(L.t("setupTitle"), fontWeight = FontWeight.Bold, color = Ink)
            }
            Spacer(Modifier.height(6.dp))
            SetupStep(1, L.t("setupStep1"), notifOk) {
                val i = if (nm.areNotificationsEnabled() && android.os.Build.VERSION.SDK_INT >= 34)
                    Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, android.net.Uri.parse("package:${ctx.packageName}"))
                else Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                try { ctx.startActivity(i) } catch (_: Exception) { openAppSettings(ctx) }
            }
            SetupStep(2, L.t("setupStep2"), autoOpened) { autoOpened = true; openAutostart(ctx) }
            SetupStep(3, L.t("setupStep3"), batteryOk) {
                try {
                    @android.annotation.SuppressLint("BatteryLife")
                    val i = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:${ctx.packageName}"))
                    ctx.startActivity(i)
                } catch (_: Exception) { openAppSettings(ctx) }
            }
            if (isXiaomi) SetupStep(4, L.t("setupStep4"), lockOpened) { lockOpened = true; openLockScreenPermissions(ctx) }
            Spacer(Modifier.height(4.dp))
            Text(L.t("setupTip"), color = Muted, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { Prefs.setupDone = true; done = true }) { Text(L.t("done"), color = AccentDeep, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun MembersTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Member>?>(null) }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var group by remember { mutableStateOf<Boolean?>(null) } // picking members for a group call: video?
    LaunchedEffect(Unit) { list = try { Api.members() } catch (e: Exception) { toast(ctx, errText(e)); emptyList() } }

    fun call(ids: List<String>, video: Boolean, key: String) {
        if (busy != null) return
        busy = key
        scope.launch { startCall(ctx, ids, video); busy = null }
    }

    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item { RingSetupCard() }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(query, { query = it }, placeholder = { Text(L.t("searchMembers")) }, singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null) }, modifier = Modifier.weight(1f), colors = fieldColors(), shape = RoundedCornerShape(14.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)).background(Night).clickable { group = true }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.GroupAdd, L.t("startGroup"), tint = AccentLight)
                }
            }
        }
        val l = list
        when {
            l == null -> item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = AccentDeep) } }
            l.isEmpty() -> item { Text(L.t("noMembers"), color = Muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp)) }
            else -> items(l.filter { query.isBlank() || it.name.contains(query, true) || it.login.contains(query) }, key = { it.id }) { mem ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(Color.White)
                    .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    InitialAvatar(mem.name, 46.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(mem.name, fontWeight = FontWeight.Bold, color = Ink, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(mem.login, color = Muted, fontSize = 12.sp)
                    }
                    if (busy == mem.id) CircularProgressIndicator(Modifier.size(24.dp), color = AccentDeep, strokeWidth = 2.dp)
                    else {
                        IconButton(onClick = { call(listOf(mem.id), false, mem.id) }) {
                            Box(Modifier.size(42.dp).clip(CircleShape).background(AccentSoft), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Call, L.t("joinAudio"), tint = AccentDeep) }
                        }
                        IconButton(onClick = { call(listOf(mem.id), true, mem.id) }) {
                            Box(Modifier.size(42.dp).clip(CircleShape).background(Night), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Videocam, L.t("joinVideo"), tint = AccentLight) }
                        }
                    }
                }
            }
        }
    }
    if (group != null) {
        MemberPicker(maxPick = Config.MAX_PEOPLE - 1, onDismiss = { group = null }) { ids -> group = null; call(ids, true, "group") }
    }
}

@Composable
private fun CallsTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<CallLog>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { list = try { Api.callHistory() } catch (e: Exception) { toast(ctx, errText(e)); emptyList() } }
    val l = list
    when {
        l == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = AccentDeep) }
        l.isEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) { Text(L.t("noCalls"), color = Muted) }
        else -> LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
            items(l, key = { it.id }) { c ->
                val missed = !c.outgoing && c.status in setOf("missed", "ringing")
                val color = if (missed) LiveRed else Ink
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(Color.White)
                    .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    InitialAvatar(c.names.firstOrNull() ?: "?", 42.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.names.joinToString(", "), fontWeight = FontWeight.SemiBold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                when { missed -> Icons.Filled.CallMissed; c.outgoing -> Icons.Filled.CallMade; else -> Icons.Filled.CallReceived },
                                null, tint = if (missed) LiveRed else AccentDeep, modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            val dur = if (c.seconds > 0) " · %d:%02d".format(c.seconds / 60, c.seconds % 60) else ""
                            Text(java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.ENGLISH).format(java.util.Date(c.at)) + dur, color = Muted, fontSize = 12.sp)
                        }
                    }
                    if (busy == c.id) CircularProgressIndicator(Modifier.size(24.dp), color = AccentDeep, strokeWidth = 2.dp)
                    else IconButton(onClick = {
                        busy = c.id
                        scope.launch { startCall(ctx, c.ids, c.video); busy = null }
                    }) { Icon(if (c.video) Icons.Filled.Videocam else Icons.Filled.Call, null, tint = AccentDeep) }
                }
            }
        }
    }
}

/** Join a code meeting from the member home (name is the member's own). */
@Composable
private fun JoinDialog(name: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L.t("joinMeeting")) },
        text = {
            Column {
                OutlinedTextField(code, { v -> code = v.filter { it.isDigit() }.take(9) }, label = { Text(L.t("meetingNo")) },
                    visualTransformation = CodeTransformation, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), colors = fieldColors())
                Spacer(Modifier.height(8.dp))
                PasswordField(pw, { pw = it }, L.t("password"))
                error?.let { Spacer(Modifier.height(8.dp)); Text(it, color = LiveRed) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && code.length == 9, onClick = {
                busy = true; error = null
                scope.launch {
                    try { CallActivity.open(ctx, Api.join(code, pw.trim(), name), true); onDismiss() } catch (e: Exception) { error = errText(e) }
                    busy = false
                }
            }) { Text(L.t("joinVideo"), fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L.t("cancel")) } }
    )
}
