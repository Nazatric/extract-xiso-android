package com.nazatric.extractxiso.core

import com.nazatric.extractxiso.storage.StorageBridge

/**
 * One conversion as the native engine understands it.
 *
 * The field names are read reflectively from `native/src/android/xiso_jni.cpp`,
 * so keep them in sync (and keep the class from being renamed by R8, which
 * `proguard-rules.pro` guarantees).
 */
data class JobSpec(
    @JvmField val sourceUri: String,
    @JvmField val outputUri: String,
    @JvmField val baseName: String,
    @JvmField val target: Int,
    @JvmField val compressionLevel: Int = 2,
    @JvmField val split: Boolean = false,
    @JvmField val scrub: Boolean = true,
    @JvmField val skipSystemUpdate: Boolean = false,
    @JvmField val verify: Boolean = true,
    @JvmField val titleId: Int = 0,
    @JvmField val xbox360: Boolean = true,
)

/**
 * What the engine expects the selected target to write: the upper bound of the
 * bytes, and how many part files the split writers will create for them.
 */
data class EstimateResult(val bytes: Long, val parts: Int) {
    val readable: Boolean get() = bytes >= 0
}

/** Progress and cancellation surface shared with native code. */
interface ProgressListener {
    fun onProgress(processed: Long, total: Long, phase: String)
    fun isCancelled(): Boolean
}

/** Result of a probe. */
data class ProbeResult(
    val source: SourceKind,
    val fileCount: Long,
    val totalBytes: Long,
    val hasLauncher: Boolean,
)

/**
 * Thin JNI facade.  Everything here is synchronous; the caller decides which
 * thread to use (see `work/ConversionRunner`).
 */
object NativeEngine {

    /** False on a JVM host or when the ABI is missing from the APK. */
    val loaded: Boolean = runCatching {
        System.loadLibrary("xiso_engine")
        true
    }.getOrDefault(false)

    external fun nativeBuildInfo(): String
    external fun installStorageBridge(bridge: StorageBridge): Boolean
    external fun installHostPlatform(): Boolean

    /**
     * Runs a job to completion.  [outputs] receives the produced display paths,
     * [verification] receives the engine's verification summary.  Returns 0 on
     * success or one of the `XISO_ERR_*` codes.
     */
    external fun nativeConvert(
        spec: JobSpec,
        callback: ProgressListener,
        outputs: Array<String>,
        verification: Array<String>,
    ): Int

    external fun nativeCancelAll(): Int
    external fun nativeProbe(uri: String, out: IntArray): Int
    /**
     * Bytes the target will write for [uri], or a negative value when the
     * source cannot be read.  [outParts] receives the number of part files the
     * engine's split writers will create (1 when the container is not split or
     * fits in a single part).
     */
    external fun nativeEstimate(uri: String, target: Int, split: Boolean, outParts: IntArray): Long

    fun buildInfo(): String = runCatching { nativeBuildInfo() }.getOrDefault("")
}
