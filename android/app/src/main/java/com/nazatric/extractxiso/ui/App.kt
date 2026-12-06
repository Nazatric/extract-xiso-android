package com.nazatric.extractxiso.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nazatric.extractxiso.core.AppSettings
import com.nazatric.extractxiso.core.MainUiState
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
    onPickDestination: () -> Unit,
    onStartQueue: () -> Unit,
    onCancelQueue: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(ui.message) {
        val message = ui.message ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        viewModel.dismissMessage()
    }

    // Settings is pushed over the main screen; the switch is animated with the
    // theme's motion scheme so the transition matches the rest of the app.
    androidx.activity.compose.BackHandler(enabled = route != Route.Main) {
        onRouteChange(Route.Main)
    }

    // MaterialTheme.motionScheme is composable, and transitionSpec is not, so
    // the two specs are resolved here and captured by the transition.
    val enterSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val exitSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedContent(
        targetState = route,
        transitionSpec = { fadeIn(enterSpec) togetherWith fadeOut(exitSpec) },
        label = "route",
    ) { target ->
        when (target) {
        Route.Main -> MainScreen(
            ui = ui,
            queue = queue,
            running = running,
            viewModel = viewModel,
            onOpenSettings = { onRouteChange(Route.Settings) },
            onPickImage = onPickImage,
            onPickManyImages = onPickManyImages,
            onPickFolderSource = onPickFolderSource,
            onPickDestination = onPickDestination,
            onStartQueue = onStartQueue,
            onCancelQueue = onCancelQueue,
            snackbarHostState = snackbar,
        )

        Route.Settings -> SettingsScreen(
            settings = settings,
            viewModel = settingsViewModel,
            onBack = { onRouteChange(Route.Main) },
            snackbarHostState = snackbar,
        )
        }
    }
}

/**
 * Bottom action area shared by both screens.  It owns the navigation bar inset
 * so a full width action button never sits under the gesture bar, and it keeps
 * a 48 dp minimum touch target that survives 1.5x font scaling.
 */
@Composable
fun BottomActionBar(
    modifier: Modifier = Modifier,
    content: @Composable (PaddingValues) -> Unit,
) {
    val bottomInset = WindowInsets.navigationBars
    Box(
        modifier = modifier
            .fillMaxWidth()
            .consumeWindowInsets(bottomInset)
            .padding(WindowInsets.navigationBars.asPaddingValues()),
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

/** Full width pill used for the primary action (Start / Cancel). */
@Composable
fun PrimaryPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary,
    contentColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onPrimary,
) {
    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .widthIn(max = LocalContentMaxWidth.current),
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

/** Top bar used by both screens: title plus one trailing action. */
@Composable
fun SimpleTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    action: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (onBack != null) 4.dp else 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (onBack != null) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .semantics { contentDescription = "Back" },
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        action?.invoke()
    }
}

/** Root scaffold helper so both screens get identical insets and snackbars. */
@Composable
fun ScreenScaffold(
    snackbarHostState: SnackbarHostState,
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = topBar,
        bottomBar = bottomBar,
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
