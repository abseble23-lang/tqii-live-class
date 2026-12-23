package com.tqii.liveclass

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.util.concurrent.TimeUnit

/** Checks GitHub Releases for a newer APK, downloads it and opens the system installer. */
object Updater {
    private const val REPO = "https://github.com/abseble23-lang/tqii-live-class/releases"
    private const val LIST = "https://api.github.com/repos/abseble23-lang/tqii-live-class/releases?per_page=30"

    data class Update(val versionCode: Int, val url: String)

    /** What one look for a new version found. */
    sealed interface Found { data class New(val update: Update) : Found; data object UpToDate : Found; data object NoAnswer : Found }

    /** Raised by the version line in the settings, so the update window looks again at once. */
    var asked by mutableIntStateOf(0)

    fun currentVersion(ctx: Context): Int {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else @Suppress("DEPRECATION") pi.versionCode
    }

    /** App releases are v1.0.N; the same place also holds the Qaida app (qaida-v1.0.N), which never counts here. */
    fun codeOf(tag: String): Int? = Regex("""v\d+\.\d+\.(\d+)""").matchEntire(tag)?.groupValues?.get(1)?.toIntOrNull()

    suspend fun check(ctx: Context): Found = withContext(Dispatchers.IO) {
        try {
            // The web address has no hourly limit. The API has one that all phones behind the same mobile network share.
            val tag = latestTag() ?: newestFromList() ?: return@withContext Found.NoAnswer
            val code = codeOf(tag) ?: return@withContext Found.NoAnswer
            if (code <= currentVersion(ctx)) { File(ctx.cacheDir, "updates").deleteRecursively(); return@withContext Found.UpToDate }
            val url = "$REPO/download/$tag/${BuildConfig.APK_NAME}"
            // The release appears a little before its files do.
            val there = direct.newCall(Request.Builder().url(url).head().build()).execute().use { it.code < 400 }
            if (there) Found.New(Update(code, url)) else Found.NoAnswer
        } catch (e: CancellationException) { throw e } catch (_: Exception) { Found.NoAnswer }
    }

    private val quick by lazy { Api.http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build() }
    private val direct by lazy { quick.newBuilder().followRedirects(false).build() }

    private fun latestTag(): String? = try {
        direct.newCall(Request.Builder().url("$REPO/latest").build()).execute()
            .use { it.header("Location")?.substringAfterLast("/tag/", "")?.takeIf { t -> codeOf(t) != null } }
    } catch (_: java.io.IOException) { null }

    private fun newestFromList(): String? =
        quick.newCall(Request.Builder().url(LIST).header("Accept", "application/vnd.github+json").build()).execute().use { r ->
            if (!r.isSuccessful) return null
            val a = JSONArray(r.body?.string() ?: return null)
            (0 until a.length()).map { a.getJSONObject(it).optString("tag_name") }.filter { codeOf(it) != null }.maxByOrNull { codeOf(it)!! }
        }

    /** Downloads the APK; [progress] gets 0..100. Returns the file. */
    suspend fun download(ctx: Context, u: Update, progress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "TQII-${u.versionCode}.apk")
        if (out.exists()) return@withContext out // already downloaded, only the install was left
        dir.listFiles()?.forEach { it.delete() }
        val part = File(dir, "part")
        Api.http.newCall(Request.Builder().url(u.url).build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            val body = r.body ?: throw java.io.IOException("empty")
            val total = body.contentLength()
            body.byteStream().use { input ->
                part.outputStream().use { os ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    var last = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        os.write(buf, 0, n)
                        read += n
                        if (total > 0) {
                            val pct = (read * 100 / total).toInt()
                            if (pct != last) { last = pct; withContext(Dispatchers.Main) { progress(pct) } }
                        }
                    }
                    if (total > 0 && read != total) throw java.io.IOException("cut off")
                }
            }
        }
        if (!part.renameTo(out)) throw java.io.IOException("rename")
        out
    }

    fun mayInstall(ctx: Context) = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    /** True if we may launch the installer; otherwise opens the "install unknown apps" setting. */
    fun ensureInstallPermission(ctx: Context): Boolean {
        if (!mayInstall(ctx)) {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return false
        }
        return true
    }

    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
