package com.tqii.liveclass

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * What a teacher or student writes about themselves, with their own picture; the same card as in the website's panels.
 * It never changes the institute's own records.
 */
fun ownName(d: LiveData, official: String): String = d.panel?.optJSONObject("mine")?.str("name") ?: official

/** The person's own picture, or the first letter; pressing it opens the profile. */
@Composable
fun OwnFace(d: LiveData, name: String, size: Dp, onClick: (() -> Unit)?) {
    val at = d.panel?.optJSONObject("mine")?.str("photo")
    var face by remember(at) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(at) { if (at != null) face = try { withContext(Dispatchers.IO) { Site.face(at).let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } } } catch (e: Exception) { e.pass(); null } }
    Box(if (onClick != null) Modifier.tap(onClick = onClick) else Modifier) {
        val f = face
        if (f != null) Image(f, tr("আমার ছবি", "My picture"), Modifier.size(size).clip(CircleShape).border(2.dp, Color.White, CircleShape), contentScale = ContentScale.Crop) else InitialAvatar(name, size)
        if (onClick != null) Box(Modifier.align(Alignment.BottomEnd).size(19.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Edit, tr("আমার প্রোফাইল", "My profile"), tint = BlueDeep, modifier = Modifier.size(12.dp)) }
    }
}

/** A chosen picture the right way up and not larger than needed. */
fun uprightPicture(bytes: ByteArray): Bitmap? = try {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    var n = 1; while (minOf(o.outWidth, o.outHeight) / (n * 2) >= 900) n *= 2
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = n })?.let { b ->
        val turn = try { when (ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f } } catch (_: Exception) { 0f }
        if (turn == 0f) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(turn) }, true)
    }
} catch (_: Throwable) { null }

/** The picture inside a square frame of [box] pixels: moved and made larger, but always filling the frame. */
data class Framed(val pic: Bitmap, val box: Float, val x: Float, val y: Float, val zoom: Float) {
    val k get() = box / minOf(pic.width, pic.height) * zoom
    val w get() = pic.width * k
    val h get() = pic.height * k
    fun inside() = copy(x = x.coerceIn(minOf(0f, box - w), 0f), y = y.coerceIn(minOf(0f, box - h), 0f))
    fun zoomed(z: Float): Framed { val n = z.coerceIn(1f, 3f); val r = n / zoom; val m = box / 2; return copy(zoom = n, x = m - (m - x) * r, y = m - (m - y) * r).inside() }
    fun moved(dx: Float, dy: Float) = copy(x = x + dx, y = y + dy).inside()
    fun jpeg(side: Int = 400): ByteArray {
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888); val f = side / box
        Canvas(out).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(pic, Matrix().apply { postScale(k * f, k * f); postTranslate(x * f, y * f) }, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)) }
        for (q in listOf(88, 75, 60)) { val b = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray(); if (b.size < 110_000 || q == 60) return b }
        return ByteArray(0)
    }
    companion object {
        /** Faces are mostly in the upper part of a picture. */
        fun of(pic: Bitmap, box: Float) = Framed(pic, box, 0f, 0f, 1f).let { it.copy(x = (box - it.w) / 2, y = (box - it.h) * 0.3f).inside() }
    }
}

