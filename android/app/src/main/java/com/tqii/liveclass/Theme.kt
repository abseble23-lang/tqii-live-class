package com.tqii.liveclass

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---- TQII palette (same glossy blue as the website) ----
val Navy = Color(0xFF0E183A)
val Navy2 = Color(0xFF16265C)
val Navy3 = Color(0xFF263B82)
val Blue = Color(0xFF2563EB)
val Sky = Color(0xFFBCD7FF)
val BlueDeep = Color(0xFF1D4ED8)
val BlueSoft = Color(0xFFE4EDFF)
val Mist = Color(0xFFF3F6FF)
val Line = Color(0xFFDCE5FA)
val Ink = Color(0xFF0D1B3E)
val Muted = Color(0xFF5A6684)
val LiveRed = Color(0xFFDC2F3C)
val Success = Color(0xFF12834A)
val Amber = Color(0xFF9A5B00)

val ToneBlue = Brush.verticalGradient(listOf(Color(0xFF5AA2FF), Color(0xFF2F6DF0), Color(0xFF1D4ED8)))
val ToneNavy = Brush.verticalGradient(listOf(Color(0xFF4A6FD0), Color(0xFF1E3A8A), Color(0xFF0E183A)))
val ToneGreen = Brush.verticalGradient(listOf(Color(0xFF4CCB8A), Color(0xFF1C9E5F), Color(0xFF0F7A45)))
val ToneGold = Brush.verticalGradient(listOf(Color(0xFFFFCB5C), Color(0xFFE5A21F), Color(0xFFB26B00)))
val ToneViolet = Brush.verticalGradient(listOf(Color(0xFF9A8BFF), Color(0xFF5B4BE0), Color(0xFF3F2FB8)))
val ToneCyan = Brush.verticalGradient(listOf(Color(0xFF5AD6F7), Color(0xFF22A8E8), Color(0xFF1277C9)))
val ToneRed = Brush.verticalGradient(listOf(Color(0xFFFF8088), Color(0xFFDC2F3C), Color(0xFFA81E24)))
private val ToneOff = Brush.verticalGradient(listOf(Color(0xFFC9D3E8), Color(0xFFB4C0DA)))
private val AVATAR_TONES = listOf(ToneBlue, ToneCyan, ToneViolet, ToneNavy, ToneGreen)

val BlueGradient = ToneBlue
val DeepGradient = Brush.verticalGradient(listOf(Color(0xFF1E3A8A), Color(0xFF14245A), Navy))
val HeaderGradient = Brush.linearGradient(listOf(Color(0xFF4F8CFF), Color(0xFF2450BE), Color(0xFF17307A)))
val CardNavy = Brush.linearGradient(listOf(Color(0xFF3A62C8), Color(0xFF1E3A8A), Navy))

val Head = FontFamily(Font(R.font.anek_semibold, FontWeight.SemiBold), Font(R.font.anek_bold, FontWeight.Bold))
val Body = FontFamily(Font(R.font.noto_regular, FontWeight.Normal), Font(R.font.noto_semibold, FontWeight.SemiBold), Font(R.font.noto_semibold, FontWeight.Bold))

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    // No fixed line heights: Bangla letters are tall, a fixed height would cut or overlap them.
    fun t(size: Int, w: FontWeight = FontWeight.Normal, f: FontFamily = Body) = TextStyle(fontFamily = f, fontSize = size.sp, fontWeight = w)
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Blue, onPrimary = Color.White,
            primaryContainer = BlueSoft, onPrimaryContainer = Ink,
            secondary = BlueDeep, onSecondary = Color.White,
            background = Mist, onBackground = Ink,
            surface = Color.White, onSurface = Ink, surfaceVariant = Color(0xFFEAF0FF), onSurfaceVariant = Muted,
            outline = Color(0xFFC5D2EF), error = LiveRed
        ),
        typography = Typography(
            headlineSmall = t(22, FontWeight.Bold, Head), titleLarge = t(22, FontWeight.Bold, Head), titleMedium = t(17, FontWeight.SemiBold, Head),
            bodyLarge = t(16), bodyMedium = t(14), bodySmall = t(12),
            labelLarge = t(14, FontWeight.SemiBold), labelMedium = t(12, FontWeight.SemiBold), labelSmall = t(11, FontWeight.SemiBold),
        ),
        content = {
            // Very large phone letters grow the pages only this far, so names and buttons still fit.
            val dn = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(dn.density, minOf(dn.fontScale, 1.15f)), content = content)
        }
    )
}

