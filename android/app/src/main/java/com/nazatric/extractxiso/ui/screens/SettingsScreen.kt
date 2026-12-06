package com.nazatric.extractxiso.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.nazatric.extractxiso.core.AppSettings
import com.nazatric.extractxiso.core.CompressionLevel
import com.nazatric.extractxiso.core.NativeEngine
import com.nazatric.extractxiso.core.OutputKind
import com.nazatric.extractxiso.core.OverwritePolicy
import com.nazatric.extractxiso.core.SettingsViewModel
import com.nazatric.extractxiso.core.ThemeMode
import com.nazatric.extractxiso.ui.BottomActionBar
import com.nazatric.extractxiso.ui.PrimaryPill
import com.nazatric.extractxiso.ui.ScreenScaffold
import com.nazatric.extractxiso.ui.SectionHeader
import com.nazatric.extractxiso.ui.SimpleTopBar

private const val GITHUB_URL = "https://github.com/Nazatric/extract-xiso-android"

@Composable
fun SettingsScreen(
    settings: AppSettings,
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    var licensesOpen by remember { mutableStateOf(false) }

    ScreenScaffold(
        snackbarHostState = snackbarHostState,
        topBar = { SimpleTopBar(title = "Settings", subtitle = "Appearance, conversion, about", onBack = onBack) },
        bottomBar = {
            BottomActionBar {
                PrimaryPill(text = "Done", onClick = onBack)
            }
        },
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
                }
            }

            item(key = "conversion") {
                SettingsSection(title = "Conversion") {
                    DefaultFormatRow(selected = settings.defaultFormat, onSelect = viewModel::setDefaultFormat)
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Output folder",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = settings.defaultOutputName.ifBlank { "Asked per conversion" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = { licensesOpen = !licensesOpen },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("Licences")
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = if (licensesOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                            )
                        }
                        val context = LocalContext.current
                        TextButton(
                            onClick = {
                                val intent = android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    GITHUB_URL.toUri(),
                                )
                                runCatching { ContextCompat.startActivity(context, intent, null) }
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("GitHub")
                        }
                    }
                    if (licensesOpen) {
                        LicensesList()
                    }
                }
            }
        }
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
)

@Composable
private fun LicensesList() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ThemeRow(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Theme", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ThemeMode.entries.forEach { mode ->
                ToggleButton(
                    checked = selected == mode,
                    onCheckedChange = { if (it) onSelect(mode) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shapes = ToggleButtonDefaults.shapesFor(52.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                ) {
                    Text(mode.label, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DefaultFormatRow(selected: OutputKind, onSelect: (OutputKind) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Default format", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(OutputKind.Iso, OutputKind.Cci, OutputKind.Zar).forEach { kind ->
                ToggleButton(
                    checked = selected == kind,
                    onCheckedChange = { if (it) onSelect(kind) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                ) {
                    Text(kind.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CompressionRow(selected: CompressionLevel, onSelect: (CompressionLevel) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Compression level", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompressionLevel.entries.forEach { level ->
                ToggleButton(
                    checked = selected == level,
                    onCheckedChange = { if (it) onSelect(level) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                ) {
                    Text(level.label, maxLines = 1, softWrap = false)
                }
            }
        }
        Text(
            text = selected.detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OverwriteRow(selected: OverwritePolicy, onSelect: (OverwritePolicy) -> Unit) {
    // Four options do not fit a ButtonGroup (which is meant for two or three),
    // so this is a 2x2 grid of toggle buttons that keeps every label on a line.
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("When the output exists", style = MaterialTheme.typography.titleSmall)
        OverwritePolicy.entries.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { policy ->
                    ToggleButton(
                        checked = selected == policy,
                        onCheckedChange = { if (it) onSelect(policy) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                    ) {
                        Text(
                            text = policy.label.substringBefore(' ').substringBefore(" every"),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Text(
            text = selected.label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable { onCheckedChange(!checked) },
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
        Switch(checked = checked, onCheckedChange = onCheckedChange)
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
