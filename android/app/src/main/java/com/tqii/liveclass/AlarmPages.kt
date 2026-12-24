package com.tqii.liveclass

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** "17:00" → ("৫:০০", "বিকাল"). */
private fun clock(t: String): Pair<String, String> {
    val s = time12(t); val p = s.split(" ")
    return if (p.size < 2) s to "" else if (L.lang == "bn") p[1] to p[0] else p[0] to p[1]
}

/** The ringing class alarm, also over the lock screen. */
class AlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (handle(intent)) return
        setContent {
            AppTheme {
                val h = ClassAlarm.hit
                LaunchedEffect(h) { if (h == null) finish() }
                h?.let { AlarmScreen(it, onJoin = ::join, onLater = { ClassAlarm.again(); finish() }) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    /** "Join" pressed in the notice. */
    private fun handle(i: Intent): Boolean {
        val h = ClassAlarm.hit
        if (h == null) { finish(); return true }
        if (i.getStringExtra("action") == "join" && h.items.size == 1) join(h.items[0])
        return false
    }

    /** The volume keys silence the alarm. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) { ClassAlarm.mute(); return true }
        return super.onKeyDown(keyCode, event)
    }

    private fun join(i: AlarmItem) {
        val h = ClassAlarm.hit ?: return finish()
        ClassAlarm.mute()
        if (h.test) {
            Toast.makeText(this, tr("অ্যালার্ম ঠিকমতো কাজ করছে।", "The alarm works."), Toast.LENGTH_LONG).show()
            ClassAlarm.finish(); finish(); return
        }
        val go = {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("open", "join:${i.teacherId}:${i.studentId}").putExtra("pressed", System.currentTimeMillis()))
            ClassAlarm.finish(); finish()
        }
        val km = getSystemService(KeyguardManager::class.java)
        if (km?.isKeyguardLocked != true) return go()
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { go() }
            override fun onDismissError() { go() }
        })
    }
}

@Composable
fun AlarmScreen(h: AlarmHit, onJoin: (AlarmItem) -> Unit, onLater: () -> Unit) {
    var silent by remember(h) { mutableStateOf(h.quiet) }
    val one = h.items.singleOrNull()
    val (time, part) = clock(h.items[0].time)
    BoxWithConstraints(Modifier.fillMaxSize().background(DeepGradient)) {
        // everything, the name above all, fits without scrolling also on a short screen
        val small = maxHeight < 740.dp
        val face = ((maxHeight - (if (small) 470.dp else 515.dp)) / 1.62f).coerceIn(56.dp, 124.dp)
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Logo(52.dp); Spacer(Modifier.weight(1f))
                if (!silent) Row(
                    Modifier.tap { silent = true; ClassAlarm.mute() }.clip(RoundedCornerShape(50)).background(Color(0x26FFFFFF)).border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.AutoMirrored.Rounded.VolumeOff, null, tint = Color.White, modifier = Modifier.size(19.dp)); Spacer(Modifier.width(8.dp))
                    Text(tr("শব্দ থামান", "Stop sound"), color = Color.White, fontSize = 15.sp, maxLines = 1)
                }
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Alarm, null, tint = Sky, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(8.dp))
                    Title(tr("ক্লাসের সময় হয়েছে", "It's class time"), size = 18.sp, color = Sky, maxLines = 1)
                }
                Text(time, color = Color.White, fontSize = if (small) 44.sp else 58.sp, fontWeight = FontWeight.Bold, fontFamily = Head, maxLines = 1)
                Text(part, color = Sky, fontSize = 16.sp)
                Spacer(Modifier.height(if (small) 8.dp else 26.dp))
                if (one != null) {
                    Rings(one.name, face, silent)
                    Spacer(Modifier.height(if (small) 10.dp else 22.dp))
                    Title(one.name, size = 27.sp, color = Color.White, align = TextAlign.Center)
                    Text(tr("আপনার শিক্ষার্থী", "Your student"), color = Color(0xB3FFFFFF), fontSize = 15.sp)
                } else h.items.forEach { i ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(20.dp)).background(Color(0x1FFFFFFF)).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(20.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        InitialAvatar(i.name, 44.dp); Spacer(Modifier.width(12.dp))
                        Title(i.name, Modifier.weight(1f), color = Color.White); Spacer(Modifier.width(10.dp))
                        MainButton(tr("জয়েন করুন", "Join"), tone = ToneGreen) { onJoin(i) }
                    }
                }
            }
            if (one != null) { MainButton(tr("ক্লাসে জয়েন করুন", "Join the class"), Modifier.fillMaxWidth().heightIn(min = 60.dp), icon = Icons.Rounded.Videocam, tone = ToneGreen) { onJoin(one) }; Spacer(Modifier.height(12.dp)) }
            Row(
                Modifier.fillMaxWidth().tap(onClick = onLater).heightIn(min = 54.dp).clip(RoundedCornerShape(18.dp)).background(Color(0x26FFFFFF)).border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(18.dp)),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Schedule, null, tint = Color.White, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(9.dp))
                Title(tr("৫ মিনিট পরে", "In 5 minutes"), size = 17.sp, color = Color.White, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Rings(name: String, size: androidx.compose.ui.unit.Dp, still: Boolean) {
    val s by rememberInfiniteTransition(label = "ring").animateFloat(1f, if (still) 1f else 1.07f, infiniteRepeatable(tween(850), RepeatMode.Reverse), label = "s")
    Box(contentAlignment = Alignment.Center) {
        Box(Modifier.scale(s).size(size * 1.62f).border(1.5.dp, Color(0x33FFFFFF), CircleShape))
        Box(Modifier.scale(s).size(size * 1.3f).border(1.5.dp, Color(0x66FFFFFF), CircleShape))
        Box(Modifier.size(size).gloss(ToneBlue, size / 2), contentAlignment = Alignment.Center) {
            Text(name.trim().take(1).uppercase(), color = Color.White, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Bold, fontFamily = Head)
        }
    }
}

// ---------------- pages ----------------
private fun left(ms: Long): String {
    val m = ((ms + 59_999) / 60_000).toInt()
    return when {
        m < 60 -> num(m) + tr(" মিনিট বাকি", " min left")
        m % 60 == 0 -> num(m / 60) + tr(" ঘণ্টা বাকি", " h left")
        else -> num(m / 60) + tr(" ঘণ্টা ", " h ") + num(m % 60) + tr(" মিনিট বাকি", " min left")
    }
}

@Composable
fun AlarmsPage(nav: Nav) {
    val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); kotlinx.coroutines.delay(10_000) } }
    val items = ClassAlarm.items
    val next = items.mapNotNull { i -> ClassAlarm.next(i, now)?.let { i to it } }.minByOrNull { it.second }
    val today = items.filter { todayKey() in it.days }.sortedBy { it.time }
    Page(tr("আজকের অ্যালার্ম", "Today's alarms"), onBack = nav.back, actions = { HeadButton(Icons.Rounded.Settings, L.t("settingsBtn")) { nav.open(Go("alarmset")) } }) {
        if (next != null) item {
            val (i, at) = next; val (time, part) = clock(i.time)
            Row(Modifier.fillMaxWidth().gloss(CardNavy, 24.dp, 8.dp).padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("পরের ক্লাস", "Next class"), color = Sky, fontSize = 14.sp)
                    Title(i.name, size = 22.sp, color = Color.White)
                    // more than a day away: the day says more than the hours
                    Text(if (at - now < 20 * 60 * 60_000L) left(at - now) else daysLabel(listOf(dayOf(at))), color = Sky, fontSize = 14.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(time, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, fontFamily = Head, maxLines = 1)
                    Text(part, color = Sky, fontSize = 13.sp)
                }
            }
        }
        item { SectionTitle(tr("আজকের সব ক্লাস", "All classes today")) }
        item {
            AppCard {
                if (today.isEmpty()) Text(tr("আজ কোনো নির্ধারিত ক্লাস নেই।", "No class is set for today."), color = Muted, fontSize = 14.sp)
                today.forEachIndexed { n, i ->
                    val (time, part) = clock(i.time)
                    if (n > 0) HorizontalDivider(Modifier.padding(vertical = 11.dp), color = Line)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        InitialAvatar(i.name, 44.dp, ToneBlue); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Title(i.name, size = 16.sp); Text(part, color = Muted, fontSize = 13.sp) }
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Rounded.Alarm, null, tint = BlueDeep, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(5.dp))
                        Text(time, color = BlueDeep, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = Head, maxLines = 1)
                    }
                }
            }
        }
        item { Text(tr("অফিস ক্লাসের সময় বদলালে অ্যালার্মও নিজে বদলে যাবে।", "When the office changes a class time, the alarm changes by itself."), Modifier.fillMaxWidth(), color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center) }
    }
}

private fun dayOf(ms: Long): String {
    val c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Dhaka")).apply { timeInMillis = ms }
    return listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")[c.get(java.util.Calendar.DAY_OF_WEEK) - 1]
}

/** What the phone allows. */
object AlarmAllowed {
    private fun notes(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    fun ring(ctx: Context) = ClassAlarm.mayBeExact() && notes(ctx)
    fun lock(ctx: Context) = Push.canFullScreen(ctx)
    fun battery(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    private fun open(ctx: Context, vararg tries: Intent) {
        for (i in tries) try { ctx.startActivity(i); return } catch (_: Exception) {}
        try { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me(ctx))) } catch (_: Exception) {}
    }
    private fun me(ctx: Context) = Uri.parse("package:${ctx.packageName}")

    fun fixRing(ctx: Context) = if (!notes(ctx)) open(ctx, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
        else if (Build.VERSION.SDK_INT >= 31) open(ctx, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, me(ctx))) else Unit
    fun fixLock(ctx: Context) { if (Build.VERSION.SDK_INT >= 34) open(ctx, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, me(ctx))) }
    @android.annotation.SuppressLint("BatteryLife")
    fun fixBattery(ctx: Context) = open(ctx, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, me(ctx)), Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))

    /** Phones of these makers close apps by themselves unless "auto start" is on; the phone does not tell us its state. */
    private val START = listOf(
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.oplus.safecenter" to "com.oplus.safecenter.permission.startup.StartupAppListActivity",
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.transsion.phonemaster" to "com.cyin.himgr.autostart.AutoStartActivity"
    )
    private val MAKERS = listOf("xiaomi", "redmi", "poco", "oppo", "realme", "oneplus", "vivo", "iqoo", "huawei", "honor", "tecno", "infinix", "itel")
    val hasAutostart get() = Build.MANUFACTURER.lowercase() in MAKERS || Build.BRAND.lowercase() in MAKERS
    fun openAutostart(ctx: Context) = open(ctx, *START.map { (p, c) -> Intent().setComponent(ComponentName(p, c)) }.toTypedArray())
}

