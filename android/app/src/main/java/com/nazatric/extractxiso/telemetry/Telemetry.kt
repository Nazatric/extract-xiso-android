package com.nazatric.extractxiso.telemetry

import android.app.Application
import android.content.Context
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import com.nazatric.extractxiso.BuildConfig
import com.nazatric.extractxiso.core.AppSettings
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** The three rolling files (plus device info and logcat at export time). */
enum class TelemetryChannel(val fileName: String) {
    UI("02_ui_events_and_interactions.log"),
    ENGINE("03_engine_and_native.log"),
    CRASH("04_crashes_and_anr.log"),
}

/** Outcome of an export into the public Downloads folder. */
data class ExportResult(
    val success: Boolean,
    val fileCount: Int,
    val path: String?,
    val error: String?,
)

/**
 * The variant-specific pipeline.  `src/debug` carries the full recorder and
 * exporter; `src/release` ships a no-op whose [enabled] is false, so every
 * guarded call site folds away and the release APK keeps zero telemetry code.
 */
interface TelemetryBackend {
    val enabled: Boolean

    /** Installs crash capture and starts a new rolling session. */
    fun init(app: Application)

    fun log(channel: TelemetryChannel, message: String)

    fun tap(screen: String, component: String, x: Float, y: Float)

    /** Writes the five report files to the public Downloads folder. */
    fun export(context: Context, settings: AppSettings): ExportResult

    /** Extra context for application scopes (empty in release). */
    fun coroutineContext(): CoroutineContext
}

/**
 * Debug-only telemetry facade.  Every entry point short-circuits on
 * [enabled] (false in the release backend), and the heavy implementation
 * lives in the debug source set only.
 */
object Telemetry {

    private val backend: TelemetryBackend = TelemetryImpl()

    val enabled: Boolean get() = backend.enabled

    fun init(app: Application) {
        if (enabled) backend.init(app)
    }

    fun log(channel: TelemetryChannel, message: String) {
        if (enabled) backend.log(channel, message)
    }

    fun tap(screen: String, component: String, x: Float = -1f, y: Float = -1f) {
        if (enabled) backend.tap(screen, component, x, y)
    }

    fun nav(route: String) = log(TelemetryChannel.UI, "nav -> $route")

    fun lifecycle(event: String, detail: String = "") {
        log(TelemetryChannel.UI, "lifecycle $event${if (detail.isEmpty()) "" else " · $detail"}")
    }

    fun saf(kind: String, detail: String) = log(TelemetryChannel.UI, "saf $kind · $detail")

    fun state(detail: String) = log(TelemetryChannel.UI, "state $detail")

    fun queue(detail: String) = log(TelemetryChannel.UI, "queue $detail")

    fun engine(detail: String) = log(TelemetryChannel.ENGINE, detail)

    fun export(context: Context, settings: AppSettings): ExportResult =
        if (enabled) backend.export(context, settings) else ExportResult(false, 0, null, "disabled")

    fun coroutineContext(): CoroutineContext = backend.coroutineContext()
}

/**
 * Root tap observer: records every touch-down with its coordinates so no
 * interaction is missed, even on controls without an explicit hook.  Debug
 * builds only — release folds this to the untouched modifier.
 */
fun Modifier.telemetryTaps(screen: String): Modifier {
    if (!BuildConfig.DEBUG) return this
    return this.pointerInput(screen) {
        // awaitPointerEvent is a member of the restricted pointer scope, so
        // this runs without fighting the restricted-suspending-function rules.
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                val down = event.changes.firstOrNull { it.pressed } ?: continue
                Telemetry.tap(screen, "root", down.position.x, down.position.y)
                // Drain the rest of the gesture so one touch logs once.
                var pressed = true
                while (pressed) {
                    pressed = awaitPointerEvent().changes.any { it.pressed }
                }
            }
        }
    }
}
