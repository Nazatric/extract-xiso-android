package com.nazatric.extractxiso.telemetry

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.pm.PackageInfoCompat
import com.nazatric.extractxiso.BuildConfig
import com.nazatric.extractxiso.core.AppSettings
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * The debug-only telemetry pipeline: rolling session files under
 * `filesDir/debug_logs/` (20 MB budget), a synchronous crash recorder with a
 * 100-event ring, historical exit reasons (including native tombstones) and
 * a five-file exporter that writes into the public Downloads folder through
 * MediaStore.  The release source set ships a no-op with the same name.
 */
class TelemetryImpl : TelemetryBackend {

    override val enabled: Boolean = true

    private val lock = Any()
    private lateinit var app: Application
    private lateinit var dir: File
    private val recent = ArrayDeque<String>()
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    // ------------------------------------------------------------- lifecycle

    override fun init(app: Application) {
        runCatching {
            this.app = app
            dir = File(app.filesDir, "debug_logs")
            if (!dir.mkdirs() && !dir.isDirectory) {
                Log.w(TAG, "cannot create $dir; telemetry rolling files disabled")
                return
            }
            enforceBudget()
            installCrashHandler()
            recordHistoricalExits()
            log(
                TelemetryChannel.UI,
                "=== session start v${appVersion(app)} ${BuildConfig.BUILD_TYPE} " +
                    "commit=${BuildConfig.GIT_SHA} built=${BuildConfig.BUILD_TIME} ===",
            )
            log(
                TelemetryChannel.ENGINE,
                "engine session start · cores=${Runtime.getRuntime().availableProcessors()} " +
                    "heapMax=${Runtime.getRuntime().maxMemory()}",
            )
        }.onFailure { Log.e(TAG, "telemetry init failed", it) }
    }

    // ----------------------------------------------------------------- write

    override fun log(channel: TelemetryChannel, message: String) {
        if (!::dir.isInitialized) return
        val line = "${System.currentTimeMillis()} $message\n"
        synchronized(lock) {
            rememberLocked(line)
            appendLocked(channel.fileName, line, sync = false)
        }
    }

    override fun tap(screen: String, component: String, x: Float, y: Float) {
        log(
            TelemetryChannel.UI,
            "tap $screen/$component @(${x.toInt()},${y.toInt()})",
        )
    }

    override fun coroutineContext(): CoroutineContext =
        CoroutineExceptionHandler { _, throwable ->
            recordCrash("coroutine", throwable)
        }

    // ------------------------------------------------------------ roll + fsync

    private fun rememberLocked(line: String) {
        recent.addLast(line.trimEnd())
        while (recent.size > RING_EVENTS) recent.removeFirst()
    }

