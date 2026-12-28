package com.sesos.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import java.time.Instant

/** Builds a sanitized text report that the user copies by hand. Nothing is uploaded. */
object ErrorReport {
    const val ANALYZE_KEY = "analyze"
    private const val MAX_ENTRIES = 20

    data class Entry(val category: String, val message: String, val stack: String, val url: String?, val at: Long)

    data class Env(
        val appVersion: String, val appCode: Long, val android: String, val api: Int, val device: String,
        val abi: String, val ytDlp: String?, val library: String
    )

    private val entries = object : LinkedHashMap<String, Entry>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > MAX_ENTRIES
    }

    fun record(key: String, type: ErrorType, throwable: Throwable, url: String? = null) {
        val e = Entry(
            type.name, LogRedactor.sanitize(throwable.message, 600),
            LogRedactor.sanitize(LogRedactor.stackTrace(throwable), 4000), url, System.currentTimeMillis()
        )
        synchronized(entries) {
            entries.remove(key)
            entries[key] = e
        }
    }

    fun stripQuery(url: String): String = url.substringBefore('?').substringBefore('#')

    /** Pure; every free-text field is sanitized again here. */
    fun format(entry: Entry, env: Env, logs: List<String>, now: Long): String = buildString {
        appendLine("Sesos error report")
        appendLine("App: ${env.appVersion} (${env.appCode})")
        appendLine("Android: ${env.android} (API ${env.api})")
        appendLine("Device: ${env.device}")
        appendLine("ABI: ${env.abi}")
        appendLine("yt-dlp: ${env.ytDlp ?: "unknown"} / library ${env.library}")
        appendLine("Category: ${entry.category}")
        appendLine("Failed at: ${Instant.ofEpochMilli(entry.at)}")
        appendLine("Reported at: ${Instant.ofEpochMilli(now)}")
        entry.url?.let { appendLine("URL: ${LogRedactor.sanitize(stripQuery(it), 500)}") }
        appendLine("Message: ${LogRedactor.sanitize(entry.message, 600)}")
        if (entry.stack.isNotBlank()) {
            appendLine("Stack:")
            appendLine(LogRedactor.sanitize(entry.stack, 4000))
        }
        appendLine("Log:")
        logs.forEach { appendLine(LogRedactor.sanitize(it, 500)) }
    }

    private fun env(ctx: Context): Env {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        return Env(
            info.versionName ?: "?", code, Build.VERSION.RELEASE, Build.VERSION.SDK_INT,
            "${Build.MANUFACTURER} ${Build.MODEL}", Build.SUPPORTED_ABIS.firstOrNull() ?: "?",
            YtDlpUpdater.installed.value, ctx.getString(R.string.ytdl_library_version)
        )
    }

    fun copy(ctx: Context, key: String, type: ErrorType, message: String?, url: String?) {
        try {
            val entry = synchronized(entries) { entries[key] }
                ?: Entry(type.name, message.orEmpty(), "", url, System.currentTimeMillis())
            val text = format(entry, env(ctx), DLog.recent(), System.currentTimeMillis())
            val clip = ClipData.newPlainText("Sesos error report", text)
            clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
            ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            if (Build.VERSION.SDK_INT < 33) {
                Toast.makeText(ctx, LocaleHelper.wrap(ctx).getString(R.string.report_copied), Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            DLog.w("report copy failed: ${e.javaClass.simpleName}")
        }
    }
}
