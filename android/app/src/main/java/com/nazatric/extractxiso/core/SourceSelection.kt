package com.nazatric.extractxiso.core

/** What the user picked in the Source card. */
sealed interface SourceSelection {
    val uri: String
    val displayName: String

    data class Document(
        override val uri: String,
        override val displayName: String,
        val mimeType: String? = null,
    ) : SourceSelection

    data class Folder(
        override val uri: String,
        override val displayName: String,
    ) : SourceSelection
}

/** Where the result should be written. */
data class DestinationSelection(
    val uri: String,
    val displayName: String,
)

/** Everything the engine needs to describe a job before it runs. */
data class JobInput(
    val source: SourceSelection,
    val destination: DestinationSelection,
    val target: OutputKind,
    /** Base name without extension, derived from the source unless edited. */
    val baseName: String,
    val compression: CompressionLevel = CompressionLevel.Balanced,
    val split: Boolean = false,
    val scrub: Boolean = true,
    val skipSystemUpdate: Boolean = false,
    val verify: Boolean = true,
    val xbox360: Boolean = true,
    /** Overwrite policy resolved to an action before the job was queued. */
    val overwrite: OverwritePolicy = OverwritePolicy.Ask,
)
