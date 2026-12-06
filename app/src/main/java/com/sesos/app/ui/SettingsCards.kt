package com.sesos.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sesos.app.AppSettings
import com.sesos.app.Engine
import com.sesos.app.MainViewModel
import com.sesos.app.R
import com.sesos.app.YtDlpUpdater

@Composable
private fun SwitchRow(title: String, note: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Data Saver, Wi-Fi-only downloads and the number of simultaneous downloads. */
@Composable
internal fun DownloadSettingsCard() {
    val dataSaver by AppSettings.dataSaver.collectAsStateWithLifecycle()
    val wifiOnly by AppSettings.wifiOnly.collectAsStateWithLifecycle()
    val limit by AppSettings.maxConcurrent.collectAsStateWithLifecycle()
    val compat by AppSettings.compatMode.collectAsStateWithLifecycle()
    val autoConvert by AppSettings.autoConvert.collectAsStateWithLifecycle()
    SesosCard {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(stringResource(R.string.downloads_section), style = MaterialTheme.typography.titleLarge)
            SwitchRow(stringResource(R.string.data_saver), stringResource(R.string.data_saver_note), dataSaver) { AppSettings.setDataSaver(it) }
            SwitchRow(stringResource(R.string.wifi_only), stringResource(R.string.wifi_only_note), wifiOnly) { AppSettings.setWifiOnly(it) }
            SwitchRow(stringResource(R.string.compat_mode), stringResource(R.string.compat_mode_note), compat) { AppSettings.setCompat(it) }
            SwitchRow(stringResource(R.string.auto_convert), stringResource(R.string.auto_convert_note), autoConvert) { AppSettings.setAutoConvert(it) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                    Text(stringResource(R.string.max_concurrent), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.max_concurrent_note, AppSettings.DEFAULT_CONCURRENT),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = { AppSettings.setMaxConcurrent(limit - 1) },
                    enabled = limit > AppSettings.MIN_CONCURRENT,
                    shape = RoundedCornerShape(Corners.pill)
                ) { Text("−") }
                Text("$limit", style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(24.dp))
                OutlinedButton(
                    onClick = { AppSettings.setMaxConcurrent(limit + 1) },
                    enabled = limit < AppSettings.MAX_CONCURRENT,
                    shape = RoundedCornerShape(Corners.pill)
                ) { Text("+") }
            }
        }
    }
}

/** Installed yt-dlp version, update, roll back to the kept previous version, and the automatic-update switch. */
@Composable
internal fun EngineCard(vm: MainViewModel) {
    val engine by Engine.state.collectAsStateWithLifecycle()
    val installed by YtDlpUpdater.installed.collectAsStateWithLifecycle()
    val previous by YtDlpUpdater.previous.collectAsStateWithLifecycle()
    val running by YtDlpUpdater.running.collectAsStateWithLifecycle()
    val auto by AppSettings.autoUpdateYtDlp.collectAsStateWithLifecycle()
    SesosCard {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(stringResource(R.string.engine_section), style = MaterialTheme.typography.titleLarge)
            val (text, isError) = when (val e = engine) {
                is Engine.State.Loading -> stringResource(R.string.engine_loading) to false
                is Engine.State.Ready -> stringResource(R.string.engine_ready) to false
                is Engine.State.Failed -> stringResource(R.string.engine_failed, e.msg) to true
            }
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                stringResource(R.string.ytdlp_version, installed ?: stringResource(R.string.ytdlp_unknown)),
                style = MaterialTheme.typography.titleMedium
            )
            previous?.let {
                Text(
                    stringResource(R.string.ytdlp_previous, it),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SwitchRow(stringResource(R.string.ytdlp_auto), stringResource(R.string.ytdlp_auto_note), auto) { AppSettings.setAutoUpdate(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { vm.updateEngine() },
                    enabled = !running && engine is Engine.State.Ready,
                    shape = RoundedCornerShape(Corners.pill)
                ) {
                    if (running) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.sm))
                    Text(stringResource(R.string.engine_update))
                }
                if (previous != null) TextButton(onClick = { vm.rollbackEngine() }, enabled = !running) {
                    Text(stringResource(R.string.ytdlp_rollback))
                }
            }
        }
    }
}
