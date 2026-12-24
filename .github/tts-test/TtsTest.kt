package com.tqii.liveclass

import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class TtsTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private fun log(s: String) = Log.i("TtsTest", s)

    @Test fun voices() {
        val up = CountDownLatch(1)
        val t = TextToSpeech(ctx) { log("init $it"); up.countDown() }
        up.await(40, TimeUnit.SECONDS)
        log("engines ${t.engines.map { it.name }} default ${t.defaultEngine}")
        for (l in listOf(Locale("bn", "BD"), Locale("bn", "IN"))) log("$l available=${t.isLanguageAvailable(l)} set=${t.setLanguage(l)}")
        val dir = ctx.getExternalFilesDir("tts")!!
        val done = java.util.concurrent.ConcurrentHashMap<String, String>()
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onDone(id: String) { done[id] = "ok" }
            @Deprecated("") override fun onError(id: String) { done[id] = "error" }
            override fun onError(id: String, code: Int) { done[id] = "error $code" }
        })
        for (round in 1..1) {
            val vs = try { t.voices.filter { it.locale.language.startsWith("bn") || it.locale.isO3Language == "ben" }.filter { "bnf" !in it.name && "bnx" !in it.name && "language" !in it.name } } catch (e: Exception) { log("voices $e"); emptyList() }
            log("round $round: " + vs.joinToString { "${it.name} net=${it.isNetworkConnectionRequired} q=${it.quality} f=${it.features}" })
            for (v in vs) {
                val id = "$round-${v.name}"
                if (done.any { it.key.endsWith(v.name) && it.value == "ok" }) continue
                log("set ${v.name} ${t.setVoice(v)}")
                t.synthesizeToFile("আপনার শিক্ষার্থী আব্দুল্লাহ আল মামুনের ক্লাসের সময় হয়েছে। ক্লাসে জয়েন করুন।", Bundle(), File(dir, "$id.wav"), id)
                val end = System.currentTimeMillis() + 40_000
                while (done[id] == null && System.currentTimeMillis() < end) Thread.sleep(300)
                log("$id -> ${done[id]} ${File(dir, "$id.wav").length()}")
            }
            
        }
        t.shutdown()
    }
}
