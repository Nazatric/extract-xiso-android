package com.nazatric.extractxiso.ui.screens

import android.content.Intent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.nazatric.extractxiso.BuildConfig
import com.nazatric.extractxiso.core.AppSettings
import com.nazatric.extractxiso.telemetry.Telemetry
import com.nazatric.extractxiso.core.CompressionLevel
import com.nazatric.extractxiso.core.NativeEngine
import com.nazatric.extractxiso.core.OutputKind
import com.nazatric.extractxiso.core.OverwritePolicy
import com.nazatric.extractxiso.core.SettingsViewModel
import com.nazatric.extractxiso.core.ThemeMode
import com.nazatric.extractxiso.ui.AppTopBar
import com.nazatric.extractxiso.ui.DebugLogsSection
import com.nazatric.extractxiso.ui.FormatIcon
import com.nazatric.extractxiso.ui.ScreenScaffold
import com.nazatric.extractxiso.ui.SectionHeader

private const val GITHUB_URL = "https://github.com/Nazatric/extract-xiso-android"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onPickOutputFolder: () -> Unit,
    onClearOutputFolder: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    var licensesOpen by remember { mutableStateOf(false) }
    val systemDark = isSystemInDarkTheme()
    val darkActive = when (settings.themeMode) {
        ThemeMode.System -> systemDark
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    // Predictive back closes the sheet first; only then does it leave
    // Settings (the route level handler in App.kt).
    BackHandler(enabled = licensesOpen) { licensesOpen = false }

    ScreenScaffold(
        snackbarHostState = snackbarHostState,
        scrollBehavior = scrollBehavior,
        topBar = {
            AppTopBar(
                title = "Settings",
                subtitle = "Appearance, conversion, about",
                onBack = onBack,
                scrollBehavior = scrollBehavior,
            )
        },
        // No bottom "Done" pill: the top bar back arrow and the system back
        // gesture are the navigation, per Material guidance.
    ) { _ ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("settings-list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "appearance") {
                SettingsSection(title = "Appearance") {
                    ThemeRow(selected = settings.themeMode, onSelect = viewModel::setTheme)
                    SwitchRow(
                        title = "Dynamic color",
                        detail = "Use the wallpaper palette on Android 12 and newer",
                        checked = settings.dynamicColor,
                        onCheckedChange = viewModel::setDynamicColor,
                    )
                    SwitchRow(
                        title = "OLED Black",
                        detail = if (darkActive) {
                            "Use true #000000 background in dark mode"
                        } else {
                            "Available while dark mode is active"
                        },
                        checked = settings.oledBlack,
                        enabled = darkActive,
                        onCheckedChange = viewModel::setOledBlack,
                    )
                }
            }

            item(key = "conversion") {
                SettingsSection(title = "Conversion") {
                    DefaultFormatGrid(
                        selected = settings.defaultFormat,
                        onSelect = viewModel::setDefaultFormat,
                    )
                    CompressionRow(selected = settings.compression, onSelect = viewModel::setCompression)
                    OverwriteRow(selected = settings.overwrite, onSelect = viewModel::setOverwrite)
                    SwitchRow(
                        title = "Verify every output",
                        detail = "Re-open each result and check its headers and payload",
                        checked = settings.verifyAfterWrite,
                        onCheckedChange = viewModel::setVerify,
                    )
                    SwitchRow(
                        title = "Scrub unused sectors",
                        detail = "Overwrite the untouched tail of new images",
                        checked = settings.scrubUnusedSpace,
                        onCheckedChange = viewModel::setScrub,
                    )
                    SwitchRow(
                        title = "Skip system update files",
                        detail = "Leave the system update folder out when extracting",
                        checked = settings.skipSystemUpdate,
                        onCheckedChange = viewModel::setSkipSystemUpdate,
                    )
                    SwitchRow(
                        title = "Keep the screen on",
                        detail = "Only while the app is in the foreground",
                        checked = settings.keepScreenOn,
                        onCheckedChange = viewModel::setKeepScreenOn,
                    )
                    OutputFolderRow(
                        name = settings.defaultOutputName.ifBlank { "Ask every time" },
                        isSet = settings.defaultOutputUri.isNotBlank(),
                        onPick = onPickOutputFolder,
                        onClear = onClearOutputFolder,
                    )
                }
            }

            item(key = "about") {
                SettingsSection(title = "About") {
                    InfoRow(label = "Version", value = settings.versionLabel())
                    InfoRow(label = "Engine", value = settings.engineLabel())
                    Text(
                        text = "A clean-room Android port of extract-xiso by the original authors, " +
                            "with the XDVDFS, STFS, CCI, CSO and ZArchive containers implemented " +
                            "from their published layouts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val context = LocalContext.current
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = {
                                if (BuildConfig.DEBUG) Telemetry.tap("settings", "licenses-open")
                                licensesOpen = true
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("Licenses", maxLines = 1, softWrap = false)
                        }
                        TextButton(
                            onClick = {
                                val intent = Intent(Intent.ACTION_VIEW, GITHUB_URL.toUri())
                                runCatching { context.startActivity(intent) }
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("GitHub", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            item(key = "debug-logs") {
                // Very bottom of Settings, below the About card.  Debug
                // builds render the exporter row; the release source set
                // ships an empty composable, so the row (and its strings)
                // never exist in the release APK.
                DebugLogsSection(settings = settings)
            }
        }
    }

    if (licensesOpen) {
        LicensesSheet(onDismiss = {
            if (BuildConfig.DEBUG) Telemetry.tap("settings", "licenses-dismiss")
            licensesOpen = false
        })
    }
}

private data class License(
    val name: String,
    val holder: String,
    val text: String,
)

private val bundledLicenses = listOf(
    License(
        name = "extract-xiso",
        holder = "Copyright (c) extract-xiso contributors",
        text = "Modified BSD licence. Redistribution and use in source and binary forms, with or " +
            "without modification, are permitted provided that the copyright notice, this list of " +
            "conditions and the disclaimer are retained. The name of the author may not be used to " +
            "endorse derived products without written permission.",
    ),
    License(
        name = "LZ4",
        holder = "Copyright (c) Yann Collet",
        text = "BSD 2-Clause licence. Redistribution and use in source and binary forms, with or " +
            "without modification, are permitted provided the copyright notice and this list of " +
            "conditions are retained.",
    ),
    License(
        name = "Zstandard",
        holder = "Copyright (c) Meta Platforms, Inc. and affiliates",
        text = "BSD 3-Clause licence. Redistribution and use in source and binary forms, with or " +
            "without modification, are permitted provided the copyright notice, the list of " +
            "conditions and the disclaimer are retained.",
    ),
    License(
        name = "ZArchive",
        holder = "Copyright (c) Exzap",
        text = "MIT licence. Permission is hereby granted, free of charge, to any person obtaining a " +
            "copy of this software and associated documentation files, to deal in the software " +
            "without restriction, subject to retaining the copyright and permission notice.",
    ),
    License(
        name = "AndroidX and Jetpack Compose",
        holder = "Copyright (c) The Android Open Source Project",
        text = "Apache License 2.0. Licensed under the Apache License, Version 2.0; you may not use " +
            "these files except in compliance with the License.",
    ),
    License(
        name = "XGDTool",
        holder = "Ashnar2602",
        text = "Format reference. The GOD and STFS container layouts were cross-checked against " +
            "github.com/Ashnar2602/XGDTool while implementing them; it was used as a behavioural " +
            "reference only and no XGDTool code is included in this app.",
    ),
)

/** Open source credits in a Material 3 modal bottom sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LicensesSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Licenses", style = MaterialTheme.typography.headlineSmall)
            bundledLicenses.forEach { license ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(license.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        license.holder,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        license.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SettingsSection(title: String, content: @Composable () -> Unit) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SectionHeader(title = title)
            content()
        }
    }
}

@Composable
private fun ThemeRow(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Theme", style = MaterialTheme.typography.titleSmall)
        // Evenly weighted toggle row: every option stays visible on 360dp
        // screens with 1.3x font, with no ButtonGroup overflow menu.
        ChoiceGrid(
            options = ThemeMode.entries.map { it.label },
            selected = selected.ordinal,
            onSelected = { onSelect(ThemeMode.entries[it]) },
        )
    }
}

/**
 * All six output targets in a 3x2 grid so no label wraps or truncates: the
 * tiles carry the same Material Symbols as the main screen's format picker.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DefaultFormatGrid(
    selected: OutputKind,
    onSelect: (OutputKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("default-format-grid"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Default format", style = MaterialTheme.typography.titleSmall)
        OutputKind.entries.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { kind ->
                    ToggleButton(
                        checked = selected == kind,
                        onCheckedChange = {
                            if (it) {
                                if (BuildConfig.DEBUG) Telemetry.tap("settings", "default-format:${kind.name}")
                                onSelect(kind)
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("default-format-${kind.name}"),
                        shapes = ToggleButtonDefaults.shapesFor(48.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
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
            }
        }
    }
}

@Composable
private fun CompressionRow(selected: CompressionLevel, onSelect: (CompressionLevel) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Compression level", style = MaterialTheme.typography.titleSmall)
        // Fast | Balanced | Max side by side: three evenly weighted toggles
        // instead of a ButtonGroup that collapses the third option into a
        // "..." overflow menu at 1.3x font scale.
        ChoiceGrid(
            options = CompressionLevel.entries.map { it.label },
            selected = selected.ordinal,
            onSelected = { onSelect(CompressionLevel.entries[it]) },
        )
        Text(
            text = selected.detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun OverwriteRow(selected: OverwritePolicy, onSelect: (OverwritePolicy) -> Unit) {
    // Four options do not fit a ButtonGroup (which is meant for two or three),
    // so this is a 2x2 grid of toggle buttons that keeps every label on a line.
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("When the output exists", style = MaterialTheme.typography.titleSmall)
        ChoiceGrid(
            options = OverwritePolicy.entries.map { it.label.substringBefore(' ').substringBefore(" every") },
            selected = selected.ordinal,
            onSelected = { onSelect(OverwritePolicy.entries[it]) },
        )
        Text(
            text = selected.label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The remembered default output folder: tappable anywhere on the row, with a
 * trailing chevron to open the picker and a Clear action once one is set.
 */
@Composable
private fun OutputFolderRow(
    name: String,
    isSet: Boolean,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable {
                    if (BuildConfig.DEBUG) Telemetry.tap("settings", "output-folder-pick")
                    onPick()
                }
                .testTag("output-folder-row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.FolderSpecial,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text("Output folder", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("output-folder-name"),
                )
            }
            if (isSet) {
                TextButton(
                    onClick = {
                        if (BuildConfig.DEBUG) Telemetry.tap("settings", "output-folder-clear")
                        onClear()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Clear", maxLines = 1, softWrap = false)
                }
            }
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    val haptic = LocalHapticFeedback.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(enabled = enabled) {
                    if (BuildConfig.DEBUG) Telemetry.tap("settings", "switch:$title")
                    onCheckedChange(!checked)
                },
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = {
                if (BuildConfig.DEBUG) Telemetry.tap("settings", "switch:$title")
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

@Composable
private fun InfoRow(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(84.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun AppSettings.versionLabel(): String = "extract-xiso ${com.nazatric.extractxiso.BuildConfig.VERSION_NAME}"

private fun AppSettings.engineLabel(): String {
    val info = runCatching { NativeEngine.buildInfo() }.getOrDefault("")
    return if (info.isBlank()) "native engine" else info
}
