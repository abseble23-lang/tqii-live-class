package com.alapon.meet

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

/** Asks the server for the newest আলাপন release and opens its download. */
object Updater {
    data class Update(val versionCode: Int, val url: String, val notes: String)

    fun currentVersion(ctx: Context): Int {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else @Suppress("DEPRECATION") pi.versionCode
    }

    suspend fun check(ctx: Context): Update? = try {
        val r = Api.call("version")
        val v = r.optInt("version")
        val url = r.optString("url")
        if (v > currentVersion(ctx) && url.endsWith(".apk")) Update(v, url, r.optString("notes")) else null
    } catch (_: Exception) { null }

    /** Opens the download in the browser; the person installs it themselves (no install permission in the app). */
    fun openDownload(ctx: Context, u: Update) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Config.DOWNLOAD_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
