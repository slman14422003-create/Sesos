package com.sesos.app.ui

import android.content.Intent
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import com.sesos.app.AppSettings
import com.sesos.app.QuickSiteLayout
import com.sesos.app.Site
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sesos.app.DownloadCenter
import com.sesos.app.DownloadItem
import com.sesos.app.DownloadService
import com.sesos.app.Engine
import com.sesos.app.ErrorReport
import com.sesos.app.ErrorType
import com.sesos.app.HomeMode
import com.sesos.app.Kind
import com.sesos.app.MainViewModel
import com.sesos.app.MediaInfo
import com.sesos.app.R
import com.sesos.app.SearchTab
import com.sesos.app.SearchViewModel
import com.sesos.app.Status
import com.sesos.app.Yt

private data class Cat(val label: Int, val query: Int)

private val categories = listOf(
    Cat(R.string.cat_trending, R.string.q_trending),
    Cat(R.string.cat_arabic, R.string.q_arabic),
    Cat(R.string.cat_pop, R.string.q_pop),
    Cat(R.string.cat_hiphop, R.string.q_hiphop),
    Cat(R.string.cat_relax, R.string.q_relax),
    Cat(R.string.cat_quran, R.string.q_quran),
    Cat(R.string.cat_nasheed, R.string.q_nasheed),
    Cat(R.string.cat_workout, R.string.q_workout)
)

