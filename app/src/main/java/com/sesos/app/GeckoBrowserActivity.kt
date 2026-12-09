package com.sesos.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.sesos.app.ui.CircleButton
import com.sesos.app.ui.Corners
import com.sesos.app.ui.Spacing
import com.sesos.app.ui.bounceClick
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension

/** True when the page is a single video / reel / post that can be handed to the downloader. */
internal fun looksLikeMedia(url: String): Boolean {
    val u = url.lowercase()
    return Regex("instagram\\.com/(p|reel|reels|tv)/").containsMatchIn(u) ||
        Regex("facebook\\.com/(watch|reel|share/(v|r)/|[^/?]+/videos/|photo|permalink|story\\.php)").containsMatchIn(u) ||
        Regex("(youtube\\.com/(watch|shorts)|youtu\\.be/)").containsMatchIn(u)
}

/** Shared GeckoView runtime + the bridge to the built-in extension (assets/sesos-ext). */
object GeckoBridge {
    val url = MutableStateFlow("")
    @Volatile private var runtime: GeckoRuntime? = null
    private var extensionRequested = false

    fun runtime(ctx: Context): GeckoRuntime =
        runtime ?: synchronized(this) {
            runtime ?: GeckoRuntime.create(ctx.applicationContext).also { runtime = it }
        }

    private val delegate = object : WebExtension.MessageDelegate {
        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender
        ): GeckoResult<Any>? {
            try { handle(message) } catch (e: Throwable) { DLog.e("gecko message", e) }
            return null
        }
    }

    fun ensureExtension(ctx: Context) {
        val rt = runtime(ctx)
        if (extensionRequested) return
        extensionRequested = true
        rt.webExtensionController
            .ensureBuiltIn("resource://android/assets/sesos-ext/", "sesos@sesos.app")
            .accept(
                { ext -> ext?.setMessageDelegate(delegate, "browser") },
                { e -> DLog.e("extension install failed", e) }
            )
    }

    private fun handle(message: Any) {
        val o = message as? JSONObject ?: return
        when (o.optString("type")) {
            "url" -> {
                val next = o.optString("url")
                if (next.isNotBlank() && next != url.value) {
                    DLog.d("browser url changed: ${url.value} -> $next")
                    url.value = next
                }
                val ua = o.optString("ua")
                if (ua.isNotBlank()) CookieStore.saveUserAgent(ua)
            }
            "cookies" -> saveCookies(o.optJSONArray("cookies") ?: return)
        }
    }

    /** Writes a session for every site whose login cookies are present (never overwrites with an empty one). */
    private fun saveCookies(all: JSONArray) {
        for (site in Site.entries) {
            val mine = JSONArray()
            var hasSession = false
            for (i in 0 until all.length()) {
                val c = all.optJSONObject(i) ?: continue
                val domain = c.optString("domain")
                if (site.domainKeys.none { domain.contains(it) }) continue
                mine.put(c)
                if (c.optString("name") in site.sessionCookies) hasSession = true
            }
            if (hasSession) CookieStore.importText(site, mine.toString())
        }
    }
}

class GeckoBrowserActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val site = Site.valueOf(intent.getStringExtra("site") ?: Site.INSTAGRAM.name)
        GeckoBridge.url.value = ""
        setContent { GeckoScreen(site, intent.getStringExtra("url")) { finish() } }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GeckoScreen(site: Site, startUrl: String?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val runtime = remember { GeckoBridge.runtime(ctx) }
    LaunchedEffect(Unit) { GeckoBridge.ensureExtension(ctx) }

    var progress by remember { mutableIntStateOf(0) }
    var firstLoaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var successShown by remember { mutableStateOf(true) }

    val session = remember {
        GeckoSession().also { s ->
            s.progressDelegate = object : GeckoSession.ProgressDelegate {
                override fun onPageStart(gs: GeckoSession, url: String) { failed = false; progress = 5 }
                override fun onPageStop(gs: GeckoSession, success: Boolean) {
                    progress = 100
                    if (success) firstLoaded = true else failed = true
                }
                override fun onProgressChange(gs: GeckoSession, p: Int) { progress = p }
            }
            s.navigationDelegate = object : GeckoSession.NavigationDelegate {
                override fun onCanGoBack(gs: GeckoSession, value: Boolean) { canGoBack = value }
            }
            s.open(runtime)
            s.loadUri(startUrl ?: site.loginUrl)
        }
    }
    DisposableEffect(session) { onDispose { session.close() } }
    LaunchedEffect(Unit) { delay(12_000); firstLoaded = true }

    val url by GeckoBridge.url.collectAsState()
    val sessions by CookieStore.sessions.collectAsState()
    val signedIn = site.id in sessions
    val initiallySignedIn = remember { site.id in CookieStore.sessions.value }
    LaunchedEffect(signedIn) { if (!signedIn) successShown = true }
    val showSuccess = signedIn && !initiallySignedIn && successShown
    val notSignedText = stringResource(R.string.not_signed_toast)
    val finishFirstText = stringResource(R.string.signin_finish_first)

    BackHandler {
        when {
            expanded -> expanded = false
            canGoBack -> session.goBack()
            else -> onClose()
        }
    }

    com.sesos.app.ui.SesosTheme {
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = Spacing.sm, end = Spacing.sm, top = Spacing.sm)
                    .clip(RoundedCornerShape(Corners.card))
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { c ->
                        GeckoView(c).also {
                            it.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
                            it.setSession(session)
                        }
                    }
                )
                if (firstLoaded && progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)
                    )
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = looksLikeMedia(url) && !failed && !showSuccess,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(Spacing.lg),
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut()
                ) {
                    Surface(
                        shape = RoundedCornerShape(Corners.pill),
                        color = MaterialTheme.colorScheme.primary,
                        shadowElevation = 8.dp,
                        modifier = Modifier.bounceClick {
                            if (!signedIn) Toast.makeText(ctx, notSignedText, Toast.LENGTH_SHORT).show()
                            val target = GeckoBridge.url.value.ifBlank { url }
                            DLog.i("browser download tap url=$target")
                            ctx.startActivity(
                                Intent(ctx, ShareDownloadActivity::class.java).apply {
                                    action = Intent.ACTION_SEND
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, target)
                                }
                            )
                        }
                    ) {
                        Row(
                            Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                        ) {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
                            Text(
                                stringResource(R.string.download_this),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
                if (!firstLoaded && !failed) {
                    StatusPane {
                        SiteAvatar(site.label, 56.dp)
                        Text(stringResource(R.string.signin_opening, site.label), style = MaterialTheme.typography.bodyLarge)
                        LinearProgressIndicator(Modifier.width(150.dp))
                    }
                }
                if (failed) {
                    StatusPane {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(44.dp))
                        Text(stringResource(R.string.signin_error_title), style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.signin_error_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = {
                                failed = false
                                progress = 5
                                session.loadUri(url.ifBlank { startUrl ?: site.loginUrl })
                            },
                            shape = RoundedCornerShape(Corners.pill)
                        ) { Text(stringResource(R.string.signin_retry)) }
                    }
                }
                if (showSuccess) {
                    StatusPane {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(52.dp))
                        Text(stringResource(R.string.signin_ok_title), style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.signin_ok_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        TextButton(onClick = { successShown = false }) { Text(stringResource(R.string.signin_keep_browsing)) }
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Spacing.sm)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures { _, dy ->
                            if (dy < -8f) expanded = true else if (dy > 8f) expanded = false
                        }
                    },
                shape = RoundedCornerShape(Corners.pill),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(Modifier.padding(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.md)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(22.dp)
                            .clickable(onClickLabel = stringResource(R.string.signin_details)) { expanded = !expanded },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier
                                .width(34.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outlineVariant)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SiteAvatar(site.label, 38.dp)
                        Spacer(Modifier.width(Spacing.md))
                        Column(Modifier.weight(1f)) {
                            Text(site.label, style = MaterialTheme.typography.titleMedium)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (signedIn) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline)
                                )
                                Spacer(Modifier.width(Spacing.xs))
                                Text(
                                    stringResource(if (signedIn) R.string.logged_in else R.string.logged_out),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(Corners.pill))
                                .background(if (signedIn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
                                .combinedClickable(
                                    role = Role.Button,
                                    onClick = {
                                        if (signedIn) onClose()
                                        else Toast.makeText(ctx, finishFirstText, Toast.LENGTH_SHORT).show()
                                    },
                                    onLongClick = onClose
                                )
                        ) {
                            Text(
                                stringResource(R.string.done_action),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (signedIn) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.md)
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                    ) {
                        CircleButton(onClick = { if (canGoBack) session.goBack() else onClose() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.nav_back), modifier = Modifier.size(22.dp))
                        }
                        CircleButton(onClick = { session.reload() }) {
                            Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.reload), modifier = Modifier.size(22.dp))
                        }
                        Row(Modifier.weight(1f).padding(start = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(Spacing.xs))
                            Text(
                                stringResource(R.string.signin_privacy),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    AnimatedVisibility(expanded) {
                        Column(Modifier.fillMaxWidth().padding(top = Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                            Text(
                                stringResource(R.string.accounts_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (signedIn) {
                                TextButton(onClick = { CookieStore.logout(site) }) {
                                    Text(stringResource(R.string.logout), color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPane(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(Spacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md, Alignment.CenterVertically),
        content = content
    )
}

@Composable
private fun SiteAvatar(label: String, size: Dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Text(label.take(1), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}
