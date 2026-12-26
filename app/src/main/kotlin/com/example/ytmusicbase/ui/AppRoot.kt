package com.example.ytmusicbase.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ytmusicbase.MusicApp
import com.example.ytmusicbase.data.AppPrefs
import com.example.ytmusicbase.modules.Track
import com.example.ytmusicbase.ui.nav.NavViewModel
import com.example.ytmusicbase.ui.nav.Route
import com.example.ytmusicbase.ui.theme.AppTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
fun AppRoot() {
    val container = (LocalContext.current.applicationContext as MusicApp).container
    // Only the theme settings, so saving a recent search doesn't redraw the whole app.
    val themeFlow = remember { container.appPrefs.state.map { it.themeOnly() }.distinctUntilChanged() }
    val prefs by themeFlow.collectAsStateWithLifecycle(initialValue = container.appPrefs.state.value.themeOnly())
    AppTheme(prefs) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            AppContent()
        }
    }
}

private fun AppPrefs.State.themeOnly() = AppPrefs.State(themeMode = themeMode, palette = palette, amoled = amoled)

private data class TabSpec(val route: Route, val icon: ImageVector, val label: String)

private val TABS = listOf(
    TabSpec(Route.Home, Icons.Rounded.Home, "Home"),
    TabSpec(Route.Search, Icons.Rounded.Search, "Search"),
    TabSpec(Route.Library, Icons.Rounded.LibraryMusic, "Library"),
    TabSpec(Route.Stats, Icons.Rounded.Insights, "Stats"),
)

/** One entry of the back stack, as shown on screen. */
private data class Screen(val depth: Int, val route: Route) {
    val key: String get() = "$depth:$route"
}

