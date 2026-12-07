package com.nazatric.extractxiso.telemetry

import android.app.Application
import android.content.Context
import com.nazatric.extractxiso.core.AppSettings
import kotlinx.coroutines.CoroutineContext
import kotlinx.coroutines.EmptyCoroutineContext

/**
 * Release no-op: `enabled` is false, every facade entry point short-circuits
 * before reaching this class, and R8 strips the whole telemetry surface from
 * the shipped APK (no logs button, no tap hooks, no file writing).
 */
class TelemetryImpl : TelemetryBackend {

    override val enabled: Boolean = false

    override fun init(app: Application) = Unit

    override fun log(channel: TelemetryChannel, message: String) = Unit

    override fun tap(screen: String, component: String, x: Float, y: Float) = Unit

    override fun export(context: Context, settings: AppSettings): ExportResult =
        ExportResult(success = false, fileCount = 0, path = null, error = "disabled in release builds")

    override fun coroutineContext(): CoroutineContext = EmptyCoroutineContext
}
