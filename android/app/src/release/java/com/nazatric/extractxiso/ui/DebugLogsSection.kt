package com.nazatric.extractxiso.ui

import androidx.compose.runtime.Composable
import com.nazatric.extractxiso.core.AppSettings

/**
 * Release no-op: the Settings screen still calls this at the bottom of the
 * list, but there is no row, no string and no exporter code — R8 inlines the
 * empty body away, so the shipped APK has zero debug-logs UI.
 */
@Composable
fun DebugLogsSection(settings: AppSettings) = Unit
