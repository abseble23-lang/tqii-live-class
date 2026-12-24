package com.tqii.liveclass

import org.webrtc.ExternalAudioProcessingFactory
import java.nio.ByteBuffer

/**
 * Takes the noise around the speaker (fan, traffic, room) out of the microphone sound, on this phone.
 * It works after the echo has been removed. The phone's own noise filter must be off meanwhile:
 * two filters in a row cut the voice. [onUnable] is told when the sound comes in a form it can't clean.
 */
class VoiceCleaner private constructor(private val onUnable: () -> Unit) : ExternalAudioProcessingFactory.AudioProcessing {
    companion object {
        private const val FRAME = 480 // 10 ms at 48 kHz
        private val loaded: Boolean by lazy { try { System.loadLibrary("voicecleaner"); true } catch (_: Throwable) { false } }
        /** null on a phone that can't run it; the call then goes on as before. */
        fun create(onUnable: () -> Unit): VoiceCleaner? {
            if (!loaded) return null
            return VoiceCleaner(onUnable).takeIf { it.handle != 0L }
        }
    }

    @Volatile var on = true
    /** pieces of sound cleaned so far (for the log and the test) */
    @Volatile var cleaned = 0L; private set
    private var told = false
    private var handle = open()

    override fun initialize(sampleRateHz: Int, numChannels: Int) {}
    override fun reset(newRate: Int) {}

    @Synchronized
    override fun process(numBands: Int, numFrames: Int, buffer: ByteBuffer) {
        if (!on || handle == 0L) return
        if (numFrames != FRAME) { if (!told) { told = true; on = false; onUnable() }; return }
        run(handle, buffer)
        cleaned++
    }

    @Synchronized
    fun release() { val h = handle; handle = 0L; if (h != 0L) close(h) }

    private external fun open(): Long
    private external fun close(handle: Long)
    private external fun run(handle: Long, buffer: ByteBuffer)
}
