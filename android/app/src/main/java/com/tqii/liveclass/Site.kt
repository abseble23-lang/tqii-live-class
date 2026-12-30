package com.tqii.liveclass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID

// ---- reading JSON ----
/** Lets a stopped screen stop its work, instead of showing that as an internet error. */
fun Exception.pass() { if (this is kotlinx.coroutines.CancellationException) throw this }

fun JSONObject.str(k: String): String? = if (has(k) && !isNull(k)) optString(k).takeIf { it.isNotBlank() } else null
fun JSONObject.dbl(k: String): Double? = if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() } else null
fun JSONObject.rows(k: String): List<JSONObject> = optJSONArray(k).rows()
fun JSONObject.sub(k: String): JSONObject = optJSONObject(k) ?: JSONObject()
fun JSONArray?.rows(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/** Signals that something new arrived, so open screens refresh at once. */
object Live {
    var office by mutableIntStateOf(0)
    var group by mutableIntStateOf(0)
    var alerts by mutableIntStateOf(0)
    var calls by mutableIntStateOf(0)
    /** The chat that is on screen now ("office:<person>" or "group:<id>"); it needs no notification. */
    @Volatile var openChat: String? = null
}

data class Talk(
    val people: List<JSONObject>, val groups: List<JSONObject>, val alerts: Int, val call: JSONObject?
) { val unread get() = people.sumOf { it.optInt("unread") } + groups.sumOf { it.optInt("unread") } }

data class MeetSession(val id: String, val callId: String, val name: String, val phone: String, val pass: String, val token: String, val expires: Long) {
    val link get() = "${Site.HOME}/meet/$token#$pass"
}

/** The TQII website's own pages as data, and the office talk (calls, messages, groups, interviews). */
object Site {
    const val HOME = "https://talimulquraninstitute.com"
    private val JSON = "application/json".toMediaType()
    private var dir: File? = null

    fun init(ctx: Context) { dir = File(ctx.filesDir, "last").apply { mkdirs() } }
    fun clear() { dir?.listFiles()?.forEach { it.delete() } }

    /** What was shown last time, so the app opens at once; fresh data replaces it. */
    suspend fun last(name: String): JSONObject? = withContext(Dispatchers.IO) {
        try { JSONObject(File(dir, "$name-${Api.userId}").readText()) } catch (_: Exception) { null }
    }

    private suspend fun call(path: String, body: JSONObject?): JSONObject {
        suspend fun once(): JSONObject = withContext(Dispatchers.IO) {
            val b = Request.Builder().url("$HOME/api/app/$path").header("Authorization", "Bearer ${Api.token()}")
            if (body != null) b.post(body.toString().toRequestBody(JSON))
            Api.http.newCall(b.build()).execute().use { r ->
                val s = r.body?.string() ?: ""
                if (r.code != 400 && !r.isSuccessful) throw ApiException(r.code, "site ${r.code}")
                JSONObject(s)
            }
        }
        return try { once() } catch (e: ApiException) { if (e.code == 401) { Api.token(force = true); once() } else throw e }
    }

    suspend fun panel(kind: String, query: String = ""): JSONObject {
        val j = call(kind + query, null)
        if (query.isEmpty()) withContext(Dispatchers.IO) { try { File(dir, "$kind-${Api.userId}").writeText(j.toString()) } catch (_: Exception) {} }
        return j
    }

    /** A short-lived address of a book's file, for someone in this running call. */
    suspend fun bookUrl(key: String, call: String): String =
        call("books", JSONObject().put("key", key).put("call", call)).str("url") ?: throw ApiException(404, "book")
    /** The same for the student's own book, at any time. */
    suspend fun homeBookUrl(key: String): String = call("books", JSONObject().put("key", key).put("home", true)).str("url") ?: throw ApiException(404, "book")
    /** Keeps a page for every device: "class" where the class stands, "home" where the student stopped at home, "choose" the own book. */
    suspend fun keepPage(place: String, key: String, page: Int, call: String = "") {
        call("books", JSONObject().put("place", place).put("key", key).put("page", page).apply { if (call.isNotEmpty()) put("call", call) })
    }

    /** One's own profile card: saves it and returns the answer with the card as it stands now. */
    suspend fun saveCard(body: JSONObject): JSONObject = call("card", body)
    /** A profile picture by its address in the card; kept on the phone until a new one is chosen. */
    suspend fun face(path: String): ByteArray = withContext(Dispatchers.IO) {
        require(path.startsWith("/api/app/card/photo/"))
        val f = File(dir, "face-" + path.filter { it.isLetterOrDigit() })
        if (f.length() > 0) return@withContext f.readBytes()
        Api.http.newCall(Request.Builder().url(HOME + path).header("Authorization", "Bearer ${Api.token()}").build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiException(r.code, "face ${r.code}")
            (r.body?.bytes() ?: ByteArray(0)).also { b -> dir?.listFiles()?.filter { it.name.startsWith("face-") }?.forEach { it.delete() }; f.writeBytes(b) }
        }
    }

    /** Sends a form; returns (saved?, the website's own message). */
    suspend fun send(kind: String, body: JSONObject): Pair<Boolean, String> = call(kind, body).let { it.optBoolean("ok") to it.optString("message") }

    // ---------- office talk ----------
    private fun args(vararg p: Pair<String, Any?>) = JSONObject().apply { p.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }

    suspend fun talk(): Talk {
        val o = JSONObject(Api.rpc("app_inbox"))
        return Talk(o.rows("people"), o.rows("groups"), o.optInt("alerts"), o.optJSONObject("call"))
    }

    suspend fun startCall(peer: String?): String = Api.rpc("office_start_call", args("p_peer" to peer)).trim().trim('"')
    suspend fun heartbeat(call: String): JSONObject = JSONObject(Api.rpc("office_heartbeat", args("p_call" to call)))
    suspend fun leave(call: String) { Api.rpc("office_leave", args("p_call" to call)) }

    /** A stable number for the list, made from the database id. */
    private fun key(s: String) = UUID.nameUUIDFromBytes(s.toByteArray()).mostSignificantBits

    private fun msg(o: JSONObject, mine: Boolean, tag: String? = null, seen: Int = -1) = ChatMsg(
        key(o.optString("id")), "", o.optString("id"), if (mine) Api.userId ?: "" else "peer", o.str("body"),
        o.str("file_path"), o.str("file_name"), o.str("file_type"), o.optLong("file_size"), Api.parseTime(o.optString("created_at")), tag, seen
    )

    suspend fun thread(peer: String?): List<ChatMsg> {
        val sup = Api.me?.isSuper == true
        return JSONArray(Api.rpc("office_thread", args("p_profile" to peer, "p_limit" to 150))).rows()
            .map { msg(it, it.optBoolean("from_office") == sup, it.str("topic")?.let(::topicName)) }
    }

    /** Finished calls with this person, shown between the messages. fileSize = minutes talked. */
    suspend fun calls(peer: String): List<ChatMsg> =
        JSONArray(Api.rest("GET", "office_calls?select=*&kind=eq.direct&peer_profile=eq.$peer&status=not.in.(ringing,active)&order=created_at.desc&limit=30")).rows().map { o ->
            val from = o.str("answered_at")?.let(Api::parseTime) ?: 0
            val min = if (from > 0) maxOf(1, ((o.str("ended_at")?.let(Api::parseTime) ?: from) - from + 30_000) / 60_000) else 0
            ChatMsg(key("c" + o.optString("id")), "", "", o.optString("caller_id"), if (min > 0) tr("কল হয়েছে, ${num(min)} মি.", "Call, $min min") else tr("মিসড কল", "Missed call"),
                null, null, null, min, Api.parseTime(o.optString("created_at")), "call")
        }

    suspend fun write(peer: String?, body: String?, topic: String? = null, f: PickedFile? = null) {
        val path = f?.let { Api.upload("office/${peer ?: Api.userId}", it.name, it.mime, it.bytes) }
        Api.rpc("office_send", args("p_profile" to peer, "p_body" to body, "p_topic" to topic, "p_file_path" to path,
            "p_file_name" to f?.name, "p_file_type" to f?.mime, "p_file_size" to f?.bytes?.size))
    }

    // ---------- groups ----------
    /** Posts of a group, oldest first; tag "notice" marks a notice. */
    suspend fun posts(group: String): List<ChatMsg> {
        val list = JSONArray(Api.rest("GET", "broadcast_posts?select=*&group_id=eq.$group&order=created_at.desc&limit=100")).rows().reversed()
        val read = JSONArray(Api.rpc("group_read", args("p_group" to group)))
        val seen = (0 until read.length()).map { Api.parseTime(read.optString(it)) }
        val sup = Api.me?.isSuper == true
        return list.map { o ->
            val at = Api.parseTime(o.optString("created_at"))
            msg(o, sup, if (o.optBoolean("is_notice")) "notice" else null, if (sup) seen.count { it >= at } else -1)
        }
    }

    suspend fun post(group: String, body: String?, notice: Boolean, f: PickedFile? = null) {
        val path = f?.let { Api.upload("group/$group", it.name, it.mime, it.bytes) }
        Api.rpc("group_post", args("p_group" to group, "p_body" to body, "p_notice" to notice, "p_file_path" to path,
            "p_file_name" to f?.name, "p_file_type" to f?.mime, "p_file_size" to f?.bytes?.size))
    }

    suspend fun deletePost(id: String) { Api.rpc("group_post_delete", args("p_id" to id)) }
    suspend fun saveGroup(id: String?, name: String, all: Boolean, members: Collection<String>) {
        Api.rpc("group_save", args("p_id" to id, "p_name" to name, "p_all_teachers" to all, "p_members" to JSONArray(members)))
    }
    /** Every group's rule and everybody with a login, sorted into the four audiences. */
    suspend fun groupBook(): GroupBook = JSONObject(Api.rpc("group_book")).let { o ->
        GroupBook(
            o.getJSONArray("rules").rows().associate { it.getString("id") to GroupRule(it.getString("audience"), it.str("gender"), it.optBoolean("everyone")) },
            o.getJSONArray("people").rows().map { GroupPerson(it.getString("id"), it.optString("name"), it.getString("audience"), it.str("gender"), if (it.isNull("age")) null else it.optInt("age")) }
        )
    }
    suspend fun saveGroupFor(id: String?, name: String, audience: String, gender: String?, everyone: Boolean, members: Collection<String>) {
        Api.rpc("group_save_for", args("p_id" to id, "p_name" to name, "p_audience" to audience, "p_gender" to gender, "p_everyone" to everyone, "p_members" to JSONArray(members)))
    }
    suspend fun deleteGroup(id: String) { Api.rpc("group_delete", args("p_id" to id)) }
    suspend fun members(id: String): Set<String> =
        JSONArray(Api.rest("GET", "broadcast_group_members?select=profile_id&group_id=eq.$id")).rows().map { it.getString("profile_id") }.toSet()

    /** The call behind a panel page's "?k=class|office|meet&c=<id>"; null when it is over or not for this person. */
    suspend fun room(kind: String, id: String): JSONObject? {
        if (!Regex("[0-9a-fA-F-]{36}").matches(id)) return null
        val open = "status=in.(ringing,active)"
        val path = when (kind) {
            "class" -> "live_calls?select=teacher_id,student_id,caller_id,status&id=eq.$id&$open"
            "office" -> "office_calls?select=peer_profile,caller_id,status&kind=eq.direct&id=eq.$id&$open"
            "meet" -> "meet_sessions?select=guest_name&call_id=eq.$id&expires_at=gt.${Api.isoNow()}"
            else -> return null
        }
        return JSONArray(Api.rest("GET", path)).rows().firstOrNull()
    }

    // ---------- who may enter which classes ----------
    suspend fun watchList(): List<WatchClass> = JSONArray(Api.rpc("live_watch_list")).rows().map { o ->
        WatchClass(o.getString("student_id"), o.optString("student_name"), o.getString("teacher_id"), o.optString("teacher_name"),
            o.optJSONArray("class_days")?.let { a -> (0 until a.length()).map(a::getString) } ?: emptyList(), o.str("class_time")?.take(5), o.str("call_id"))
    }
    suspend fun accessBook(): AccessBook = JSONObject(Api.rpc("live_access_book")).let { o ->
        AccessBook(
            o.getJSONArray("people").rows().map { p -> AccessPerson(p.getString("id"), p.optString("name"), p.optString("kind") == "admin", p.str("gender"), p.str("teacher_id"), p.optBoolean("every"),
                p.getJSONArray("students").let { a -> (0 until a.length()).map(a::getString) }) },
            o.getJSONArray("classes").rows().map { c -> AccessClass(c.getString("id"), c.optString("name"), if (c.isNull("age")) null else c.optInt("age"), c.str("class_time")?.take(5), c.optString("teacher_id"), c.optString("teacher")) }
        )
    }
    suspend fun saveAccess(id: String, every: Boolean, students: Collection<String>) {
        Api.rpc("live_access_save", args("p_profile" to id, "p_every" to every, "p_students" to JSONArray(students)))
    }

    // ---------- supervision ----------
    suspend fun alerts(): List<JSONObject> = JSONArray(Api.rpc("class_alerts", args("p_limit" to 60))).rows()
    /** Teacher and student behind an alert, to open their chat. */
    suspend fun alertPair(id: String): Pair<String, String>? =
        JSONArray(Api.rest("GET", "class_time_alerts?select=teacher_id,student_id&id=eq.$id")).rows().firstOrNull()?.let { it.getString("teacher_id") to it.getString("student_id") }
    suspend fun reviewed(id: String?) { Api.rpc("class_alert_reviewed", args("p_id" to id)) }

    // ---------- interview ----------
    private fun meet(o: JSONObject) = MeetSession(o.getString("id"), o.getString("call_id"), o.optString("guest_name"), o.optString("guest_phone"),
        o.optString("passcode"), o.optString("token"), Api.parseTime(o.optString("expires_at")))

    suspend fun meets(): List<MeetSession> =
        JSONArray(Api.rest("GET", "meet_sessions?select=*&expires_at=gt.${Api.isoNow()}&order=created_at.desc")).rows().map(::meet)
    suspend fun meetCreate(name: String, phone: String, pass: String): MeetSession =
        meet(JSONObject(Api.rpc("meet_create", args("p_name" to name, "p_phone" to phone, "p_pass" to pass))))
    suspend fun meetEnd(id: String) { Api.rpc("meet_end", args("p_id" to id)) }
    suspend fun meetEndByCall(call: String) {
        JSONArray(Api.rest("GET", "meet_sessions?select=id&call_id=eq.$call")).rows().forEach { meetEnd(it.getString("id")) }
    }
}

val TOPICS = listOf("teacher", "complaint", "update", "other")
fun topicName(k: String) = when (k) {
    "teacher" -> tr("শিক্ষক বিষয়ে", "About the teacher"); "complaint" -> tr("অভিযোগ", "Complaint")
    "update" -> tr("জরুরি আপডেট", "Urgent update"); else -> tr("অন্যান্য", "Other")
}

private val WEEK = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")

/** Class time = 15 minutes before to 1 hour after the start, Bangladesh time (same rule as the server). */
fun isClassTime(c: Contact, now: Long = System.currentTimeMillis()): Boolean {
    val t = c.classTime ?: return true
    if (c.classDays.isEmpty()) return true
    val (h, m) = t.split(":").map { it.toIntOrNull() ?: 0 }
    return (-1..1).any { d ->
        val start = Calendar.getInstance(TimeZone.getTimeZone("Asia/Dhaka")).apply {
            timeInMillis = now; add(Calendar.DATE, d); set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        WEEK[start.get(Calendar.DAY_OF_WEEK) - 1] in c.classDays && now in (start.timeInMillis - 15 * 60_000)..(start.timeInMillis + 60 * 60_000)
    }
}

/** Makes photos small before sending (longest side 1600), so chats stay fast and light. */
fun lighten(f: PickedFile): PickedFile {
    if (!f.mime.startsWith("image/") || f.mime == "image/gif" || f.bytes.size < 250_000) return f
    return try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(f.bytes, 0, f.bytes.size, o)
        var n = 1
        while (maxOf(o.outWidth, o.outHeight) / (n * 2) >= 1600) n *= 2
        val src = BitmapFactory.decodeByteArray(f.bytes, 0, f.bytes.size, BitmapFactory.Options().apply { inSampleSize = n }) ?: return f
        val turn = when (ExifInterface(ByteArrayInputStream(f.bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
        val k = minOf(1f, 1600f / maxOf(src.width, src.height))
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postScale(k, k); postRotate(turn) }, true)
        val bytes = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
        if (bytes.size >= f.bytes.size) f else PickedFile(f.name.substringBeforeLast('.') + ".jpg", "image/jpeg", bytes)
    } catch (_: Throwable) { f }
}
