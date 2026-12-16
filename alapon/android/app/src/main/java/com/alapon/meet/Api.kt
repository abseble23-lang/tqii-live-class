package com.alapon.meet

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.PeerConnection
import java.util.concurrent.TimeUnit

/** A server answer with "error": message key for L.t(). */
class ApiError(val code: String) : Exception(code)

data class Host(val id: String, val name: String, val login: String, val isAdmin: Boolean, val active: Boolean)

data class Meeting(
    val id: String, val code: String, val password: String, val title: String, val status: String,
    val locked: Boolean, val online: Int, val hostName: String
)

data class Msg(
    val id: Long, val pid: String, val name: String, val body: String,
    val fileUrl: String?, val fileName: String?, val fileSize: Long, val fileType: String?, val at: Long
)

data class Person(val pid: String, val name: String, val isHost: Boolean)

data class Member(val id: String, val name: String, val login: String, val isAdmin: Boolean)

/** A direct (ringing) call this meeting belongs to. */
data class CallLink(val callId: String, val outgoing: Boolean, val names: List<String>)

data class CallLog(
    val id: String, val at: Long, val video: Boolean, val outgoing: Boolean, val status: String,
    val names: List<String>, val ids: List<String>, val seconds: Int
)

data class JoinInfo(
    val pid: String, val secret: String, val isHost: Boolean, val name: String, val room: String,
    val meetingId: String, val code: String, val password: String, val title: String, val hostName: String,
    val locked: Boolean, val messages: List<Msg>, val ice: List<PeerConnection.IceServer>
)

object Api {
    lateinit var http: OkHttpClient
    private lateinit var ctx: Context
    private val JSON = "application/json".toMediaType()
    var me: Host? = null

    fun init(c: Context) {
        ctx = c.applicationContext
        http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    suspend fun call(action: String, data: JSONObject = JSONObject()): JSONObject = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", action).put("data", data).toString().toRequestBody(JSON)
        val req = Request.Builder().url(Config.FUNCTION_URL)
            .header("apikey", Config.SUPABASE_KEY)
            .post(body).build()
        val res = try { http.newCall(req).execute() } catch (e: Exception) { throw ApiError("network") }
        res.use { r ->
            val text = r.body?.string() ?: ""
            val j = try { JSONObject(text) } catch (_: Exception) { throw ApiError("error") }
            val err = j.optString("error")
            if (err.isNotBlank()) throw ApiError(err)
            j
        }
    }

    // ---------- host ----------
    private fun tok() = JSONObject().put("token", Prefs.hostToken ?: "")

    private fun parseHost(o: JSONObject) = Host(o.getString("id"), o.optString("name"), o.optString("login"),
        o.optBoolean("is_admin"), o.optBoolean("active", true)).also { h ->
            // only for the logged-in member (login / me), never for lists of others
            if (o.optString("inbox").isNotBlank() && (me == null || me?.id == h.id)) Prefs.inbox = o.optString("inbox")
        }

    suspend fun login(login: String, password: String): Host {
        val r = call("login", JSONObject().put("login", login.trim()).put("password", password))
        Prefs.hostToken = r.getString("token")
        me = null
        Prefs.inbox = r.getJSONObject("host").optString("inbox")
        return parseHost(r.getJSONObject("host")).also { me = it }
    }

    suspend fun loadMe(): Host? {
        if (Prefs.hostToken == null) return null
        return try {
            parseHost(call("me", tok()).getJSONObject("host")).also { me = it }
        } catch (e: ApiError) {
            if (e.code == "auth") { Prefs.hostToken = null; me = null; null } else throw e
        }
    }

    suspend fun logout() {
        Push.unregister()
        try { call("logout", tok()) } catch (_: Exception) {}
        Prefs.hostToken = null; me = null; Prefs.inbox = ""
    }

    suspend fun changePassword(old: String, new: String) { call("change_password", tok().put("old", old).put("new", new)) }

    private fun parseMeeting(o: JSONObject) = Meeting(
        o.getString("id"), o.getString("code"), o.optString("password"), o.optString("title"), o.optString("status"),
        o.optBoolean("locked"), o.optInt("online"), o.optString("host_name")
    )

    suspend fun meetings(): List<Meeting> {
        val a = call("meetings_list", tok()).optJSONArray("meetings") ?: JSONArray()
        return (0 until a.length()).map { parseMeeting(a.getJSONObject(it)) }
    }

