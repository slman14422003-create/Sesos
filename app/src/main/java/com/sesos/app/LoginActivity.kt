package com.sesos.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.sesos.app.ui.SesosTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LoginActivity : ComponentActivity() {
    private var blocked by mutableStateOf(false)
    private var failed by mutableStateOf(false)
    private var saving = false
    private var blank by mutableStateOf(false)
    private var web: WebView? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val site = Site.entries.firstOrNull { it.id == intent.getStringExtra(EX_SITE) } ?: return finish()
        setContent {
            SesosTheme {
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) importFile(site, uri)
                }
                BackHandler { if (web?.canGoBack() == true) web?.goBack() else finish() }
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding()) {
                        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { finish() }) { Text(stringResource(R.string.close)) }
                            TextButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.web_import)) }
                            TextButton(onClick = { save(site) }) { Text(stringResource(R.string.web_done)) }
                        }
                        if (blocked) Text(stringResource(R.string.web_blocked), Modifier.padding(12.dp), MaterialTheme.colorScheme.error)
                        if (blank) Text(stringResource(R.string.web_blank), Modifier.padding(12.dp), MaterialTheme.colorScheme.error)
                        if (failed) Text(stringResource(R.string.web_no_session), Modifier.padding(12.dp), MaterialTheme.colorScheme.error)
                        AndroidView(factory = { createWeb(it, site) }, modifier = Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }

    private fun createWeb(ctx: Context, site: Site) = WebView(ctx).apply {
        web = this
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.scheme != "https"

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if ("disallowed_useragent" in url || "/signin/rejected" in url) blocked = true
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (Site.forUrl(url) == site && "login" !in url) save(site, silent = true)
                view.postDelayed({ checkBlank(view) }, 8000)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                blank = false
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) blank = true
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                finish()
                return true
            }
        }
        loadUrl(site.loginUrl)
    }

    private fun checkBlank(view: WebView) {
        if (web !== view) return
        view.evaluateJavascript(
            "!!document.body && (document.body.innerText.trim().length > 0 || document.querySelector('input') !== null)"
        ) { if (it == "false") blank = true }
    }

    private fun save(site: Site, silent: Boolean = false) {
        if (saving) return
        saving = true
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                WebCookies.export(applicationContext, site)?.let { CookieStore.importText(site, it) } == true
            }
            saving = false
            if (ok) done() else if (!silent) failed = true
        }
    }

    private fun importFile(site: Site, uri: Uri) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { CookieStore.importFile(applicationContext, site, uri) }.getOrDefault(false)
            }
            if (ok) done() else failed = true
        }
    }

    private fun done() {
        WebCookies.clear()
        finish()
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        if (isFinishing) WebCookies.clear()
        super.onDestroy()
    }

    companion object {
        const val EX_SITE = "site"
    }
}
