package com.nazatric.extractxiso.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * The queue survives process death (the service keeps running, and if the
 * system reclaims it the items are restored with their last known state).
 *
 * Persistence is a small line-oriented text file in the app's private storage;
 * no image data is ever stored here, only selection metadata.
 */
class QueueRepository(private val file: File) {

    /** Production entry point: the queue lives in the app's private files. */
    constructor(context: Context) : this(File(context.applicationContext.filesDir, QUEUE_FILE_NAME))

    private val _items = MutableStateFlow<List<QueueItem>>(emptyList())
    val items: StateFlow<List<QueueItem>> = _items.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext
        val parsed = runCatching { parse(file.readText()) }.getOrDefault(emptyList())
        // Anything that was mid-flight when the process died is marked
        // interrupted, so it can be retried; it is never silently lost.
        _items.value = parsed.map {
            when (it.status) {
                QueueStatus.Running, QueueStatus.Verifying -> it.copy(
                    status = QueueStatus.Interrupted,
                    message = "Interrupted by system",
                    progress = 0f,
                    phase = "",
                )
                else -> it
            }
        }
    }

    suspend fun replace(items: List<QueueItem>) {
        _items.value = items
        persist(items)
    }

    private suspend fun persist(items: List<QueueItem>) = withContext(Dispatchers.IO) {
        runCatching { file.writeText(serialize(items)) }
        Unit
    }

    // The format is a small line-oriented text file rather than org.json: the
    // Android JSON stub throws on a plain JVM, which would make the persistence
    // untestable off-device, and this needs no escaping because every field is
    // either a simple token or a URI with its newlines removed.
    private fun serialize(items: List<QueueItem>): String = buildString {
        append(FORMAT_HEADER)
        append('\n')
        for (item in items) {
            append("item\n")
            appendField("id", item.id)
            appendField("sourceUri", item.source.uri)
            appendField("sourceName", item.source.displayName)
            appendField("sourceIsFolder", if (item.source is SourceSelection.Folder) "1" else "0")
            appendField("destinationUri", item.destination.uri)
            appendField("destinationName", item.destination.displayName)
            appendField("target", item.target.code.toString())
            appendField("baseName", item.baseName)
            appendField("compression", item.compression.code.toString())
            appendField("split", if (item.split) "1" else "0")
            appendField("parts", item.parts.toString())
            appendField("scrub", if (item.scrub) "1" else "0")
            appendField("skipSystemUpdate", if (item.skipSystemUpdate) "1" else "0")
            appendField("verify", if (item.verify) "1" else "0")
            appendField("xbox360", if (item.xbox360) "1" else "0")
            appendField("overwrite", item.overwrite.name)
            appendField("status", item.status.name)
            appendField("message", item.message)
            for (output in item.outputs) appendField("output", output)
        }
    }

    private fun StringBuilder.appendField(key: String, value: String) {
        append(key)
        append('=')
        append(value.replace('\n', ' ').replace('\r', ' '))
        append('\n')
    }

    private fun parse(text: String): List<QueueItem> {
        // Anything that is not our header is a foreign or corrupt file; the
        // caller treats that as an empty queue rather than crashing.
        if (!text.startsWith(FORMAT_HEADER)) return emptyList()
        val out = ArrayList<QueueItem>()
        var fields: MutableMap<String, String>? = null
        var outputs: MutableList<String>? = null

        fun flush() {
            val values = fields ?: return
            val uri = values["sourceUri"] ?: return
            val name = values["sourceName"].orEmpty()
            out.add(
                QueueItem(
                    id = values["id"].orEmpty().ifEmpty { UUID.randomUUID().toString() },
                    source = if (values["sourceIsFolder"] == "1") {
                        SourceSelection.Folder(uri, name)
                    } else {
                        SourceSelection.Document(uri, name)
                    },
                    destination = DestinationSelection(
                        values["destinationUri"].orEmpty(),
                        values["destinationName"].orEmpty(),
                    ),
                    target = OutputKind.fromCode(values["target"]?.toIntOrNull() ?: OutputKind.Iso.code),
                    baseName = values["baseName"].orEmpty().ifEmpty { "game" },
                    compression = CompressionLevel.fromCode(
                        values["compression"]?.toIntOrNull() ?: CompressionLevel.Balanced.code,
                    ),
                    split = values["split"] == "1",
                    parts = (values["parts"]?.toIntOrNull() ?: 1).coerceAtLeast(1),
                    scrub = values["scrub"] != "0",
                    skipSystemUpdate = values["skipSystemUpdate"] == "1",
                    verify = values["verify"] != "0",
                    xbox360 = values["xbox360"] != "0",
                    overwrite = OverwritePolicy.fromName(values["overwrite"]),
                    status = QueueStatus.entries.firstOrNull { it.name == values["status"] }
                        ?: QueueStatus.Waiting,
                    message = values["message"].orEmpty(),
                    outputs = outputs?.toList().orEmpty(),
                ),
            )
        }

        for (line in text.lineSequence()) {
            when {
                line == "item" -> {
                    flush()
                    fields = LinkedHashMap()
                    outputs = ArrayList()
                }
                line.isEmpty() || line == FORMAT_HEADER -> Unit
                line.contains('=') -> {
                    // A field line belongs to the current item; output lines can
                    // repeat, ordinary keys are last-one-wins.
                    val current = fields ?: continue
                    val key = line.substringBefore('=')
                    val value = line.substringAfter('=')
                    if (key == "output") outputs?.add(value) else current[key] = value
                }
            }
        }
        flush()
        return out
    }

    companion object {
        private const val FORMAT_HEADER = "extract-xiso queue 1"
        const val QUEUE_FILE_NAME = "queue.txt"
    }
}
