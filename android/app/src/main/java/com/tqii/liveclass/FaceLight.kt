package com.tqii.liveclass

import android.graphics.Matrix
import android.opengl.GLES20
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import org.webrtc.GlRectDrawer
import org.webrtc.GlShader
import org.webrtc.GlTextureFrameBuffer
import org.webrtc.GlUtil
import org.webrtc.RendererCommon
import org.webrtc.TextureBufferImpl
import org.webrtc.ThreadUtils
import org.webrtc.VideoFrame
import org.webrtc.YuvConverter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Soft light on every camera of the app, the same as in the broadcast on the website (lib/cast/look.ts there):
 * black stays black, white stays white, only what lies between is lifted until the face is well lit; grain is calmed
 * where nothing moves, and small unevenness of the skin goes while eyes, lips and beard stay.
 * Works on the graphics chip, on the camera's own thread. The light stays on for as long as it is wanted: a phone under
 * load leaves out the fine work on the skin, never the light itself, and a picture that cannot be lit in time is left
 * out, never shown plain between the others. So the face doesn't change back and forth.
 */
class FaceLight(private val handler: Handler) {
    data class Tone(var lo: Float, var hi: Float, var gam: Float)

    companion object {
        /** From the brightness of what is seen, and of the face: where black and white lie, and how to bend what is between. */
        fun toneOf(seen: FloatArray, face: Float?): Tone {
            val a = seen.sortedArray()
            fun at(q: Double) = a[min(a.size - 1, (q * a.size).toInt())]
            val lo = min(0.3f, at(0.02)); val hi = max(lo + 0.3f, at(0.992))
            if (face == null) return Tone(lo, hi, 0.85f)
            val f = min(0.95f, max(0.05f, (face - lo) / (hi - lo)))
            return Tone(lo, hi, min(1.12f, max(0.62f, ln(0.6f) / ln(f))))
        }
        private const val VERT = "attribute vec4 p; varying vec2 v; void main(){ v = p.xy * .5 + .5; gl_Position = p; }"
        private const val HEAD = """precision highp float; varying vec2 v; uniform sampler2D a, was; uniform vec2 px; uniform float fresh, lo, hi, gam, lift, soft;
float lum(vec3 c){ return dot(c, vec3(.299,.587,.114)); }
float skin(vec3 c){ float y = lum(c), cb = (c.b - y) * .564, cr = (c.r - y) * .713;
  return (1. - smoothstep(.045, .12, abs(cb + .09))) * (1. - smoothstep(.04, .095, abs(cr - .1))) * smoothstep(.08, .2, y); }
"""
        // the grain is averaged away before asking whether something moved
        private const val CALM = """void main(){ vec3 c = texture2D(a, v).rgb, w = texture2D(was, v).rgb, d = c - w;
  for (int i = 0; i < 6; i++) { float t = float(i) * 1.0472; vec2 q = v + vec2(cos(t), sin(t)) * px * 2.; d += texture2D(a, q).rgb - texture2D(was, q).rgb; }
  float moved = smoothstep(.012, .05, length(d / 7.)); gl_FragColor = vec4(mix(c, mix(w, c, .34), (1. - moved) * (1. - fresh)), 1.); }"""
        private const val METER = """void main(){ vec3 c = vec3(0.); for (int y = 0; y < 2; y++) for (int x = 0; x < 2; x++) c += texture2D(a, v + (vec2(float(x), float(y)) - .5) * px * 7.).rgb; c /= 4.;
  vec2 d = (v - .5) / vec2(.46); gl_FragColor = vec4(lum(c), skin(c) * exp(-dot(d, d) * 1.2), 0., 1.); }"""
        private const val SHOW = """vec3 grade(vec3 c){ float y = lum(c), z = pow(clamp((y - lo) / (hi - lo), 0., 1.), gam); float q = 1. - z; z = max(0., z - .2 * clamp(1. / gam - 1., 0., 1.1) * q * q * q);
  z += .05 * sin(6.2832 * (z - .42)) * z * (1. - z) * 4.; z = .028 + .957 * z;
  vec3 h = c - y; float b = mix(1.45, 1.06, smoothstep(.08, .34, length(h))); b = mix(b, min(b, 1.2), smoothstep(.02, .1, h.r - h.b));
  return clamp((z + h * b * pow(clamp(z / max(y, .05), .5, 2.6), .6)) * vec3(1.012, 1., .985), 0., 1.); }
void main(){ vec3 c = texture2D(a, v).rgb, sum = c; float all = 1., wide = .02 + .012 * min(lift, 2.);
  for (int i = 0; i < ROUND; i++) { float f = float(i), t = f * 2.39996, r = sqrt(f + .6) * 1.7; vec3 e = texture2D(a, v + vec2(cos(t), sin(t)) * r * px).rgb, d = e - c; float w = exp(-dot(d, d) / wide) * (1. - f / 24.); sum += e * w; all += w; }
  vec3 even = sum / all, fine = c - even; float amount = max(smoothstep(.08, .5, skin(even)) * .5, clamp((lift - .6) * .9, 0., .85) * .8);
  gl_FragColor = vec4(grade(even + fine * mix(1., smoothstep(.02, .13, length(fine)), amount * soft)), 1.); }"""
        /** the light alone */
        private val BARE = SHOW.substringBefore("void main()") + "void main(){ gl_FragColor = vec4(grade(texture2D(a, v).rgb), 1.); }"
        private const val MW = 40; private const val MH = 30
        /** milliseconds a picture may cost before the fine work is left out */
        @Volatile internal var most = 32.0
        private const val FULL = 0; private const val LITE = 1; private const val ONLY_LIGHT = 2
        private const val CALM_TIME = 15_000L
    }

