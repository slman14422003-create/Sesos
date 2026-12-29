package com.sesos.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Info
import com.sesos.app.LocaleHelper
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.filled.Check
import android.content.ContextWrapper
import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sesos.app.CookieStore
import com.sesos.app.Engine
import com.sesos.app.LoginLauncher
import com.sesos.app.MainViewModel
import com.sesos.app.R
import com.sesos.app.Site

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val engine by Engine.state.collectAsStateWithLifecycle()
    val sessions by CookieStore.sessions.collectAsStateWithLifecycle()
    var importSite by remember { mutableStateOf<Site?>(null) }
    val okText = stringResource(R.string.session_imported)
    val inset = LocalBarInset.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val site = importSite
        if (uri != null && site != null) {
            val ok = try { CookieStore.importFile(ctx, site, uri) } catch (_: Exception) { false }
            Toast.makeText(
                ctx,
                if (ok) okText else ctx.getString(R.string.session_missing, site.label),
                Toast.LENGTH_LONG
            ).show()
        }
    }
    var lang by remember { mutableStateOf(LocaleHelper.get(ctx)) }
    val activity = remember(ctx) {
        var c = ctx
        while (c is ContextWrapper && c !is Activity) c = c.baseContext
        c as? Activity
    }
    val version = remember {
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (_: Throwable) { "" }
    }

    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    BackHandler(enabled = page != null) { page = null }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Spacing.lg, end = Spacing.lg, top = Spacing.sm, bottom = inset),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item(key = "title") {
            Column {
                if (page != null) TextButton(onClick = { page = null }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
                    Spacer(Modifier.width(Spacing.xs))
                    Text(stringResource(R.string.settings_title))
                }
                Text(
                    stringResource(page?.title ?: R.string.settings_title),
                    style = MaterialTheme.typography.displaySmall,
                    modifier = Modifier.padding(top = Spacing.sm).semantics { heading() }
                )
            }
        }
        fun entry(p: SettingsPage) = SettingsEntry(p.title, p.icon, Color(p.color)) { page = p }
        when (page) {
            null -> {
                item(key = "g1") { SettingsGroup(listOf(entry(SettingsPage.UPDATES))) }
                item(key = "g2") {
                    SettingsGroup(listOf(entry(SettingsPage.APPEARANCE), entry(SettingsPage.DOWNLOADS), entry(SettingsPage.ACCOUNTS)))
                }
                item(key = "g3") {
                    SettingsGroup(listOf(
                        SettingsEntry(R.string.tool_title, Icons.Filled.Build, Color(0xFF8E8E93)) {
                            ctx.startActivity(android.content.Intent(ctx, com.sesos.app.ToolsActivity::class.java))
                        },
                        entry(SettingsPage.ABOUT)
                    ))
                }
            }
            SettingsPage.UPDATES -> {
                item(key = "app") { AppUpdateCard() }
                item(key = "engine") { EngineCard(vm) }
            }
            SettingsPage.APPEARANCE -> item(key = "appearance") {
                AppearanceCard(lang) { code ->
                    lang = code
                    LocaleHelper.set(ctx, code)
                    activity?.recreate()
                }
            }
            SettingsPage.DOWNLOADS -> item(key = "downloads") { DownloadSettingsCard() }
            SettingsPage.ACCOUNTS -> item(key = "accounts") {
                AccountsCard(
                    sessions = sessions,
                    onLogin = { site -> LoginLauncher.open(ctx, site) },
                    onImport = { site -> importSite = site; picker.launch(arrayOf("*/*")) },
                    onLogout = { site -> CookieStore.logout(site) }
                )
            }
            SettingsPage.ABOUT -> item(key = "about") {
            SettingsCard(stringResource(R.string.about_section)) {
                Text("Sesos", style = MaterialTheme.typography.titleMedium)
                if (version.isNotBlank()) Text(
                    stringResource(R.string.version_label, version),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(stringResource(R.string.storage_section), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.sm))
                Text(
                    stringResource(R.string.storage_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            }
        }
    }
}

@Composable
private fun AccountsCard(
    sessions: Set<String>,
    onLogin: (Site) -> Unit,
    onImport: (Site) -> Unit,
    onLogout: (Site) -> Unit
) {
    SesosCard {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(stringResource(R.string.accounts), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text(
                stringResource(R.string.accounts_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Site.entries.forEach { site ->
                val on = site.id in sessions
                val statusText = stringResource(if (on) R.string.logged_in else R.string.logged_out)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            site.label.take(1),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Spacer(Modifier.width(Spacing.md))
                    Column(Modifier.weight(1f)) {
                        Text(site.label, style = MaterialTheme.typography.titleMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (on) MaterialTheme.colorScheme.tertiary
                                        else MaterialTheme.colorScheme.outline
                                    )
                            )
                            Spacer(Modifier.width(Spacing.xs))
                            Text(
                                statusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (on) {
                        TextButton(onClick = { onLogout(site) }, modifier = Modifier.heightIn(min = MinTouch)) {
                            Text(stringResource(R.string.logout), color = MaterialTheme.colorScheme.error)
                        }
                    } else {
                        TextButton(onClick = { onImport(site) }, modifier = Modifier.heightIn(min = MinTouch)) { Text(stringResource(R.string.import_session)) }
                        Button(
                            onClick = { onLogin(site) },
                            shape = RoundedCornerShape(Corners.pill),
                            contentPadding = PaddingValues(horizontal = Spacing.lg),
                            modifier = Modifier.heightIn(min = MinTouch),
                            colors = ButtonDefaults.buttonColors()
                        ) { Text(stringResource(R.string.login)) }
                    }
                }
            }
        }
    }
}

private enum class SettingsPage(val title: Int, val icon: ImageVector, val color: Long) {
    UPDATES(R.string.page_updates, Icons.Filled.Refresh, 0xFFFF3B30),
    APPEARANCE(R.string.page_appearance, Icons.Filled.Face, 0xFF007AFF),
    DOWNLOADS(R.string.page_downloads, Icons.Filled.Settings, 0xFF34C759),
    ACCOUNTS(R.string.accounts, Icons.Filled.Person, 0xFFFF9500),
    ABOUT(R.string.about_section, Icons.Filled.Info, 0xFF5856D6)
}
