package com.sesos.app.ui

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.sesos.app.DateBucket
import com.sesos.app.DateGrouping
import com.sesos.app.DeleteResult
import com.sesos.app.DownloadCenter
import com.sesos.app.DownloadItem
import com.sesos.app.Kind
import com.sesos.app.Library
import com.sesos.app.LibraryQuery
import com.sesos.app.LocalizedFormat
import com.sesos.app.MainViewModel
import com.sesos.app.R
import com.sesos.app.SavedFile
import com.sesos.app.SortOrder
import com.sesos.app.Status
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Filter index 4 = the queue ("In progress"); 0..3 = all / audio / video / images. */
private const val FILTER_IN_PROGRESS = 4

private class Section(val bucket: DateBucket?, val files: List<SavedFile>, val rows: List<List<SavedFile>>)

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val downloads by DownloadCenter.items.collectAsStateWithLifecycle()
    var files by remember { mutableStateOf<List<SavedFile>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var sortIndex by rememberSaveable { mutableIntStateOf(SortOrder.DATE.ordinal) }
    var grid by rememberSaveable { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<SavedFile?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var removed by remember { mutableStateOf(emptySet<Uri>()) }
    var pending by remember { mutableStateOf<Pair<SavedFile, Boolean>?>(null) }
    val scope = rememberCoroutineScope()
    val deletedText = stringResource(R.string.file_deleted)
    val failedText = stringResource(R.string.delete_failed)

    fun finishDelete(f: SavedFile, ok: Boolean) {
        if (ok) {
            files = files.filterNot { it.uri == f.uri }
            vm.message = deletedText
            tick++
        } else vm.message = failedText
        removed = removed - f.uri
    }
    val approval = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val p = pending ?: return@rememberLauncherForActivityResult
        pending = null
        val (f, retry) = p
        if (res.resultCode != Activity.RESULT_OK) finishDelete(f, false)
        else if (!retry) finishDelete(f, true)
        else scope.launch {
            finishDelete(f, withContext(Dispatchers.IO) { Library.delete(ctx, f) } == DeleteResult.Deleted)
        }
    }
    fun delete(f: SavedFile) {
        removed = removed + f.uri
        scope.launch {
            when (val r = withContext(Dispatchers.IO) { Library.delete(ctx, f) }) {
                DeleteResult.Deleted -> finishDelete(f, true)
                DeleteResult.Failed -> finishDelete(f, false)
                is DeleteResult.NeedsApproval -> {
                    pending = f to r.retryAfter
                    try {
                        approval.launch(IntentSenderRequest.Builder(r.sender).build())
                    } catch (_: Exception) {
                        pending = null
                        finishDelete(f, false)
                    }
                }
            }
        }
    }
    val inset = LocalBarInset.current

    val doneCount = downloads.count { it.status == Status.DONE }
    LaunchedEffect(doneCount, tick) {
        files = withContext(Dispatchers.IO) { Library.load(ctx) }
        loaded = true
    }

    // finished items leave the compact panel on their own; the history stays in the database and in the file list below
    val active = remember(downloads) {
        val now = System.currentTimeMillis()
        downloads.filter {
            !it.hidden && (it.status != Status.CANCELED || it.removing) &&
                (it.status != Status.DONE || now - it.finishedAt < DownloadCenter.RECENT_DONE_MS)
        }
    }
    val order = SortOrder.entries[sortIndex]
    val columns = if (LocalConfiguration.current.screenWidthDp >= 600) 3 else 2

    // filter + search + sort + date grouping run once per input change, not on every recomposition
    val sections = remember(files, removed, filter, query, order, grid, columns) {
        val kind = when (filter) {
            1 -> Kind.AUDIO
            2 -> Kind.VIDEO
            3 -> Kind.IMAGE
            else -> null
        }
        val base = if (filter == FILTER_IN_PROGRESS) emptyList() else files
        val matched = base.filter { f -> f.uri !in removed && (kind == null || f.kind == kind) && LibraryQuery.matches(f.title, query) }
        val sorted = LibraryQuery.sorted(matched, order, { it.title }, { it.size }, { it.added })
        val groups: List<Pair<DateBucket?, List<SavedFile>>> =
            if (order == SortOrder.DATE) DateGrouping.group(sorted, { it.added }, System.currentTimeMillis(), ZoneId.systemDefault())
            else listOf(null to sorted)
        groups.filter { it.second.isNotEmpty() }.map { (b, list) ->
            Section(b, list, if (grid) list.chunked(columns) else emptyList())
        }
    }
    val total = remember(sections) { sections.sumOf { it.files.size } }

    val onOpen: (SavedFile) -> Unit = remember(ctx) { { f -> ctx.openUri(f.uri, f.mime) } }
    val onShare: (SavedFile) -> Unit = remember(ctx) { { f -> ctx.shareUri(f.uri, f.mime) } }
    val onAskDelete: (SavedFile) -> Unit = remember { { f -> toDelete = f } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Spacing.lg, end = Spacing.lg, top = Spacing.sm, bottom = inset),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item(key = "title") {
            Column(Modifier.padding(top = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text(
                    stringResource(R.string.lib_title),
                    style = MaterialTheme.typography.displaySmall,
                    modifier = Modifier.semantics { heading() }
                )
                if (loaded && files.isNotEmpty()) Text(
                    stringResource(
                        R.string.lib_summary,
                        LocalizedFormat.integer(files.size.toLong(), rememberLocale()),
                        sizeLabel(files.sumOf { it.size })
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (active.isNotEmpty()) {
            item(key = "queue-head") {
                Column {
                    SectionTitle(stringResource(R.string.lib_queue))
                    Row {
                        TextButton(onClick = { DownloadCenter.pauseAll() }, modifier = Modifier.heightIn(min = MinTouch)) {
                            Text(stringResource(R.string.pause_all))
                        }
                        TextButton(onClick = { DownloadCenter.resumeAll() }, modifier = Modifier.heightIn(min = MinTouch)) {
                            Text(stringResource(R.string.resume_all))
                        }
                    }
                }
            }
            items(active, key = { it.id }) { d -> SwipeableDownloadRow(d, Modifier.animateItem()) }
        }

        item(key = "search") {
            SearchField(query, { query = it })
        }

        item(key = "filters") {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                val labels = listOf(
                    R.string.filter_all, R.string.filter_audio, R.string.filter_video,
                    R.string.filter_images, R.string.filter_in_progress
                )
                labels.forEachIndexed { i, l ->
                    FilterPill(stringResource(l), filter == i) { filter = i }
                }
            }
        }

        if (filter != FILTER_IN_PROGRESS) item(key = "sort") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    Box(Modifier.heightIn(min = MinTouch), contentAlignment = Alignment.Center) {
                        Icon(
                            painterResource(R.drawable.ic_sort),
                            contentDescription = stringResource(R.string.a11y_sort_by),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    FilterPill(stringResource(R.string.sort_date), order == SortOrder.DATE) { sortIndex = SortOrder.DATE.ordinal }
                    FilterPill(stringResource(R.string.sort_name), order == SortOrder.NAME) { sortIndex = SortOrder.NAME.ordinal }
                    FilterPill(stringResource(R.string.sort_size), order == SortOrder.SIZE) { sortIndex = SortOrder.SIZE.ordinal }
                }
                CircleButton(onClick = { grid = !grid }) {
                    Icon(
                        painterResource(if (grid) R.drawable.ic_view_list else R.drawable.ic_view_grid),
                        contentDescription = stringResource(if (grid) R.string.a11y_view_list else R.string.a11y_view_grid),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        if (filter == FILTER_IN_PROGRESS) {
            if (active.isEmpty()) item(key = "empty-downloads") {
                EmptyState(R.drawable.illu_empty_downloads, stringResource(R.string.empty_downloads))
            }
        } else if (loaded && total == 0) item(key = "empty") {
            if (files.isEmpty()) EmptyState(R.drawable.illu_empty_library, stringResource(R.string.empty_library))
            else EmptyState(R.drawable.illu_empty_library, stringResource(R.string.empty_search))
        }

        sections.forEach { sec ->
            if (sec.bucket != null) stickyHeader(key = "h-" + sec.bucket.name) { GroupHeader(sec.bucket, sec.files.size) }
            if (grid) {
                items(sec.rows, key = { row -> "g-" + row.first().uri.toString() }) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        row.forEach { f ->
                            FileCard(f, Modifier.weight(1f), onOpen, onShare, onAskDelete)
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            } else {
                items(sec.files, key = { it.uri.toString() }) { f ->
                    SwipeableFileRow(f, Modifier.animateItem(), onOpen, onShare, onAskDelete)
                }
            }
        }
    }

    toDelete?.let { f ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(stringResource(R.string.delete_title)) },
            text = { Text(stringResource(R.string.delete_msg, f.title)) },
            confirmButton = {
                TextButton(onClick = {
                    toDelete = null
                    delete(f)
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { toDelete = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun GroupHeader(bucket: DateBucket, count: Int) {
    val label = stringResource(
        when (bucket) {
            DateBucket.TODAY -> R.string.group_today
            DateBucket.YESTERDAY -> R.string.group_yesterday
            DateBucket.EARLIER -> R.string.group_earlier
        }
    )
    val locale = rememberLocale()
    // opaque background: the header sticks above scrolling rows and must hide them
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(vertical = Spacing.sm)
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Text(
            LocalizedFormat.integer(count.toLong(), locale),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SearchField(value: String, onValue: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(Corners.pill),
        color = cs.surfaceContainer,
        border = BorderStroke(1.dp, cs.outline)
    ) {
        Row(Modifier.heightIn(min = MinTouch).padding(start = Spacing.lg, end = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
            TextField(
                value = value,
                onValueChange = onValue,
                modifier = Modifier.weight(1f),
                textStyle = MaterialTheme.typography.bodyLarge.content(),
                placeholder = { Text(stringResource(R.string.lib_search_hint), style = MaterialTheme.typography.bodyMedium, maxLines = 1) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent
                )
            )
            if (value.isNotEmpty()) CircleButton(onClick = { onValue("") }, size = 36.dp, background = Color.Transparent) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.clear), modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(Corners.pill),
        color = if (selected) cs.primaryContainer else cs.surfaceContainerHigh,
        border = if (selected) BorderStroke(1.dp, cs.primary) else null,
        modifier = Modifier
            .heightIn(min = MinTouch)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
    ) {
        Box(Modifier.heightIn(min = MinTouch).padding(horizontal = Spacing.lg), contentAlignment = Alignment.Center) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant
            )
        }
    }
}

// ---------- swipe containers ----------

@Composable
private fun SwipeBackground(direction: SwipeToDismissBoxValue, color: Color, icon: Painter, tint: Color) {
    val align = if (direction == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd
    Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(Corners.card)).background(color).padding(horizontal = Spacing.xl),
        contentAlignment = align
    ) {
        if (direction != SwipeToDismissBoxValue.Settled) Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
    }
}

/**
 * Queue rows that are finished or failed can be swiped away in either direction; an Undo snackbar (AppShell) brings them back.
 * Running, queued and paused rows are not swipeable: cancelling a transfer stays an explicit button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableDownloadRow(d: DownloadItem, modifier: Modifier) {
    if (d.status != Status.DONE && d.status != Status.ERROR) {
        DownloadRow(d, modifier)
        return
    }
    val id by rememberUpdatedState(d.id)
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        if (v == SwipeToDismissBoxValue.Settled) false
        else {
            DownloadCenter.dismissWithUndo(id)
            true
        }
    })
    val cs = MaterialTheme.colorScheme
    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        backgroundContent = {
            SwipeBackground(state.dismissDirection, cs.surfaceContainerHighest, painterResource(R.drawable.ic_visibility_off), cs.onSurfaceVariant)
        }
    ) { DownloadRow(d) }
}

/**
 * Saved files: swipe toward the start edge to share, toward the end edge to delete. Deleting a real file cannot be undone,
 * so it goes through the confirmation dialog instead of Undo; the row always springs back until the user confirms.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableFileRow(
    f: SavedFile,
    modifier: Modifier,
    onOpen: (SavedFile) -> Unit,
    onShare: (SavedFile) -> Unit,
    onDelete: (SavedFile) -> Unit
) {
    val cur by rememberUpdatedState(f)
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        when (v) {
            SwipeToDismissBoxValue.StartToEnd -> onShare(cur)
            SwipeToDismissBoxValue.EndToStart -> onDelete(cur)
            SwipeToDismissBoxValue.Settled -> {}
        }
        false
    })
    val cs = MaterialTheme.colorScheme
    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        backgroundContent = {
            if (state.dismissDirection == SwipeToDismissBoxValue.StartToEnd)
                SwipeBackground(state.dismissDirection, cs.primaryContainer, rememberVectorPainter(Icons.Filled.Share), cs.onPrimaryContainer)
            else
                SwipeBackground(state.dismissDirection, cs.errorContainer, rememberVectorPainter(Icons.Filled.Delete), cs.onErrorContainer)
        }
    ) { FileRow(f, onOpen, onShare, onDelete) }
}

// ---------- rows ----------

@Composable
private fun fileMeta(f: SavedFile, withType: Boolean = true): String {
    val locale = rememberLocale()
    val type = stringResource(
        when (f.kind) {
            Kind.AUDIO -> R.string.filter_audio
            Kind.VIDEO -> R.string.filter_video
            Kind.IMAGE -> R.string.filter_images
        }
    )
    val size = sizeLabel(f.size)
    val dur = if (f.durationMs > 0) fmtDuration((f.durationMs / 1000).toInt(), locale) else null
    val dims = if (f.width > 0 && f.height > 0) {
        LocalizedFormat.integer(f.width.toLong(), locale) + "×" + LocalizedFormat.integer(f.height.toLong(), locale)
    } else null
    return listOfNotNull(type.takeIf { withType }, size, dur, dims).joinToString(" • ")
}

@Composable
private fun FileRow(f: SavedFile, onOpen: (SavedFile) -> Unit, onShare: (SavedFile) -> Unit, onDelete: (SavedFile) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val openLabel = stringResource(R.string.open)
    val badge = when (f.kind) {
        Kind.AUDIO -> "MP3"
        Kind.VIDEO -> "MP4"
        Kind.IMAGE -> "IMG"
    }
    Surface(
        shape = RoundedCornerShape(Corners.card),
        color = cs.surfaceContainer,
        border = BorderStroke(1.dp, cs.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Corners.card))
            .clickable(role = Role.Button, onClickLabel = openLabel) { onOpen(f) }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Box(Modifier.size(88.dp)) {
                FileThumb(f, Modifier.fillMaxSize(), 88.dp)
                Text(
                    badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(Spacing.xs)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.7f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(f.title, style = MaterialTheme.typography.titleMedium.content(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    fileMeta(f, withType = false),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    CircleButton(onClick = { onShare(f) }, size = 36.dp, background = cs.surfaceContainerHigh) {
                        Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.share), modifier = Modifier.size(18.dp))
                    }
                    CircleButton(onClick = { onDelete(f) }, size = 36.dp, background = cs.surfaceContainerHigh) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = stringResource(R.string.delete),
                            tint = cs.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FileCard(
    f: SavedFile,
    modifier: Modifier,
    onOpen: (SavedFile) -> Unit,
    onShare: (SavedFile) -> Unit,
    onDelete: (SavedFile) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val openLabel = stringResource(R.string.open)
    Surface(
        shape = RoundedCornerShape(Corners.lg),
        color = cs.surfaceContainer,
        border = BorderStroke(1.dp, cs.outlineVariant),
        modifier = modifier
    ) {
        Column(Modifier.padding(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Column(
                Modifier.fillMaxWidth().bounceClick(Role.Button, openLabel, true) { onOpen(f) },
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                FileThumb(f, Modifier.fillMaxWidth().aspectRatio(1f), 160.dp)
                Text(f.title, style = MaterialTheme.typography.titleSmall.content(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(fileMeta(f), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                CircleButton(onClick = { onShare(f) }, size = 36.dp) {
                    Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.share), modifier = Modifier.size(18.dp))
                }
                CircleButton(onClick = { onDelete(f) }, size = 36.dp) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.delete), tint = cs.error, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** [px] is the size the thumbnail is decoded at (list 60dp, grid 160dp), so nothing larger than needed is kept in memory. */
@Composable
private fun FileThumb(f: SavedFile, modifier: Modifier, px: Dp) {
    val ctx = LocalContext.current
    val target = with(LocalDensity.current) { px.roundToPx() }.coerceIn(64, 320)
    val placeholder = when (f.kind) {
        Kind.AUDIO -> R.drawable.ic_music_note
        Kind.VIDEO -> R.drawable.ic_video
        Kind.IMAGE -> R.drawable.ic_image
    }
    val bg = MaterialTheme.colorScheme.surfaceContainerHighest
    val box = modifier.clip(RoundedCornerShape(Corners.sm)).background(bg)
    if (f.kind == Kind.IMAGE) {
        val request = remember(f.uri, target) {
            coil.request.ImageRequest.Builder(ctx).data(f.uri).size(target, target).build()
        }
        Box(box, contentAlignment = Alignment.Center) {
            AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        return
    }
    val bmp by produceState<Bitmap?>(ThumbCache.get(f.uri), f.uri, target) {
        if (value == null) value = withContext(Dispatchers.IO) { loadThumb(ctx, f.uri, target)?.also { ThumbCache.put(f.uri, it) } }
    }
    val b = bmp
    Box(box, contentAlignment = Alignment.Center) {
        if (b == null) {
            Icon(
                painterResource(placeholder),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp)
            )
        } else {
            Image(bitmap = b.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

private fun loadThumb(ctx: Context, uri: Uri, px: Int): Bitmap? {
    if (Build.VERSION.SDK_INT < 29) return null
    return try { ctx.contentResolver.loadThumbnail(uri, Size(px, px), null) } catch (_: Throwable) { null }
}

/**
 * Recently decoded video/audio thumbnails. Bounded by bytes (not by count): about 1/32 of the app heap, 2..8 MB,
 * so a 96-entry cache of 256x256 bitmaps can no longer take 25 MB on a 1 GB phone.
 */
private object ThumbCache {
    private val maxBytes = (Runtime.getRuntime().maxMemory() / 32).toInt().coerceIn(2 shl 20, 8 shl 20)
    private val lru = object : android.util.LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    fun get(u: Uri): Bitmap? = lru.get(u.toString())
    fun put(u: Uri, b: Bitmap) { lru.put(u.toString(), b) }
}
