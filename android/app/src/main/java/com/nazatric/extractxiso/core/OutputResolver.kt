package com.nazatric.extractxiso.core

import com.nazatric.extractxiso.storage.StorageBridge

/**
 * Applies the overwrite policy before a job touches the destination.
 *
 * The native engine always writes the name it is given and never deletes an
 * unrelated file, so the decision has to happen here: the policy either skips
 * the job, picks a free "name (2)" variant, or lets the writer replace its own
 * output.  Nothing is ever clobbered silently.
 */
object OutputResolver {

    /**
     * The item to run, already carrying the base name that was chosen: a renamed
     * job must be executed under its new name, not only reported with it.
     */
    data class Result(
        val item: QueueItem,
        val baseName: String,
        val skip: Boolean = false,
        val error: String? = null,
    )

    /** Candidate output names that a target produces, relative to the tree. */
    fun producedNames(baseName: String, target: OutputKind, xbox360: Boolean, parts: Int = 1): List<String> =
        when (target) {
            // Extraction creates a single folder named after the job, which is
            // the engine's `root`; it is never split into parts.
            OutputKind.Extract -> listOf(baseName)
            OutputKind.Zar -> listOf("$baseName.zar")
            OutputKind.God -> {
                val root = if (xbox360) "00007000" else "00005000"
                listOf("$root/$baseName", "$root/$baseName.data")
            }
            else -> {
                val extension = target.extension
                (1..parts).map { index ->
                    if (extension.isEmpty()) "$baseName.$index" else "$baseName.$index.$extension"
                }
            }
        }

    fun resolve(item: QueueItem): Result {
        // Part counts come from the engine: it is the only place that knows how
        // far this source can be split, so a clash is checked against exactly
        // the names this job will write.
        val parts = planParts(item)
        val names = producedNames(item.baseName, item.target, item.xbox360, parts)
        val clashes = names.filter { StorageBridgeHolder.existing(item.destination.uri, it) }
        if (clashes.isEmpty()) return Result(item, item.baseName)

        return when (item.overwrite) {
            OverwritePolicy.Ask -> Result(
                item,
                item.baseName,
                error = "'${clashes.first()}' already exists in the destination. Choose Skip, Overwrite or Rename.",
            )
            OverwritePolicy.Skip -> Result(item, item.baseName, skip = true)
            OverwritePolicy.Overwrite -> Result(item, item.baseName)
            OverwritePolicy.Rename -> {
                // Every suffix from 2 to 999 is taken: a real but rare failure.
                val suffix = firstFreeSuffix(item, parts) ?: return Result(
                    item,
                    item.baseName,
                    error = "Could not find a free name in the destination",
                )
                val renamed = "${item.baseName} ($suffix)"
                Result(item.copy(baseName = renamed), renamed)
            }
        }
    }

    /**
     * How many part files this job produces: the engine's own count, recorded
     * when the item was queued.  Only the containers the engine cuts can have
     * more than one part.
     */
    private fun planParts(item: QueueItem): Int =
        if (item.split && item.target.isSplittable) item.parts.coerceAtLeast(1) else 1

    private fun firstFreeSuffix(item: QueueItem, parts: Int): Int? {
        for (suffix in 2..999) {
            val candidate = "${item.baseName} ($suffix)"
            val candidateNames = producedNames(candidate, item.target, item.xbox360, parts)
            if (candidateNames.none { StorageBridgeHolder.existing(item.destination.uri, it) }) return suffix
        }
        return null
    }
}

/**
 * The bridge instance lives in [JobController]; this indirection keeps the
 * resolver free of an Android Context so it can be unit tested with a fake.
 */
object StorageBridgeHolder {
    var bridge: StorageBridge? = null

    /** Test seam: when set, existence checks go through this lambda. */
    var testNames: ((String) -> Boolean)? = null

    fun existing(treeUri: String, name: String): Boolean {
        testNames?.let { return it(name) }
        return bridge?.exists(treeUri, name) ?: false
    }
}
