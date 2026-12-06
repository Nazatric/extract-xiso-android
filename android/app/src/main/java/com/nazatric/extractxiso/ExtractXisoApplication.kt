package com.nazatric.extractxiso

import android.app.Application
import com.nazatric.extractxiso.core.JobController
import com.nazatric.extractxiso.core.QueueRepository
import com.nazatric.extractxiso.core.SettingsRepository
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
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
