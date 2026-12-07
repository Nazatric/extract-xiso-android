package com.nazatric.extractxiso.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Pending
import androidx.compose.material.icons.rounded.Queue
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.dp
import com.nazatric.extractxiso.core.Compatibility
import com.nazatric.extractxiso.core.CompressionLevel
import com.nazatric.extractxiso.BuildConfig
import com.nazatric.extractxiso.core.MainUiState
import com.nazatric.extractxiso.telemetry.Telemetry
import com.nazatric.extractxiso.core.MainViewModel
import com.nazatric.extractxiso.core.OutputKind
import com.nazatric.extractxiso.core.OverwritePolicy
import com.nazatric.extractxiso.core.QueueItem
import com.nazatric.extractxiso.core.QueueStatus
import com.nazatric.extractxiso.core.DestinationSelection
import com.nazatric.extractxiso.core.SourceKind
import com.nazatric.extractxiso.core.SourceSelection
import com.nazatric.extractxiso.work.ConversionService
import com.nazatric.extractxiso.ui.AppTopBar
import com.nazatric.extractxiso.ui.BottomActionBar
import com.nazatric.extractxiso.ui.FormatIcon
import com.nazatric.extractxiso.ui.PrimaryPill
import com.nazatric.extractxiso.ui.ScreenScaffold
import com.nazatric.extractxiso.ui.SectionHeader
import androidx.compose.material3.TopAppBarDefaults

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MainScreen(
    ui: MainUiState,
    queue: List<QueueItem>,
    running: Boolean,
    viewModel: MainViewModel,
    onOpenSettings: () -> Unit,
    onPickImage: () -> Unit,
    onPickManyImages: () -> Unit,
    onPickFolderSource: () -> Unit,
    onPickManyFolders: () -> Unit,
    onPickDestination: () -> Unit,
    onStartQueue: () -> Unit,
    onCancelQueue: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val listState = rememberLazyListState()
    val waitingCount = queue.count { it.status == QueueStatus.Waiting }
    val current = queue.firstOrNull { it.status == QueueStatus.Running || it.status == QueueStatus.Verifying }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    ScreenScaffold(
        snackbarHostState = snackbarHostState,
        scrollBehavior = scrollBehavior,
        topBar = {
            val gearInteraction = remember { MutableInteractionSource() }
            val gearPressed by gearInteraction.collectIsPressedAsState()
            val gearRotation by animateFloatAsState(
                targetValue = if (gearPressed) 45f else 0f,
                animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                label = "settings-gear",
            )
            AppTopBar(
                title = "extract-xiso",
                subtitle = if (running) "Converting" else "Xbox image toolkit",
                action = {
                    IconButton(
                        onClick = onOpenSettings,
                        interactionSource = gearInteraction,
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "Settings" },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = null,
                            modifier = Modifier.rotate(gearRotation),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = {
            BottomActionBar { _ ->
                val cancelMode = running || current != null
                val pillContainer by animateColorAsState(
                    targetValue = if (cancelMode) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                    label = "pill-container",
                )
                val pillContent by animateColorAsState(
                    targetValue = if (cancelMode) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimary
                    },
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                    label = "pill-content",
                )
                val pillEnter = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
                val pillExit = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
                AnimatedContent(
                    targetState = cancelMode,
                    transitionSpec = {
                        (fadeIn(pillEnter) + scaleIn(pillEnter, initialScale = 0.94f)) togetherWith
                            (fadeOut(pillExit) + scaleOut(pillExit, targetScale = 0.94f))
                    },
                    label = "primary-action",
                ) { isCancel ->
                    PrimaryPill(
                        text = when {
                            isCancel && ui.canStart -> "Add to queue"
                            isCancel -> "Cancel"
                            waitingCount > 0 -> "Start ($waitingCount)"
                            !ui.canStart -> "Choose a source and folder"
                            else -> "Start"
                        },
                        enabled = isCancel || waitingCount > 0 || ui.canStart,
                        onClick = {
                            if (isCancel) {
                                if (ui.canStart) {
                                    if (viewModel.enqueueCurrent()) viewModel.startQueue()
                                } else {
                                    onCancelQueue()
                                }
                            } else if (waitingCount == 0) {
                                if (viewModel.enqueueCurrent()) onStartQueue()
                            } else {
                                onStartQueue()
                            }
                        },
                        containerColor = pillContainer,
                        contentColor = pillContent,
                        leadingIcon = {
                            Icon(
                                imageVector = if (isCancel && !ui.canStart) {
                                    Icons.Rounded.Stop
                                } else {
                                    Icons.Rounded.PlayArrow
                                },
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                    )
                }
            }
        },
    ) { _ ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag("main-list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "sources") {
                SourceCard(
                    ui = ui,
                    onPickImage = onPickImage,
                    onPickManyImages = onPickManyImages,
                    onPickFolderSource = onPickFolderSource,
                    onPickManyFolders = onPickManyFolders,
                    onPickDestination = onPickDestination,
                )
            }

            item(key = "formats") {
                FormatSelector(
                    ui = ui,
                    onTargetPicked = viewModel::onTargetPicked,
                )
            }

            item(key = "advanced") {
                AdvancedOptions(
                    ui = ui,
                    onToggle = viewModel::toggleAdvanced,
                    onCompression = viewModel::onCompressionPicked,
                    onOverwrite = viewModel::setOverwrite,
                    onScrub = viewModel::setScrub,
                    onSkipSystemUpdate = viewModel::setSkipSystemUpdate,
                    onVerify = viewModel::setVerify,
                    onXbox360 = viewModel::setXbox360,
                    onSplit = viewModel::setSplit,
                )
            }

            item(key = "queue-header") {
                QueueHeader(
                    queue = queue,
                    expanded = ui.queueExpanded,
                    onToggle = viewModel::toggleQueue,
                    onRetryAll = viewModel::retryAll,
                    onClearFinished = viewModel::clearFinished,
                )
            }

            // The queue expands inline instead of nesting a second scrollable.
            items(
                items = queue,
                key = { it.id },
            ) { item ->
                AnimatedVisibility(
                    visible = ui.queueExpanded,
                    enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) +
                        expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()),
                    exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
                        shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()),
                ) {
                    QueueRow(
                        item = item,
                        onRemove = { viewModel.removeItem(item.id) },
                        onMoveUp = { viewModel.moveItem(item.id, -1) },
                        onMoveDown = { viewModel.moveItem(item.id, 1) },
                        onRetry = { viewModel.retryItem(item.id) },
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ sources

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SourceCard(
    ui: MainUiState,
    onPickImage: () -> Unit,
    onPickManyImages: () -> Unit,
    onPickFolderSource: () -> Unit,
    onPickManyFolders: () -> Unit,
    onPickDestination: () -> Unit,
) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeader(title = "Source")
            Text(
                text = ui.source?.displayName ?: "No source selected",
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            // Full width tonal actions: at 360 dp with a 1.3x font the labels
            // keep every character, and the row reads as one balanced block
            // instead of two chips stranded against dead space.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = {
                        if (BuildConfig.DEBUG) Telemetry.tap("main", "choose-iso")
                        onPickImage()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shapes = ButtonDefaults.shapes(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Album,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Choose ISO / XISO", maxLines = 1, softWrap = false)
                }
                FilledTonalButton(
                    onClick = {
                        if (BuildConfig.DEBUG) Telemetry.tap("main", "choose-xex-folder")
                        onPickFolderSource()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shapes = ButtonDefaults.shapes(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Choose XEX Folder", maxLines = 1, softWrap = false)
                }
                when (ui.source) {
                    is SourceSelection.Document -> OutlinedButton(
                        onClick = {
                            if (BuildConfig.DEBUG) Telemetry.tap("main", "add-several-images")
                            onPickManyImages()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Icon(Icons.Rounded.LibraryAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Add several", maxLines = 1, softWrap = false)
                    }
                    is SourceSelection.Folder -> OutlinedButton(
                        onClick = {
                            if (BuildConfig.DEBUG) Telemetry.tap("main", "add-several-folders")
                            onPickManyFolders()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Add several folders", maxLines = 1, softWrap = false)
                    }
                    null -> Unit
                }
            }

            SectionHeader(title = "Destination")
            DestinationRow(destination = ui.destination, onPick = onPickDestination)

            if (ui.probing) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        LoadingIndicator(modifier = Modifier.size(28.dp))
                        Text(
                            text = "Reading source",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (ui.probe != null && ui.source != null) {
                val probe = ui.probe
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = "${probe.source.label} · ${probe.fileCount} files · " +
                                MainViewModel.formatBytes(probe.totalBytes),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (probe.hasLauncher) {
                                "Launcher executable found"
                            } else {
                                "No default.xex or default.xbe in this selection"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (probe.hasLauncher) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                        if (ui.hasEstimate && ui.target != null) {
                            Text(
                                text = buildString {
                                    append(ui.target.label)
                                    append(" needs about ")
                                    append(MainViewModel.formatBytes(ui.estimateBytes))
                                    if (ui.split && ui.target.isSplittable) {
                                        append(" in ")
                                        append(ui.estimateParts)
                                        append(if (ui.estimateParts == 1) " part" else " parts")
                                    }
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Destination status and picker, stacked: the status owns a full width row so
 * "Not selected" (or a real folder name) never shares the line with the
 * button and cannot be squeezed into an ellipsis.  Only a user picked path
 * can be long enough to ellipsize, and that is intentional.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DestinationRow(
    destination: DestinationSelection?,
    onPick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.FolderSpecial,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Text(
                text = destination?.displayName ?: "Not selected",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .weight(1f)
                    .testTag("destination-label"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        OutlinedButton(
            onClick = {
                if (BuildConfig.DEBUG) Telemetry.tap("main", "choose-destination")
                onPick()
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Icon(Icons.Rounded.DriveFileMove, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Choose Output Folder", maxLines = 1, softWrap = false)
        }
    }
}

// ----------------------------------------------------------------- formats

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FormatSelector(
    ui: MainUiState,
    onTargetPicked: (OutputKind) -> Unit,
) {
    val sourceKind = ui.probe?.source ?: SourceKind.Unknown
    val available = Compatibility.targetsFor(sourceKind)
    if (available.isEmpty()) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
        ) {
            Text(
                text = "Choose a source to see the formats it can be converted to",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        return
    }

    SectionHeader(title = "Convert to")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FormatGrid(
            targets = available,
            selected = ui.target,
            onSelect = { picked ->
                if (BuildConfig.DEBUG) Telemetry.tap("main", "target-format")
                onTargetPicked(picked)
            },
        )
        val selected = ui.target
        val source = ui.probe?.source ?: SourceKind.Unknown
        Text(
            text = if (selected != null) {
                Compatibility.helperText(source, selected)
            } else {
                "Pick one format"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .testTag("format-helper")
                .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()),
        )
    }
}

/**
 * The targets in a grid of three equal columns (two rows for the six image
 * targets).  Rows are explicit because equal weights need a Row: a flow layout
 * with weighted children wraps after the first chip.
 *
 * Every tile carries its Material Symbol above the label; the label itself
 * never wraps and never scales below the body size, so at 360 dp with a 1.3x
 * font scale each chip still shows "Extract", "ISO / XISO", "GOD", "CCI",
 * "CSO" or "ZAR" on one line.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FormatGrid(
    targets: List<OutputKind>,
    selected: OutputKind?,
    onSelect: (OutputKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("format-grid"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        targets.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { kind ->
                    ToggleButton(
                        checked = selected == kind,
                        onCheckedChange = {
                            if (it) {
                                if (BuildConfig.DEBUG) Telemetry.tap("main", "format:${kind.name}")
                                onSelect(kind)
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .testTag("format-${kind.name}"),
                        shapes = ToggleButtonDefaults.shapesFor(52.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            FormatIcon(kind = kind, selected = selected == kind)
                            Text(
                                text = kind.label,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                // Keep a short last row aligned with the rows above.
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// ---------------------------------------------------------------- advanced

/**
 * A row of toggle choices that never crams more than three labelled buttons
 * into one line: four options (the overwrite policies) fall back to a 2x2
 * grid so "Overwrite" renders whole even at 1.3x font scale.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChoiceGrid(
    options: List<String>,
    selected: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val perRow = if (options.size > 3) 2 else options.size
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.indices.chunked(perRow).forEach { rowIndices ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowIndices.forEach { index ->
                    ToggleButton(
                        checked = selected == index,
                        onCheckedChange = {
                            if (it) {
                                if (BuildConfig.DEBUG) Telemetry.tap("choice-grid", options[index])
                                onSelected(index)
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("choice-$index"),
                        shapes = ToggleButtonDefaults.shapesFor(48.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
                    ) {
                        Text(
                            text = options[index],
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/** Two or three short options in an expressive ButtonGroup with a working overflow. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ShortChoiceGroup(
    options: List<String>,
    selected: Int,
    onSelected: (Int) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    ButtonGroup(
        overflowIndicator = { menuState ->
            IconButton(onClick = { menuState.show() }) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "More options",
                )
            }
        },
    ) {
        options.forEachIndexed { index, label ->
            toggleableItem(
                checked = selected == index,
                label = label,
                onCheckedChange = { checked ->
                    if (checked) {
                        if (BuildConfig.DEBUG) Telemetry.tap("choice-group", label)
                        onSelected(index)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AdvancedOptions(
    ui: MainUiState,
    onToggle: () -> Unit,
    onCompression: (CompressionLevel) -> Unit,
    onOverwrite: (OverwritePolicy) -> Unit,
    onScrub: (Boolean) -> Unit,
    onSkipSystemUpdate: (Boolean) -> Unit,
    onVerify: (Boolean) -> Unit,
    onXbox360: (Boolean) -> Unit,
    onSplit: (Boolean) -> Unit,
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (ui.advancedExpanded) 180f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "advanced-chevron",
    )
    Column {
        TextButton(
            onClick = {
                if (BuildConfig.DEBUG) Telemetry.tap("main", "advanced-toggle")
                onToggle()
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Text(
                text = if (ui.advancedExpanded) "Hide advanced options" else "Advanced options",
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.rotate(chevronRotation),
            )
        }
        AnimatedVisibility(
            visible = ui.advancedExpanded,
            enter = expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) +
                fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
            exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()) +
                fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                shape = MaterialTheme.shapes.extraLarge,
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val compressing = ui.target in setOf(
                        OutputKind.Cci,
                        OutputKind.Cso,
                        OutputKind.Zar,
                    )
                    if (compressing) {
                        OptionRow(
                            title = "Compression",
                            detail = ui.compression.detail,
                        ) {
                            ChoiceGrid(
                                options = CompressionLevel.entries.map { it.label },
                                selected = ui.compression.ordinal,
                                onSelected = { onCompression(CompressionLevel.entries[it]) },
                            )
                        }
                    }

                    OptionRow(title = "If the file exists", detail = ui.overwrite.label) {
                        ChoiceGrid(
                            options = OverwritePolicy.entries.map { it.label.substringBefore(' ') },
                            selected = ui.overwrite.ordinal,
                            onSelected = { onOverwrite(OverwritePolicy.entries[it]) },
                        )
                    }

                    if (ui.target == OutputKind.God) {
                        OptionRow(
                            title = "Platform",
                            detail = if (ui.xbox360) "Xbox 360 (00007000)" else "Original Xbox (00005000)",
                        ) {
                            ShortChoiceGroup(
                                options = listOf("Xbox 360", "Original"),
                                selected = if (ui.xbox360) 0 else 1,
                                onSelected = { onXbox360(it == 0) },
                            )
                        }
                    }

                    SwitchRow(
                        title = "Verify after writing",
                        detail = "Re-open the output and check headers, tables and payload",
                        checked = ui.verify,
                        onCheckedChange = onVerify,
                    )
                    if (ui.source is SourceSelection.Document) {
                        SwitchRow(
                            title = "Scrub unused sectors",
                            detail = "Fill the untouched area of the image instead of leaking data",
                            checked = ui.scrub,
                            onCheckedChange = onScrub,
                        )
                        SwitchRow(
                            title = "Skip system update",
                            detail = "Leave the system update folder out of the extracted tree",
                            checked = ui.skipSystemUpdate,
                            onCheckedChange = onSkipSystemUpdate,
                        )
                    }
                    val target = ui.target
                    if (target != null && target.isSplittable) {
                        val parts = if (ui.split && ui.hasEstimate) ui.estimateParts else 1
                        SwitchRow(
                            title = "Split into parts",
                            detail = when {
                                !ui.split -> "Write one ${target.label} file"
                                ui.hasEstimate && parts > 1 ->
                                    "This source needs $parts part files (${target.extension.uppercase()} split limit)"
                                else -> "Fits in one part; the engine will not split it"
                            },
                            checked = ui.split,
                            onCheckedChange = onSplit,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionRow(
    title: String,
    detail: String,
    control: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = title, style = MaterialTheme.typography.titleSmall)
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        control()
    }
}

@Composable
private fun SwitchRow(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = {
                if (BuildConfig.DEBUG) Telemetry.tap("main", "switch:$title")
                onCheckedChange(it)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            },
            thumbContent = if (checked) {
                {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
            } else {
                null
            },
        )
    }
}

// -------------------------------------------------------------------- queue

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun QueueHeader(
    queue: List<QueueItem>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onRetryAll: () -> Unit,
    onClearFinished: () -> Unit,
) {
    val failed = queue.any { it.canRetry }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "queue-chevron",
    )
    // Tonal container instead of floating text: the queue reads as its own
    // section and has a visible top edge when the list scrolls beneath it.
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("queue-header"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(
                onClick = {
                    if (BuildConfig.DEBUG) Telemetry.tap("main", "queue-toggle")
                    onToggle()
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Queue,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Queue",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = com.nazatric.extractxiso.core.QueueOps.summary(queue),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    // One chevron that rotates: down while collapsed, 180
                    // degrees up while expanded, springing between the two.
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (expanded) "Collapse queue" else "Expand queue",
                    modifier = Modifier.rotate(chevronRotation),
                )
            }
            if (queue.isNotEmpty()) {
                IconButton(onClick = {
                    if (BuildConfig.DEBUG) Telemetry.tap("main", "clear-finished")
                    onClearFinished()
                }) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Clear finished jobs",
                    )
                }
            }
            if (failed) {
                IconButton(onClick = {
                    if (BuildConfig.DEBUG) Telemetry.tap("main", "retry-all")
                    onRetryAll()
                }) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Retry failed jobs",
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
/**
 * Rows for the queue, without a scroll container of its own: the main screen
 * places them inside its single LazyColumn, and the layout tests use it directly
 * with a fixed width.
 */
@Composable
fun QueueList(
    items: List<QueueItem>,
    onRemove: (String) -> Unit,
    onMoveUp: (String) -> Unit,
    onMoveDown: (String) -> Unit,
    onRetry: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            QueueRow(
                item = item,
                onRemove = { onRemove(item.id) },
                onMoveUp = { onMoveUp(item.id) },
                onMoveDown = { onMoveDown(item.id) },
                onRetry = { onRetry(item.id) },
            )
        }
    }
}

@Composable
private fun QueueRow(
    item: QueueItem,
    onRemove: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRetry: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("queue-item"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = MaterialTheme.shapes.large,
        border = if (item.status == QueueStatus.Failed) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.error)
        } else {
            null
        },
    ) {
        Column(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.source.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${item.target.label} · ${item.destination.displayName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusBadge(item.status)
                if (item.canRetry) {
                    IconButton(onClick = {
                        if (BuildConfig.DEBUG) Telemetry.tap("main", "queue-retry")
                        onRetry()
                    }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Retry job")
                    }
                }
                if (!item.isTerminal) {
                    IconButton(onClick = {
                        if (BuildConfig.DEBUG) Telemetry.tap("main", "queue-move-up")
                        onMoveUp()
                    }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Move up")
                    }
                    IconButton(onClick = {
                        if (BuildConfig.DEBUG) Telemetry.tap("main", "queue-move-down")
                        onMoveDown()
                    }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Move down")
                    }
                }
                IconButton(onClick = {
                    if (BuildConfig.DEBUG) Telemetry.tap("main", "queue-remove")
                    onRemove()
                }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = if (item.isTerminal) Icons.Rounded.DeleteOutline else Icons.Rounded.Close,
                        contentDescription = "Remove job",
                    )
                }
            }

            if (item.status == QueueStatus.Running || item.status == QueueStatus.Verifying) {
                QueueProgress(
                    progress = item.progress,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp)
                        .testTag("queue-progress"),
                )
                Row(
                    modifier = Modifier.padding(end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = item.phase.ifBlank { "Working" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (item.bytesPerSecond > 0) {
                        Text(
                            text = ConversionService.formatSpeed(item.bytesPerSecond),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                        )
                    }
                    if (item.secondsRemaining > 0) {
                        Text(
                            text = ConversionService.formatEta(item.secondsRemaining),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (item.message.isNotBlank() &&
                (item.status == QueueStatus.Failed || item.status == QueueStatus.Done)
            ) {
                Text(
                    text = item.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.status == QueueStatus.Failed) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 8.dp, bottom = 4.dp),
                )
            }
        }
    }
}

/**
 * Expressive wavy bar while the system allows animations.  When the user has
 * switched animations off the wave would be the only motion left on screen, so
 * the bar falls back to the determinate linear indicator.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun QueueProgress(progress: Float, modifier: Modifier = Modifier) {
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "queue-progress",
    )
    val reduceMotion = LocalContext.current.let {
        android.provider.Settings.Global.getFloat(
            it.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
    if (reduceMotion) {
        LinearProgressIndicator(progress = { animated }, modifier = modifier)
    } else {
        LinearWavyProgressIndicator(progress = { animated }, modifier = modifier)
    }
}

@Composable
private fun StatusBadge(status: QueueStatus) {
    val (container, content) = when (status) {
        QueueStatus.Waiting -> MaterialTheme.colorScheme.surfaceContainerHighest to
            MaterialTheme.colorScheme.onSurfaceVariant
        QueueStatus.Running, QueueStatus.Verifying -> MaterialTheme.colorScheme.primaryContainer to
            MaterialTheme.colorScheme.onPrimaryContainer
        QueueStatus.Done -> MaterialTheme.colorScheme.secondaryContainer to
            MaterialTheme.colorScheme.onSecondaryContainer
        QueueStatus.Failed -> MaterialTheme.colorScheme.errorContainer to
            MaterialTheme.colorScheme.onErrorContainer
        QueueStatus.Cancelled, QueueStatus.Interrupted, QueueStatus.Skipped ->
            MaterialTheme.colorScheme.surfaceContainerHigh to
                MaterialTheme.colorScheme.onSurfaceVariant
    }
    val icon = when (status) {
        QueueStatus.Waiting -> Icons.Rounded.Pending
        QueueStatus.Running, QueueStatus.Verifying -> Icons.Rounded.Refresh
        QueueStatus.Done -> Icons.Rounded.CheckCircle
        QueueStatus.Failed -> Icons.Rounded.Error
        QueueStatus.Cancelled, QueueStatus.Interrupted, QueueStatus.Skipped -> Icons.Rounded.Close
    }
    Surface(color = container, shape = RoundedCornerShape(8.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = status.label,
                style = MaterialTheme.typography.labelSmall,
                color = content,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