/** Heading text in the brand font. */
@Composable
fun Title(text: String, modifier: Modifier = Modifier, size: TextUnit = 17.sp, color: Color = Ink, maxLines: Int = 2, align: TextAlign? = null) =
    Text(text, modifier, color = color, fontSize = size, lineHeight = size * 1.35f, fontWeight = FontWeight.Bold, fontFamily = Head, maxLines = maxLines, overflow = TextOverflow.Ellipsis, textAlign = align)

/** Tap with a small press-in movement. */
@Composable
fun Modifier.tap(enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    val down by src.collectIsPressedAsState()
    val s by animateFloatAsState(if (down) 0.96f else 1f, label = "tap")
    return this.graphicsLayer { scaleX = s; scaleY = s }.clickable(src, indication = null, enabled = enabled, onClick = onClick)
}

/** Glossy surface: colour, a soft light on the upper half and a thin bright edge. */
fun Modifier.gloss(tone: Brush, radius: Dp, lift: Dp = 6.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return this.shadow(lift, shape, ambientColor = BlueDeep, spotColor = BlueDeep).clip(shape).background(tone)
        .drawWithCache {
            val inset = 2.dp.toPx()
            val r = CornerRadius((radius.toPx() - inset).coerceIn(0f, size.minDimension / 2))
            val shine = Brush.verticalGradient(listOf(Color(0x66FFFFFF), Color(0x0DFFFFFF)), 0f, size.height * 0.5f)
            onDrawBehind { drawRoundRect(shine, Offset(inset, inset), Size(size.width - inset * 2, size.height * 0.5f - inset), r) }
        }
        .border(1.dp, Color(0x40FFFFFF), shape)
}

/** White card surface. */
fun Modifier.panel(radius: Dp = 20.dp, edge: Color = Line): Modifier {
    val shape = RoundedCornerShape(radius)
    return this.shadow(5.dp, shape, ambientColor = Color(0x332563EB), spotColor = Color(0x552563EB)).clip(shape).background(Color.White).border(1.dp, edge, shape)
}

@Composable
fun Logo(size: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.logo), contentDescription = "TQII", modifier = modifier.size(size))
}

/** Pale "اقرأ" behind blue areas. */
@Composable
fun BoxScope.Watermark(alpha: Float = 0.10f, align: Alignment = Alignment.CenterEnd) {
    Image(painterResource(R.drawable.iqra), null, Modifier.matchParentSize(), alignment = align, contentScale = ContentScale.FillHeight, alpha = alpha)
}

/** Blue rounded header of every screen. */
@Composable
fun BrandHeader(
    title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, above: String? = null,
    lead: (@Composable () -> Unit)? = null, below: (@Composable ColumnScope.() -> Unit)? = null, corner: Dp = 26.dp, lines: Int = 1, actions: @Composable RowScope.() -> Unit = {}
) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = corner, bottomEnd = corner)).background(HeaderGradient)) {
        Watermark()
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) { HeadButton(Icons.AutoMirrored.Rounded.ArrowBack, tr("পেছনে", "Back"), onBack); Spacer(Modifier.width(10.dp)) }
                if (lead != null) { lead(); Spacer(Modifier.width(10.dp)) } else if (onBack == null) { Logo(44.dp); Spacer(Modifier.width(10.dp)) }
                Column(Modifier.weight(1f)) {
                    if (above != null) Text(above, color = Sky, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Title(title, size = if (lines > 1) 16.sp else 18.sp, color = Color.White, maxLines = lines)
                    if (!subtitle.isNullOrBlank()) Text(subtitle, color = Sky, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
            }
            below?.invoke(this)
        }
    }
}

/** Small see-through button on blue headers. */
@Composable
fun HeadButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(13.dp)
    Box(
        Modifier.size(42.dp).clip(shape).background(Color(0x26FFFFFF)).border(1.dp, Color(0x40FFFFFF), shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(21.dp)) }
}

