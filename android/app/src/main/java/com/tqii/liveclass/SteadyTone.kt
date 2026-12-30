package com.tqii.liveclass

import kotlin.math.abs
import kotlin.math.exp

/**
 * Keeps the light where it is (the same as lib/cast/steady.ts on the website). A face that leans away, turns or is not
 * recognised for a moment keeps the light it had; small differences change nothing, larger ones come so slowly that
 * nobody sees them. Only in the first moments, and after a pause of the camera, the right light is found quickly.
 */
class SteadyTone(private val toneOf: (FloatArray, Float?) -> FaceLight.Tone) {
    val now = FaceLight.Tone(0.02f, 0.98f, 0.85f)
    private val goal = FaceLight.Tone(0.02f, 0.98f, 0.85f)
    private var face: Float? = null; private var faceAt = 0L; private var last = 0L; private var begun = 0L; private var first = true

    /** What a look at the picture showed, at [t] milliseconds. */
    fun see(t: Long, seen: FloatArray, found: Float?) {
        val quick = t - begun < BEGIN
        if (found != null) { val h = face; val d = found - (h ?: found); face = if (h == null || quick) found else h + d * (if (abs(d) > 0.2f) 0.35f else 0.15f); faceAt = t }
        else if (t - faceAt > KEEP) face = null
        val g = toneOf(seen, face)
        if (quick || abs(g.gam - goal.gam) > 0.05f) goal.gam = g.gam
        if (quick || abs(g.lo - goal.lo) > 0.02f) goal.lo = g.lo
        if (quick || abs(g.hi - goal.hi) > 0.03f) goal.hi = g.hi
        if (first) { first = false; now.lo = goal.lo; now.hi = goal.hi; now.gam = goal.gam }
    }
    /** Before every picture: a small way towards the light that is wanted, the same way however many pictures there are. */
    fun step(t: Long): FaceLight.Tone {
        if (last == 0L || t - last > PAUSE) { begun = t; face = null }
        val dt = if (last == 0L) 0L else minOf(t - last, 200L); last = t
        val a = 1 - exp(-dt / (if (t - begun < BEGIN) 350f else 1800f))
        now.lo += (goal.lo - now.lo) * a; now.hi += (goal.hi - now.hi) * a; now.gam += (goal.gam - now.gam) * a
        return now
    }
    companion object { const val BEGIN = 2500L; const val PAUSE = 1500L; const val KEEP = 60_000L }
}
