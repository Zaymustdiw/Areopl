package com.example.ytmusicbase.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ytmusicbase.MusicApp
import com.example.ytmusicbase.modules.Track
import com.example.ytmusicbase.ui.nav.NavViewModel
import com.example.ytmusicbase.ui.nav.Route
import com.example.ytmusicbase.ui.theme.AppTheme
import kotlinx.coroutines.launch

@Composable
fun AppRoot() {
    val container = (LocalContext.current.applicationContext as MusicApp).container
    val prefs by container.appPrefs.state.collectAsStateWithLifecycle()
    AppTheme(prefs) {
        Surface(
            modifier = Modifier.fillMaxSize().imePadding(),
            color = MaterialTheme.colorScheme.background,
        ) {
            AppContent()
        }
    }
}

private data class TabSpec(val route: Route, val icon: ImageVector, val label: String)

private val TABS = listOf(
    TabSpec(Route.Home, Icons.Rounded.Home, "Home"),
    TabSpec(Route.Search, Icons.Rounded.Search, "Search"),
    TabSpec(Route.Library, Icons.Rounded.LibraryMusic, "Library"),
    TabSpec(Route.Stats, Icons.Rounded.Insights, "Stats"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppContent() {
    val container = (LocalContext.current.applicationContext as MusicApp).container
    val nav: NavViewModel = viewModel()
    val vm: MainViewModel = viewModel()
    val browse: BrowseViewModel = viewModel()

    val stack by nav.stack.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val route = stack.last()
    val root = stack.first()
    val now = state.nowPlaying

    var showPlayer by rememberSaveable { mutableStateOf(false) }
    var playlistTarget by remember { mutableStateOf<Track?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val actions = remember(nav) {
        AppActions(
            openArtist = { id, name -> nav.push(Route.Artist(id, name)) },
            openCollection = { kind, id, title -> nav.push(Route.Collection(kind, id, title)) },
            addToPlaylist = { playlistTarget = it },
            message = { msg -> scope.launch { snackbar.showSnackbar(msg) } },
        )
    }

    // Back pops pushed screens, then returns to Home from other tabs, then leaves the app.
    BackHandler(enabled = stack.size > 1 || root != Route.Home) {
        if (!nav.pop()) nav.switchTab(Route.Home)
    }

    CompositionLocalProvider(LocalActions provides actions) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                Column(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (now != null) {
                        MiniPlayer(
                            state = state,
                            now = now,
                            progress = vm.progress,
                            onExpand = { showPlayer = true },
                            onTogglePlayPause = vm::togglePlayPause,
                            onNext = vm::next,
                        )
                    }
                    NavPill(selected = root, onSelect = { nav.switchTab(it) })
                }
            },
        ) { padding ->
            Box(
                Modifier
                    .padding(bottom = padding.calculateBottomPadding())
                    .then(if (route is Route.Modules) Modifier else Modifier.statusBarsPadding())
                    .fillMaxSize(),
            ) {
                AnimatedContent(
                    targetState = route,
                    transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(100)) },
                    label = "route",
                ) { r ->
                    when (r) {
                        Route.Home -> HomeScreen(vm, browse, onSettings = { nav.push(Route.Settings) })
                        Route.Search -> SearchScreen(vm, browse, onSettings = { nav.push(Route.Settings) })
                        Route.Library -> LibraryScreen(
                            vm,
                            onSettings = { nav.push(Route.Settings) },
                            onOpenPlaylist = { nav.push(Route.LocalPlaylist(it)) },
                            onOpenStats = { nav.switchTab(Route.Stats) },
                        )
                        Route.Stats -> StatsScreen(vm, onSettings = { nav.push(Route.Settings) })
                        is Route.Artist -> ArtistScreen(r.id, r.name, vm, browse, onBack = { nav.pop() })
                        is Route.Collection -> CollectionScreen(r.kind, r.id, r.title, vm, browse, onBack = { nav.pop() })
                        is Route.LocalPlaylist -> LocalPlaylistScreen(r.id, vm, onBack = { nav.pop() })
                        Route.Settings -> SettingsScreen(onBack = { nav.pop() }, onOpenModules = { nav.push(Route.Modules) })
                        Route.Modules -> ModulesScreen(onBack = { nav.pop() })
                    }
                }
            }
        }

        if (showPlayer && now != null) {
            ModalBottomSheet(
                onDismissRequest = { showPlayer = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                var showQueue by rememberSaveable { mutableStateOf(false) }
                if (showQueue) {
                    QueueView(
                        state = state,
                        onBack = { showQueue = false },
                        onPlay = vm::playQueueItem,
                        onRemove = vm::removeQueueItem,
                        onMove = vm::moveQueueItem,
                        onToggleAutoplay = vm::toggleAutoplay,
                    )
                } else {
                    val artistId = remember(now.id) { vm.currentTrack()?.artistId }
                    PlayerSheet(
                        state = state,
                        now = now,
                        progress = vm.progress,
                        onOpenQueue = { showQueue = true },
                        onToggleAutoplay = vm::toggleAutoplay,
                        onAddToPlaylist = { vm.currentTrack()?.let { playlistTarget = it } },
                        onOpenArtist = artistId?.let { id ->
                            {
                                showPlayer = false
                                nav.push(Route.Artist(id, now.artist.substringBefore(',')))
                            }
                        },
                        onCollapse = { showPlayer = false },
                        onTogglePlayPause = vm::togglePlayPause,
                        onNext = vm::next,
                        onPrevious = vm::previous,
                        onShuffle = vm::toggleShuffle,
                        onRepeat = vm::cycleRepeat,
                        onSeek = vm::seekTo,
                    )
                }
            }
        }

        playlistTarget?.let { track ->
            AddToPlaylistDialog(
                track = track,
                library = container.library,
                onDismiss = { playlistTarget = null },
                onResult = actions.message,
            )
        }
    }
}

/** Floating rounded navigation bar with a highlighted pill behind the selected tab. */
@Composable
private fun NavPill(selected: Route, onSelect: (Route) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TABS.forEach { tab ->
                val isSelected = tab.route == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .clickable { onSelect(tab.route) }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        tab.icon,
                        contentDescription = tab.label,
                        tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
