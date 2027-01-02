package com.tqii.liveclass

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * What part of a page is seen: k is how much larger than the whole page on the screen, cx and cy the middle of what is
 * seen (parts of the page, 0 to 1). The same arithmetic as on the website (lib/books/zoom.ts there).
 */
data class PageView(val k: Float = 1f, val cx: Float = 0.5f, val cy: Float = 0.5f)

object Zoom {
    const val MOST = 4f
    private fun mid(v: Float, part: Float) = if (part >= 1f) 0.5f else v.coerceIn(part / 2, 1 - part / 2)

    /** Dots of the frame for one dot of the page. */
    fun scale(k: Float, fw: Float, fh: Float, pw: Float, ph: Float) = max(1e-4f, min(fw / pw, fh / ph) * k)
    fun hold(v: PageView, fw: Float, fh: Float, pw: Float, ph: Float): PageView {
        val k = v.k.coerceIn(1f, MOST); val s = scale(k, fw, fh, pw, ph)
        return PageView(k, mid(v.cx, fw / (pw * s)), mid(v.cy, fh / (ph * s)))
    }
    /** Larger or smaller around one point of the page, which stays where it is on the screen. */
    fun at(v: PageView, k: Float, x: Float, y: Float, fw: Float, fh: Float, pw: Float, ph: Float): PageView {
        val to = k.coerceIn(1f, MOST); val q = v.k / to
        return hold(PageView(to, x + (v.cx - x) * q, y + (v.cy - y) * q), fw, fh, pw, ph)
    }
    /** The next step of the − and + buttons: quarters. */
    fun step(k: Float, up: Boolean) = (if (up) floor(k * 4 + 1.01f) / 4 else ceil(k * 4 - 1.01f) / 4).coerceIn(1f, MOST)
    /** The part the others get: the same enlargement in the shape of the page, moved along so that the pointing finger stays well inside. */
    fun follow(v: PageView, last: PageView?, finger: Pair<Float, Float>?): PageView {
        val part = 1 / v.k; val room = part * 0.34f
        fun move(from: Float, f: Float) = if (f < from - room) f + room else if (f > from + room) f - room else from
        if (finger == null) return PageView(v.k, mid(v.cx, part), mid(v.cy, part))
        val from = if (last != null && last.k == v.k) last else v
        return PageView(v.k, mid(move(from.cx, finger.first), part), mid(move(from.cy, finger.second), part))
    }
}
