package com.sesos.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sesos.app.AppUpdater
import com.sesos.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal data class SettingsEntry(val title: Int, val icon: ImageVector, val color: Color, val open: () -> Unit)

/** An iOS style inset group: one rounded surface, a row per entry, hairlines between them. */
@Composable
internal fun SettingsGroup(entries: List<SettingsEntry>) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            entries.forEachIndexed { i, e ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 58.dp), thickness = 0.5.dp)
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = e.open).heightIn(min = 52.dp).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)).background(e.color), Alignment.Center) {
                        Icon(e.icon, null, Modifier.size(20.dp), tint = Color.White)
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(stringResource(e.title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

@Composable
internal fun AppUpdateCard() {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Int?>(null) }
    var release by remember { mutableStateOf<AppUpdater.Release?>(null) }
    var apk by remember { mutableStateOf<File?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }

    fun task(block: suspend () -> Unit) {
        busy = true
        status = null
        scope.launch {
            try { block() }
            catch (c: kotlinx.coroutines.CancellationException) { throw c }
            catch (_: Exception) { status = R.string.app_update_failed }
            finally { busy = false }
        }
    }
    fun check() = task {
        release = withContext(Dispatchers.IO) { AppUpdater.check(ctx) }
        if (release == null) status = R.string.update_latest
    }
    LaunchedEffect(Unit) { check() }

    SettingsCard(stringResource(R.string.update_app)) {
        Text(stringResource(R.string.update_installed, AppUpdater.installedBuild(ctx)))
        status?.let { Text(stringResource(it)) }
        release?.let {
            Text(stringResource(R.string.update_new, it.build), style = MaterialTheme.typography.titleMedium)
            if (it.notes.isNotBlank()) Text(it.notes.take(600), style = MaterialTheme.typography.bodySmall)
        }
        if (busy) {
            if (progress > 0f) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        val r = release
        Button(
            onClick = {
                val file = apk
                when {
                    r == null -> check()
                    file != null && file.exists() -> AppUpdater.install(ctx, file)
                    else -> task {
                        val got = withContext(Dispatchers.IO) { AppUpdater.download(ctx, r) { progress = it } }
                        apk = got
                        AppUpdater.install(ctx, got)
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
        ) {
            Text(stringResource(if (r == null) R.string.update_check else if (apk != null) R.string.update_install else R.string.update_download))
        }
    }
}
