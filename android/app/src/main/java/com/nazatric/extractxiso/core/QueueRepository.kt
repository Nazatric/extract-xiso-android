package com.nazatric.extractxiso.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The queue survives process death (the service keeps running, and if the
 * system reclaims it the items are restored with their last known state).
 *
 * Persistence is a small JSON file in the app's private storage; no image data
 * is ever stored here, only selection metadata.
 */
class QueueRepository(private val file: File) {

    /** Production entry point: the queue lives in the app's private files. */
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "queue.json"))

    private val _items = MutableStateFlow<List<QueueItem>>(emptyList())
    val items: StateFlow<List<QueueItem>> = _items.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext
        val parsed = runCatching { parse(file.readText()) }.getOrDefault(emptyList())
        // Anything that was mid-flight when the process died is retried or
        // marked cancelled; it is never silently lost.
        _items.value = parsed.map {
            when (it.status) {
                QueueStatus.Running, QueueStatus.Verifying -> it.copy(
                    status = QueueStatus.Cancelled,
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

    suspend fun mutate(transform: (List<QueueItem>) -> List<QueueItem>) {
        val updated = transform(_items.value)
        _items.value = updated
        persist(updated)
    }

    fun updateInMemory(transform: (List<QueueItem>) -> List<QueueItem>) {
        _items.value = transform(_items.value)
    }

    fun snapshotText(): String = serialize(_items.value)

    private suspend fun persist(items: List<QueueItem>) = withContext(Dispatchers.IO) {
        runCatching { file.writeText(serialize(items)) }
        Unit
    }

    private fun serialize(items: List<QueueItem>): String {
        val array = JSONArray()
        for (item in items) {
            val json = JSONObject()
            json.put("id", item.id)
            json.put("sourceUri", item.source.uri)
            json.put("sourceName", item.source.displayName)
            json.put("sourceIsFolder", item.source is SourceSelection.Folder)
            json.put("destinationUri", item.destination.uri)
            json.put("destinationName", item.destination.displayName)
            json.put("target", item.target.code)
            json.put("baseName", item.baseName)
            json.put("compression", item.compression.code)
            json.put("split", item.split)
            json.put("scrub", item.scrub)
            json.put("skipSystemUpdate", item.skipSystemUpdate)
            json.put("verify", item.verify)
            json.put("xbox360", item.xbox360)
            json.put("overwrite", item.overwrite.name)
            json.put("status", item.status.name)
            json.put("message", item.message)
            val outputs = JSONArray()
            item.outputs.forEach(outputs::put)
            json.put("outputs", outputs)
            array.put(json)
        }
        return array.toString()
    }

    private fun parse(text: String): List<QueueItem> {
        if (text.isBlank()) return emptyList()
        val array = JSONArray(text)
        val out = ArrayList<QueueItem>(array.length())
        for (i in 0 until array.length()) {
            val json = array.getJSONObject(i)
            val source = if (json.optBoolean("sourceIsFolder")) {
                SourceSelection.Folder(json.optString("sourceUri"), json.optString("sourceName"))
            } else {
                SourceSelection.Document(json.optString("sourceUri"), json.optString("sourceName"))
            }
            val outputs = json.optJSONArray("outputs")
            val outputList = buildList {
                if (outputs != null) {
                    for (index in 0 until outputs.length()) add(outputs.optString(index))
                }
            }
            out.add(
                QueueItem(
                    id = json.optString("id", java.util.UUID.randomUUID().toString()),
                    source = source,
                    destination = DestinationSelection(
                        json.optString("destinationUri"),
                        json.optString("destinationName"),
                    ),
                    target = OutputKind.fromCode(json.optInt("target", OutputKind.Iso.code)),
                    baseName = json.optString("baseName", "game"),
                    compression = CompressionLevel.fromCode(json.optInt("compression", 2)),
                    split = json.optBoolean("split", false),
                    scrub = json.optBoolean("scrub", true),
                    skipSystemUpdate = json.optBoolean("skipSystemUpdate", false),
                    verify = json.optBoolean("verify", true),
                    xbox360 = json.optBoolean("xbox360", true),
                    overwrite = OverwritePolicy.fromName(json.optString("overwrite")),
                    status = runCatching {
                        QueueStatus.valueOf(json.optString("status", QueueStatus.Waiting.name))
                    }.getOrDefault(QueueStatus.Waiting),
                    message = json.optString("message", ""),
                    outputs = outputList,
                ),
            )
        }
        return out
    }
}