    private class Out(val fb: GlTextureFrameBuffer) { var used = false; var old = false }

    @Volatile var on = true
    /** it doesn't work on this phone at all */
    @Volatile var gone = false; private set
    /** how much of the fine work is done: all, half of it (nearly the same look), or the light alone */
    @Volatile var kind = FULL; private set
    private var goal = FULL; private var soft = 1f; private var softAt = 0L
    private var easy = 0L; private var upAt = -100_000L; private var notBefore = 0L; private var broken = 0
    /** pictures left out because none was free to paint on */
    @Volatile var left = 0L; private set
    private var stuckAt = 0L
    @Volatile var done = 0L; private set
    /** milliseconds of a picture, for the log and the test */
    @Volatile var cost = 0.0; private set

    private var w = 0; private var h = 0; private var n = 0; private var heavy = 0
    private var fresh = true
    private val steady = SteadyTone(::toneOf); private val now get() = steady.now
    private var drawer: GlRectDrawer? = null; private var yuv: YuvConverter? = null
    private var calm: GlShader? = null; private var meter: GlShader? = null; private var show: GlShader? = null; private var showLite: GlShader? = null; private var bare: GlShader? = null
    private var src: GlTextureFrameBuffer? = null; private var one: GlTextureFrameBuffer? = null; private var two: GlTextureFrameBuffer? = null; private var small: GlTextureFrameBuffer? = null
    private val outs = ArrayList<Out>()
    private val quad = GlUtil.createFloatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val seen: ByteBuffer = ByteBuffer.allocateDirect(MW * MH * 4).order(ByteOrder.nativeOrder())

    /** Gives the picture in good light to [to]; as it is only when no light is wanted or possible. Runs on the camera's thread. */
    fun light(frame: VideoFrame, to: (VideoFrame) -> Unit) {
        val b = frame.buffer as? VideoFrame.TextureBuffer
        if (!on || gone || b == null) { fresh = true; to(frame); return }
        val lit = try { make(b, frame).also { broken = 0 } } catch (e: Exception) {
            Log.w("FaceLight", "off", e); Diag.log("light failed: ${e.message}"); fresh = true
            if (++broken > 4) gone = true
            null
        }
        if (lit != null) try { to(lit) } finally { lit.release() }
    }
    /** After a measured picture: less work at once when it holds up the call, more again after a calm while. */
    private fun judge() {
        val t = SystemClock.elapsedRealtime()
        heavy = if (cost > most) heavy + 1 else 0
        if (heavy >= 4 && goal < ONLY_LIGHT) {
            if (t - upAt < 20_000) notBefore = t + 300_000
            goal++; if (goal == LITE) kind = LITE
            Diag.log("light: ${if (goal == LITE) "half" else "none"} of the fine work, ${cost.toInt()} ms a picture"); again(); return
        }
        if (goal == FULL || cost * 2.3 > most * 0.75 || t < notBefore) { easy = 0; return }
        if (easy == 0L) easy = t else if (t - easy > CALM_TIME) { goal--; kind = goal; upAt = t; again(); Diag.log("light: more of the fine work again") }
    }
    private fun again() { cost = 0.0; heavy = 0; n = 0; easy = 0 }
    /** The fine work goes and comes softly. */
    private fun ease(t: Long) {
        val dt = minOf(200L, t - softAt); softAt = t
        soft = if (goal == ONLY_LIGHT) maxOf(0f, soft - dt / 400f) else minOf(1f, soft + dt / 1500f)
        if (goal == ONLY_LIGHT && kind != ONLY_LIGHT && soft == 0f) { kind = ONLY_LIGHT; fresh = true }
    }
    /** Something to paint on. The encoder and the screen may keep a few; if all are kept for long, new ones are made. */
    private fun free(t: Long): Out? {
        outs.firstOrNull { !it.used }?.let { stuckAt = 0; return it }
        if (outs.size < 10) return Out(GlTextureFrameBuffer(GLES20.GL_RGBA).also { it.setSize(w, h) }).also { outs += it }
        left++; if (stuckAt == 0L) stuckAt = t
        if (t - stuckAt > 1500) { Diag.log("light: pictures kept too long, new ones"); outs.forEach { it.old = true }; outs.clear(); stuckAt = 0 }
        return null
    }

