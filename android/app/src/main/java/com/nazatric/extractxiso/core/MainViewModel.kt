package com.nazatric.extractxiso.core

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Transient UI state of the main screen (survives configuration changes). */
data class MainUiState(
    val source: SourceSelection? = null,
    val probe: ProbeResult? = null,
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
    val queueExpanded: Boolean = true,
    val message: String? = null,
    val pickingSource: Boolean = false,
) {
    val canStart: Boolean
        get() = source != null && destination != null && target != null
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
            val probe = JobController.probe(selection.uri)
            val sourceKind = probe?.source ?: SourceKind.Unknown
            val available = Compatibility.targetsFor(sourceKind)
            val previousTarget = _ui.value.target
            val target = when {
                previousTarget != null && previousTarget in available -> previousTarget
                else -> available.firstOrNull()
            }
            _ui.value = _ui.value.copy(
                source = selection,
                probe = probe,
                target = target,
                message = if (probe == null) {
                    "That file is not a readable Xbox image"
                } else {
                    "$sourceKind · ${probe.fileCount} files · ${formatBytes(probe.totalBytes)}"
                },
                pickingSource = false,
            )
            settingsRepository.setLastSource(selection.uri)
        }
    }

    fun onDestinationPicked(selection: DestinationSelection) {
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
            _ui.value = state.copy(message = "${target.label} is not available for ${source.label}")
            return
        }
        _ui.value = state.copy(target = target)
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
        _ui.value = _ui.value.copy(xbox360 = enabled)
    }

    fun setSplit(enabled: Boolean) {
        _ui.value = _ui.value.copy(split = enabled)
    }

    fun toggleAdvanced() {
        _ui.value = _ui.value.copy(advancedExpanded = !_ui.value.advancedExpanded)
    }

    fun toggleQueue() {
        _ui.value = _ui.value.copy(queueExpanded = !_ui.value.queueExpanded)
    }

    fun dismissMessage() {
        _ui.value = _ui.value.copy(message = null)
    }

    fun setPickingSource(picking: Boolean) {
        _ui.value = _ui.value.copy(pickingSource = picking)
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
        val items = sources.map { source ->
            QueueItem(
                source = source,
                destination = destination,
                target = target,
                baseName = QueueItem.baseNameOf(source),
                compression = state.compression,
                split = state.split,
                scrub = state.scrub,
                skipSystemUpdate = state.skipSystemUpdate,
                verify = state.verify,
                xbox360 = state.xbox360,
                overwrite = state.overwrite,
            )
        }
        JobController.enqueueAll(items)
    }

    fun removeItem(id: String) = JobController.remove(id)

    fun moveItem(id: String, delta: Int) = JobController.move(id, delta)

    fun retryItem(id: String) = JobController.retry(id)

    fun retryAll() = JobController.retryAllFailed()

    fun clearFinished() = JobController.clearFinished()

    fun cancelAll() = JobController.requestCancel()

    fun cancel() {
        JobController.requestCancel()
        ConversionServiceLauncher.cancel(getApplication())
    }

    fun hasWaiting(): Boolean = JobController.queueSnapshot().any { it.status == QueueStatus.Waiting }

    fun onExternalUri(uri: String, displayName: String?) {
        val name = displayName ?: uri.substringAfterLast('/')
        onSourcePicked(SourceSelection.Document(uri, name))
    }

    fun handleIntent(intent: Intent?) {
        val data = intent?.data ?: return
        onExternalUri(data.toString(), null)
    }

    companion object {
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