    suspend fun createMeeting(title: String, password: String): Meeting =
        parseMeeting(call("meeting_create", tok().put("title", title).put("password", password)).getJSONObject("meeting"))

    suspend fun updateMeeting(id: String, title: String? = null, password: String? = null, locked: Boolean? = null, status: String? = null): Meeting {
        val d = tok().put("id", id)
        title?.let { d.put("title", it) }; password?.let { d.put("password", it) }
        locked?.let { d.put("locked", it) }; status?.let { d.put("status", it) }
        return parseMeeting(call("meeting_update", d).getJSONObject("meeting"))
    }

    suspend fun deleteMeeting(id: String) { call("meeting_delete", tok().put("id", id)) }

    suspend fun hosts(): List<Host> {
        val a = call("hosts_list", tok()).optJSONArray("hosts") ?: JSONArray()
        return (0 until a.length()).map { parseHost(a.getJSONObject(it)) }
    }

    suspend fun saveHost(id: String?, name: String, login: String, password: String, active: Boolean, isAdmin: Boolean) {
        val d = tok().put("name", name).put("login", login).put("password", password).put("active", active).put("is_admin", isAdmin)
        if (id != null) d.put("id", id)
        call("host_save", d)
    }

    suspend fun deleteHost(id: String) { call("host_delete", tok().put("id", id)) }

    // ---------- meeting ----------
    suspend fun join(code: String, password: String, name: String): JoinInfo {
        val d = JSONObject().put("code", code).put("password", password).put("name", name).put("device_id", Prefs.deviceId)
        Prefs.hostToken?.let { d.put("host_token", it) }
        val r = call("join", d)
        val m = r.getJSONObject("meeting")
        val msgs = r.optJSONArray("messages") ?: JSONArray()
        return JoinInfo(
            r.getString("pid"), r.getString("secret"), r.optBoolean("is_host"), r.optString("name"), r.getString("room"),
            m.getString("id"), m.getString("code"), m.optString("password"), m.optString("title"), m.optString("host_name"),
            m.optBoolean("locked"), (0 until msgs.length()).map { parseMsg(msgs.getJSONObject(it)) },
            parseIce(r.optJSONArray("ice") ?: JSONArray())
        )
    }

    fun parseIce(a: JSONArray): List<PeerConnection.IceServer> {
        val out = mutableListOf<PeerConnection.IceServer>()
        for (i in 0 until a.length()) {
            val s = a.getJSONObject(i)
            val urls = s.opt("urls")
            val list = when (urls) {
                is JSONArray -> (0 until urls.length()).map { urls.getString(it) }
                is String -> listOf(urls)
                else -> emptyList()
            }
            if (list.isEmpty()) continue
            val b = PeerConnection.IceServer.builder(list)
            if (s.has("username")) b.setUsername(s.optString("username")).setPassword(s.optString("credential"))
            out += b.createIceServer()
        }
        if (out.isEmpty()) out += PeerConnection.IceServer.builder(listOf("stun:stun.l.google.com:19302")).createIceServer()
        return out
    }

    fun parseMsg(o: JSONObject) = Msg(
        o.optLong("id"), o.optString("pid"), o.optString("name"), o.optString("body"),
        o.optString("file_url").ifBlank { null }, o.optString("file_name").ifBlank { null },
        o.optLong("file_size"), o.optString("file_type").ifBlank { null },
        try { java.time.OffsetDateTime.parse(o.optString("at")).toInstant().toEpochMilli() } catch (_: Exception) { System.currentTimeMillis() }
    )

    fun msgJson(m: Msg): JSONObject = JSONObject().put("id", m.id).put("pid", m.pid).put("name", m.name).put("body", m.body)
        .put("file_url", m.fileUrl ?: "").put("file_name", m.fileName ?: "").put("file_size", m.fileSize)
        .put("file_type", m.fileType ?: "").put("at", java.time.Instant.ofEpochMilli(m.at).toString())

    fun parsePeople(a: JSONArray?): List<Person> =
        if (a == null) emptyList() else (0 until a.length()).map { val o = a.getJSONObject(it); Person(o.getString("pid"), o.optString("name"), o.optBoolean("is_host")) }

    private fun part(j: JoinInfo) = JSONObject().put("pid", j.pid).put("secret", j.secret)

