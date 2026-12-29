package com.tqii.liveclass

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.StatFs
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A web page inside the app cannot save what it made itself (a recording, a picture): Android's download manager
 * knows nothing of it. The page hands the file over here piece by piece, and it goes to the phone's gallery or Downloads.
 * Every call carries a key that only the panel's own page gets, so a frame of another site inside it can do nothing here.
 */
class PanelFiles(private val ctx: Context, private val main: Handler, private val ask: (List<String>, () -> Unit) -> Boolean) {
    private class Out(val uri: Uri?, val file: File?, val stream: OutputStream, val mime: String, val size: Long, var at: Long = 0)

    private val key = UUID.randomUUID().toString()
    private val open = ConcurrentHashMap<Int, Out>()
    private val next = AtomicInteger(1)

    private fun folder(mime: String) = when { mime.startsWith("video/") -> Environment.DIRECTORY_MOVIES; mime.startsWith("image/") -> Environment.DIRECTORY_PICTURES; else -> Environment.DIRECTORY_DOWNLOADS }

    /** Before Android 10 the gallery needs the person's permission; the page waits while it is asked. */
    private fun mayWrite(): Boolean {
        fun has() = Build.VERSION.SDK_INT >= 29 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        if (has()) return true
        val said = CountDownLatch(1)
        main.post { if (!ask(listOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)) { said.countDown() }) said.countDown() }
        said.await(60, TimeUnit.SECONDS)
        return has()
    }

    /** The number of the new file; 0 = it cannot be made, -1 = the phone has no room. */
    @JavascriptInterface
    fun begin(k: String, name: String, type: String, size: Double): Int {
        if (k != key || size <= 0 || !mayWrite()) return 0
        val bytes = size.toLong(); val mime = type.substringBefore(';').ifBlank { "application/octet-stream" }
        val clean = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().trimStart('.').ifBlank { "TQII" }
        return try {
            if (StatFs(Environment.getExternalStorageDirectory().path).availableBytes < bytes + 30_000_000L) return -1
            val out = if (Build.VERSION.SDK_INT >= 29) {
                val where = when (folder(mime)) { Environment.DIRECTORY_MOVIES -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI; Environment.DIRECTORY_PICTURES -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI; else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI }
                val uri = ctx.contentResolver.insert(where, ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, clean); put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, folder(mime) + "/TQII"); put(MediaStore.MediaColumns.IS_PENDING, 1)
                }) ?: return 0
                val s = try { ctx.contentResolver.openOutputStream(uri) } catch (_: Exception) { null }
                if (s == null) { ctx.contentResolver.delete(uri, null, null); return 0 }
                Out(uri, null, s, mime, bytes)
            } else {
                @Suppress("DEPRECATION") val dir = File(Environment.getExternalStoragePublicDirectory(folder(mime)), "TQII").apply { mkdirs() }
                val dot = clean.lastIndexOf('.').takeIf { it > 0 } ?: clean.length
                val f = generateSequence(0) { it + 1 }.map { File(dir, if (it == 0) clean else clean.take(dot) + " ($it)" + clean.drop(dot)) }.first { !it.exists() }
                Out(null, f, f.outputStream(), mime, bytes)
            }
            next.getAndIncrement().also { open[it] = out }
        } catch (e: Exception) { Diag.log("panel file: ${e.message}"); 0 }
    }

    @JavascriptInterface
    fun part(k: String, id: Int, data: String): Boolean {
        val o = (if (k == key) open[id] else null) ?: return false
        return try { val b = Base64.decode(data, Base64.DEFAULT); o.stream.write(b); o.at += b.size; true } catch (e: Exception) { Diag.log("panel file: ${e.message}"); false }
    }

    /** [share]: the phone's own window for sending it on opens as well (Google Drive is one of the places there). */
    @JavascriptInterface
    fun end(k: String, id: Int, ok: Boolean, share: Boolean): Boolean {
        val o = (if (k == key) open.remove(id) else null) ?: return false
        var good = ok && o.at == o.size
        try { o.stream.flush(); o.stream.close() } catch (_: Exception) { good = false }
        if (!good) { drop(o); return false }
        if (o.uri != null) {
            try { ctx.contentResolver.update(o.uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) } catch (_: Exception) { drop(o); return false }
            done(o.uri, o.mime, share)
        } else MediaScannerConnection.scanFile(ctx, arrayOf(o.file!!.path), arrayOf(o.mime)) { _, uri -> done(uri, o.mime, share) }
        return true
    }

    private fun drop(o: Out) { try { o.stream.close() } catch (_: Exception) {}; try { o.uri?.let { ctx.contentResolver.delete(it, null, null) }; o.file?.delete() } catch (_: Exception) {} }

    /** The page is gone: what it had not finished leaves nothing behind. */
    fun clear() { open.keys.toList().forEach { id -> open.remove(id)?.let(::drop) } }

    private fun done(uri: Uri?, mime: String, share: Boolean) = main.post {
        val gallery = folder(mime) != Environment.DIRECTORY_DOWNLOADS
        Toast.makeText(ctx, if (gallery) tr("ফোনের গ্যালারিতে সেভ হয়েছে (TQII)", "Saved in the phone's gallery (TQII)") else tr("ফোনের Downloads-এ সেভ হয়েছে (TQII)", "Saved in Downloads (TQII)"), Toast.LENGTH_LONG).show()
        if (share && uri != null) try {
            val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: Exception) { }
    }

    /** What the panel's page gets: TQIIFiles.save(), and every "download" link of something the page made goes the same way. */
    val script: String get() = """(function(){if(window.TQIIFiles)return;var B=window.TQIIFile,K='$key',P=786432;
function b64(b){return new Promise(function(y,n){var r=new FileReader();r.onload=function(){y(String(r.result).split(',')[1]||'')};r.onerror=n;r.readAsDataURL(b)})}
window.TQIIFiles={save:async function(b,name,share,onPart){var id=B.begin(K,name,b.type||'',b.size);if(id<1)return id<0?'full':'failed';
try{for(var at=0;at<b.size;at+=P){if(!B.part(K,id,await b64(b.slice(at,at+P))))throw 0;if(onPart)onPart(Math.min(99,Math.round((at+P)/b.size*100)))}}catch(e){B.end(K,id,false,false);return 'failed'}
if(!B.end(K,id,true,!!share))return 'failed';if(onPart)onPart(100);return 'saved'}};
document.addEventListener('click',function(e){var a=e.target&&e.target.closest?e.target.closest('a[download]'):null;if(!a||!/^(blob|data):/.test(a.href))return;var n=a.download||'TQII';e.preventDefault();
fetch(a.href).then(function(r){return r.blob()}).then(function(b){return window.TQIIFiles.save(b,n,false)})},true)})();"""
}
