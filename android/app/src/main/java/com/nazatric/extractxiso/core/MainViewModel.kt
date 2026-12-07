package com.nazatric.extractxiso.core

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import com.nazatric.extractxiso.BuildConfig
import com.nazatric.extractxiso.telemetry.Telemetry
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Transient UI state of the main screen (survives configuration changes). */
data class MainUiState(
    val source: SourceSelection? = null,
    val probe: ProbeResult? = null,
    /** Bytes the selected target will write, straight from the engine. */
    val estimateBytes: Long = -1L,
    /** Part files that estimate implies for the split writers. */
    val estimateParts: Int = 1,
    val target: OutputKind? = null,
    val destination: DestinationSelection? = null,
    val compression: CompressionLevel = CompressionLevel.Balanced,
    val overwrite: OverwritePolicy = OverwritePolicy.Ask,
    val scrub: Boolean = true,
    val skipSystemUpdate: Boolean = false,
    val verify: Boolean = true,
    val xbox360: Boolean = true,
    val split: Boolean = false,
    val advancedExpanded: Boolean = false,
    // Collapsed by default: a fresh launch shows the chevron pointing DOWN
    // (matching Advanced options) instead of UP over an empty list.
    val queueExpanded: Boolean = false,
    /** True while the engine reads a freshly picked source. */
    val probing: Boolean = false,
    val message: String? = null,
) {
    val canStart: Boolean
        get() = source != null && destination != null && target != null

    /** True once the engine has a size for the current source and target. */
    val hasEstimate: Boolean get() = estimateBytes > 0
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = SettingsRepository(application)

    private val _ui = MutableStateFlow(MainUiState())
    val ui: StateFlow<MainUiState> = _ui.asStateFlow()

    val queue: StateFlow<List<QueueItem>> = JobController.queue
    val running: StateFlow<Boolean> = JobController.running
    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    init {
        JobController.initialise(application)
        viewModelScope.launch {
            settingsRepository.settings.collect { stored ->
                _ui.value = _ui.value.copy(
                    compression = if (_ui.value.source == null) stored.compression else _ui.value.compression,
                    overwrite = stored.overwrite,
                    scrub = stored.scrubUnusedSpace,
                    skipSystemUpdate = stored.skipSystemUpdate,
                    verify = stored.verifyAfterWrite,
                    xbox360 = _ui.value.xbox360,
                    destination = _ui.value.destination ?: stored.defaultOutputUri.takeIf { it.isNotEmpty() }
                        ?.let { DestinationSelection(it, stored.defaultOutputName) },
                    target = _ui.value.target ?: stored.defaultFormat,
                )
            }
        }
    }

    // ------------------------------------------------------------- selection

    fun onSourcePicked(selection: SourceSelection) {
        viewModelScope.launch {
            _ui.value = _ui.value.copy(probing = true, message = null)
            try {
                if (selection is SourceSelection.Folder) {
                    inspectFolder(selection)
                } else {
                    inspectDocument(selection)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                // Never crash on a hostile/unreadable selection: log the full
                // detail and surface a friendly inline error instead.
                Log.e(TAG, "source inspection failed for ${selection.uri}", t)
                _ui.value = _ui.value.copy(
                    probing = false,
                    message = "Could not read that selection — check the folder permission and try again",
                )
            }
        }
    }

    /**
     * Folder sources: ONE shallow DocumentsContract query classifies the root
     * (default.xex/xbe or GOD data parts, case-insensitive) so the engine's
     * four full tree walks never happen on the main thread.  The recursive
     * file count/size runs in the background while the UI stays responsive.
     */
    private suspend fun inspectFolder(selection: SourceSelection.Folder) {
        val probeStart = SystemClock.elapsedRealtime()
        val app = getApplication<Application>()
        val root = withContext(Dispatchers.IO) {
            val children = SourceInspector.rootChildren(app, selection.uri)
            if (children == null) null else SourceInspector.classifyRoot(children)
        }
        when (root) {
            is RootClass.FolderRoot, is RootClass.GodRoot -> {
                val kind = if (root is RootClass.GodRoot) SourceKind.God else SourceKind.Folder
                // Minimal header probe: first bytes only, never the payload.
                if (root is RootClass.FolderRoot) {
                    withContext(Dispatchers.IO) {
                        val head = SourceInspector.readLauncherHeader(app, selection.uri, root.launcher)
                        val valid = SourceInspector.headerLooksValid(root.launcher.name, head)
                        Log.i(
                            TAG,
                            "shallow probe: launcher='${root.launcher.name}' headerValid=$valid " +
                                "size=${root.launcher.size}B tree=${selection.uri}",
                        )
                        if (BuildConfig.DEBUG) {
                            Telemetry.saf(
                                "probe",
                                "shallow root=$root launcher='${root.launcher.name}' headerValid=$valid " +
                                    "size=${root.launcher.size}B " +
                                    "headerHex=${head?.joinToString("") { b -> "%02x".format(b) }} " +
                                    "durationMs=${SystemClock.elapsedRealtime() - probeStart}",
                            )
                        }
                    }
                } else if (BuildConfig.DEBUG) {
                    Telemetry.saf(
                        "probe",
                        "shallow root=$root durationMs=${SystemClock.elapsedRealtime() - probeStart}",
                    )
                }
                val target = selectTarget(kind)
                _ui.value = _ui.value.copy(
                    source = selection,
                    probe = ProbeResult(kind, fileCount = 0, totalBytes = 0, hasLauncher = root is RootClass.FolderRoot),
                    target = target,
                    probing = true,
                    message = "Inspecting ${selection.displayName}…",
                )
                // Full recursive stats + size estimate, off the main thread.
                viewModelScope.launch {
                    val stats = withContext(Dispatchers.IO) {
                        SourceInspector.fullStats(app, selection.uri)
                    }
                    if (_ui.value.source?.uri != selection.uri) return@launch
                    if (stats != null) {
                        val detail = buildString {
                            append("$kind · ${stats.fileCount} files · ${formatBytes(stats.totalBytes)}")
                            if (stats.unreadableDirs > 0) {
                                append(" · ${stats.unreadableDirs} unreadable folder(s) skipped")
                            }
                        }
                        _ui.value = _ui.value.copy(
                            probe = ProbeResult(
                                source = kind,
                                fileCount = stats.fileCount,
                                totalBytes = stats.totalBytes,
                                hasLauncher = stats.hasLauncher || root is RootClass.FolderRoot,
                            ),
                            probing = false,
                            message = detail,
                        )
                        Log.i(TAG, "full stats: $detail")
                        if (BuildConfig.DEBUG) {
                            Telemetry.saf(
                                "probe",
                                "fullStats files=${stats.fileCount} bytes=${stats.totalBytes} " +
                                    "unreadableDirs=${stats.unreadableDirs}",
                            )
                        }
                    } else {
                        _ui.value = _ui.value.copy(
                            probing = false,
                            message = "$kind · file count unavailable",
                        )
                        Log.w(TAG, "full stats unavailable for ${selection.uri}")
                    }
                    refreshEstimate()
                }
            }
            RootClass.UnknownRoot -> {
                // Nothing at the root: fall back to the engine's full walk
                // (still on Dispatchers.IO, so the UI never blocks).
                inspectDocument(selection)
            }
            null -> {
                _ui.value = _ui.value.copy(
                    probing = false,
                    message = "Could not list that folder — check the folder permission and try again",
                )
                Log.w(TAG, "root listing unavailable for ${selection.uri}")
            }
        }
    }

    /** Document sources (and the full-walk fallback): engine probe on IO. */
    private suspend fun inspectDocument(selection: SourceSelection) {
        val probeStart = SystemClock.elapsedRealtime()
        val probe = withContext(Dispatchers.IO) { JobController.probe(selection.uri) }
        val sourceKind = probe?.source ?: SourceKind.Unknown
        if (BuildConfig.DEBUG) {
            Telemetry.saf(
                "probe",
                "document kind=$sourceKind bytes=${probe?.totalBytes ?:0} " +
                    "durationMs=${SystemClock.elapsedRealtime() - probeStart}",
            )
        }
        _ui.value = _ui.value.copy(
            source = selection,
            probe = probe,
            target = selectTarget(sourceKind),
            probing = false,
            message = if (probe == null) {
                "That file is not a readable Xbox image"
            } else {
                "$sourceKind · ${probe.fileCount} files · ${formatBytes(probe.totalBytes)}"
            },
        )
        refreshEstimate()
    }

    /** Keeps the current target when it still applies, otherwise the first. */
    private fun selectTarget(sourceKind: SourceKind): OutputKind? {
        val available = Compatibility.targetsFor(sourceKind)
        val previousTarget = _ui.value.target
        return if (previousTarget != null && previousTarget in available) {
            previousTarget
        } else {
            available.firstOrNull()
        }
    }

    fun onDestinationPicked(selection: DestinationSelection) {
        if (BuildConfig.DEBUG) Telemetry.state("destination = ${selection.uri}")
        viewModelScope.launch {
            _ui.value = _ui.value.copy(destination = selection)
            settingsRepository.setDefaultDestination(selection.uri, selection.displayName)
        }
    }

    fun onTargetPicked(target: OutputKind) {
        val state = _ui.value
        // The probe result is cached in the UI state; probing again here would
        // touch the source document on every tap.
        val source = state.probe?.source ?: SourceKind.Unknown
        if (!Compatibility.supports(source, target)) {
            if (BuildConfig.DEBUG) Telemetry.state("target ${target.name} rejected for ${source.name}")
            _ui.value = state.copy(message = "${target.label} is not available for ${source.label}")
            return
        }
        if (BuildConfig.DEBUG) Telemetry.state("target = ${target.name}")
        _ui.value = state.copy(target = target)
        refreshEstimate()
    }

    fun onCompressionPicked(level: CompressionLevel) {
        _ui.value = _ui.value.copy(compression = level)
        viewModelScope.launch { settingsRepository.setCompression(level) }
    }

    fun setOverwrite(policy: OverwritePolicy) {
        _ui.value = _ui.value.copy(overwrite = policy)
        viewModelScope.launch { settingsRepository.setOverwrite(policy) }
    }

    fun setScrub(enabled: Boolean) {
        _ui.value = _ui.value.copy(scrub = enabled)
        viewModelScope.launch { settingsRepository.setScrub(enabled) }
    }

    fun setSkipSystemUpdate(enabled: Boolean) {
        _ui.value = _ui.value.copy(skipSystemUpdate = enabled)
        viewModelScope.launch { settingsRepository.setSkipSystemUpdate(enabled) }
    }

    fun setVerify(enabled: Boolean) {
        _ui.value = _ui.value.copy(verify = enabled)
        viewModelScope.launch { settingsRepository.setVerify(enabled) }
    }

    /**
     * Writes should still happen when the queue drains after the activity has
     * gone away.  `stopWithTask=false` switches the service to `START_STICKY`,
     * which is only valid for background work like this when the app exempts
     * itself from the background-start restriction (the work is user initiated
     * and visible through the notification).
     */
    @Suppress("DEPRECATION")
    /**
     * Starts the foreground service.  The queue keeps draining after the
     * activity is gone, which is why this is a started service rather than work
     * tied to the view model.
     */
    fun startQueue() {
        if (JobController.queueSnapshot().none { it.status == QueueStatus.Waiting }) return
        ConversionServiceLauncher.start(getApplication())
    }

    fun setXbox360(enabled: Boolean) {
        if (BuildConfig.DEBUG) Telemetry.state("xbox360 = $enabled")
        _ui.value = _ui.value.copy(xbox360 = enabled)
    }

    fun setSplit(enabled: Boolean) {
        if (BuildConfig.DEBUG) Telemetry.state("split = $enabled")
        _ui.value = _ui.value.copy(split = enabled)
        refreshEstimate()
    }

    fun toggleAdvanced() {
        if (BuildConfig.DEBUG) Telemetry.state("advancedExpanded = ${!_ui.value.advancedExpanded}")
        _ui.value = _ui.value.copy(advancedExpanded = !_ui.value.advancedExpanded)
    }

    fun toggleQueue() {
        if (BuildConfig.DEBUG) Telemetry.state("queueExpanded = ${!_ui.value.queueExpanded}")
        _ui.value = _ui.value.copy(queueExpanded = !_ui.value.queueExpanded)
    }

    /**
     * The engine knows how many bytes each target writes; asking it keeps the
     * per-target size and the number of split parts factual instead of guessed.
     */
    private fun refreshEstimate() {
        val state = _ui.value
        val source = state.source
        val target = state.target
        if (source == null || target == null) {
            _ui.value = state.copy(estimateBytes = -1L, estimateParts = 1)
            return
        }
        viewModelScope.launch {
            val estimate = withContext(Dispatchers.IO) {
                JobController.estimate(source.uri, target, state.split)
            }
            // The selection may have moved on while the engine was reading.
            val latest = _ui.value
            if (latest.source?.uri == source.uri && latest.target == target) {
                _ui.value = latest.copy(
                    estimateBytes = estimate.bytes,
                    estimateParts = estimate.parts,
                )
            }
        }
    }

    fun dismissMessage() {
        _ui.value = _ui.value.copy(message = null)
    }

    // ------------------------------------------------------------------ queue

    fun enqueueCurrent(): Boolean {
        val state = _ui.value
        val source = state.source ?: return false
        val destination = state.destination ?: return false
        val target = state.target ?: return false
        val baseName = QueueItem.baseNameOf(source)
        val item = QueueItem(
            source = source,
            destination = destination,
            target = target,
            baseName = baseName,
            compression = state.compression,
            split = state.split,
            parts = state.estimateParts,
            scrub = state.scrub,
            skipSystemUpdate = state.skipSystemUpdate,
            verify = state.verify,
            xbox360 = state.xbox360,
            overwrite = state.overwrite,
        )
        JobController.enqueue(item)
        _ui.value = state.copy(queueExpanded = true, message = null)
        return true
    }

    fun enqueueAll(sources: List<SourceSelection>, destination: DestinationSelection, target: OutputKind) {
        val state = _ui.value
        viewModelScope.launch {
            val items = sources.map { source ->
                // Every source is asked for its own part plan: a 7 GiB image
                // needs two parts, a small one needs a single file.
                val parts = withContext(Dispatchers.IO) {
                    if (state.split && target.isSplittable) {
                        JobController.estimate(source.uri, target, split = true).parts
                    } else {
                        1
                    }
                }
                QueueItem(
                    source = source,
                    destination = destination,
                    target = target,
                    baseName = QueueItem.baseNameOf(source),
                    compression = state.compression,
                    split = state.split,
                    parts = parts,
                    scrub = state.scrub,
                    skipSystemUpdate = state.skipSystemUpdate,
                    verify = state.verify,
                    xbox360 = state.xbox360,
                    overwrite = state.overwrite,
                )
            }
            JobController.enqueueAll(items)
            // Batch picks (several ISOs or folders) land straight in the queue,
            // so open it to show what just joined.
            _ui.value = _ui.value.copy(queueExpanded = true)
        }
    }

    fun removeItem(id: String) = JobController.remove(id)

    fun moveItem(id: String, delta: Int) = JobController.move(id, delta)

    fun retryItem(id: String) = JobController.retry(id)

    fun retryAll() = JobController.retryAllFailed()

    fun clearFinished() = JobController.clearFinished()

    fun cancel() {
        JobController.requestCancel()
        ConversionServiceLauncher.cancel(getApplication())
    }

    fun onExternalUri(uri: String, displayName: String?) {
        val name = displayName ?: uri.substringAfterLast('/')
        onSourcePicked(SourceSelection.Document(uri, name))
    }

    fun handleIntent(intent: Intent?) {
        val data = intent?.data ?: return
        onExternalUri(data.toString(), null)
    }

    companion object {
        private const val TAG = "MainViewModel"

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0) return "0 B"
            val units = arrayOf("B", "KB", "MB", "GB", "TB")
            var value = bytes.toDouble()
            var unit = 0
            while (value >= 1024 && unit < units.lastIndex) {
                value /= 1024
                unit++
            }
            return if (unit == 0) "${bytes} B" else String.format(java.util.Locale.US, "%.1f %s", value, units[unit])
        }
    }
}

/** Keeps the start/cancel calls in one place and off the Compose thread. */
object ConversionServiceLauncher {
    fun start(application: Application) = com.nazatric.extractxiso.work.ConversionService.start(application)

    fun cancel(application: Application) = com.nazatric.extractxiso.work.ConversionService.cancel(application)
}