/** Counts up whenever the app comes back to the front, so the answers of the phone's settings are read again. */
@Composable
private fun comeBack(): Int { var n by remember { mutableIntStateOf(0) }; WhileOpen(60_000) { n++ }; return n }

/** On the home page, only while something would keep the alarm from ringing. */
@Composable
fun AlarmBanner(nav: Nav) {
    val ctx = LocalContext.current; val n = comeBack()
    val ok = remember(n) { AlarmAllowed.ring(ctx) && AlarmAllowed.battery(ctx) }
    if (ok || ClassAlarm.items.isEmpty()) return
    Row(Modifier.fillMaxWidth().tap { nav.open(Go("alarmset")) }.clip(RoundedCornerShape(16.dp)).background(Tone.WAIT.bg).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Alarm, null, tint = Tone.WAIT.fg); Spacer(Modifier.width(10.dp))
        Text(tr("ক্লাসের অ্যালার্ম ঠিকমতো বাজতে একটা অনুমতি বাকি আছে।", "One permission is missing for the class alarm."), Modifier.weight(1f), color = Ink, fontSize = 13.sp)
        Spacer(Modifier.width(8.dp))
        Text(tr("ঠিক করুন", "Fix"), color = Tone.WAIT.fg, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

@Composable
fun AlarmSettingsPage(nav: Nav) {
    val ctx = LocalContext.current; val n = comeBack()
    var waiting by remember { mutableStateOf(false) }
    LaunchedEffect(waiting) { if (waiting) { kotlinx.coroutines.delay(12_000); waiting = false } }
    Column(Modifier.fillMaxSize().background(Mist)) {
        BrandHeader(tr("ক্লাসের অ্যালার্ম", "Class alarm"), onBack = nav.back, actions = { Logo(38.dp) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AppCard {
                SwitchLine(Icons.Rounded.Notifications, tr("৫ মিনিট আগে জানাবে", "Tell me 5 minutes before"), ClassAlarm.before) { ClassAlarm.tellBefore(it) }
                HorizontalDivider(Modifier.padding(vertical = 11.dp), color = Line)
                SwitchLine(Icons.AutoMirrored.Rounded.VolumeUp, tr("শিক্ষার্থীর নাম বলবে", "Say the student's name"), ClassAlarm.speak) { ClassAlarm.sayName(it) }
            }
            SectionTitle(tr("ফোনের অনুমতি", "Phone permissions"))
            AppCard {
                AllowLine(Icons.Rounded.Alarm, tr("অ্যালার্ম বাজানো", "Ring the alarm"), null, remember(n) { AlarmAllowed.ring(ctx) }) { AlarmAllowed.fixRing(ctx) }
                HorizontalDivider(Modifier.padding(vertical = 11.dp), color = Line)
                AllowLine(Icons.Rounded.Lock, tr("লক স্ক্রিনে দেখানো", "Show on the lock screen"), null, remember(n) { AlarmAllowed.lock(ctx) }) { AlarmAllowed.fixLock(ctx) }
                HorizontalDivider(Modifier.padding(vertical = 11.dp), color = Line)
                AllowLine(Icons.Rounded.BatteryAlert, tr("ব্যাটারি", "Battery"), tr("অ্যাপ যেন বন্ধ না হয়", "Keep the app from being closed"), remember(n) { AlarmAllowed.battery(ctx) }) { AlarmAllowed.fixBattery(ctx) }
                if (AlarmAllowed.hasAutostart) {
                    HorizontalDivider(Modifier.padding(vertical = 11.dp), color = Line)
                    AllowLine(Icons.Rounded.RestartAlt, tr("অটোস্টার্ট", "Auto start"), tr("TQII Live Class চালু করে দিন", "Switch TQII Live Class on"), null) { AlarmAllowed.openAutostart(ctx) }
                }
            }
        }
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (waiting) tr("১০ সেকেন্ডের মধ্যে অ্যালার্ম বাজবে। এখন ফোন লক করুন।", "The alarm rings within 10 seconds. Lock the phone now.")
                else tr("চাপ দিলে ১০ সেকেন্ড পর অ্যালার্ম বাজবে।\nফোন লক করে দেখুন।", "Rings 10 seconds after you press.\nLock the phone and see."),
                color = if (waiting) BlueDeep else Muted, fontSize = 14.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            MainButton(tr("অ্যালার্ম পরীক্ষা করুন", "Test the alarm"), Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = !waiting, icon = Icons.Rounded.Alarm) { ClassAlarm.test(); waiting = true }
        }
    }
}

@Composable
private fun LineIcon(icon: ImageVector, tone: Brush) = Box(Modifier.size(42.dp).gloss(tone, 13.dp, 3.dp), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp)) }

