package com.alapon.meet

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
    private var busy by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent) {
        callId = i.getStringExtra("callId") ?: return finish()
        current = WeakReference(this)
        val name = i.getStringExtra("name") ?: ""
        val video = i.getBooleanExtra("video", true)
        val group = i.getBooleanExtra("group", false)
        when (i.getStringExtra("action")) {
            "accept" -> { accept(name, video); return }
            "decline" -> { decline(); return }
        }
        setContent {
            AppTheme {
                IncomingScreen(name, video, group, busy, onAccept = { accept(name, video) }, onDecline = { decline() })
            }
        }
    }

    private fun accept(name: String, video: Boolean) {
        if (busy) return
        busy = true
        // stop the ringing notification only; this screen stays until the call screen is open
        Push.stopRinging(this, callId)
        setContent { AppTheme { JoiningScreen(name) } }
        if (Build.VERSION.SDK_INT >= 26) getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(this, null)
        val id = callId
        val app = applicationContext
        // app-wide scope: joining must finish even if this screen goes away
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            try {
                val info = Api.answerAndJoin(id)
                CallActivity.open(app, info, video, CallLink(id, outgoing = false, names = listOf(name)))
            } catch (e: Exception) {
                Toast.makeText(app, errText(e), Toast.LENGTH_LONG).show()
            }
            if (!isFinishing) finish()
        }
    }

    private fun decline() {
        val id = callId
        Push.stopRinging(this, id)
        CoroutineScope(Dispatchers.IO).launch { try { Api.callAnswer(id, false) } catch (_: Exception) {} }
        finish()
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        super.onDestroy()
    }
}

@Composable
fun JoiningScreen(name: String) {
    Column(Modifier.fillMaxSize().background(NightGradient), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(120.dp).clip(CircleShape).background(AccentGradient), contentAlignment = Alignment.Center) {
            Text(name.trim().take(1).uppercase(), color = Night, fontSize = 52.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(18.dp))
        Text(name, color = Ivory, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))
        CircularProgressIndicator(color = AccentLight)
        Spacer(Modifier.height(10.dp))
        Text(L.t("joiningCall"), color = AccentLight)
    }
}

@Composable
fun IncomingScreen(name: String, video: Boolean, group: Boolean, busy: Boolean, onAccept: () -> Unit, onDecline: () -> Unit) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val s by pulse.animateFloat(1f, 1.12f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "s")
    Column(
        Modifier.fillMaxSize().background(NightGradient).systemBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(40.dp))
        Logo(64.dp)
        Spacer(Modifier.height(10.dp))
        Text(L.t(if (video) "incomingVideo" else "incomingAudio") + if (group) " · ${L.t("groupCall")}" else "", color = AccentLight, fontSize = 15.sp)
        Spacer(Modifier.weight(1f))
        Box(Modifier.scale(s).size(140.dp).clip(CircleShape).background(AccentGradient), contentAlignment = Alignment.Center) {
            Text(name.trim().take(1).uppercase(), color = Night, fontSize = 60.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(20.dp))
        Text(name, color = Ivory, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(L.t("app"), color = Color(0x99FFFFFF), fontSize = 14.sp)
        Spacer(Modifier.weight(1.2f))
        if (busy) CircularProgressIndicator(color = AccentLight)
        else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RoundAction(Icons.Filled.CallEnd, L.t("decline"), LiveRed, 1f, onDecline)
            RoundAction(if (video) Icons.Filled.Videocam else Icons.Filled.Call, L.t("accept"), Color(0xFF1FA463), s, onAccept)
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun RoundAction(icon: ImageVector, label: String, color: Color, scale: Float, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.scale(scale).size(76.dp).clip(CircleShape).background(color).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(8.dp)); Text(label, color = Ivory)
    }
}
