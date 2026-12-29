package com.sesos.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Updates the app from the GitHub releases the CI publishes (tag build-N, one APK per ABI, SHA256SUMS.txt). */
object AppUpdater {
    private const val LATEST = "https://api.github.com/repos/slman14422003-create/Sesos/releases/latest"

    data class Release(val build: Int, val notes: String, val apk: String, val sums: String, val name: String)

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "Sesos")
        if (responseCode != 200) { disconnect(); error("HTTP $responseCode") }
    }

    private fun text(url: String) = open(url).inputStream.bufferedReader().use { it.readText() }

    fun installedBuild(ctx: Context): Int =
        (PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0)) / 10).toInt()

    /** Null when the installed build is already the newest. Blocking: call on Dispatchers.IO. */
    fun check(ctx: Context): Release? {
        val json = JSONObject(text(LATEST))
        val build = json.getString("tag_name").removePrefix("build-").toInt()
        if (build <= installedBuild(ctx)) return null
        val assets = json.getJSONArray("assets")
        val urls = (0 until assets.length()).map { assets.getJSONObject(it) }
            .associate { it.getString("name") to it.getString("browser_download_url") }
        // the ABI this installation runs on, not merely the first one the phone supports
        val abi = if (ctx.applicationInfo.nativeLibraryDir.endsWith("arm64")) "arm64-v8a" else "armeabi-v7a"
        val name = "Sesos-$abi.apk"
        return Release(build, json.optString("body"), urls.getValue(name), urls.getValue("SHA256SUMS.txt"), name)
    }

    fun download(ctx: Context, r: Release, onProgress: (Float) -> Unit): File {
        val expected = text(r.sums).lineSequence().map { it.trim().split(Regex("\\s+")) }
            .first { it.size == 2 && it[1] == r.name }[0]
        val dir = File(ctx.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, r.name)
        val c = open(r.apk)
        val total = c.contentLength
        c.inputStream.use { input ->
            file.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0) onProgress(done.toFloat() / total)
                }
            }
        }
        if (!YtDlpUpdater.sha256(file).equals(expected, ignoreCase = true)) { file.delete(); error("checksum") }
        return file
    }

    /** Opens the system installer; Android itself rejects an APK signed with a different key. */
    fun install(ctx: Context, file: File) {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
