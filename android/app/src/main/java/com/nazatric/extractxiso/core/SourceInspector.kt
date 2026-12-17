package com.nazatric.extractxiso.core

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import java.io.FileInputStream
import java.io.InputStream
import java.util.Locale

/**
 * One child row of a SAF directory query (DocumentsContract directly, never
 * DocumentFile.listFiles()).  [id] is the child's document id, used to descend
 * without any per-child lookup.
 */
data class SafChild(val id: String, val name: String, val isDir: Boolean, val size: Long)

/** Result of a recursive folder walk.  Unreadable subtrees are counted, not fatal. */
data class FolderStats(
    val fileCount: Long,
    val totalBytes: Long,
    val hasLauncher: Boolean,
    val unreadableDirs: Int,
)

/** What the fast root-level probe found. */
sealed interface RootClass {
    /** `default.xex` / `default.xbe` sits at the top level (case-insensitive). */
    data class FolderRoot(val launcher: SafChild) : RootClass

    /** GOD data parts sit at the top level (mirrors the native detector). */
    data class GodRoot(val dataPart: SafChild) : RootClass

    /** Nothing recognised: the caller must fall back to the full native walk. */
    data object UnknownRoot : RootClass
}

/**
 * Fast, crash-proof inspection of a picked source folder.
 *
 * The old flow walked the whole SAF tree (one Binder query per directory) on
 * the main thread while the engine re-walked it up to four times; a large Xbox
 * game folder froze the UI and got the process killed.  This inspector:
 *
 *  * classifies from ONE shallow DocumentsContract query over the root,
 *  * reads only the first bytes of `default.xex` (never the 14 MB payload),
 *  * counts files/bytes with a tolerant background walk that skips (and
 *    counts) unreadable subtrees instead of throwing,
 *  * is pure JVM at its core so the regression tests can simulate nested XEX
 *    folders, unreadable URIs and missing launchers without a device.
 */
object SourceInspector {

    private const val TAG = "SourceInspector"

    /** Depth/entry guards so a hostile or cyclic tree cannot spin forever. */
    const val MAX_DEPTH = 64
    const val MAX_ENTRIES = 500_000

    /** Bytes of the launcher we inspect: just enough for the magic. */
    const val HEADER_BYTES = 16

    // ------------------------------------------------------------- pure logic

    /** Classifies a root listing exactly like the native detector does. */
    fun classifyRoot(children: List<SafChild>): RootClass {
        var dataPart: SafChild? = null
        var launcher: SafChild? = null
        for (child in children) {
            if (child.isDir) continue
            val base = child.name.lowercase(Locale.ROOT)
            if (dataPart == null && base.startsWith("data") && base.length >= 8) {
                dataPart = child
            }
            if (launcher == null && (base == "default.xex" || base == "default.xbe")) {
                launcher = child
            }
        }
        // Data parts win, matching DetectFormatFromPath in the engine.
        return when {
            dataPart != null -> RootClass.GodRoot(dataPart)
            launcher != null -> RootClass.FolderRoot(launcher)
            else -> RootClass.UnknownRoot
        }
    }

