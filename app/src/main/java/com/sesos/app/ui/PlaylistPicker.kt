package com.sesos.app.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sesos.app.AppSettings
import com.sesos.app.Kind
import com.sesos.app.MainViewModel
import com.sesos.app.R
import com.sesos.app.SearchViewModel
import com.sesos.app.Yt

private fun duration(sec: Int): String =
    if (sec <= 0) "" else if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec % 3600 / 60, sec % 60) else "%d:%02d".format(sec / 60, sec % 60)

/** Video height used by "Download selected (video)": lighter while Data Saver is on. */
private fun batchVideoHeight(): Int = if (AppSettings.dataSaver.value) 360 else 720

/** A playlist opened from a pasted link: thumbnails, titles, durations, checkboxes and the batch actions. */
internal fun LazyListScope.playlistPickerSection(s: SearchViewModel, vm: MainViewModel) {
    val data = s.listData
    item(key = "pl-head") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            CircleButton(onClick = { s.back() }) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                data?.title ?: stringResource(R.string.playlist_loading),
                style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
    }
    if (s.listDataLoading) item(key = "pl-busy") {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(stringResource(R.string.playlist_loading), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SearchSkeleton(rows = 3)
        }
    }
    s.listDataError?.let { e ->
        item(key = "pl-err") {
            Text(stringResource(R.string.search_failed, e), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, maxLines = 6, overflow = TextOverflow.Ellipsis)
        }
    }
    if (data == null) return
    if (data.entries.isEmpty()) {
        item(key = "pl-empty") { EmptyState(R.drawable.illu_empty_home, stringResource(R.string.empty_search)) }
        return
    }

    item(key = "pl-actions") {
        val ctx = LocalContext.current
        val count = s.selected.size
        val h = batchVideoHeight()
        val done: (Int, Int) -> Unit = { added, skipped ->
            Toast.makeText(ctx, ctx.getString(R.string.playlist_queued, added, skipped), Toast.LENGTH_SHORT).show()
        }
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(
                stringResource(R.string.playlist_selected, count, data.entries.size),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OutlinedButton(onClick = { s.selectAll() }, shape = RoundedCornerShape(Corners.pill), modifier = Modifier.weight(1f).heightIn(min = MinTouch)) {
                    Text(stringResource(R.string.select_all), maxLines = 1)
                }
                OutlinedButton(onClick = { s.deselectAll() }, shape = RoundedCornerShape(Corners.pill), modifier = Modifier.weight(1f).heightIn(min = MinTouch)) {
                    Text(stringResource(R.string.deselect_all), maxLines = 1)
                }
            }
            Button(
                onClick = { s.downloadSelected(ctx, vm, Kind.AUDIO, null, done) },
                enabled = count > 0,
                shape = RoundedCornerShape(Corners.pill),
                modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)
            ) {
                Icon(painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Spacing.sm))
                Text(stringResource(R.string.download_selected_mp3, count))
            }
            Button(
                onClick = { s.downloadSelected(ctx, vm, Kind.VIDEO, h, done) },
                enabled = count > 0,
                shape = RoundedCornerShape(Corners.pill),
                modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)
            ) {
                Icon(painterResource(R.drawable.ic_video), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Spacing.sm))
                Text(stringResource(R.string.download_selected_video, count, h))
            }
        }
    }

    items(data.entries, key = { it.url }) { e -> EntryRow(e, e.url in s.selected, Modifier) { s.toggle(e.url) } }
}

@Composable
private fun EntryRow(e: Yt.Entry, checked: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(Corners.md),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth().heightIn(min = MinTouch).toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Checkbox(checked = checked, onCheckedChange = null)
            Thumb(e.thumb, 64.dp, R.drawable.ic_video)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text(e.title, style = MaterialTheme.typography.titleMedium.content(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(duration(e.duration).ifEmpty { null }, e.channel).joinToString(" · ")
                if (sub.isNotEmpty()) Text(
                    sub, style = MaterialTheme.typography.bodySmall.content(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