@Composable
fun MainButton(
    text: String, modifier: Modifier = Modifier, enabled: Boolean = true, loading: Boolean = false,
    icon: ImageVector? = null, tone: Brush = ToneBlue, onClick: () -> Unit
) {
    Box(
        modifier.tap(enabled && !loading, onClick).defaultMinSize(minHeight = 46.dp).gloss(if (enabled) tone else ToneOff, 16.dp, if (enabled) 7.dp else 0.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
        else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(19.dp)); Spacer(Modifier.width(7.dp)) }
            Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontFamily = Head, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Light second button. */
@Composable
fun SoftButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, color: Color = BlueDeep, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.tap(onClick = onClick).defaultMinSize(minHeight = 44.dp).clip(shape)
            .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFE8F0FF)))).border(1.dp, Color(0xFFCBDAF8), shape).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) { Icon(icon, null, tint = color, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(7.dp)) }
        Text(text, color = color, fontWeight = FontWeight.SemiBold, fontFamily = Head, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Small square glossy button with only an icon. */
@Composable
fun IconTile(icon: ImageVector, label: String, tone: Brush? = null, size: Dp = 44.dp, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.tap(onClick = onClick).size(size).then(
            if (tone != null) Modifier.gloss(tone, 14.dp, 4.dp)
            else Modifier.clip(shape).background(Brush.verticalGradient(listOf(Color.White, Color(0xFFE8F0FF)))).border(1.dp, Color(0xFFCBDAF8), shape)
        ), contentAlignment = Alignment.Center
    ) { Icon(icon, label, tint = if (tone != null) Color.White else BlueDeep, modifier = Modifier.size(size * 0.46f)) }
}