@Composable
fun CardPage(d: LiveData, nav: Nav) {
    val p = d.panel
    val title = tr("আমার প্রোফাইল", "My profile")
    if (p == null || p.optJSONObject("mine") == null) { Page(title, onBack = nav.back) { item { PanelMissing(d) } }; return }
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val teacher = d.kind == "teacher"
    val official = ((if (teacher) p.str("honor")?.plus(" ") else null) ?: "") + (d.me?.name ?: "")
    val was = remember { p.sub("mine") }
    val words = remember { mutableStateMapOf<String, String>().apply { listOf("name", "skill", "work", "place", "about").forEach { put(it, was.str(it) ?: "") } } }
    val boxDp = 176.dp; val box = with(LocalDensity.current) { boxDp.toPx() }
    var shot by remember { mutableStateOf<Framed?>(null) }
    var removed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val has = p.sub("mine").str("photo") != null && !removed
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val b = withContext(Dispatchers.IO) { try { readPicked(ctx, uri)?.let { uprightPicture(it.bytes) } } catch (_: Exception) { null } }
            if (b == null) msg = false to tr("এই ছবিটা খোলা যায়নি। অন্য একটা ছবি দিন।", "This picture could not be opened. Choose another one.") else { msg = null; shot = Framed.of(b, box) }
        }
    }
    fun save() {
        busy = true; msg = null
        scope.launch {
            msg = try {
                val body = JSONObject(words.toMap())
                val s = shot
                if (s != null) body.put("photo", withContext(Dispatchers.Default) { Base64.encodeToString(s.jpeg(), Base64.NO_WRAP) }) else if (removed) body.put("photo", "")
                val r = Site.saveCard(body)
                r.optJSONObject("card")?.let { c -> d.panel = JSONObject((d.panel ?: p).toString()).put("mine", c); shot = null; removed = false }
                r.optBoolean("ok") to (r.str("message") ?: "")
            } catch (e: Exception) { e.pass(); false to tr("সেভ হয়নি। ইন্টারনেট দেখে আবার চেষ্টা করুন।", "Not saved. Check the internet and try again.") }
            busy = false
        }
    }
    Page(title, onBack = nav.back) {
        item {
            Column(Modifier.fillMaxWidth().panel().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val s = shot
                if (s != null) {
                    val img = remember(s.pic) { s.pic.asImageBitmap() }
                    Box(Modifier.size(boxDp).clip(CircleShape).background(BlueSoft).pointerInput(s.pic) {
                        detectTransformGestures { _, pan, z, _ -> shot = shot?.let { it.zoomed(it.zoom * z).moved(pan.x, pan.y) } }
                    }.drawBehind { drawImage(img, dstOffset = IntOffset(s.x.toInt(), s.y.toInt()), dstSize = IntSize(s.w.toInt() + 1, s.h.toInt() + 1), filterQuality = FilterQuality.High) })
                    Text(tr("আঙুল দিয়ে ছবি সরান, নিচের দাগ টেনে বড় করুন", "Move the picture with a finger, drag the line to enlarge it"), color = Muted, fontSize = 13.sp)
                    Slider(s.zoom, { z -> shot = shot?.zoomed(z) }, Modifier.fillMaxWidth(0.85f), valueRange = 1f..3f, colors = SliderDefaults.colors(thumbColor = BlueDeep, activeTrackColor = BlueDeep, inactiveTrackColor = BlueSoft))
                } else if (has) OwnFace(d, official, boxDp, null) else InitialAvatar(words["name"].orEmpty().ifBlank { official }, 120.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SoftButton(if (has || s != null) tr("অন্য ছবি দিন", "Change picture") else tr("ছবি দিন", "Add a picture"), icon = Icons.Rounded.Image) { picker.launch("image/*") }
                    if (has || s != null) SoftButton(if (s != null) tr("বাদ দিন", "Cancel") else tr("ছবি সরান", "Remove"), color = LiveRed) { if (s != null) shot = null else removed = true }
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().panel().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
                @Composable fun field(k: String, max: Int, label: String, hint: String, lines: Int = 1) = Field(label, words[k].orEmpty(), max, lines, hint) { words[k] = it }
                field("name", 60, tr("যে নামে দেখতে চান", "Name to show"), official)
                if (teacher) field("skill", 200, tr("যোগ্যতা", "Qualification"), tr("যেমন: হাফেজ, দাওরায়ে হাদিস", "e.g. Hafiz, Dawra-e-Hadith"))
                if (teacher) field("work", 80, tr("পেশা", "Profession"), tr("যেমন: কোরআন শিক্ষক", "e.g. Quran teacher"))
                else field("work", 80, tr("পেশা বা পড়াশোনা", "Work or studies"), tr("যেমন: ছাত্র, চাকরিজীবী", "e.g. pupil, employee"))
                field("place", 80, tr("কোথায় থাকেন", "Where you live"), tr("যেমন: রিয়াদ, সৌদি আরব", "e.g. Riyadh, Saudi Arabia"))
                field("about", 300, tr("নিজের সম্পর্কে", "About me"), "", 3)
            }
        }
        item { Note(tr("এখানে যা বদলাবেন তা শুধু আপনার প্রোফাইলে দেখাবে। প্রতিষ্ঠানের খাতায় আপনার নাম আগের মতোই থাকবে: ", "Changes here show only on your profile. In the institute's records your name stays: ") + official) }
        msg?.let { m -> item { Note(m.second, if (m.first) Tone.OK else Tone.BAD) } }
        item { MainButton(tr("সেভ করুন", "Save"), Modifier.fillMaxWidth(), loading = busy) { save() } }
    }
}
