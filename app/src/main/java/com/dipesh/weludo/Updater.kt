package com.dipesh.weludo

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-game updates from GitHub Releases (no sign-in needed).
 * CI tags each build as "build-N" where N == versionCode, and attaches WeLudo.apk.
 */
object Updater {
    const val REPO = "di-dk/WeLudo"
    const val ACTION_INSTALL_STATUS = "com.dipesh.weludo.INSTALL_STATUS"

    class Info(val build: Int, val url: String, val size: Long, val notes: String)

    fun currentBuild(ctx: Context): Int {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
    }

    /** Blocking: call from a background thread. Returns the latest release, or throws. */
    fun latest(): Info {
        val conn = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "WeLudo")
        conn.connectTimeout = 10000; conn.readTimeout = 15000
        try {
            if (conn.responseCode != 200) throw Exception("Update server returned ${conn.responseCode}")
            val js = JSONObject(conn.inputStream.bufferedReader().readText())
            val tag = js.getString("tag_name")
            val build = tag.substringAfterLast('-').toIntOrNull() ?: 0
            val assets = js.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name").endsWith(".apk")) {
                    return Info(build, a.getString("browser_download_url"), a.optLong("size", 0), js.optString("body", ""))
                }
            }
            throw Exception("No APK in latest release")
        } finally {
            conn.disconnect()
        }
    }

    /** Blocking download with progress 0..100. */
    fun download(info: Info, out: File, progress: (Int) -> Unit) {
        var url = info.url
        var conn: HttpURLConnection
        var hops = 0
        while (true) {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "WeLudo")
            conn.connectTimeout = 15000; conn.readTimeout = 30000
            val code = conn.responseCode
            if (code in 300..399 && hops < 5) {
                url = conn.getHeaderField("Location"); conn.disconnect(); hops++; continue
            }
            if (code != 200) throw Exception("Download failed ($code)")
            break
        }
        val total = if (conn.contentLength > 0) conn.contentLength.toLong() else info.size
        conn.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                var last = -1
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    done += n
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt()
                        if (pct != last) { last = pct; progress(pct) }
                    }
                }
            }
        }
        conn.disconnect()
    }

    /** Android 8+ needs "install unknown apps" allowed for this app. Returns false if we sent the user to settings. */
    fun ensureInstallPermission(act: Activity): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            try {
                act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
            } catch (_: Exception) {
            }
            return false
        }
        return true
    }

    /** Hands the APK to the system installer; the result comes back to MainActivity.onNewIntent. */
    fun install(act: Activity, apk: File) {
        val installer = act.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("weludo.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val intent = Intent(act, MainActivity::class.java).setAction(ACTION_INSTALL_STATUS)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            var flags = PendingIntent.FLAG_UPDATE_CURRENT
            if (Build.VERSION.SDK_INT >= 31) flags = flags or PendingIntent.FLAG_MUTABLE
            val pending = PendingIntent.getActivity(act, 0, intent, flags)
            s.commit(pending.intentSender)
        }
    }
}