@Composable
private fun AppContent() {
    val container = (LocalContext.current.applicationContext as MusicApp).container
    val nav: NavViewModel = viewModel()
    val vm: MainViewModel = viewModel()
    val browse: BrowseViewModel = viewModel()

    // Playback state is collected further down, so this level only redraws when you navigate.
    val stack by nav.stack.collectAsStateWithLifecycle()
    val root = stack.first()

    var showPlayer by rememberSaveable { mutableStateOf(false) }
    var playlistTarget by remember { mutableStateOf<Track?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        container.playbackEvents.collect { snackbar.showSnackbar(it) }
    }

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
                BottomBar(
                    vm = vm,
                    selected = root,
                    onSelect = { nav.switchTab(it) },
                    onExpand = { showPlayer = true },
                )
            },
        ) { padding ->
            // The keyboard covers the bottom bar; only the screen makes room for it.
            val bottomBar = PaddingValues(bottom = padding.calculateBottomPadding())
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(bottomBar)
                    .consumeWindowInsets(bottomBar)
                    .imePadding(),
            ) {
                ScreenStack(stack, vm, browse, nav)
            }
        }

        if (showPlayer) {
            PlayerHost(
                vm = vm,
                onDismiss = { showPlayer = false },
                onAddToPlaylist = { playlistTarget = it },
                onOpenArtist = { id, name ->
                    showPlayer = false
                    nav.push(Route.Artist(id, name))
                },
            )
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

@Composable
private fun ScreenStack(stack: List<Route>, vm: MainViewModel, browse: BrowseViewModel, nav: NavViewModel) {
    // Keeps each screen's scroll position while you're somewhere else.
    val saved = rememberSaveableStateHolder()
    val pushed = remember { mutableSetOf<String>() }
    LaunchedEffect(stack) {
        // Forget screens that have been popped; the tabs keep theirs.
        val live = (1 until stack.size).map { Screen(it, stack[it]).key }.toSet()
        pushed.filterNot { it in live }.forEach(saved::removeState)
        pushed.clear()
        pushed.addAll(live)
    }

    AnimatedContent(
        targetState = Screen(stack.lastIndex, stack.last()),
        transitionSpec = { screenTransition() },
        contentKey = { it.key },
        label = "screen",
    ) { screen ->
        saved.SaveableStateProvider(screen.key) {
            val r = screen.route
            Box(
                Modifier
                    .fillMaxSize()
                    // Modules draws its own top bar, which handles the status bar.
                    .then(if (r is Route.Modules) Modifier else Modifier.statusBarsPadding()),
            ) {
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
}

/** Opening a screen slides it in, going back slides it away, and tabs cross-fade. */
private fun AnimatedContentTransitionScope<Screen>.screenTransition(): ContentTransform {
    val slide = tween<androidx.compose.ui.unit.IntOffset>(260, easing = FastOutSlowInEasing)
    return when {
        targetState.depth > initialState.depth ->
            (slideInHorizontally(slide) { it / 5 } + fadeIn(tween(200))) togetherWith fadeOut(tween(120))

        targetState.depth < initialState.depth ->
            fadeIn(tween(200)) togetherWith (slideOutHorizontally(slide) { it / 5 } + fadeOut(tween(180)))

        else -> fadeIn(tween(200, delayMillis = 50)) togetherWith fadeOut(tween(90))
    }
}

@Composable
private fun BottomBar(
    vm: MainViewModel,
    selected: Route,
    onSelect: (Route) -> Unit,
    onExpand: () -> Unit,
) {
    val player by vm.playerState.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier
            .navigationBarsPadding()
            .padding(horizontal = 12.dp)
            .padding(bottom = 8.dp),
    ) {
        // Remembers the last song so the mini player can animate away with its content.
        val lastShown = remember { arrayOfNulls<NowPlaying>(1) }
        player.nowPlaying?.let { lastShown[0] = it }

        AnimatedVisibility(
            visible = player.nowPlaying != null,
            enter = slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(220)),
            exit = slideOutVertically(tween(160)) { it / 2 } + fadeOut(tween(160)),
        ) {
            lastShown[0]?.let { now ->
                MiniPlayer(
                    state = player,
                    now = now,
                    progress = vm.progress,
                    onExpand = onExpand,
                    onTogglePlayPause = vm::togglePlayPause,
                    onNext = vm::next,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
        }
        NavPill(selected = selected, onSelect = onSelect)
    }
}

/** The full player and queue, in a bottom sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerHost(
    vm: MainViewModel,
    onDismiss: () -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onOpenArtist: (id: String, name: String) -> Unit,
) {
    val player by vm.playerState.collectAsStateWithLifecycle()
    val now = player.nowPlaying ?: return

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        var showQueue by rememberSaveable { mutableStateOf(false) }
        if (showQueue) {
            val queue by vm.queueState.collectAsStateWithLifecycle()
            QueueView(
                state = queue,
                onBack = { showQueue = false },
                onPlay = vm::playQueueItem,
                onRemove = vm::removeQueueItem,
                onMove = vm::moveQueueItem,
                onToggleAutoplay = vm::toggleAutoplay,
            )
        } else {
            val artistId = remember(now.id) { vm.currentTrack()?.artistId }
            PlayerSheet(
                state = player,
                now = now,
                progress = vm.progress,
                onOpenQueue = { showQueue = true },
                onToggleAutoplay = vm::toggleAutoplay,
                onAddToPlaylist = { vm.currentTrack()?.let(onAddToPlaylist) },
                onOpenArtist = artistId?.let { id -> { onOpenArtist(id, now.artist.substringBefore(',')) } },
                onCollapse = onDismiss,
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

/** Floating rounded navigation bar with a highlighted pill behind the selected tab. */
@Composable
private fun NavPill(selected: Route, onSelect: (Route) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(32.dp),
        color = colors.surfaceContainer,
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
                val pill by animateColorAsState(
                    colors.secondaryContainer.copy(alpha = if (isSelected) 1f else 0f),
                    tween(200),
                    label = "pill",
                )
                val tint by animateColorAsState(
                    if (isSelected) colors.onSecondaryContainer else colors.onSurfaceVariant,
                    tween(200),
                    label = "tint",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(pill)
                        .clickable { onSelect(tab.route) }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(tab.icon, contentDescription = tab.label, tint = tint)
                }
            }
        }
    }
}
