package com.tqii.liveclass

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * "আপনার শিক্ষার্থী … ক্লাসের সময় হয়েছে": spoken by the phone's own Bangla voice, so no name leaves the phone.
 * Made beforehand and kept as small files. A phone without a male Bangla voice says the general sentence instead.
 */
object AlarmVoice {
    /** Male Bangla voices of the phone's speech engine, best first. */
    private val MALE = listOf("bn-bd-x-ban-local", "bn-in-x-bnm-local")
    private const val ENGINE = "com.google.android.tts"
    private val lock = Mutex()

    private fun dir(ctx: Context) = File(ctx.filesDir, "alarm-voice").apply { mkdirs() }
    private fun file(ctx: Context, text: String) = File(dir(ctx), UUID.nameUUIDFromBytes(text.toByteArray()).toString() + ".wav")
    private fun good(f: File) = f.length() > 20_000

    fun clear(ctx: Context) { dir(ctx).listFiles()?.forEach { it.delete() } }

    /** Makes what is missing and removes what is no longer needed. */
    suspend fun prepare(ctx: Context, items: List<AlarmItem>) {
        if (!ClassAlarm.speak || items.isEmpty()) return
        // students who start together are named in one sentence
        val want = (items.map { listOf(it) } + items.groupBy { it.time }.values.filter { it.size > 1 }.flatMap { g ->
            g.flatMap { it.days }.toSet().map { d -> g.filter { d in it.days } }.filter { it.size > 1 }
        }).map { l -> Say.sentence(l.map { it.name }) }.toSet()
        val keep = want.map { file(ctx, it) }.toSet()
        withContext(Dispatchers.IO) { dir(ctx).listFiles()?.filter { it !in keep }?.forEach { it.delete() } }
        val missing = want.filter { !good(file(ctx, it)) }
        if (missing.isNotEmpty()) make(ctx, missing)
    }

    /** The clip for these students, or null: then the general sentence is spoken. */
    suspend fun ready(ctx: Context, items: List<AlarmItem>): File? {
        val text = Say.sentence(items.map { it.name }); val f = file(ctx, text)
        if (!good(f)) withTimeoutOrNull(4_000) { make(ctx, listOf(text)) }
        return f.takeIf(::good)
    }

    private fun male(t: TextToSpeech): Voice? {
        val all = try { t.voices.orEmpty() } catch (_: Exception) { emptySet() }
        return MALE.firstNotNullOfOrNull { n -> all.firstOrNull { it.name == n && !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features } }
    }

    private suspend fun make(ctx: Context, texts: List<String>) = lock.withLock {
        val up = CompletableDeferred<Boolean>()
        val t = TextToSpeech(ctx.applicationContext, { up.complete(it == TextToSpeech.SUCCESS) }, ENGINE)
        try {
            if (withTimeoutOrNull(8_000) { up.await() } != true) return@withLock
            val waits = HashMap<String, CompletableDeferred<Boolean>>()
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { synchronized(waits) { waits[id] }?.complete(true) }
                @Deprecated("old phones") override fun onError(id: String?) { synchronized(waits) { waits[id] }?.complete(false) }
            })
            var v = male(t)
            if (v == null) {
                // asking for the language makes the phone fetch its voices; they are used the next time
                t.setLanguage(Locale("bn", "IN")); kotlinx.coroutines.delay(1_500); v = male(t)
            }
            if (v == null || t.setVoice(v) != TextToSpeech.SUCCESS) { Log.i("AlarmVoice", "no male Bangla voice on this phone"); return@withLock }
            t.setSpeechRate(0.92f)
            for (s in texts) {
                val out = file(ctx, s); val tmp = File(out.path + ".part"); val id = out.name
                val w = CompletableDeferred<Boolean>(); synchronized(waits) { waits[id] = w }
                t.synthesizeToFile(s, Bundle(), tmp, id)
                if (withTimeoutOrNull(15_000) { w.await() } == true && good(tmp)) tmp.renameTo(out) else tmp.delete()
            }
        } catch (e: Exception) { e.pass(); Log.w("AlarmVoice", "make", e) } finally { t.shutdown() }
    }
}
