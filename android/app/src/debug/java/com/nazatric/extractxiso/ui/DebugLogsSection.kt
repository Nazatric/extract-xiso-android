package com.nazatric.extractxiso.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nazatric.extractxiso.core.AppSettings
import com.nazatric.extractxiso.telemetry.ExportResult
import com.nazatric.extractxiso.telemetry.Telemetry
import com.nazatric.extractxiso.ui.screens.SettingsSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Debug-only Settings entry point (bottom of the screen): flushes every
 * rolling buffer plus logcat and the crash trail into `Download/logs.xiso/`
 * through MediaStore on Android 10+, and into the app's own external
 * Download folder on Android 8.0/9 — neither asks for a storage permission.
 */
@Composable
fun DebugLogsSection(settings: AppSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf(false) }

    SettingsSection(title = "Debug") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(enabled = !exporting) {
                    if (exporting) return@clickable
                    exporting = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                Telemetry.export(context.applicationContext, settings)
                            }.getOrElse { t ->
                                ExportResult(
                                    success = false,
                                    fileCount = 0,
                                    path = null,
                                    error = t.message ?: t.javaClass.simpleName,
                                )
                            }
                        }
                        exporting = false
                        val message = if (result.success) {
                            "Saved ${result.fileCount} files to ${result.path}"
                        } else {
                            "Export failed: ${result.error}"
                        }
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.BugReport,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("Export Debug Logs", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = "Save every log file for sharing",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (exporting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
            }
        }
    }
}