/** Glossy icon with a name under it, used in the home grids. */
@Composable
fun GridTile(icon: ImageVector, label: String, tone: Brush, modifier: Modifier = Modifier, badge: Int = 0, onClick: () -> Unit) {
    Column(modifier.tap(onClick = onClick).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            Box(Modifier.padding(4.dp).size(56.dp).gloss(tone, 17.dp), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(27.dp)) }
            if (badge > 0) Badge(badge, Modifier.align(Alignment.TopEnd))
        }
        Spacer(Modifier.height(2.dp))
        Text(label, Modifier.padding(horizontal = 3.dp), color = Ink, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = Head, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Badge(n: Int, modifier: Modifier = Modifier, color: Color = LiveRed) {
    Box(
        modifier.defaultMinSize(20.dp, 20.dp).clip(RoundedCornerShape(50)).background(color).border(1.5.dp, Color.White, RoundedCornerShape(50)).padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center
    ) { Text(if (n > 9) num("9") + "+" else num(n), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun Chip(text: String, selected: Boolean, modifier: Modifier = Modifier, tone: Brush = ToneBlue, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.tap(onClick = onClick).then(
            if (selected) Modifier.gloss(tone, 12.dp, 3.dp) else Modifier.clip(shape).background(Color.White).border(1.dp, Color(0xFFCBDAF8), shape)
        ).padding(horizontal = 13.dp, vertical = 8.dp), contentAlignment = Alignment.Center
    ) { Text(text, color = if (selected) Color.White else Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = Head, textAlign = TextAlign.Center) }
}

/** Joined tabs, one of them glossy. */
@Composable
fun Segments(labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(Color(0xFFE1E9FB)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { i, l ->
            Box(
                Modifier.weight(1f).tap { onPick(i) }.then(if (i == selected) Modifier.gloss(ToneBlue, 13.dp, 3.dp) else Modifier).padding(vertical = 9.dp, horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) { Text(l, color = if (i == selected) Color.White else Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = Head, maxLines = 1) }
        }
    }
}

enum class Tone(val bg: Color, val fg: Color) {
    OK(Color(0xFFDDF5E7), Color(0xFF0C6B3A)), WAIT(Color(0xFFFFF0CF), Color(0xFF8A5200)), BAD(Color(0xFFFFE1E3), Color(0xFFB01E2A)),
    INFO(Color(0xFFE1EBFF), Color(0xFF1C49C2)), GRAY(Color(0xFFE9EDF6), Color(0xFF4F5B78))
}

@Composable
fun Pill(text: String, tone: Tone = Tone.INFO, modifier: Modifier = Modifier) {
    Text(
        text, modifier.clip(RoundedCornerShape(50)).background(tone.bg).padding(horizontal = 10.dp, vertical = 3.dp),
        color = tone.fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
    )
}

@Composable
fun InitialAvatar(name: String, size: Dp = 44.dp, tone: Brush? = null) {
    val letter = name.trim().removePrefix("উস্তাযা").removePrefix("উস্তাদ").removePrefix("উস্তায").trim().take(1).uppercase()
    Box(
        Modifier.size(size).gloss(tone ?: AVATAR_TONES[(name.hashCode() and 0x7fffffff) % AVATAR_TONES.size], size * 0.3f, 3.dp),
        contentAlignment = Alignment.Center
    ) { Text(letter, color = Color.White, fontWeight = FontWeight.Bold, fontFamily = Head, fontSize = (size.value * 0.42f).sp) }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, side: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Title(text, Modifier.weight(1f), size = 18.sp)
        side?.invoke()
    }
}

@Composable
fun AppCard(modifier: Modifier = Modifier, edge: Color = Line, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().panel(edge = edge).padding(16.dp), content = content)
}

/** One thin progress line. */
@Composable
fun Bar(part: Float, modifier: Modifier = Modifier, tone: Brush = Brush.horizontalGradient(listOf(Color(0xFF1E3A8A), Color(0xFF4F8CFF)))) {
    Box(modifier.height(8.dp).clip(RoundedCornerShape(50)).background(Color(0xFFE3EAF9))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(part.coerceIn(0f, 1f)).clip(RoundedCornerShape(50)).background(tone))
    }
}

/** Bottom bar with one raised button in the middle. */
data class NavItem(val key: String, val label: String, val icon: ImageVector, val badge: Int = 0)

@Composable
fun BottomBar(items: List<NavItem>, selected: String, center: Int = 2, onPick: (String) -> Unit) {
    Box(Modifier.fillMaxWidth().background(Mist).navigationBarsPadding().padding(start = 10.dp, end = 10.dp, bottom = 8.dp)) {
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(66.dp).panel(24.dp))
        Row(Modifier.fillMaxWidth().height(84.dp), verticalAlignment = Alignment.Bottom) {
            items.forEachIndexed { i, it ->
                val on = it.key == selected
                val mid = i == center && items.size > 2
                Column(Modifier.weight(1f).fillMaxHeight().tap { onPick(it.key) }.padding(bottom = 7.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    Box {
                        if (mid) Box(Modifier.size(52.dp).gloss(if (on) ToneNavy else ToneBlue, 17.dp, 8.dp), contentAlignment = Alignment.Center) { Icon(it.icon, null, tint = Color.White, modifier = Modifier.size(26.dp)) }
                        else Box(Modifier.size(50.dp, 32.dp).clip(RoundedCornerShape(12.dp)).background(if (on) BlueSoft else Color.Transparent), contentAlignment = Alignment.Center) {
                            Icon(it.icon, null, tint = if (on) BlueDeep else Muted, modifier = Modifier.size(23.dp))
                        }
                        if (it.badge > 0) Badge(it.badge, Modifier.align(Alignment.TopEnd))
                    }
                    Text(it.label, color = if (on) BlueDeep else Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun Loading(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().padding(36.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Blue) }

@Composable
fun Note(text: String, tone: Tone = Tone.INFO, modifier: Modifier = Modifier) {
    Text(text, modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(tone.bg).padding(horizontal = 14.dp, vertical = 10.dp), color = tone.fg, fontSize = 13.sp)
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Blue, unfocusedBorderColor = Color(0xFFCBDAF8), focusedLabelColor = BlueDeep, unfocusedLabelColor = Muted,
    cursorColor = BlueDeep, focusedContainerColor = Color.White, unfocusedContainerColor = Color.White, focusedTextColor = Ink, unfocusedTextColor = Ink
)

