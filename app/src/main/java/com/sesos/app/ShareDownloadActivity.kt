package com.sesos.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sesos.app.ui.SesosTheme
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import android.widget.Toast
import com.sesos.app.ui.NotificationPermissionPrompt
import com.sesos.app.ui.SharePopup

@OptIn(ExperimentalMaterial3Api::class)
class ShareDownloadActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    /** Shared text waiting for the user to pick quick or normal download. */
    private var pending by mutableStateOf<String?>(null)

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DownloadCenter.recoverInterrupted()
        if (savedInstanceState == null) handle(intent)
        else pending = savedInstanceState.getString("pending")
        setContent {
            NotificationPermissionPrompt {
                Toast.makeText(this, R.string.notif_denied_hint, Toast.LENGTH_LONG).show()
            }
            val text = pending
            if (text == null) SharePopup(vm) { finish() }
            else SesosTheme {
                ModalBottomSheet(onDismissRequest = { finish() }) {
                    Column(
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(stringResource(R.string.share_choose), style = MaterialTheme.typography.titleLarge)
                        Button({ quick(text) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.share_quick)) }
                        OutlinedButton({ normal(text) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.share_normal)) }
                    }
                }
            }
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
        // no link in the text: let the normal sheet show its own error
        if (UrlUtils.extract(text) == null) normal(text) else pending = text
    }

    private fun normal(text: String) {
        pending = null
        vm.onSharedUrl(text, false)
    }

    /** Queues the download and leaves at once; progress is shown by the notification. */
    private fun quick(text: String) {
        val url = UrlUtils.extract(text) ?: return normal(text)
        val stub = MediaInfo(url, Uri.parse(url).host ?: url, null, null, 0, emptyList(), true, true, null)
        val id = DownloadService.start(applicationContext, stub, Kind.VIDEO, 720, false)
        CodecPolicy.forceCompat(id)
        Toast.makeText(this, R.string.download_started, Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pending", pending)
    }
}