    private fun make(b: VideoFrame.TextureBuffer, frame: VideoFrame): VideoFrame? {
        val from = System.nanoTime(); val t = SystemClock.elapsedRealtime()
        if (drawer == null) { drawer = GlRectDrawer(); yuv = YuvConverter(); calm = GlShader(VERT, HEAD + CALM); meter = GlShader(VERT, HEAD + METER); show = GlShader(VERT, HEAD + SHOW.replace("ROUND", "16")); showLite = GlShader(VERT, HEAD + SHOW.replace("ROUND", "7")); bare = GlShader(VERT, HEAD + BARE) }
        if (w != b.width || h != b.height) size(b.width, b.height)
        val out = free(t) ?: return null
        ease(t)
        GLES20.glDisable(GLES20.GL_BLEND)
        // the camera's picture, straight
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, src!!.frameBufferId)
        val m = RendererCommon.convertMatrixFromAndroidGraphicsMatrix(b.transformMatrix)
        if (b.type == VideoFrame.TextureBuffer.Type.OES) drawer!!.drawOes(b.textureId, m, w, h, 0, 0, w, h) else drawer!!.drawRgb(b.textureId, m, w, h, 0, 0, w, h)
        val only = kind == ONLY_LIGHT
        if (!only) {
            val last = one!!; one = two; two = last // one: what is made now, two: the picture before
            pass(calm!!, one!!, src!!.textureId, two!!.textureId) { GLES20.glUniform1f(it.getUniformLocation("fresh"), if (fresh) 1f else 0f) }
            fresh = false
        }
        val pic = (if (only) src else one)!!.textureId
        val metered = n++ % (if (only) 16 else 8) == 0 || n < 4
        steady.step(t)
        if (metered) look(t, pic)
        pass(if (only) bare!! else if (kind == LITE) showLite!! else show!!, out.fb, pic, 0) {
            GLES20.glUniform1f(it.getUniformLocation("lo"), now.lo); GLES20.glUniform1f(it.getUniformLocation("hi"), now.hi); GLES20.glUniform1f(it.getUniformLocation("gam"), now.gam)
            if (!only) { GLES20.glUniform1f(it.getUniformLocation("lift"), min(2.4f, max(0f, (1 / now.gam - 1) * 1.7f))); GLES20.glUniform1f(it.getUniformLocation("soft"), soft) }
        }
        if (metered) GLES20.glFinish() else GLES20.glFlush() // the encoder and the screen read it from their own side
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (metered && n > 4) {
            val ms = (System.nanoTime() - from) / 1e6
            cost = if (cost == 0.0) ms else cost + (ms - cost) * 0.3
            judge()
        }
        out.used = true; done++
        val made = TextureBufferImpl(w, h, VideoFrame.TextureBuffer.Type.RGB, out.fb.textureId, Matrix(), handler, yuv!!) {
            handler.post { out.used = false; if (out.old) out.fb.release() }
        }
        return VideoFrame(made, frame.rotation, frame.timestampNs)
    }

    private inline fun pass(s: GlShader, to: GlTextureFrameBuffer, a: Int, was: Int, more: (GlShader) -> Unit) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, to.frameBufferId); GLES20.glViewport(0, 0, to.width, to.height)
        s.useProgram(); s.setVertexAttribArray("p", 2, quad)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, a); GLES20.glUniform1i(s.getUniformLocation("a"), 0)
        if (was != 0) { GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, was); GLES20.glUniform1i(s.getUniformLocation("was"), 1); GLES20.glActiveTexture(GLES20.GL_TEXTURE0) }
        if (s !== bare) GLES20.glUniform2f(s.getUniformLocation("px"), 1f / w, 1f / h)
        more(s)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkNoGLES2Error("light")
    }

    private fun look(t: Long, pic: Int) {
        pass(meter!!, small!!, pic, 0) {}
        seen.rewind(); GLES20.glReadPixels(0, 0, MW, MH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, seen)
        val all = FloatArray(MW * MH); var y = 0f; var k = 0f
        for (i in all.indices) { val l = (seen.get(i * 4).toInt() and 255) / 255f; val s = (seen.get(i * 4 + 1).toInt() and 255).toFloat(); all[i] = l; y += l * s; k += s }
        steady.see(t, all, if (k < 255 * 8) null else y / k)
    }

    private fun size(nw: Int, nh: Int) {
        w = nw; h = nh; fresh = true
        listOf(src, one, two, small).forEach { it?.release() }
        fun make(a: Int, b: Int) = GlTextureFrameBuffer(GLES20.GL_RGBA).also { it.setSize(a, b) }
        src = make(w, h); one = make(w, h); two = make(w, h); small = make(MW, MH)
        outs.forEach { if (it.used) it.old = true else it.fb.release() }; outs.clear()
        repeat(6) { outs += Out(make(w, h)) }
    }

    fun release() = ThreadUtils.invokeAtFrontUninterruptibly(handler) {
        gone = true
        try {
            listOf(src, one, two, small).forEach { it?.release() }; outs.forEach { it.fb.release() }; outs.clear()
            calm?.release(); meter?.release(); show?.release(); showLite?.release(); bare?.release(); drawer?.release(); yuv?.release()
        } catch (e: Exception) { Log.w("FaceLight", "release", e) }
        src = null; one = null; two = null; small = null; drawer = null; w = 0
    }
}
