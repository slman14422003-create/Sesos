package com.sesos.app.ui

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import com.sesos.app.LocalizedFormat
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sesos.app.DownloadCenter
import com.sesos.app.MainViewModel
import com.sesos.app.R
import com.sesos.app.SearchViewModel
import com.sesos.app.Status

enum class NavTab(val label: Int) {
    HOME(R.string.nav_home),
    LIBRARY(R.string.nav_library),
    SETTINGS(R.string.nav_settings)
}

@Composable
fun AppShell(vm: MainViewModel, search: SearchViewModel) {
    val snack = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableStateOf(NavTab.HOME) }
    val downloads by DownloadCenter.items.collectAsStateWithLifecycle()
    // number of transfers the user is waiting for: running, queued or paused (hidden/finished rows do not count)
    val activeCount by remember { derivedStateOf { downloads.count { !it.hidden && (it.status == Status.RUNNING || it.status == Status.QUEUED || it.status == Status.PAUSED) } } }

    LaunchedEffect(vm.message) {
        vm.message?.let { snack.showSnackbar(it); vm.message = null }
    }
    val keyReset by com.sesos.app.CookieStore.keyReset.collectAsStateWithLifecycle()
    LaunchedEffect(keyReset) { if (keyReset) vm.onKeyReset() }
    val canceledText = stringResource(R.string.download_canceled)
    val removedText = stringResource(R.string.item_removed)
    val undoText = stringResource(R.string.undo)
    LaunchedEffect(Unit) {
        DownloadCenter.undoEvents.collect { item ->
            // Material's Short duration is longer than 3 s, so the snackbar is held open manually for exactly 3 s
            val result = kotlinx.coroutines.withTimeoutOrNull(DownloadCenter.UNDO_MS) {
                snack.showSnackbar(
                    message = canceledText + ": " + item.title.take(40),
                    actionLabel = undoText,
                    duration = SnackbarDuration.Indefinite
                )
            }
            if (result == SnackbarResult.ActionPerformed) DownloadCenter.undo(item.id)
        }
    }
    LaunchedEffect(Unit) {
        // a finished/failed row was swiped away: same 3 s Undo window
        DownloadCenter.dismissEvents.collect { item ->
            val result = kotlinx.coroutines.withTimeoutOrNull(DownloadCenter.UNDO_MS) {
                snack.showSnackbar(
                    message = removedText + ": " + item.title.take(40),
                    actionLabel = undoText,
                    duration = SnackbarDuration.Indefinite
                )
            }
            if (result == SnackbarResult.ActionPerformed) DownloadCenter.undoDismiss(item.id)
        }
    }
    BackHandler(enabled = tab != NavTab.HOME) { tab = NavTab.HOME }

    var showSplash by rememberSaveable { mutableStateOf(true) }
    val reveal = remember { Animatable(if (showSplash) 0f else 1f) }
    val scope = rememberCoroutineScope()

    SesosTheme {
        val density = LocalDensity.current
        val policy = LocalMotionPolicy.current
        val imeOpen = WindowInsets.ime.getBottom(density) > 0
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        // the real height of the bar (it grows with the font size), so lists never end underneath it
        var barHeight by remember { mutableStateOf(80.dp + navBottom) }
        val barVisible = !imeOpen && !showSplash

        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            // the whole app eases in behind the splash (slight zoom + fade); with reduced motion it is simply there
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    if (policy.reduce) return@graphicsLayer
                    val p = reveal.value
                    alpha = 0.35f + 0.65f * p
                    if (policy.decorative) {
                        scaleX = 0.97f + 0.03f * p
                        scaleY = 0.97f + 0.03f * p
                    }
                }
            ) {
                CompositionLocalProvider(LocalBarInset provides barHeight + Spacing.sm) {
                    Box(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
                        AnimatedContent(
                            targetState = tab,
                            transitionSpec = {
                                if (policy.reduce) {
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else if (policy.lite) {
                                    // Performance mode: a short cross-fade only (no slide, no scale)
                                    fadeIn(tween(Motion.Fast)).togetherWith(fadeOut(tween(Motion.Fast)))
                                } else {
                                    val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                                    (fadeIn(tween(Motion.Normal, delayMillis = 70, easing = FastOutSlowInEasing)) +
                                        slideInHorizontally(tween(340, easing = FastOutSlowInEasing)) { dir * it / 8 } +
                                        scaleIn(tween(340, easing = FastOutSlowInEasing), initialScale = 0.97f))
                                        .togetherWith(
                                            fadeOut(tween(160)) +
                                                slideOutHorizontally(tween(Motion.Normal, easing = FastOutSlowInEasing)) { -dir * it / 10 }
                                        )
                                        .using(SizeTransform(clip = false))
                                }
                            },
                            label = "tab"
                        ) { t ->
                            when (t) {
                                NavTab.HOME -> HomeScreen(vm, search)
                                NavTab.LIBRARY -> LibraryScreen(vm)
                                NavTab.SETTINGS -> SettingsScreen(vm)
                            }
                        }
                    }
                }

                SnackbarHost(
                    snack,
                    Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (barVisible) barHeight - navBottom else 0.dp)
                )

                AnimatedVisibility(
                    visible = barVisible,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = if (policy.reduce) EnterTransition.None
                    else slideInVertically(tween(policy.ms(420), easing = FastOutSlowInEasing)) { it } + fadeIn(tween(policy.ms(300))),
                    exit = if (policy.reduce) ExitTransition.None
                    else slideOutVertically(tween(policy.ms(220))) { it } + fadeOut(tween(policy.ms(160)))
                ) {
                    SesosNavBar(
                        selected = tab,
                        activeDownloads = activeCount,
                        onSelect = { tab = it },
                        modifier = Modifier.onSizeChanged { barHeight = with(density) { it.height.toDp() } }
                    )
                }
            }

            if (showSplash) {
                SplashOverlay(
                    onRevealStart = { scope.launch { reveal.animateTo(1f, tween(policy.ms(520), easing = FastOutSlowInEasing)) } },
                    onDone = { showSplash = false }
                )
            }
        }
    }
}

