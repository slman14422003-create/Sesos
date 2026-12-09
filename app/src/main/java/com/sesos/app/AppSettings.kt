package com.sesos.app

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ColorMode { SESOS, DEVICE }
enum class DarkStyle { TRUE_BLACK, DARK_GRAY }

/** User options for previews, downloads, appearance and the yt-dlp updater. Backed by the same preferences file the app already uses. */
object AppSettings {
    const val DEFAULT_CONCURRENT = 2
    const val MIN_CONCURRENT = 1
    const val MAX_CONCURRENT = 4
    const val LARGE_MOBILE_BYTES = 100L * 1024 * 1024

    private const val FILE = "sesos_prefs"
    private const val K_DATA_SAVER = "data_saver"
    private const val K_WIFI_ONLY = "wifi_only"
    private const val K_CONCURRENT = "max_concurrent"
    private const val K_AUTO_UPDATE = "ytdlp_auto_update"
    private const val K_COMPAT = "compat_mode"
    private const val K_AUTO_CONVERT = "auto_convert"
    private const val K_COLOR_MODE = "color_mode"
    private const val K_DARK_STYLE = "dark_style"
    private const val K_PERF_MODE = "perf_mode"
    private const val K_QUICK_SITES = "quick_sites"

    /** Ids of the Home quick-site shortcuts, in their default order. */
    val QUICK_SITE_IDS = listOf("youtube", "facebook", "instagram")

    @Volatile private var prefs: SharedPreferences? = null

    private val _dataSaver = MutableStateFlow(false)
    private val _wifiOnly = MutableStateFlow(false)
    private val _maxConcurrent = MutableStateFlow(DEFAULT_CONCURRENT)
    private val _autoUpdate = MutableStateFlow(true)
    // high compatibility (H.264 + AAC only): on by default for 32-bit devices, which often cannot decode AV1/VP9
    private val _compat = MutableStateFlow(false)
    private val _autoConvert = MutableStateFlow(true)
    private val _colorMode = MutableStateFlow(ColorMode.SESOS)
    private val _darkStyle = MutableStateFlow(DarkStyle.TRUE_BLACK)
    // performance mode: no blur/shadows/parallax/long transitions; on by default for 32-bit devices
    private val _perfMode = MutableStateFlow(false)
    private val _quickSites = MutableStateFlow(QuickSiteLayout.default(QUICK_SITE_IDS))

    val dataSaver: StateFlow<Boolean> get() = _dataSaver
    val wifiOnly: StateFlow<Boolean> get() = _wifiOnly
    val maxConcurrent: StateFlow<Int> get() = _maxConcurrent
    val autoUpdateYtDlp: StateFlow<Boolean> get() = _autoUpdate
    val compatMode: StateFlow<Boolean> get() = _compat
    val autoConvert: StateFlow<Boolean> get() = _autoConvert
    val colorMode: StateFlow<ColorMode> get() = _colorMode
    val darkStyle: StateFlow<DarkStyle> get() = _darkStyle
    val performanceMode: StateFlow<Boolean> get() = _perfMode
    val quickSites: StateFlow<QuickSiteLayout> get() = _quickSites

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        prefs = p
        _dataSaver.value = p.getBoolean(K_DATA_SAVER, false)
        _wifiOnly.value = p.getBoolean(K_WIFI_ONLY, false)
        _maxConcurrent.value = p.getInt(K_CONCURRENT, DEFAULT_CONCURRENT).coerceIn(MIN_CONCURRENT, MAX_CONCURRENT)
        _autoUpdate.value = p.getBoolean(K_AUTO_UPDATE, true)
        _compat.value = if (p.contains(K_COMPAT)) p.getBoolean(K_COMPAT, false) else CodecPolicy.isLegacyDevice()
        _autoConvert.value = p.getBoolean(K_AUTO_CONVERT, true)
        _colorMode.value = runCatching { ColorMode.valueOf(p.getString(K_COLOR_MODE, null) ?: "") }.getOrDefault(ColorMode.SESOS)
        _darkStyle.value = runCatching { DarkStyle.valueOf(p.getString(K_DARK_STYLE, null) ?: "") }.getOrDefault(DarkStyle.TRUE_BLACK)
        _perfMode.value = if (p.contains(K_PERF_MODE)) p.getBoolean(K_PERF_MODE, false) else CodecPolicy.isLegacyDevice()
        _quickSites.value = QuickSiteLayout.decode(p.getString(K_QUICK_SITES, null), QUICK_SITE_IDS)
    }

    fun setColorMode(m: ColorMode) {
        _colorMode.value = m
        prefs?.edit()?.putString(K_COLOR_MODE, m.name)?.apply()
    }

    fun setDarkStyle(d: DarkStyle) {
        _darkStyle.value = d
        prefs?.edit()?.putString(K_DARK_STYLE, d.name)?.apply()
    }

    fun setPerformanceMode(on: Boolean) {
        _perfMode.value = on
        prefs?.edit()?.putBoolean(K_PERF_MODE, on)?.apply()
    }

    fun setQuickSites(layout: QuickSiteLayout) {
        _quickSites.value = layout
        prefs?.edit()?.putString(K_QUICK_SITES, layout.encode())?.apply()
    }

    fun setCompat(on: Boolean) {
        _compat.value = on
        prefs?.edit()?.putBoolean(K_COMPAT, on)?.apply()
    }

    fun setAutoConvert(on: Boolean) {
        _autoConvert.value = on
        prefs?.edit()?.putBoolean(K_AUTO_CONVERT, on)?.apply()
    }

    fun setDataSaver(on: Boolean) {
        _dataSaver.value = on
        prefs?.edit()?.putBoolean(K_DATA_SAVER, on)?.apply()
    }

    fun setWifiOnly(on: Boolean) {
        _wifiOnly.value = on
        prefs?.edit()?.putBoolean(K_WIFI_ONLY, on)?.apply()
        DownloadScheduler.onPolicyChanged()
    }

    fun setMaxConcurrent(n: Int) {
        val v = n.coerceIn(MIN_CONCURRENT, MAX_CONCURRENT)
        _maxConcurrent.value = v
        prefs?.edit()?.putInt(K_CONCURRENT, v)?.apply()
        DownloadScheduler.pump()
    }

    fun setAutoUpdate(on: Boolean) {
        _autoUpdate.value = on
        prefs?.edit()?.putBoolean(K_AUTO_UPDATE, on)?.apply()
    }
}
