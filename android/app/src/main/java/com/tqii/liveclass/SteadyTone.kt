package com.tqii.liveclass

import kotlin.math.abs
import kotlin.math.exp

/**
 * Keeps the light where it is (the same as lib/cast/steady.ts on the website). A face that leans away, turns or is not
 * recognised for a moment keeps the light it had; small differences change nothing, larger ones have to last and
 * then come softly. Only in the first moments, and after a pause of the camera, the right light is found quickly.
 */
class SteadyTone(private val toneOf: (FloatArray, Float?) -> FaceLight.Tone) {
    val now = FaceLight.Tone(0.02f, 0.98f, 0.85f)
    private val goal = FaceLight.Tone(0.02f, 0.98f, 0.85f)
    private var face: Float? = null; private val looks = ArrayList<Float>(); private var faceAt = 0L; private var last = 0L; private var begun = 0L; private var first = true; private var otherAt = 0L

    /** What a look at the picture showed, at [t] milliseconds. */
    fun see(t: Long, seen: FloatArray, found: Float?) {
        val quick = t - begun < BEGIN
        if (found != null) { // the middle one of the last looks: a single odd one doesn't count
            if (quick) looks.clear(); looks += found; if (looks.size > 7) looks.removeAt(0); face = looks.sorted()[looks.size / 2]; faceAt = t
        }
        else if (t - faceAt > KEEP) face = null
        else if (face != null && !quick) return // they come back into the light they had, whatever is seen meanwhile
        val g = toneOf(seen, face)
        val other = abs(g.gam - goal.gam) > 0.05f || abs(g.lo - goal.lo) > 0.02f || abs(g.hi - goal.hi) > 0.03f
        if (!other) otherAt = 0L else if (otherAt == 0L) otherAt = t
        // a hand, a turn of the head: only what lasts changes the light
        if (quick || other && t - otherAt >= LASTS) { goal.lo = g.lo; goal.hi = g.hi; goal.gam = g.gam }
        if (first) { first = false; now.lo = goal.lo; now.hi = goal.hi; now.gam = goal.gam }
    }
    /** Before every picture: a small way towards the light that is wanted, the same way however many pictures there are. */
    fun step(t: Long): FaceLight.Tone {
        if (last == 0L || t - last > PAUSE) { begun = t; face = null; looks.clear() }
        val dt = if (last == 0L) 0L else minOf(t - last, 200L); last = t
        val a = 1 - exp(-dt / (if (t - begun < BEGIN) 350f else if (abs(goal.gam - now.gam) + abs(goal.lo - now.lo) + abs(goal.hi - now.hi) > 0.12f) 600f else 1800f))
        now.lo += (goal.lo - now.lo) * a; now.hi += (goal.hi - now.hi) * a; now.gam += (goal.gam - now.gam) * a
        return now
    }
    companion object { const val BEGIN = 2500L; const val LASTS = 1000L; const val PAUSE = 1500L; const val KEEP = 20_000L }
}
