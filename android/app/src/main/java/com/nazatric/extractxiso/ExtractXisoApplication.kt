package com.nazatric.extractxiso

import android.app.Application
import com.nazatric.extractxiso.core.JobController
import com.nazatric.extractxiso.core.QueueRepository
import com.nazatric.extractxiso.core.SettingsRepository
import com.nazatric.extractxiso.telemetry.Telemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

class ExtractXisoApplication : Application() {

    lateinit var settings: SettingsRepository
        private set

    lateinit var queue: QueueRepository
        private set

    // Release adds nothing (EmptyCoroutineContext); debug attaches the
    // global CoroutineExceptionHandler that flushes crash trails.  The
    // BuildConfig guard folds to a plain EmptyCoroutineContext in release so
    // the telemetry object is never even referenced there.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO +
            (if (BuildConfig.DEBUG) Telemetry.coroutineContext() else kotlinx.coroutines.EmptyCoroutineContext),
    )

    override fun onCreate() {
        super.onCreate()
        // Debug only: installs the rolling buffers, the uncaught-exception
        // handler and the historical exit-reason reader.  Release folds away.
        if (BuildConfig.DEBUG) Telemetry.init(this)
        settings = SettingsRepository(this)
        queue = QueueRepository(this)
        JobController.initialise(this)
        scope.launch {
            // Restore first so the persisted list is what the UI starts from,
            // then mirror every later change back to disk.  This collect is the
            // only writer, which keeps the file in step with JobController.
            queue.load()
            JobController.publish(queue.items.value)
            JobController.queue
                .drop(1) // the value just published came from disk
                .collect { items -> queue.replace(items) }
        }
    }
}