@Composable
private fun SwitchLine(icon: ImageVector, label: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    LineIcon(icon, ToneBlue); Spacer(Modifier.width(12.dp))
    Title(label, Modifier.weight(1f), size = 16.sp); Spacer(Modifier.width(8.dp))
    Switch(on, set, colors = SwitchDefaults.colors(checkedTrackColor = Blue, checkedThumbColor = Color.White, uncheckedTrackColor = Color(0xFFDCE4F5), uncheckedThumbColor = Color.White, uncheckedBorderColor = Color(0xFFCBDAF8)))
}

/** [ok] null: the phone does not tell; the button only opens its page. */
@Composable
private fun AllowLine(icon: ImageVector, label: String, small: String?, ok: Boolean?, fix: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    LineIcon(icon, if (ok == false) ToneGold else ToneNavy); Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)) {
        Title(label, size = 16.sp)
        if (small != null) Text(small, color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    Spacer(Modifier.width(8.dp))
    if (ok == true) Pill("✓ " + tr("ঠিক আছে", "OK"), Tone.OK)
    else Text(if (ok == null) tr("খুলুন", "Open") else tr("ঠিক করুন", "Fix"), Modifier.tap(onClick = fix).gloss(ToneBlue, 50.dp, 3.dp).padding(horizontal = 15.dp, vertical = 8.dp), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = Head, maxLines = 1)
}
