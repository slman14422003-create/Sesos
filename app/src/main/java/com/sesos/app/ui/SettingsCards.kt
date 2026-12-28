package com.sesos.app.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.filled.Check
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.sesos.app.ColorMode
import com.sesos.app.DarkStyle
import com.sesos.app.LocalizedFormat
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

/** A settings group: one card with a heading (announced as a heading to screen readers) and its rows. */
@Composable
internal fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    SesosCard {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}

/** The whole row toggles (not just the switch), is at least 48dp tall and is announced as a switch with its state. */
@Composable
internal fun SwitchRow(title: String, note: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Corners.md))
            .heightIn(min = MinTouch)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** One option of a single-choice group (language, colours, dark style): the whole row is selectable. */
@Composable
internal fun ChoiceRow(label: String, note: String?, selected: Boolean, onSelect: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Corners.md))
            .background(if (selected) cs.primaryContainer else Color.Transparent)
            .heightIn(min = MinTouch)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(Spacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = if (selected) cs.onPrimaryContainer else cs.onSurface)
            if (note != null) Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant
            )
        }
        if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = cs.primary)
    }
}

/** Language, colours (Sesos / device), dark style and Performance mode. */
@Composable
internal fun AppearanceCard(lang: String, onLang: (String) -> Unit) {
    val colorMode by AppSettings.colorMode.collectAsStateWithLifecycle()
    val darkStyle by AppSettings.darkStyle.collectAsStateWithLifecycle()
    val perf by AppSettings.performanceMode.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    SettingsCard(stringResource(R.string.appearance_section)) {
        Text(stringResource(R.string.language_section), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.language_note), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        listOf("system" to R.string.lang_system, "ar" to R.string.lang_ar, "en" to R.string.lang_en).forEach { (code, label) ->
            ChoiceRow(stringResource(label), null, lang == code) { onLang(code) }
        }

        // "Colors": only offered where the system provides Material You palettes (Android 12 / API 31+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Spacer(Modifier.height(Spacing.sm))
            Text(stringResource(R.string.colors_section), style = MaterialTheme.typography.titleMedium)
            ChoiceRow(stringResource(R.string.colors_sesos), stringResource(R.string.colors_sesos_note), colorMode == ColorMode.SESOS) {
                AppSettings.setColorMode(ColorMode.SESOS)
            }
            ChoiceRow(stringResource(R.string.colors_device), stringResource(R.string.colors_device_note), colorMode == ColorMode.DEVICE) {
                AppSettings.setColorMode(ColorMode.DEVICE)
            }
        }

        Spacer(Modifier.height(Spacing.sm))
        Text(stringResource(R.string.dark_style_section), style = MaterialTheme.typography.titleMedium)
        ChoiceRow(stringResource(R.string.dark_true_black), stringResource(R.string.dark_true_black_note), darkStyle == DarkStyle.TRUE_BLACK) {
            AppSettings.setDarkStyle(DarkStyle.TRUE_BLACK)
        }
        ChoiceRow(stringResource(R.string.dark_gray), stringResource(R.string.dark_gray_note), darkStyle == DarkStyle.DARK_GRAY) {
            AppSettings.setDarkStyle(DarkStyle.DARK_GRAY)
        }

        Spacer(Modifier.height(Spacing.sm))
        SwitchRow(stringResource(R.string.performance_mode), stringResource(R.string.performance_mode_note), perf) {
            AppSettings.setPerformanceMode(it)
        }
    }
}

/** Data Saver, Wi-Fi-only downloads, high compatibility, auto conversion and the number of simultaneous downloads. */
@Composable
internal fun DownloadSettingsCard() {
    val dataSaver by AppSettings.dataSaver.collectAsStateWithLifecycle()
    val wifiOnly by AppSettings.wifiOnly.collectAsStateWithLifecycle()
    val limit by AppSettings.maxConcurrent.collectAsStateWithLifecycle()
    val compat by AppSettings.compatMode.collectAsStateWithLifecycle()
    val autoConvert by AppSettings.autoConvert.collectAsStateWithLifecycle()
    val locale = rememberLocale()
    SettingsCard(stringResource(R.string.downloads_section)) {
        SwitchRow(stringResource(R.string.data_saver), stringResource(R.string.data_saver_note), dataSaver) { AppSettings.setDataSaver(it) }
        SwitchRow(stringResource(R.string.wifi_only), stringResource(R.string.wifi_only_note), wifiOnly) { AppSettings.setWifiOnly(it) }
        SwitchRow(stringResource(R.string.compat_mode), stringResource(R.string.compat_mode_note), compat) { AppSettings.setCompat(it) }
        SwitchRow(stringResource(R.string.auto_convert), stringResource(R.string.auto_convert_note), autoConvert) { AppSettings.setAutoConvert(it) }
        val limitText = LocalizedFormat.integer(limit.toLong(), locale)
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { stateDescription = limitText },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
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
                shape = RoundedCornerShape(Corners.pill),
                modifier = Modifier.heightIn(min = MinTouch).semantics { contentDescription = "−" }
            ) { Text("−") }
            Text(limitText, style = MaterialTheme.typography.titleMedium, modifier = Modifier.widthIn(min = 24.dp))
            OutlinedButton(
                onClick = { AppSettings.setMaxConcurrent(limit + 1) },
                enabled = limit < AppSettings.MAX_CONCURRENT,
                shape = RoundedCornerShape(Corners.pill),
                modifier = Modifier.heightIn(min = MinTouch).semantics { contentDescription = "+" }
            ) { Text("+") }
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
    SettingsCard(stringResource(R.string.engine_section)) {
            val (text, isError) = when (val e = engine) {
                is Engine.State.Loading -> stringResource(R.string.engine_loading) to false
                is Engine.State.Ready -> stringResource(R.string.engine_ready) to false
                is Engine.State.Failed -> stringResource(R.string.engine_failed, e.msg) to true
            }
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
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
                    shape = RoundedCornerShape(Corners.pill),
                    modifier = Modifier.heightIn(min = MinTouch)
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
