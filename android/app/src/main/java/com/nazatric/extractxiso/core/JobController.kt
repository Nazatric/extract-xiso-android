package com.nazatric.extractxiso.core

import android.content.Context
import android.util.Log
import com.nazatric.extractxiso.storage.StorageBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-wide owner of the queue and the native engine.
 *
 * The UI never calls the engine directly: it enqueues [QueueItem]s here, and
 * [ConversionService] drains them.  Keeping a single owner means cancellation,
 * retry and progress all have one source of truth even when the activity is
 * recreated.
 */
object JobController {

    private const val TAG = "JobController"

    private lateinit var bridge: StorageBridge
    private var platformInstalled = false
    private val engineMutex = Mutex()

    private val _queue = MutableStateFlow<List<QueueItem>>(emptyList())
    val queue: StateFlow<List<QueueItem>> = _queue.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _currentId = MutableStateFlow<String?>(null)
    val currentId: StateFlow<String?> = _currentId.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    @Volatile
    private var cancelRequested = false

    fun isCancellationRequested(): Boolean = cancelRequested

    /** Set by the service so progress updates refresh the notification. */
    var onChange: (() -> Unit)? = null

    fun initialise(context: Context) {
        if (::bridge.isInitialized) return
        bridge = StorageBridge(context.applicationContext)
        // The bridge must exist before the first probe: probing a SAF document
        // goes through the native platform.
        platformInstalled = runCatching { NativeEngine.installStorageBridge(bridge) }.getOrDefault(false)
        if (!platformInstalled) Log.e(TAG, "storage bridge could not be installed")
        StorageBridgeHolder.bridge = bridge
    }

    fun queueSnapshot(): List<QueueItem> = _queue.value

    fun publish(items: List<QueueItem>) {
        _queue.value = items
    }

    fun enqueue(item: QueueItem) {
        _queue.value = _queue.value + item
    }

    fun enqueueAll(items: List<QueueItem>) {
        _queue.value = _queue.value + items
    }

    fun remove(id: String) {
        _queue.value = _queue.value.filterNot { it.id == id }
    }

    fun move(id: String, delta: Int) {
        _queue.value = QueueOps.move(_queue.value, id, delta)
    }

    fun retry(id: String) {
        _queue.value = QueueOps.retry(_queue.value, id)
    }

    fun retryAllFailed() {
        _queue.value = QueueOps.retryAllFailed(_queue.value)
    }

    fun clearFinished() {
        _queue.value = _queue.value.filterNot { it.isTerminal }
    }

    fun requestCancel() {
        cancelRequested = true
        NativeEngine.nativeCancelAll()
    }

    /** Clears a stale flag (a new process has no jobs to cancel). */
    fun clearCancellation() {
        cancelRequested = false
    }

    fun clearError() {
        _lastError.value = null
    }

    fun update(id: String, transform: (QueueItem) -> QueueItem) {
        _queue.value = _queue.value.map { if (it.id == id) transform(it) else it }
    }

    /**
     * Asks the engine what a source is.  The JNI probe fills one int array:
     * `[kind, fileCount, totalBytes, hasLauncher]`; a non-zero return means the
     * source could not be opened and the UI offers no targets.
     */
    fun probe(uri: String): ProbeResult? = runCatching {
        val out = IntArray(5)
        if (NativeEngine.nativeProbe(uri, out) != 0) {
            null
        } else {
            ProbeResult(
                source = SourceKind.fromCode(out[0]),
                fileCount = out[1].toLong() and 0xFFFFFFFFL,
                totalBytes = out[2].toLong() and 0xFFFFFFFFL,
                hasLauncher = out[3] == 1,
            )
        }
    }.getOrNull()

    /**
     * Upper bound of the bytes a job will write, straight from the engine's
     * estimate (which also guards the free-space check at conversion time).
     * A negative answer means the source could not be read.
     */
    fun estimate(uri: String, target: OutputKind, split: Boolean): EstimateResult {
        val parts = IntArray(1)
        val bytes = NativeEngine.nativeEstimate(uri, target.code, split, parts)
        return EstimateResult(bytes, parts[0].coerceAtLeast(1))
    }

