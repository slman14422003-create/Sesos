package com.sesos.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.data?.schemeSpecificPart ?: return
        val action = intent.action ?: return
        val app = context.applicationContext
        val result = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                // a fresh process has to restore the queue before it knows this id
                if (action == RETRY) {
                    val item = DownloadCenter.restore(id)
                    if (item?.status == Status.ERROR) DownloadService.retry(app, item)
                    return@launch
                }
                if (DownloadCenter.get(id) == null) {
                    DownloadCenter.recoverInterrupted()
                    withTimeoutOrNull(5_000) { while (DownloadCenter.get(id) == null) delay(100) }
                }
                if (DownloadCenter.get(id) == null) DownloadNotifier.cancel(app, id)
                else when (action) {
                    PAUSE -> DownloadService.pause(id)
                    RESUME -> DownloadService.resume(id)
                    CANCEL -> DownloadService.cancel(id)
                }
            } catch (t: Throwable) {
                // a failed notification action must never crash the app process
                DLog.w("notification action $action failed id=$id", t)
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        const val RETRY = "com.sesos.app.RETRY"
        const val PAUSE = "com.sesos.app.PAUSE"
        const val RESUME = "com.sesos.app.RESUME"
        const val CANCEL = "com.sesos.app.CANCEL"
    }
}