    private fun appendLocked(fileName: String, text: String, sync: Boolean) {
        val target = File(dir, fileName)
        if (target.length() > SINGLE_FILE_BYTES) {
            val rotated = File(dir, "$fileName.1")
            if (rotated.exists()) rotated.delete()
            target.renameTo(rotated)
        }
        FileOutputStream(target, true).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            if (sync) out.fd.sync()
        }
        enforceBudget()
    }

    private fun enforceBudget() {
        if (!::dir.isInitialized) return
        val files = dir.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= BUDGET_BYTES) return
        files.sortedBy { it.lastModified() }.forEach { file ->
            if (total <= BUDGET_BYTES) return
            val size = file.length()
            if (file.delete()) total -= size
        }
    }

    // ---------------------------------------------------------------- crash

    private fun installCrashHandler() {
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { recordCrash(thread.name, throwable) }
                .onFailure { Log.e(TAG, "crash write failed", it) }
            val previous = previousHandler
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                throwable.printStackTrace()
            }
        }
    }

    /** Synchronously flushes stack + memory + the last 100 events to disk. */
    private fun recordCrash(source: String, throwable: Throwable) {
        if (!::dir.isInitialized) return
        synchronized(lock) {
            val text = buildString {
                append("${System.currentTimeMillis()} FATAL [$source] ${throwable.javaClass.name}: ")
                append("${throwable.message}\n")
                append(Log.getStackTraceString(throwable))
                append(memorySnapshot())
                append("-- last ${recent.size} events leading up to the crash --\n")
                recent.forEach { append(it).append('\n') }
                append("\n")
            }
            rememberLocked(text)
            appendLocked(TelemetryChannel.CRASH.fileName, text, sync = true)
        }
    }

    private fun memorySnapshot(): String {
        val runtime = Runtime.getRuntime()
        val activityManager = runCatching {
            app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }.getOrNull()
        val info = activityManager?.let {
            runCatching {
                ActivityManager.MemoryInfo().also { m -> it.getMemoryInfo(m) }
            }.getOrNull()
        }
        return buildString {
            append("-- memory --\n")
            append(
                "jvm heap max=${runtime.maxMemory()} total=${runtime.totalMemory()} " +
                    "free=${runtime.freeMemory()}\n",
            )
            if (info != null) {
                append(
                    "system total=${info.totalMem} avail=${info.availMem} lowMemory=${info.lowMemory}\n",
                )
            }
        }
    }

    private fun recordHistoricalExits() {
        // ApplicationExitInfo and getHistoricalProcessExitReasons() arrived in
        // Android 11 (API 30).  On 8.0-10 there is nothing to read, and calling
        // it would only throw NoSuchMethodError into the runCatching below.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
            val exits = manager.getHistoricalProcessExitReasons(app.packageName, 0, 10)
            for (exit in exits) {
                val reason = when (exit.reason) {
                    ApplicationExitInfo.REASON_CRASH -> "CRASH"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
                    ApplicationExitInfo.REASON_ANR -> "ANR"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
                    else -> continue
                }
                val trace = runCatching {
                    exit.traceInputStream?.use { stream -> String(stream.readBytes(), Charsets.UTF_8) }
                }.getOrNull()
                val text = buildString {
                    append("${System.currentTimeMillis()} previous exit: $reason\n")
                    append("  at=${exit.timestamp} importance=${exit.importance} ")
                    append("description=${exit.description}\n")
                    if (!trace.isNullOrEmpty()) {
                        append("  trace:\n")
                        append(trace.prependIndent("    "))
                        append("\n")
                    }
                }
                synchronized(lock) { appendLocked(TelemetryChannel.CRASH.fileName, text, sync = false) }
            }
        }.onFailure { Log.w(TAG, "exit-reason query failed: ${it.message}") }
    }

    // ---------------------------------------------------------------- export

    override fun export(context: Context, settings: AppSettings): ExportResult {
        if (!::dir.isInitialized) return ExportResult(false, 0, null, "telemetry not initialised")
        return try {
            val files = ArrayList<Pair<String, ByteArray>>(TelemetryChannel.entries.size + 2)
            files.add("01_device_and_app_info.txt" to deviceInfo(context, settings).toByteArray())
            for (channel in TelemetryChannel.entries) {
                files.add(channel.fileName to readChannel(channel.fileName))
            }
            files.add("05_logcat_dump.log" to dumpLogcat())
            val (count, location) = Downloads.write(context, files)
            log(TelemetryChannel.UI, "exported $count files to $location")
            ExportResult(true, count, location, null)
        } catch (t: Throwable) {
            Log.e(TAG, "export failed", t)
            log(TelemetryChannel.UI, "export failed: ${t.javaClass.simpleName}: ${t.message}")
            ExportResult(false, 0, null, t.message ?: t.javaClass.simpleName)
        }
    }

    private fun readChannel(fileName: String): ByteArray {
        val current = File(dir, fileName)
        val rotated = File(dir, "$fileName.1")
        val parts = listOf(rotated, current).filter { it.exists() && it.length() > 0 }
        if (parts.isEmpty()) return "(no events recorded yet)\n".toByteArray()
        return parts.fold(ByteArray(0)) { acc, file -> acc + file.readBytes() }
    }

    private fun dumpLogcat(): ByteArray {
        return try {
            val process = Runtime.getRuntime()
                .exec(arrayOf("logcat", "-d", "-v", "threadtime", "-t", "4000"))
            val output = process.inputStream.use { it.readBytes() }
            process.waitFor()
            if (output.isEmpty()) {
                "logcat empty (exit ${process.exitValue()})\n".toByteArray()
            } else {
                output
            }
        } catch (t: Throwable) {
            "logcat dump failed: ${t.javaClass.simpleName}: ${t.message}\n".toByteArray()
        }
    }

    private fun deviceInfo(context: Context, settings: AppSettings): String {
        val packageInfo = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
        // PackageInfo.longVersionCode is API 28+; the compat helper reads it
        // where it exists and falls back to versionCode on Android 8.0/8.1.
        val version = if (packageInfo != null) {
            "${packageInfo.versionName} (code ${PackageInfoCompat.getLongVersionCode(packageInfo)})"
        } else {
            "?"
        }
        val configuration = context.resources.configuration
        val night = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memory = ActivityManager.MemoryInfo()
        activityManager?.let { runCatching { it.getMemoryInfo(memory) } }
        val runtime = Runtime.getRuntime()
        val internalFree = runCatching { StatFs(context.filesDir.path).availableBytes }.getOrDefault(0L)
        val permissions = context.contentResolver.persistedUriPermissions.joinToString("\n") { grant ->
            "  ${grant.uri} read=${grant.isReadPermission} write=${grant.isWritePermission}"
        }
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
        return buildString {
            appendLine("=== device & app info ===")
            appendLine("generated: ${dateFormat.format(Date())}")
            appendLine("-- app --")
            appendLine("package: ${context.packageName}")
            appendLine("version: $version")
            appendLine("buildType: ${BuildConfig.BUILD_TYPE}")
            appendLine("gitCommit: ${BuildConfig.GIT_SHA}")
            appendLine("buildTimestamp: ${BuildConfig.BUILD_TIME}")
            appendLine("debuggable: ${(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0}")
            appendLine("-- device --")
            appendLine("manufacturer: ${Build.MANUFACTURER}")
            appendLine("model: ${Build.MODEL}")
            appendLine("brand: ${Build.BRAND}")
            appendLine("hardware: ${Build.HARDWARE}")
            appendLine("board: ${Build.BOARD}")
            if (Build.VERSION.SDK_INT >= 31) appendLine("socModel: ${Build.SOC_MODEL}")
            appendLine("abis: ${Build.SUPPORTED_ABIS.joinToString()}")
            appendLine("cpuCores: ${runtime.availableProcessors()}")
            appendLine("-- os --")
            appendLine("android: ${Build.VERSION.RELEASE} (sdk ${Build.VERSION.SDK_INT})")
            appendLine("securityPatch: ${Build.VERSION.SECURITY_PATCH}")
            appendLine("locale: ${Locale.getDefault().toLanguageTag()}")
            appendLine("timezone: ${TimeZone.getDefault().id}")
            appendLine("-- display --")
            appendLine("screenWidthDp: ${configuration.screenWidthDp}")
            appendLine("screenHeightDp: ${configuration.screenHeightDp}")
            appendLine("densityDpi: ${configuration.densityDpi}")
            appendLine("fontScale: ${configuration.fontScale}")
            appendLine("darkMode: $night")
            appendLine("-- memory & storage --")
            appendLine("systemTotal: ${memory.totalMem} systemAvail: ${memory.availMem} low: ${memory.lowMemory}")
            appendLine("jvmMax: ${runtime.maxMemory()} jvmTotal: ${runtime.totalMemory()} jvmFree: ${runtime.freeMemory()}")
            appendLine("internalFreeBytes: $internalFree")
            appendLine("-- settings --")
            appendLine(settings.toString())
            appendLine("-- persisted SAF grants --")
            appendLine(if (permissions.isEmpty()) "  (none)" else permissions)
            appendLine()
        }
    }

    private fun appVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")

    /**
     * Where the five report files land.
     *
     * Android 10+ writes into the shared Downloads folder through MediaStore,
     * which needs no permission at all.  Android 8.0 and 9 would need the
     * WRITE_EXTERNAL_STORAGE runtime permission for that, which the app has no
     * business asking for just to export logs — so there the files go to the
     * app's own external Download folder instead, which any file manager can
     * still open and which needs no permission.
     */
    private object Downloads {

        private const val FOLDER = "logs.xiso"

        /** Returns the number of files written and a human-readable location. */
        fun write(context: Context, files: List<Pair<String, ByteArray>>): Pair<Int, String> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                return writeToSharedDownloads(context, files) to "Download/$FOLDER/"
            }
            val target = appDownloadDir(context)
            if (!target.mkdirs() && !target.isDirectory) {
                throw IllegalStateException("Cannot create ${target.absolutePath}")
            }
            for ((name, bytes) in files) {
                File(target, name).writeBytes(bytes)
            }
            return files.size to target.absolutePath
        }

        private fun appDownloadDir(context: Context): File {
            // getExternalFilesDir() can be null when no external volume is
            // mounted; internal storage is a fine place for a shared zip.
            val root = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: File(context.filesDir, "Download")
            return File(root, FOLDER)
        }

        @RequiresApi(Build.VERSION_CODES.Q)
        private fun writeToSharedDownloads(
            context: Context,
            files: List<Pair<String, ByteArray>>,
        ): Int {
            val resolver = context.contentResolver
            var count = 0
            for ((name, bytes) in files) {
                deleteExisting(resolver, name)
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("MediaStore insert failed for $name")
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("Cannot open $uri for $name")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                count++
            }
            return count
        }

        @RequiresApi(Build.VERSION_CODES.Q)
        private fun deleteExisting(resolver: ContentResolver, name: String) {
            runCatching {
                val selection = "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND " +
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
                val args = arrayOf(name, "%" + Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER + "%")
                resolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.MediaColumns._ID),
                    selection,
                    args,
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        resolver.delete(
                            android.content.ContentUris.withAppendedId(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                id,
                            ),
                            null,
                            null,
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val TAG = "Telemetry"

        /** Rolling budget across every file in debug_logs/. */
        const val BUDGET_BYTES = 20L * 1024 * 1024

        /** Per-file size before rotating to `<name>.1`. */
        const val SINGLE_FILE_BYTES = 5L * 1024 * 1024

        /** Events kept in memory for the crash report. */
        const val RING_EVENTS = 100
    }
}