    /**
     * Runs the queue to completion.  Only one conversion runs at a time: the
     * engine streams a single image at full speed, and parallel jobs would
     * thrash the storage device.
     */
    suspend fun drain() {
        engineMutex.withLock {
            if (!platformInstalled) {
                _lastError.value = "Storage access is unavailable in this process"
                return
            }
            _running.value = true
            try {
                while (true) {
                    val next = _queue.value.firstOrNull { it.status == QueueStatus.Waiting }
                        ?: break
                    if (cancelRequested) {
                        cancelRequested = false
                        break
                    }
                    runOne(next)
                }
            } finally {
                _running.value = false
                _currentId.value = null
            }
        }
    }

    private suspend fun runOne(item: QueueItem) {
        _currentId.value = item.id
        update(item.id) {
            it.copy(status = QueueStatus.Running, progress = 0f, phase = "Starting", message = "")
        }
        onStateChangeOnly()

        val resolved = OutputResolver.resolve(item)
        if (resolved.error != null) {
            update(item.id) {
                it.copy(status = QueueStatus.Failed, message = resolved.error, phase = "")
            }
            return
        }
        if (resolved.skip) {
            update(item.id) {
                it.copy(status = QueueStatus.Skipped, phase = "", message = "Destination already exists")
            }
            return
        }

        val prepared = resolved.item.copy(baseName = resolved.baseName)
        val outputs = Array(8) { "" }
        val verification = arrayOf("")

        val listener = object : ProgressListener {
            private var lastUpdate = 0L
            private var lastBytes = 0L
            private var lastTime = System.currentTimeMillis()

            override fun onProgress(processed: Long, total: Long, phase: String) {
                val now = System.currentTimeMillis()
                var speed = 0L
                if (now - lastTime >= 500) {
                    speed = ((processed - lastBytes) * 1000L) / (now - lastTime)
                    lastBytes = processed
                    lastTime = now
                }
                if (now - lastUpdate < 120 && processed != total) return
                lastUpdate = now
                val fraction = if (total > 0) (processed.toDouble() / total).toFloat() else 0f
                val remaining = if (speed > 0 && total > processed) (total - processed) / speed else -1L
                update(item.id) { current ->
                    current.copy(
                        status = if (phase.contains("erif")) QueueStatus.Verifying else QueueStatus.Running,
                        progress = fraction.coerceIn(0f, 1f),
                        phase = phase,
                        bytesPerSecond = if (speed > 0) speed else current.bytesPerSecond,
                        secondsRemaining = remaining,
                    )
                }
                onStateChangeOnly()
            }

            override fun isCancelled(): Boolean = cancelRequested
        }

        val code = try {
            NativeEngine.nativeConvert(prepared.toSpec(), listener, outputs, verification)
        } catch (t: Throwable) {
            Log.e(TAG, "native conversion crashed", t)
            -1
        }

        val produced = outputs.filter { it.isNotBlank() }
        when (code) {
            0 -> {
                update(item.id) {
                    it.copy(
                        status = QueueStatus.Done,
                        progress = 1f,
                        phase = "Done",
                        message = verification.firstOrNull().orEmpty(),
                        outputs = produced,
                        secondsRemaining = -1L,
                    )
                }
            }
            9 -> update(item.id) {
                it.copy(status = QueueStatus.Cancelled, phase = "", message = "Cancelled", outputs = produced)
            }
            else -> update(item.id) {
                it.copy(
                    status = QueueStatus.Failed,
                    phase = "",
                    message = describe(code),
                )
            }
        }
        if (cancelRequested) cancelRequested = false
    }

    private fun onStateChangeOnly() {
        // StateFlows already notify; this hook exists for the service to update
        // its notification without polling.
        onChange?.invoke()
    }

    private fun describe(code: Int): String = when (code) {
        1 -> "Invalid selection"
        2 -> "Source not found"
        3 -> "Storage error"
        4 -> "Not enough free space"
        5 -> "Not a recognised Xbox image"
        6 -> "The image is corrupt"
        7 -> "Unsupported source format"
        8 -> "This conversion is not supported"
        9 -> "Cancelled"
        10 -> "Size limit exceeded"
        11 -> "Post-write verification failed"
        else -> "Conversion failed (code $code)"
    }
}
