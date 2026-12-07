package com.nazatric.extractxiso.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.nazatric.extractxiso.core.AppSettings
import com.nazatric.extractxiso.BuildConfig
import com.nazatric.extractxiso.core.MainUiState
import com.nazatric.extractxiso.telemetry.Telemetry
import com.nazatric.extractxiso.telemetry.telemetryTaps
import com.nazatric.extractxiso.core.MainViewModel
import com.nazatric.extractxiso.core.QueueItem
import com.nazatric.extractxiso.core.SettingsViewModel
import com.nazatric.extractxiso.ui.screens.MainScreen
import com.nazatric.extractxiso.ui.screens.SettingsScreen
import com.nazatric.extractxiso.ui.theme.LocalContentMaxWidth

@Composable
fun ExtractXisoApp(
    route: Route,
    onRouteChange: (Route) -> Unit,
    ui: MainUiState,
    queue: List<QueueItem>,
    running: Boolean,
    viewModel: MainViewModel,
    settingsViewModel: SettingsViewModel,
    settings: AppSettings,
    onPickImage: () -> Unit,
    onPickManyImages: () -> Unit,
    onPickFolderSource: () -> Unit,
    onPickManyFolders: () -> Unit,
    onPickDestination: () -> Unit,
    onPickDefaultOutputFolder: () -> Unit,
    onClearDefaultOutputFolder: () -> Unit,
    onStartQueue: () -> Unit,
    onCancelQueue: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(ui.message) {
        val message = ui.message ?: return@LaunchedEffect
        if (BuildConfig.DEBUG) Telemetry.state("snackbar: $message")
        snackbar.showSnackbar(message)
        viewModel.dismissMessage()
    }

    // Settings is pushed over the main screen; the switch is animated with the
    // theme's motion scheme so the transition matches the rest of the app.
    BackHandler(enabled = route != Route.Main) {
        if (BuildConfig.DEBUG) Telemetry.nav("Main (system back)")
        onRouteChange(Route.Main)
    }

    // MaterialTheme.motionScheme is composable, and transitionSpec is not, so
    // the specs are resolved here and captured by the transition.  The pair
    // reads as a M3 shared axis: forward pushes Settings in from the right,
    // back brings the main screen back from the left, both with a short fade.
    val enterFade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val exitFade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val enterSlide = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val exitSlide = MaterialTheme.motionScheme.fastSpatialSpec<IntOffset>()
    AnimatedContent(
        targetState = route,
        transitionSpec = {
            val forward = targetState == Route.Settings
            (fadeIn(enterFade) + slideInHorizontally(enterSlide) { full ->
                if (forward) full / 4 else -full / 4
            }) togetherWith (fadeOut(exitFade) + slideOutHorizontally(exitSlide) { full ->
                if (forward) -full / 4 else full / 4
            })
        },
        label = "route",
    ) { target ->
        // Root tap observer: every touch-down with coordinates, per screen.
        Box(Modifier.telemetryTaps(if (target == Route.Main) "main" else "settings")) {
        when (target) {
        Route.Main -> MainScreen(
            ui = ui,
            queue = queue,
            running = running,
            viewModel = viewModel,
            onOpenSettings = {
                if (BuildConfig.DEBUG) Telemetry.nav("Settings")
                onRouteChange(Route.Settings)
            },
            onPickImage = onPickImage,
            onPickManyImages = onPickManyImages,
            onPickFolderSource = onPickFolderSource,
            onPickManyFolders = onPickManyFolders,
            onPickDestination = onPickDestination,
            onStartQueue = onStartQueue,
            onCancelQueue = onCancelQueue,
            snackbarHostState = snackbar,
        )

        Route.Settings -> SettingsScreen(
            settings = settings,
            viewModel = settingsViewModel,
            onBack = {
                if (BuildConfig.DEBUG) Telemetry.nav("Main")
                onRouteChange(Route.Main)
            },
            onPickOutputFolder = onPickDefaultOutputFolder,
            onClearOutputFolder = onClearDefaultOutputFolder,
            snackbarHostState = snackbar,
        )
        }
        }
    }

    // Conversion start and completion both cross the running flag: nudge once
    // per edge so the outcome is felt as well as seen.
    var previousRunning by remember { mutableStateOf(running) }
    LaunchedEffect(running) {
        if (previousRunning != running) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            previousRunning = running
        }
    }
}

/**
 * Bottom action area shared by both screens.  It owns the navigation bar inset
 * so a full width action button never sits under the gesture bar, and it sits
 * on a tonal container so scrolling content stops against a visible edge
 * instead of running under the button.
 */
@Composable
fun BottomActionBar(
    modifier: Modifier = Modifier,
    content: @Composable (PaddingValues) -> Unit,
) {
    val bottomInset = WindowInsets.navigationBars
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 4.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .consumeWindowInsets(bottomInset)
                .padding(bottomInset.asPaddingValues()),
            contentAlignment = Alignment.Center,
        ) {
            content(
                PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = 12.dp,
                    top = 8.dp,
                ),
            )
        }
    }
}

/** Full width pill used for the primary action (Start / Cancel). */
@Composable
fun PrimaryPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary,
    contentColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onPrimary,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val haptic = LocalHapticFeedback.current
    Button(
        onClick = {
            if (enabled) haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            if (BuildConfig.DEBUG) Telemetry.tap("primary", text)
            onClick()
        },
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .widthIn(max = LocalContentMaxWidth.current),
        enabled = enabled,
        // Expressive shapes: the pill morphs its corners on press instead of
        // sitting inert under the finger.
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
    ) {
        if (leadingIcon != null) {
            leadingIcon()
            Spacer(Modifier.size(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

/**
 * Top bar used by both screens: a real Material 3 `TopAppBar` with the title
 * and subtitle slots, so the bar reserves the status bar and display cutout
 * insets itself (nothing ever renders under the clock) and paints an opaque
 * surface that shifts to `surfaceContainer` once the list scrolls under it.
 */
@Composable
fun AppTopBar(
    title: String,
    subtitle: String,
    onBack: (() -> Unit)? = null,
    action: @Composable (() -> Unit)? = null,
    scrollBehavior: TopAppBarScrollBehavior? = null,
    windowInsets: WindowInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout),
    modifier: Modifier = Modifier,
) {
    TopAppBar(
        modifier = modifier,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        subtitle = {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            if (onBack != null) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.semantics { contentDescription = "Back" },
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = null,
                    )
                }
            }
        },
        actions = { action?.invoke() },
        windowInsets = windowInsets,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            subtitleContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        scrollBehavior = scrollBehavior,
    )
}

/** Root scaffold helper so both screens get identical insets and snackbars. */
@Composable
fun ScreenScaffold(
    snackbarHostState: SnackbarHostState,
    scrollBehavior: TopAppBarScrollBehavior,
    topBar: @Composable () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            // Feed list scrolling to the bar so its container colour tracks the
            // scroll position (pinnedScrollBehavior).
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = topBar,
        bottomBar = { bottomBar?.invoke() },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
        ) {
            content(padding)
        }
    }
}

/** Section heading with an optional trailing action. */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        trailing?.invoke()
    }
}