@Composable
fun HomeScreen(vm: MainViewModel, s: SearchViewModel) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    val engine by Engine.state.collectAsStateWithLifecycle()
    val downloads by DownloadCenter.items.collectAsStateWithLifecycle()
    val inset = LocalBarInset.current

    BackHandler(enabled = s.mode != HomeMode.IDLE) { s.back() }

    val started = stringResource(R.string.download_started)

    MobileDataDialog(vm)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Spacing.lg, end = Spacing.lg, top = Spacing.sm, bottom = inset),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item(key = "title") {
            Text("Sesos", style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(top = Spacing.sm))
        }
        item(key = "searchbar") {
            SearchBar(
                value = s.text,
                onValue = { s.text = it },
                onPaste = { clipboard.getText()?.text?.let { s.text = it } },
                onClear = { s.clear() },
                onGo = { focus.clearFocus(); s.submit(vm) }
            )
        }

        item(key = "clip") {
            // keep the last link while the chip animates out, so it does not collapse to empty text
            val link = vm.clipSuggestion
            val shown = remember { androidx.compose.runtime.mutableStateOf("") }
            if (link != null) shown.value = link
            val policy = LocalMotionPolicy.current
            AnimatedVisibility(
                visible = link != null,
                enter = fadeIn(policy.spec(Motion.Normal)) + expandVertically(policy.spec(Motion.Normal)),
                exit = fadeOut(policy.spec(Motion.Fast)) + shrinkVertically(policy.spec(Motion.Fast))
            ) {
                ClipChip(
                    link = shown.value,
                    onDismiss = { vm.clipSuggestion = null },
                    onUse = {
                        vm.clipSuggestion = null
                        s.text = shown.value
                        s.submit(vm)
                    }
                )
            }
        }

        if (engine is Engine.State.Loading) item {
            Text(
                stringResource(R.string.engine_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        (engine as? Engine.State.Failed)?.let { f ->
            item {
                Text(
                    stringResource(R.string.engine_failed, f.msg),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        when (s.mode) {
            HomeMode.IDLE -> idleSection(s)
            HomeMode.LINK -> linkSection(vm, s)
            HomeMode.PLAYLIST -> playlistPickerSection(s, vm)
            HomeMode.SEARCH -> searchSection(s, vm, downloads) { track ->
                startTrackDownload(ctx, track)
                vm.message = started
            }
        }
    }
}

@Composable
private fun ClipChip(link: String, onDismiss: () -> Unit, onUse: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(Corners.lg),
        color = cs.primaryContainer,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        Row(
            Modifier.padding(start = Spacing.lg, top = Spacing.xs, bottom = Spacing.xs, end = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Column(Modifier.weight(1f).padding(vertical = Spacing.sm)) {
                Text(stringResource(R.string.clip_title), style = MaterialTheme.typography.labelLarge, color = cs.onPrimaryContainer)
                Text(
                    link,
                    style = MaterialTheme.typography.bodySmall.content(),
                    color = cs.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onUse, modifier = Modifier.heightIn(min = MinTouch)) {
                Text(stringResource(R.string.clip_download), color = cs.onPrimaryContainer)
            }
            CircleButton(onClick = onDismiss, size = 36.dp, background = Color.Transparent) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.dismiss),
                    tint = cs.onPrimaryContainer,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/** The main control of the app: a tall link/search field with Paste (when empty) or Clear (when filled) and a Go button. */
@Composable
private fun SearchBar(
    value: String,
    onValue: (String) -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    onGo: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(Corners.pill),
        color = cs.surfaceContainer,
        border = BorderStroke(1.5.dp, cs.outline)
    ) {
        Row(
            Modifier.heightIn(min = 60.dp).padding(start = Spacing.lg, end = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Filled.Search,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            TextField(
                value = value,
                onValueChange = onValue,
                modifier = Modifier.weight(1f),
                textStyle = MaterialTheme.typography.bodyLarge.content(),
                placeholder = { Text(stringResource(R.string.url_hint), style = MaterialTheme.typography.bodyMedium, maxLines = 2) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onGo() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent
                )
            )
            if (value.isNotEmpty()) {
                CircleButton(onClick = onClear, size = 36.dp) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(R.string.clear),
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else {
                TextButton(onClick = onPaste, modifier = Modifier.heightIn(min = MinTouch)) {
                    Icon(painterResource(R.drawable.ic_paste), contentDescription = null, tint = cs.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.xs))
                    Text(stringResource(R.string.paste), color = cs.primary)
                }
            }
            Spacer(Modifier.width(Spacing.xs))
            Box(
                Modifier
                    .minimumInteractiveComponentSize()
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(cs.primary)
                    .bounceClick(Role.Button, null, true, onGo),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = stringResource(R.string.analyze),
                    tint = cs.onPrimary
                )
            }
        }
    }
}

private fun LazyListScope.idleSection(s: SearchViewModel) {
    item(key = "sites") { SiteShortcuts() }
    if (s.recents.isNotEmpty()) {
        item(key = "recents-head") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(stringResource(R.string.recent_searches), Modifier.weight(1f))
                TextButton(onClick = { s.clearRecents() }, modifier = Modifier.heightIn(min = MinTouch)) { Text(stringResource(R.string.clear)) }
            }
        }
        items(s.recents, key = { "recent-$it" }) { q -> RecentRow(q, Modifier.animateItem()) { s.search(q) } }
    }
    item(key = "browse-head") { SectionTitle(stringResource(R.string.browse)) }
    items(categories.chunked(2), key = { row -> "cat-" + row.first().query }) { pair ->
        val ctx = LocalContext.current
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            pair.forEach { c ->
                val idx = categories.indexOf(c)
                CategoryCard(Modifier.weight(1f).staggerIn(idx), stringResource(c.label), idx) { s.search(ctx.getString(c.query)) }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun RecentRow(q: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Corners.md))
            .heightIn(min = MinTouch)
            .bounceClick(Role.Button, null, true, onClick)
            .padding(vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Icon(
            painterResource(R.drawable.ic_history),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Text(q, style = MaterialTheme.typography.bodyLarge.content(), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CategoryCard(modifier: Modifier, label: String, index: Int, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val bg = when (index % 3) {
        0 -> scheme.primaryContainer
        1 -> scheme.surfaceContainerHigh
        else -> scheme.surfaceContainerHighest
    }
    val fg = if (index % 3 == 0) scheme.onPrimaryContainer else scheme.onSurface
    Surface(
        modifier = modifier.heightIn(min = 76.dp).bounceClick(Role.Button, null, true, onClick),
        shape = RoundedCornerShape(Corners.lg),
        color = bg,
        border = BorderStroke(1.dp, scheme.outlineVariant)
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Icon(painterResource(R.drawable.ic_music_note), contentDescription = null, tint = fg, modifier = Modifier.size(22.dp))
            Text(label, style = MaterialTheme.typography.titleMedium, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun LazyListScope.linkSection(vm: MainViewModel, s: SearchViewModel) {
    if (s.searched.isNotBlank()) item {
        TextButton(onClick = { s.back() }) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Spacing.xs))
            Text(stringResource(R.string.back_to_results))
        }
    }
    if (vm.loading) item(key = "link-skeleton") { InfoCardSkeleton() }
    vm.error?.let { e ->
        item {
            val ctx = LocalContext.current
            val cs = MaterialTheme.colorScheme
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Corners.lg))
                    .background(cs.errorContainer)
                    .padding(Spacing.md)
                    .semantics { error(e); liveRegion = LiveRegionMode.Assertive },
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                Text(e, style = MaterialTheme.typography.bodyMedium.content(), color = cs.onErrorContainer, maxLines = 6, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Button(onClick = { vm.analyze() }, modifier = Modifier.heightIn(min = MinTouch)) { Text(stringResource(R.string.retry)) }
                    OutlinedButton(
                        onClick = { ErrorReport.copy(ctx, ErrorReport.ANALYZE_KEY, ErrorType.UNKNOWN, e, vm.url) },
                        modifier = Modifier.heightIn(min = MinTouch)
                    ) { Text(stringResource(R.string.copy_report)) }
                }
            }
        }
    }
    vm.info?.let { info -> item { InfoCard(info, vm) } }
}

private fun LazyListScope.searchSection(
    s: SearchViewModel,
    vm: MainViewModel,
    downloads: List<DownloadItem>,
    onTrackDownload: (Yt.Track) -> Unit
) {
    val p = s.playlist
    if (p != null) {
        playlistSection(s, vm, p, downloads, onTrackDownload)
        return
    }
    item(key = "tabs") { TabsRow(s) }
    when (s.tab) {
        SearchTab.SONGS -> {
            if (s.songsLoading) item(key = "skeleton") { SearchSkeleton() }
            s.songsError?.let { e -> item(key = "err") { ErrorText(stringResource(R.string.search_failed, e)) } }
            if (!s.songsLoading && s.songsError == null && s.songs.isEmpty()) item(key = "empty") { EmptyState(R.drawable.illu_empty_home, stringResource(R.string.empty_search)) }
            items(s.songs, key = { it.id }) { t ->
                TrackRow(t, Modifier.animateItem(), downloads.firstOrNull { it.url == t.url && it.kind == Kind.AUDIO }, { s.openOptions(t, vm) }, { s.openOptions(t, vm) }) {
                    onTrackDownload(t)
                }
            }
        }
        SearchTab.PLAYLISTS -> {
            if (s.listsLoading) item(key = "skeleton") { SearchSkeleton() }
            s.listsError?.let { e -> item(key = "err") { ErrorText(stringResource(R.string.search_failed, e)) } }
            if (!s.listsLoading && s.listsError == null && s.lists.isEmpty()) item(key = "empty") { EmptyState(R.drawable.illu_empty_home, stringResource(R.string.empty_search)) }
            items(s.lists, key = { it.id }) { l -> PlaylistRow(l, Modifier.animateItem()) { s.openPlaylist(l) } }
        }
    }
}

private fun LazyListScope.playlistSection(
    s: SearchViewModel,
    vm: MainViewModel,
    p: Yt.Playlist,
    downloads: List<DownloadItem>,
    onTrackDownload: (Yt.Track) -> Unit
) {
    item {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            CircleButton(onClick = { s.back() }) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(p.title, style = MaterialTheme.typography.titleLarge.content(), maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() })
        }
    }
    item {
        val ctx = LocalContext.current
        val started = stringResource(R.string.download_started)
        Button(
            onClick = {
                DownloadService.start(
                    ctx,
                    MediaInfo(p.url, p.title, p.thumb, p.channel, 0, emptyList(), false, true, null),
                    Kind.AUDIO, null, true
                )
                vm.message = started
            },
            shape = RoundedCornerShape(Corners.pill),
            modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)
        ) {
            Icon(painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.sm))
            Text(stringResource(R.string.download_playlist_mp3))
        }
    }
    if (s.tracksLoading) item(key = "tracks-loading") { Busy(stringResource(R.string.playlist_loading)) }
    s.tracksError?.let { e -> item(key = "err") { ErrorText(stringResource(R.string.search_failed, e)) } }
    if (!s.tracksLoading && s.tracksError == null && s.tracks.isEmpty()) item(key = "empty") { EmptyState(R.drawable.illu_empty_home, stringResource(R.string.empty_search)) }
    items(s.tracks, key = { it.id }) { t ->
        TrackRow(t, Modifier.animateItem(), downloads.firstOrNull { it.url == t.url && it.kind == Kind.AUDIO }, { s.openOptions(t, vm) }, { s.openOptions(t, vm) }) {
            onTrackDownload(t)
        }
    }
}

@Composable
private fun TabsRow(s: SearchViewModel) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Corners.pill))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(4.dp)
    ) {
        SearchTab.entries.forEach { t ->
            val sel = s.tab == t
            val bg by animateColorAsState(
                if (sel) MaterialTheme.colorScheme.primary else Color.Transparent,
                LocalMotionPolicy.current.spec(Motion.Fast), label = "tabBg"
            )
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(Corners.pill))
                    .background(bg)
                    .heightIn(min = MinTouch)
                    .selectable(selected = sel, role = Role.Tab, onClick = { s.selectTab(t) })
                    .padding(vertical = Spacing.md),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    stringResource(if (t == SearchTab.SONGS) R.string.tab_songs else R.string.tab_playlists),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TrackRow(t: Yt.Track, modifier: Modifier, state: DownloadItem?, onOpen: () -> Unit, onPreview: () -> Unit, onDownload: () -> Unit) {
    // Snaptube-style video card: big 16:9 thumbnail (play + duration), title, channel, MP3 chip and download button
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        VideoThumb(t.thumb, t.duration, onPlay = onPreview)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Column(Modifier.weight(1f).bounceClick(Role.Button, null, true, onOpen), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text(t.title, style = MaterialTheme.typography.titleMedium.content(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!t.channel.isNullOrBlank()) Text(
                    t.channel,
                    style = MaterialTheme.typography.bodySmall.content(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Mp3Chip(state, onDownload)
            CircleButton(onClick = onOpen, size = 44.dp, background = MaterialTheme.colorScheme.primary) {
                Icon(
                    painterResource(R.drawable.ic_download),
                    contentDescription = stringResource(R.string.video),
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun Mp3Chip(state: DownloadItem?, onDownload: () -> Unit) {
    val running = state?.status == Status.RUNNING
    val done = state?.status == Status.DONE
    val label = stringResource(R.string.download_mp3)
    val doneLabel = stringResource(R.string.download_done)
    val progressLabel = stringResource(R.string.a11y_download_progress)
    Surface(
        shape = RoundedCornerShape(Corners.pill),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier
            .heightIn(min = MinTouch)
            .bounceClick(Role.Button, label, !running && !done) { onDownload() }
            .semantics {
                if (done) stateDescription = doneLabel
                else if (running) stateDescription = progressLabel
            }
    ) {
        Row(
            Modifier.heightIn(min = MinTouch).padding(horizontal = Spacing.md, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            when {
                running && (state?.progress ?: 0f) > 0f ->
                    CircularProgressIndicator(progress = { state?.progress ?: 0f }, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                running -> CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                done -> Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(16.dp))
                else -> Icon(painterResource(R.drawable.ic_music_note), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(16.dp))
            }
            Text("MP3", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

private data class QuickSite(val site: Site, val start: String, val color: Color, val glyph: Int)

// Neutral glyphs on brand-coloured tiles (no third-party logos are bundled). White on these colours is >= 4.5:1.
private val quickSiteTable = mapOf(
    "youtube" to QuickSite(Site.YOUTUBE, "https://m.youtube.com/", Color(0xFFC4001F), R.drawable.ic_site_video),
    "facebook" to QuickSite(Site.FACEBOOK, "https://m.facebook.com/", Color(0xFF1560C8), R.drawable.ic_site_social),
    "instagram" to QuickSite(Site.INSTAGRAM, "https://www.instagram.com/", Color(0xFFB3225E), R.drawable.ic_site_camera)
)

@Composable
private fun SiteShortcuts() {
    val ctx = LocalContext.current
    val layout by AppSettings.quickSites.collectAsState()
    var editing by remember { androidx.compose.runtime.mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(stringResource(R.string.quick_sites), Modifier.weight(1f))
            TextButton(onClick = { editing = !editing }, modifier = Modifier.heightIn(min = MinTouch)) {
                Text(stringResource(if (editing) R.string.done else R.string.edit))
            }
        }
        if (!editing) {
            val visible = layout.visible
            if (visible.isEmpty()) Text(
                stringResource(R.string.quick_sites_empty),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                visible.forEachIndexed { i, id ->
                    val q = quickSiteTable[id] ?: return@forEachIndexed
                    val open = stringResource(R.string.a11y_open_site, q.site.label)
                    Column(
                        Modifier
                            .staggerIn(i)
                            .heightIn(min = MinTouch)
                            .bounceClick(Role.Button, open, true) {
                                ctx.startActivity(
                                    Intent(ctx, com.sesos.app.GeckoBrowserActivity::class.java)
                                        .putExtra("site", q.site.name).putExtra("url", q.start)
                                )
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                    ) {
                        Box(Modifier.size(60.dp).clip(CircleShape).background(q.color), contentAlignment = Alignment.Center) {
                            Icon(painterResource(q.glyph), contentDescription = null, tint = Color.White, modifier = Modifier.size(30.dp))
                        }
                        Text(q.site.label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    }
                }
            }
        } else {
            layout.order.forEachIndexed { i, id ->
                val q = quickSiteTable[id] ?: return@forEachIndexed
                val hidden = id in layout.hidden
                val up = stringResource(R.string.a11y_move_up, q.site.label)
                val down = stringResource(R.string.a11y_move_down, q.site.label)
                val show = stringResource(if (hidden) R.string.a11y_show_site else R.string.a11y_hide_site, q.site.label)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Corners.md))
                        .background(cs.surfaceContainer)
                        .padding(horizontal = Spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(q.color), contentAlignment = Alignment.Center) {
                        Icon(painterResource(q.glyph), contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    Text(
                        q.site.label,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (hidden) cs.onSurfaceVariant else cs.onSurface
                    )
                    CircleButton(onClick = { AppSettings.setQuickSites(layout.move(id, -1)) }, background = Color.Transparent) {
                        Icon(
                            painterResource(R.drawable.ic_arrow_up),
                            contentDescription = up,
                            modifier = Modifier.size(24.dp).graphicsLayer { alpha = if (i == 0) 0.38f else 1f }
                        )
                    }
                    CircleButton(onClick = { AppSettings.setQuickSites(layout.move(id, 1)) }, background = Color.Transparent) {
                        Icon(
                            painterResource(R.drawable.ic_arrow_down),
                            contentDescription = down,
                            modifier = Modifier.size(24.dp).graphicsLayer { alpha = if (i == layout.order.lastIndex) 0.38f else 1f }
                        )
                    }
                    CircleButton(onClick = { AppSettings.setQuickSites(layout.toggle(id)) }, background = Color.Transparent) {
                        Icon(
                            painterResource(if (hidden) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                            contentDescription = show,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistRow(l: Yt.Playlist, modifier: Modifier, onOpen: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(Corners.lg),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.fillMaxWidth().bounceClick(onOpen).padding(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Thumb(l.thumb, 64.dp, R.drawable.ic_playlist)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text(l.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(
                    l.channel,
                    l.count.takeIf { it > 0 }?.let { stringResource(R.string.tracks_count, it) }
                ).joinToString(" • ")
                if (sub.isNotBlank()) Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                painterResource(R.drawable.ic_playlist),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(end = Spacing.md).size(22.dp)
            )
        }
    }
}

@Composable
private fun Busy(text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        SearchSkeleton(rows = 3)
    }
}

@Composable
private fun ErrorText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        maxLines = 6,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    )
}

@Composable
private fun EmptyText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xxl)
    )
}
