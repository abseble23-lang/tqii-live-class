package com.tqii.liveclass

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/** A line of the pen on one page. The id tells whose it is and which of theirs, so two people can draw at the same time. */
data class PenLine(val id: String, val p: List<Pair<Float, Float>>)

/** What travels while someone draws on a page that another person shows: points of the picture they see, 0 to 1. The same as on the website (lib/books/mark.ts there). */
object Marks {
    private const val MOST_LINES = 200
    private const val MOST_POINTS = 2000

    fun line(id: String, p: List<Pair<Float, Float>>): JSONObject = JSONObject().put("id", id).put("p", JSONArray().apply { p.forEach { put(JSONArray().put(round(it.first)).put(round(it.second))) } })
    fun wipe(): JSONObject = JSONObject().put("wipe", true)
    private fun round(v: Float) = (v * 10000).roundToInt() / 10000.0

    /** Reads a line that came from the other side; anything odd is nothing. */
    fun read(o: JSONObject): PenLine? {
        val id = o.opt("id") as? String ?: return null; val a = o.optJSONArray("p") ?: return null
        if (id.isEmpty() || id.length > 80 || a.length() !in 1..200) return null
        val p = (0 until a.length()).mapNotNull { i ->
            val q = a.optJSONArray(i)?.takeIf { it.length() == 2 } ?: return@mapNotNull null
            val x = (q.opt(0) as? Number)?.toFloat(); val y = (q.opt(1) as? Number)?.toFloat()
            if (x == null || y == null || !x.isFinite() || !y.isFinite()) null else x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f)
        }
        return if (p.isEmpty()) null else PenLine(id, p)
    }
    /** From a point of the picture the others get to the point of the page that lies there. */
    fun onPage(sent: PageView, q: Pair<Float, Float>) = (sent.cx + (q.first - 0.5f) / sent.k).coerceIn(0f, 1f) to (sent.cy + (q.second - 0.5f) / sent.k).coerceIn(0f, 1f)
    /** Goes on with this line, or begins it. */
    fun drawOn(lines: List<PenLine>, id: String, p: List<Pair<Float, Float>>): List<PenLine> {
        val i = lines.indexOfFirst { it.id == id }
        if (i < 0) return if (lines.size >= MOST_LINES) lines else lines + PenLine(id, p)
        if (lines[i].p.size + p.size > MOST_POINTS) return lines
        return lines.toMutableList().also { it[i] = PenLine(id, it[i].p + p) }
    }
    /** Where a picture lies inside its frame when it is shown whole: left, top, width, height. */
    fun whole(w: Float, h: Float, pw: Float, ph: Float): FloatArray { val s = min(w / pw, h / ph); return floatArrayOf((w - pw * s) / 2, (h - ph * s) / 2, pw * s, ph * s) }
}

/** Collects the points of a finger and sends them on a few times a second, so the line grows on the other side while it is drawn. */
class Hand(private val me: String, private val scope: CoroutineScope, private val send: (JSONObject) -> Unit) {
    private var id = ""; private var n = 0; private var due = ArrayList<Pair<Float, Float>>(); private var last: Pair<Float, Float>? = null; private var job: Job? = null
    fun down(p: Pair<Float, Float>): String { flush(); id = "$me:${System.currentTimeMillis().toString(36)}${n++}"; last = null; move(p); return id }
    fun move(p: Pair<Float, Float>) {
        val l = last
        if (id.isEmpty() || (l != null && hypot(p.first - l.first, p.second - l.second) < 0.002f)) return
        last = p; due.add(p)
        if (job == null) job = scope.launch { delay(110); job = null; flush() }
    }
    fun up() { flush(); id = "" }
    private fun flush() { job?.cancel(); job = null; val d = due; due = ArrayList(); if (d.isNotEmpty() && id.isNotEmpty()) d.chunked(200).forEach { send(Marks.line(id, it)) } }
}
