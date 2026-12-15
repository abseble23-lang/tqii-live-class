package com.alapon.meet

import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---- আলাপন palette: deep teal night + mint ----
val Night = Color(0xFF0A1A1C)
val Night2 = Color(0xFF12272A)
val Night3 = Color(0xFF1C373B)
val Accent = Color(0xFF22C59D)
val AccentLight = Color(0xFF6FE8C8)
val AccentDeep = Color(0xFF128A6D)
val AccentSoft = Color(0xFFE2F6EF)
val Ivory = Color(0xFFF5FAF8)
val Line = Color(0xFFDCEAE5)
val Ink = Color(0xFF0F1E20)
val Muted = Color(0xFF5F7270)
val LiveRed = Color(0xFFE5484D)
val Amber = Color(0xFFF5B83D)

val AccentGradient = Brush.linearGradient(listOf(AccentLight, Accent, AccentDeep))
val NightGradient = Brush.verticalGradient(listOf(Color(0xFF050E0F), Night2))

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = AccentDeep, onPrimary = Color.White,
            primaryContainer = AccentSoft, onPrimaryContainer = Ink,
            secondary = Accent, onSecondary = Night,
            background = Ivory, onBackground = Ink,
            surface = Color.White, onSurface = Ink, surfaceVariant = Color(0xFFEDF4F1),
            outline = Color(0xFFC9DAD4), error = LiveRed
        ),
        typography = Typography(
            titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp),
            titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp),
        ),
        content = content
    )
}

@Composable
fun Logo(size: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.logo), contentDescription = L.t("app"), modifier = modifier.size(size))
}

@Composable
fun BrandHeader(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Box(Modifier.fillMaxWidth().background(NightGradient).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = if (onBack != null) 2.dp else 14.dp, end = 6.dp, top = 10.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Ivory)
                }
            } else Logo(42.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Ivory, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                subtitle?.let { Text(it, color = AccentLight, fontSize = 12.sp, maxLines = 1) }
            }
            actions()
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).background(AccentGradient))
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, loading: Boolean = false,
                  icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    Box(
        modifier.height(54.dp).clip(RoundedCornerShape(16.dp))
            .background(if (enabled) AccentGradient else Brush.linearGradient(listOf(Color(0xFFCAD6D2), Color(0xFFCAD6D2))))
            .clickable(enabled = enabled && !loading, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(22.dp), color = Night, strokeWidth = 2.dp)
        else Row(verticalAlignment = Alignment.CenterVertically) {
            icon?.let { Icon(it, null, tint = Night, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
            Text(text, color = Night, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
    }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, loading: Boolean = false,
                    icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    Box(
        modifier.height(54.dp).clip(RoundedCornerShape(16.dp)).background(Night)
            .clickable(enabled = enabled && !loading, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(22.dp), color = AccentLight, strokeWidth = 2.dp)
        else Row(verticalAlignment = Alignment.CenterVertically) {
            icon?.let { Icon(it, null, tint = AccentLight, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
            Text(text, color = Ivory, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
    }
}

@Composable
fun InitialAvatar(name: String, size: Dp = 40.dp, dark: Boolean = false) {
    Box(
        Modifier.size(size).clip(CircleShape).background(if (dark) Night else AccentSoft),
        contentAlignment = Alignment.Center
    ) {
        Text(name.trim().take(1).uppercase(), color = if (dark) AccentLight else AccentDeep, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.42f).sp)
    }
}

@Composable
fun StatusPill(text: String, color: Color) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun AppCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier, shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(0.dp),
        border = BorderStroke(1.dp, Line)
    ) { Column(Modifier.padding(16.dp), content = content) }
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AccentDeep, unfocusedBorderColor = Color(0xFFC9DAD4),
    focusedLabelColor = AccentDeep, cursorColor = AccentDeep,
    focusedContainerColor = Color.White, unfocusedContainerColor = Color.White
)