/** Material 3 navigation bar: selection indicator pill, labels always shown, and a count badge on Library while downloads are active. */
@Composable
fun SesosNavBar(
    selected: NavTab,
    activeDownloads: Int,
    onSelect: (NavTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val locale = rememberLocale()
    NavigationBar(
        modifier = modifier,
        containerColor = cs.surfaceContainer,
        contentColor = cs.onSurfaceVariant,
        tonalElevation = 0.dp
    ) {
        NavTab.entries.forEach { t ->
            val label = stringResource(t.label)
            val showBadge = t == NavTab.LIBRARY && activeDownloads > 0
            val count = LocalizedFormat.integer(activeDownloads.toLong(), locale)
            val description = if (showBadge) stringResource(R.string.a11y_nav_active, label, count) else label
            NavigationBarItem(
                selected = t == selected,
                onClick = { onSelect(t) },
                icon = {
                    BadgedBox(badge = {
                        if (showBadge) Badge(containerColor = cs.primary, contentColor = cs.onPrimary) { Text(count) }
                    }) {
                        Icon(painter = tabIcon(t), contentDescription = description, modifier = Modifier.size(24.dp))
                    }
                },
                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                alwaysShowLabel = true,
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = cs.onPrimaryContainer,
                    selectedTextColor = cs.onSurface,
                    indicatorColor = cs.primaryContainer,
                    unselectedIconColor = cs.onSurfaceVariant,
                    unselectedTextColor = cs.onSurfaceVariant
                )
            )
        }
    }
}

@Composable
private fun tabIcon(t: NavTab): Painter = when (t) {
    NavTab.HOME -> rememberVectorPainter(Icons.Filled.Home)
    NavTab.LIBRARY -> painterResource(R.drawable.ic_folder)
    NavTab.SETTINGS -> rememberVectorPainter(Icons.Filled.Settings)
}
