package com.sesos.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SesosApp : Application() {
    // one app-wide scope on its own background threads; never touches the main thread
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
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
            if (Engine.state.value is Engine.State.Ready) Engine.autoUpdate(this@SesosApp)
        }
    }
}