    /**
     * Walks a tree through [childrenOf] (documentId -> children, null when the
     * provider refuses), counting files and bytes.  An unreadable subtree is
     * skipped and counted; it never aborts the walk and never throws.
     */
    fun walkStats(rootId: String, childrenOf: (String) -> List<SafChild>?): FolderStats {
        var fileCount = 0L
        var totalBytes = 0L
        var unreadable = 0
        var hasLauncher = false
        var entries = 0

        data class Pending(val id: String, val depth: Int)
        val queue = ArrayDeque<Pending>()
        queue.add(Pending(rootId, 0))
        val seen = HashSet<String>()

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!seen.add(current.id)) continue
            val children = try {
                childrenOf(current.id)
            } catch (t: Throwable) {
                Log.w(TAG, "listing '${current.id}' failed: ${t.javaClass.simpleName}: ${t.message}")
                null
            }
            if (children == null) {
                if (current.id != rootId) unreadable++
                continue
            }
            for (child in children) {
                entries++
                if (entries > MAX_ENTRIES) {
                    Log.w(TAG, "entry cap ($MAX_ENTRIES) reached; stopping the walk early")
                    return FolderStats(fileCount, totalBytes, hasLauncher, unreadable)
                }
                if (child.isDir) {
                    if (current.depth < MAX_DEPTH) queue.add(Pending(child.id, current.depth + 1))
                    continue
                }
                fileCount++
                totalBytes += child.size
                val base = child.name.lowercase(Locale.ROOT)
                if (base == "default.xex" || base == "default.xbe") hasLauncher = true
            }
        }
        return FolderStats(fileCount, totalBytes, hasLauncher, unreadable)
    }

    /**
     * True when the first bytes of a launcher are a real XEX/XBE header.
     * [head] is at most [HEADER_BYTES] bytes; a short or unreadable read is
     * reported as false rather than thrown.
     */
    fun headerLooksValid(name: String, head: ByteArray?): Boolean {
        if (head == null || head.size < 4) return false
        val lower = name.lowercase(Locale.ROOT)
        fun bytes(vararg codes: Int) = ByteArray(codes.size) { codes[it].toByte() }
        return when (lower) {
            "default.xex" -> {
                val xex2 = bytes('X'.code, 'E'.code, 'X'.code, '2'.code)
                val xex1 = bytes('X'.code, 'E'.code, 'X'.code, '1'.code)
                head.copyOfRange(0, 4).contentEquals(xex2) ||
                    head.copyOfRange(0, 4).contentEquals(xex1)
            }
            "default.xbe" -> {
                // XBE magic: 'X' 'B' 'E' 'H'
                val xbe = bytes('X'.code, 'B'.code, 'E'.code, 'H'.code)
                head.copyOfRange(0, 4).contentEquals(xbe)
            }
            else -> false
        }
    }

    // ------------------------------------------------------- android plumbing

    /** Root document id of a tree uri. */
    fun rootDocumentId(treeUri: String): String? = runCatching {
        DocumentsContract.getTreeDocumentId(Uri.parse(treeUri))
    }.getOrNull()

    /**
     * One shallow query over the root children of [treeUri] using
     * DocumentsContract directly (single Binder round-trip, minimal
     * projection) — never DocumentFile.listFiles().
     */
    fun rootChildren(context: Context, treeUri: String): List<SafChild>? {
        val tree = Uri.parse(treeUri) ?: return null
        val rootId = rootDocumentId(treeUri) ?: return null
        return queryChildren(context, tree, rootId)
    }

    /** Direct child query with the four columns the engine actually needs. */
    fun queryChildren(context: Context, tree: Uri, documentId: String): List<SafChild>? {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val cursor = try {
            context.contentResolver.query(uri, projection, null, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "query for '$documentId' failed: ${t.javaClass.simpleName}: ${t.message}")
            null
        } ?: return null
        return cursor.use { c ->
            val idIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val out = ArrayList<SafChild>(c.count.coerceAtLeast(0))
            while (c.moveToNext()) {
                val id = (if (idIndex >= 0) c.getString(idIndex) else null) ?: continue
                val name = (if (nameIndex >= 0) c.getString(nameIndex) else null) ?: continue
                out.add(
                    SafChild(
                        id = id,
                        name = name,
                        isDir = if (mimeIndex >= 0) {
                            c.getString(mimeIndex) == DocumentsContract.Document.MIME_TYPE_DIR
                        } else {
                            false
                        },
                        size = if (sizeIndex >= 0 && !c.isNull(sizeIndex)) c.getLong(sizeIndex) else 0L,
                    ),
                )
            }
            out
        }
    }

    /**
     * Reads only the first [HEADER_BYTES] bytes of the launcher to confirm the
     * XEX2/XBE magic — the 14+ MB payload is never touched.
     */
    fun readLauncherHeader(context: Context, treeUri: String, launcher: SafChild): ByteArray? {
        val tree = Uri.parse(treeUri) ?: return null
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, launcher.id)
        return try {
            context.contentResolver.openFileDescriptor(doc, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { stream ->
                    readUpTo(stream, HEADER_BYTES)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "header read for '${launcher.name}' failed: ${t.javaClass.simpleName}: ${t.message}")
            null
        }
    }

    /** Tolerant recursive walk of a whole tree (background stats only). */
    fun fullStats(context: Context, treeUri: String): FolderStats? {
        val tree = Uri.parse(treeUri) ?: return null
        val rootId = rootDocumentId(treeUri) ?: return null
        return walkStats(rootId) { id -> queryChildren(context, tree, id) }
    }
}

/**
 * Reads at most [limit] bytes, stopping quietly at the end of the stream.
 *
 * `InputStream.readNBytes` is a Java 9 API that only reached Android in 13
 * (API 33); using it here would have thrown NoSuchMethodError on Android 8
 * through 12 the moment someone inspected a folder.  The loop is the portable
 * equivalent, and it never reads past the header the caller asked for.
 */
internal fun readUpTo(stream: InputStream, limit: Int): ByteArray {
    val buffer = ByteArray(limit)
    var filled = 0
    while (filled < limit) {
        val read = stream.read(buffer, filled, limit - filled)
        if (read <= 0) break
        filled += read
    }
    return if (filled == limit) buffer else buffer.copyOf(filled)
}
