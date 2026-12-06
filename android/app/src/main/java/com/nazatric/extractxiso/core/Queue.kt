package com.nazatric.extractxiso.core

import java.util.UUID

/** Where a queued job stands. */
enum class QueueStatus(val label: String) {
    Waiting("Waiting"),
    Running("Running"),
    Verifying("Verifying"),
    Done("Done"),
    Failed("Failed"),
    Cancelled("Cancelled"),
    Interrupted("Interrupted"),
    Skipped("Skipped"),
}

/** One item of the conversion queue. */
data class QueueItem(
    val id: String = UUID.randomUUID().toString(),
    val source: SourceSelection,
    val destination: DestinationSelection,
    val target: OutputKind,
    val baseName: String,
    val compression: CompressionLevel = CompressionLevel.Balanced,
    val split: Boolean = false,
    /**
     * Part files this job writes, straight from the engine estimate taken when
     * the item was queued (1 when the target is not split, or fits in one part).
     * Persisted with the queue so a restored job checks the same names.
     */
    val parts: Int = 1,
    val scrub: Boolean = true,
    val skipSystemUpdate: Boolean = false,
    val verify: Boolean = true,
    val xbox360: Boolean = true,
    val overwrite: OverwritePolicy = OverwritePolicy.Ask,
    val status: QueueStatus = QueueStatus.Waiting,
    val progress: Float = 0f,
    val bytesPerSecond: Long = 0L,
    val secondsRemaining: Long = -1L,
    val phase: String = "",
    val message: String = "",
    val outputs: List<String> = emptyList(),
) {
    companion object {
        /** "Game.Name.v1.iso" and "Game.Name" both become "Game.Name". */
        fun baseNameOf(source: SourceSelection): String =
            source.displayName.substringBeforeLast('.').ifBlank { "game" }
    }

    val title: String get() = source.displayName
    val subtitle: String get() = "${target.label} · ${destination.displayName}"

    fun toSpec(): JobSpec = JobSpec(
        sourceUri = source.uri,
        outputUri = destination.uri,
        baseName = baseName,
        target = target.code,
        compressionLevel = compression.code,
        split = split,
        scrub = scrub,
        skipSystemUpdate = skipSystemUpdate,
        verify = verify,
        xbox360 = xbox360,
    )

    val isTerminal: Boolean
        get() = status == QueueStatus.Done ||
            status == QueueStatus.Failed ||
            status == QueueStatus.Cancelled ||
            status == QueueStatus.Interrupted ||
            status == QueueStatus.Skipped

    val canRetry: Boolean
        get() = status == QueueStatus.Failed ||
            status == QueueStatus.Cancelled ||
            status == QueueStatus.Interrupted
}

/** Pure queue transformations, kept free of Android types so they are unit tested. */
object QueueOps {

    fun add(items: List<QueueItem>, item: QueueItem): List<QueueItem> = items + item

    fun remove(items: List<QueueItem>, id: String): List<QueueItem> = items.filterNot { it.id == id }

    fun move(items: List<QueueItem>, id: String, delta: Int): List<QueueItem> {
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return items
        val target = (index + delta).coerceIn(0, items.lastIndex)
        if (target == index) return items
        val mutable = items.toMutableList()
        val moved = mutable.removeAt(index)
        mutable.add(target, moved)
        return mutable
    }

    fun update(items: List<QueueItem>, id: String, transform: (QueueItem) -> QueueItem): List<QueueItem> =
        items.map { if (it.id == id) transform(it) else it }

    fun retry(items: List<QueueItem>, id: String): List<QueueItem> = update(items, id) {
        if (!it.canRetry) {
            it
        } else {
            it.copy(
                status = QueueStatus.Waiting,
                progress = 0f,
                message = "",
                bytesPerSecond = 0L,
                secondsRemaining = -1L,
                phase = "",
                outputs = emptyList(),
            )
        }
    }

    fun retryAllFailed(items: List<QueueItem>): List<QueueItem> =
        items.map { if (it.canRetry) retry(listOf(it), it.id).first() else it }

    fun clearFinished(items: List<QueueItem>): List<QueueItem> = items.filterNot { it.isTerminal }

    fun nextWaiting(items: List<QueueItem>): QueueItem? =
        items.firstOrNull { it.status == QueueStatus.Waiting }

    fun pendingCount(items: List<QueueItem>): Int =
        items.count { it.status == QueueStatus.Waiting || it.status == QueueStatus.Running }

    fun progressOf(items: List<QueueItem>): Float {
        if (items.isEmpty()) return 0f
        val running = items.firstOrNull { it.status == QueueStatus.Running || it.status == QueueStatus.Verifying }
        if (running != null) return running.progress
        val done = items.count { it.status == QueueStatus.Done || it.status == QueueStatus.Skipped }
        return done.toFloat() / items.size
    }

    /** Human readable "3 of 7" summary for the collapsed queue header. */
    fun summary(items: List<QueueItem>): String {
        if (items.isEmpty()) return "Nothing queued"
        val done = items.count { it.status == QueueStatus.Done || it.status == QueueStatus.Skipped }
        val failed = items.count { it.status == QueueStatus.Failed }
        val running = items.any { it.status == QueueStatus.Running || it.status == QueueStatus.Verifying }
        return buildString {
            append(done)
            append(" of ")
            append(items.size)
            if (failed > 0) {
                append(" · ")
                append(failed)
                append(" failed")
            } else if (running) {
                append(" · running")
            }
        }
    }
}