    suspend fun heartbeat(j: JoinInfo) = call("heartbeat", part(j))
    suspend fun leave(j: JoinInfo) { call("leave", part(j)) }
    suspend fun messages(j: JoinInfo, after: Long): List<Msg> {
        val a = call("messages", part(j).put("after", after)).optJSONArray("messages") ?: JSONArray()
        return (0 until a.length()).map { parseMsg(a.getJSONObject(it)) }
    }
    suspend fun send(j: JoinInfo, body: String, fileUrl: String? = null, fileName: String? = null, fileSize: Long = 0, fileType: String? = null): Msg {
        val d = part(j).put("body", body)
        if (fileUrl != null) d.put("file_url", fileUrl).put("file_name", fileName).put("file_size", fileSize).put("file_type", fileType ?: "")
        return parseMsg(call("send", d).getJSONObject("message"))
    }
    suspend fun kick(j: JoinInfo, target: String) { call("kick", part(j).put("target", target)) }
    suspend fun lock(j: JoinInfo, locked: Boolean) { call("lock", part(j).put("locked", locked)) }
    suspend fun end(j: JoinInfo) { call("end", part(j)) }
    suspend fun freshIce(j: JoinInfo): List<PeerConnection.IceServer> = parseIce(call("ice", part(j)).optJSONArray("ice") ?: JSONArray())

    // ---------- direct calls between members ----------
    suspend fun savePushToken(t: String) { call("push_token", tok().put("push", t)) }
    suspend fun removePushToken(t: String) { call("push_remove", JSONObject().put("push", t)) }

    suspend fun members(): List<Member> {
        val a = call("members", tok()).optJSONArray("members") ?: JSONArray()
        return (0 until a.length()).map { val o = a.getJSONObject(it); Member(o.getString("id"), o.optString("name"), o.optString("login"), o.optBoolean("is_admin")) }
    }

    private fun strings(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }

    /** Rings the members and joins the call room. */
    suspend fun startCall(ids: List<String>, video: Boolean): Pair<JoinInfo, CallLink> {
        val r = call("call_start", tok().put("to", JSONArray(ids)).put("video", video))
        val info = join(r.getString("code"), r.getString("password"), me?.name ?: Prefs.myName)
        return info to CallLink(r.getString("call_id"), outgoing = true, names = strings(r.optJSONArray("names")))
    }

    suspend fun invite(j: JoinInfo, ids: List<String>) {
        call("call_invite", tok().put("pid", j.pid).put("secret", j.secret).put("to", JSONArray(ids)))
    }

    suspend fun callAnswer(callId: String, accept: Boolean): JSONObject =
        call("call_answer", tok().put("call_id", callId).put("answer", if (accept) "accept" else "decline"))

    suspend fun answerAndJoin(callId: String): JoinInfo {
        val r = callAnswer(callId, true)
        return join(r.getString("code"), r.getString("password"), me?.name ?: Prefs.myName)
    }

    suspend fun cancelCall(callId: String, missed: Boolean) {
        call("call_cancel", tok().put("call_id", callId).put("reason", if (missed) "missed" else "cancelled"))
    }

    suspend fun callHistory(): List<CallLog> {
        val a = call("call_history", tok()).optJSONArray("calls") ?: JSONArray()
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            CallLog(o.getString("id"),
                try { java.time.OffsetDateTime.parse(o.optString("at")).toInstant().toEpochMilli() } catch (_: Exception) { 0L },
                o.optBoolean("video"), o.optBoolean("outgoing"), o.optString("status"),
                strings(o.optJSONArray("names")), strings(o.optJSONArray("ids")), o.optInt("seconds"))
        }
    }

    /** Uploads a picked file and posts it in the chat. */
    suspend fun sendFile(j: JoinInfo, uri: Uri): Msg = withContext(Dispatchers.IO) {
        val cr = ctx.contentResolver
        var name = "file"; var size = -1L
        cr.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) ?: name }
                c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { size = c.getLong(it) }
            }
        }
        if (size > 30L * 1024 * 1024) throw ApiError("tooBig")
        val type = cr.getType(uri) ?: "application/octet-stream"
        val up = call("upload", part(j).put("file_name", name))
        val body = object : RequestBody() {
            override fun contentType() = type.toMediaType()
            override fun contentLength() = size
            override fun writeTo(sink: BufferedSink) { cr.openInputStream(uri)!!.source().use { sink.writeAll(it) } }
        }
        val req = Request.Builder().url(up.getString("upload_url")).put(body).header("x-upsert", "false").build()
        http.newCall(req).execute().use { r -> if (!r.isSuccessful) throw ApiError("error") }
        send(j, "", up.getString("file_url"), name, maxOf(size, 0), type)
    }
}
