package com.nazatric.extractxiso.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nazatric.extractxiso.core.Compatibility
import com.nazatric.extractxiso.core.CompressionLevel
import com.nazatric.extractxiso.core.MainUiState
import com.nazatric.extractxiso.core.MainViewModel
import com.nazatric.extractxiso.core.OutputKind
import com.nazatric.extractxiso.core.OverwritePolicy
import com.nazatric.extractxiso.core.QueueItem
import com.nazatric.extractxiso.core.QueueStatus
import com.nazatric.extractxiso.core.SourceKind
import com.nazatric.extractxiso.core.SourceSelection
import com.nazatric.extractxiso.work.ConversionService
import com.nazatric.extractxiso.ui.BottomActionBar
import com.nazatric.extractxiso.ui.PrimaryPill
import com.nazatric.extractxiso.ui.ScreenScaffold
import com.nazatric.extractxiso.ui.SectionHeader
import com.nazatric.extractxiso.ui.SimpleTopBar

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
    onPickDestination: () -> Unit,
    onStartQueue: () -> Unit,
    onCancelQueue: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val listState = rememberLazyListState()
    val waitingCount = queue.count { it.status == QueueStatus.Waiting }
    val current = queue.firstOrNull { it.status == QueueStatus.Running || it.status == QueueStatus.Verifying }

    ScreenScaffold(
        snackbarHostState = snackbarHostState,
        topBar = {
            SimpleTopBar(
                title = "extract-xiso",
                subtitle = if (running) "Converting" else "Xbox image toolkit",
                action = {
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "Settings" },
                    ) {
                        Icon(Icons.Rounded.Settings, contentDescription = null)
                    }
                },
            )
        },
        bottomBar = {
            BottomActionBar {
                if (running || (current != null)) {
                    PrimaryPill(
                        text = if (ui.canStart) "Add to queue" else "Cancel",
                        onClick = if (ui.canStart) {
                            { if (viewModel.enqueueCurrent()) viewModel.startQueue() }
                        } else {
                            onCancelQueue
                        },
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    )
                } else {
                    PrimaryPill(
                        text = when {
                            waitingCount > 0 -> "Start ($waitingCount)"
                            !ui.canStart -> "Choose a source and folder"
                            else -> "Start"
                        },
                        enabled = if (waitingCount > 0) true else ui.canStart,
                        onClick = {
                            if (waitingCount == 0) {
                                if (viewModel.enqueueCurrent()) onStartQueue()
                            } else {
                                onStartQueue()
                            }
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

@Composable
private fun SourceCard(
    ui: MainUiState,
    onPickImage: () -> Unit,
    onPickManyImages: () -> Unit,
    onPickFolderSource: () -> Unit,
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
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onPickImage,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Choose ISO / XISO", maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = onPickFolderSource,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Choose XEX Folder", maxLines = 1, softWrap = false)
                }
                if (ui.source != null) {
                    OutlinedButton(
                        onClick = onPickManyImages,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Icon(Icons.Rounded.LibraryAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Add several", maxLines = 1, softWrap = false)
                    }
                }
            }

            SectionHeader(title = "Destination")
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = ui.destination?.displayName ?: "Not selected",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                OutlinedButton(
                    onClick = onPickDestination,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text("Choose Output Folder", maxLines = 1, softWrap = false)
                }
            }

            if (ui.probe != null && ui.source != null) {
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
            onSelect = onTargetPicked,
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
            modifier = Modifier.testTag("format-helper"),
        )
    }
}

/**
 * The targets in a grid of three equal columns (two rows for the six image
 * targets).  Rows are explicit because equal weights need a Row: a flow layout
 * with weighted children wraps after the first chip.
 *
 * Labels never wrap and never scale below the body size, so at 360 dp with a
 * 1.3x font scale each chip still shows "Extract", "XISO", "GOD", "CCI", "CSO"
 * or "ZAR" on one line.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FormatGrid(
    targets: List<OutputKind>,
    selected: OutputKind?,
    onSelect: (OutputKind) -> Unit,
    modifier: Modifier = Modifier,
) {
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
                        onCheckedChange = { if (it) onSelect(kind) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .testTag("format-${kind.name}"),
                        shapes = ToggleButtonDefaults.shapesFor(52.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 14.dp),
                    ) {
                        Text(
                            text = kind.label,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                // Keep a short last row aligned with the rows above.
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// ---------------------------------------------------------------- advanced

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
    Column {
        TextButton(
            onClick = onToggle,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Text(
                text = if (ui.advancedExpanded) "Hide advanced options" else "Advanced options",
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = if (ui.advancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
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
                            SegmentedChoice(
                                options = CompressionLevel.entries.map { it.label },
                                selected = ui.compression.ordinal,
                                onSelected = { onCompression(CompressionLevel.entries[it]) },
                            )
                        }
                    }

                    OptionRow(title = "If the file exists", detail = ui.overwrite.label) {
                        SegmentedChoice(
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
                            SegmentedChoice(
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SegmentedChoice(
    options: List<String>,
    selected: Int,
    onSelected: (Int) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEachIndexed { index, label ->
            ToggleButton(
                checked = selected == index,
                onCheckedChange = { if (it) onSelected(index) },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
            ) {
                Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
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
        androidx.compose.material3.Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

// -------------------------------------------------------------------- queue

@Composable
private fun QueueHeader(
    queue: List<QueueItem>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onRetryAll: () -> Unit,
    onClearFinished: () -> Unit,
) {
    val failed = queue.any { it.canRetry }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(
                onClick = onToggle,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
            ) {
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
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (expanded) "Collapse queue" else "Expand queue",
                )
            }
            if (queue.isNotEmpty()) {
                TextButton(
                    onClick = onClearFinished,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Clear", maxLines = 1, softWrap = false)
                }
            }
            if (failed) {
                TextButton(
                    onClick = onRetryAll,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Retry", maxLines = 1, softWrap = false)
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
                    IconButton(onClick = onRetry, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Retry job")
                    }
                }
                if (!item.isTerminal) {
                    IconButton(onClick = onMoveUp, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Move up")
                    }
                    IconButton(onClick = onMoveDown, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Move down")
                    }
                }
                IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = if (item.isTerminal) Icons.Rounded.Delete else Icons.Rounded.Close,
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
    Surface(color = container, shape = RoundedCornerShape(8.dp)) {
        Text(
            text = status.label,
            style = MaterialTheme.typography.labelSmall,
            color = content,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}
