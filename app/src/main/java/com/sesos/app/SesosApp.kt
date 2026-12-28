package com.sesos.app

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SesosApp : Application(), ImageLoaderFactory {
    // one app-wide scope on its own background threads; never touches the main thread
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    /**
     * The single Coil loader of the app. The memory cache is a share of the app heap: 15%, 8% on low-RAM phones, so thumbnails
     * never compete with the player and yt-dlp for memory. Bitmaps use RGB_565 on low-RAM devices (half the memory).
     */
    override fun newImageLoader(): ImageLoader {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val lowRam = am?.isLowRamDevice == true || CodecPolicy.isLegacyDevice()
        return ImageLoader.Builder(this)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(if (lowRam) 0.08 else 0.15).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("thumbs")).maxSizeBytes(32L * 1024 * 1024).build() }
            .allowRgb565(lowRam)
            .crossfade(false)
            .respectCacheHeaders(false)
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        DLog.init(this)
        CookieStore.init(this)
        AppSettings.init(this)
        NetworkMonitor.init(this)
        DownloadScheduler.init(this)
        DownloadCenter.init(this)
        DownloadNotifier.init(this)
        // stale leftovers go, but partial files of running or resumable downloads stay (see TempCleaner)
        appScope.launch(Dispatchers.IO) { TempCleaner.run(this@SesosApp) }
        appScope.launch(Dispatchers.IO) {
            Engine.init(this@SesosApp)
            // refresh yt-dlp quietly in the background so site changes never break downloads
            if (Engine.state.value is Engine.State.Ready) {
                Transcoder.selfTest(this@SesosApp)
                Engine.autoUpdate(this@SesosApp)
            }
        }
    }
}
