package com.sesos.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import android.widget.Toast
import com.sesos.app.ui.NotificationPermissionPrompt
import com.sesos.app.ui.SharePopup

class ShareDownloadActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DownloadCenter.recoverInterrupted()
        if (savedInstanceState == null) handle(intent)
        setContent {
            NotificationPermissionPrompt {
                Toast.makeText(this, R.string.notif_denied_hint, Toast.LENGTH_LONG).show()
            }
            SharePopup(vm) { finish() }
        }
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(0, 0)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent?) {
        val text = i?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        if (i?.component?.className?.endsWith(".QuickShare") == true) vm.quickDownload(text)
        else vm.onSharedUrl(text)
    }
}
