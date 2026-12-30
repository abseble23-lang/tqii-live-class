package com.tqii.liveclass

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/** Full-screen "incoming call" screen with Accept / Decline, shown over the lock screen. */
class IncomingCallActivity : ComponentActivity() {
    companion object {
        private var current: WeakReference<IncomingCallActivity>? = null
        fun closeFor(callId: String) {
            current?.get()?.let { a -> if (a.callId == callId) a.runOnUiThread { a.finish() } }
        }
    }

    private var callId = ""
    private var office = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true); setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handle(intent)
    }

    /** The volume keys silence the ringtone, like in a phone call. */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) { Ringer.mute(this); return true }
        return super.onKeyDown(keyCode, event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent) {
        callId = i.getStringExtra("callId") ?: return finish()
        current = WeakReference(this)
        office = i.getBooleanExtra("office", false)
        val teacherId = i.getStringExtra("teacherId") ?: if (office) "" else return finish()
        val studentId = i.getStringExtra("studentId") ?: if (office) "" else return finish()
        val name = i.getStringExtra("name") ?: ""
        when (i.getStringExtra("action")) {
            "accept" -> { accept(teacherId, studentId, name); return }
            "decline" -> { decline(); return }
        }
        setContent {
            AppTheme {
                IncomingScreen(name, office && Api.me?.isSuper != true, office, i.getStringExtra("waits") ?: "", onAccept = { accept(teacherId, studentId, name) }, onDecline = { decline() })
            }
        }
    }

    private fun accept(teacherId: String, studentId: String, name: String) {
        Push.cancelRing(this, callId)
        // ask the keyguard to unlock so the call screen can show
        if (Build.VERSION.SDK_INT >= 26) getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(this, null)
        startActivity(
            // a call with the main admin starts with the camera off; it can be switched on in the call
            CallActivity.intent(this, callId, teacherId, studentId, name, outgoing = false, office = office, camera = !office)
        )
        finish()
    }

    private fun decline() {
        val id = callId
        val o = office
        Push.cancelRing(this, id)
        CoroutineScope(Dispatchers.IO).launch { try { if (o) Site.leave(id) else Api.rejectCall(id) } catch (_: Exception) {} }
        finish()
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        super.onDestroy()
    }
}

@Composable
fun IncomingScreen(name: String, mainAdmin: Boolean, office: Boolean, waits: String = "", onAccept: () -> Unit, onDecline: () -> Unit) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val s by pulse.animateFloat(1f, 1.12f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "s")
    Column(
        Modifier.fillMaxSize().background(DeepGradient).systemBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(40.dp))
        Logo(70.dp)
        Spacer(Modifier.height(8.dp))
        Text(if (office) tr("কল আসছে", "Incoming call") else L.t("incomingCall"), color = Sky, fontSize = 15.sp)
        Spacer(Modifier.weight(1f))
        Box(Modifier.scale(s).size(140.dp).gloss(if (mainAdmin) ToneGold else ToneBlue, 70.dp), contentAlignment = Alignment.Center) {
            Text(if (mainAdmin) tr("প্র", "A") else name.trim().take(1).uppercase(), color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Bold, fontFamily = Head)
        }
        Spacer(Modifier.height(20.dp))
        Title(name, size = 26.sp, color = Color.White, align = androidx.compose.ui.text.style.TextAlign.Center)
        if (waits.isNotEmpty()) Text(waits, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).background(Color(0x1CFFFFFF)).padding(horizontal = 18.dp, vertical = 9.dp))
        else Text(if (office) tr("TQII অফিস", "TQII office") else "TQII Live Class", color = Color(0x99FFFFFF), fontSize = 14.sp)
        Spacer(Modifier.weight(1.2f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(76.dp).clip(CircleShape).background(LiveRed).clickable(onClick = onDecline), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.CallEnd, null, tint = Color.White, modifier = Modifier.size(34.dp))
                }
                Spacer(Modifier.height(8.dp)); Text(L.t("decline"), color = Mist)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.scale(s).size(76.dp).clip(CircleShape).background(Success).clickable(onClick = onAccept), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Call, null, tint = Color.White, modifier = Modifier.size(34.dp))
                }
                Spacer(Modifier.height(8.dp)); Text(L.t("accept"), color = Mist)
            }
        }
        Spacer(Modifier.height(40.dp))
    }
}
