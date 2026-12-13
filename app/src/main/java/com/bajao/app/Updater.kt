package com.bajao.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import java.io.File
import okhttp3.Request
import org.json.JSONObject

object Updater {
    private const val LATEST = "https://api.github.com/repos/akashprajapati-creator/bajao/releases/latest"
    const val ACTION_INSTALL_STATUS = "com.bajao.app.INSTALL_STATUS"

    data class Update(val version: String, val apkUrl: String)

    fun currentVersion(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    fun check(context: Context): Update? {
        val request = Request.Builder().url(LATEST).header("Accept", "application/vnd.github+json").build()
        Yt.http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val json = JSONObject(response.body!!.string())
            val version = json.getString("tag_name").removePrefix("v")
            if (version <= currentVersion(context)) return null
            val assets = json.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (asset.getString("name").endsWith(".apk")) {
                    return Update(version, asset.getString("browser_download_url"))
                }
            }
            return null
        }
    }

    fun download(context: Context, update: Update, onProgress: (Int) -> Unit): File {
        val file = File(context.cacheDir, "update.apk")
        Yt.http.newCall(Request.Builder().url(update.apkUrl).build()).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("download failed: HTTP ${response.code}")
            val body = response.body!!
            val total = body.contentLength()
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (total > 0) onProgress((done * 100 / total).toInt())
                    }
                }
            }
        }
        return file
    }

    fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("bajao.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val status = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).setAction(ACTION_INSTALL_STATUS),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(status.intentSender)
        }
    }
}
