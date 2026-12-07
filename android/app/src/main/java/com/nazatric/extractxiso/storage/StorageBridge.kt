package com.nazatric.extractxiso.storage

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * The single native -> Kotlin entry point for storage.
 *
 * The C++ engine hands every SAF operation to [invoke], which is resolved once
 * from `native/src/android/android_platform.cpp`.  Operation codes must stay in
 * sync with `StorageOp` in `android_platform.h`.
 *
 * All methods are synchronous on the caller (a background worker thread) and
 * return plain JVM types: Int file descriptors, Boolean, Long, String or
 * Array<String> with `\u0001` separated listing fields.
 */
class StorageBridge(context: Context) {

    private val appContext: Context = context.applicationContext
    private val resolver: ContentResolver = appContext.contentResolver

    /**
     * Hot-path cache of resolved SAF children: parent document URI + name ->
     * child document URI.  Every output file re-walks its directory path, and
     * without this each segment cost a full child listing query.  Entries are
     * invalidated whenever the tree itself changes (create/delete) and the
     * open path retries once without the cache if a provider hands back a
     * stale id, so correctness never depends on the cache.
     */
    private val childCache = ConcurrentHashMap<String, Uri>()

    private fun cacheKey(parent: Uri, name: String): String =
        parent.toString() + '\u0000' + name

    private fun invalidateCache() {
        childCache.clear()
    }

    @Suppress("unused") // called from native code
    fun invoke(op: Int, a: String?, b: String?, c: Long): Any? = try {
        when (op) {
            OP_OPEN_READER -> openDocument(a!!, write = false)
            OP_OPEN_WRITER -> openDocument(a!!, write = true)
            OP_OPEN_TREE_FILE -> openTreeFile(a!!, b!!, write = false)
            OP_OPEN_TREE_FILE_WRITE -> openTreeFile(a!!, b!!, write = true)
            OP_CREATE_DOC -> createDocument(a!!, b!!, c)
            OP_MAKE_DIRS -> makeDirs(a!!, b!!)
            OP_EXISTS -> documentExists(a!!, b!!)
            OP_DELETE -> delete(a!!, b!!)
            OP_LIST_TREE -> listTree(a!!)
            OP_SUB_TREE -> subTree(a!!, b!!)
            OP_DISPLAY_NAME -> displayName(a!!)
            OP_FREE_SPACE -> freeSpace(a!!)
            OP_BASE_NAME -> baseName(a!!)
            else -> {
                Log.w(TAG, "unknown storage op $op")
                null
            }
        }
    } catch (t: Throwable) {
        Log.e(TAG, "storage op $op failed: ${t.javaClass.simpleName}: ${t.message}")
        null
    }

    /** Public existence check used before a job writes (overwrite policy). */
    fun exists(treeUri: String, path: String): Boolean =
        runCatching { documentExists(treeUri, path) }.getOrDefault(false)

    // ------------------------------------------------------------------ files

    private fun openDocument(uriString: String, write: Boolean): Int {
        val descriptor = resolver.openFileDescriptor(Uri.parse(uriString), if (write) "rw" else "r")
            ?: return -1
        return descriptor.detachFd()
    }

    private fun openTreeFile(treeUri: String, path: String, write: Boolean): Int {
        val tree = Uri.parse(treeUri)
        val mode = if (write) "rw" else "r"
        var uri = resolveInTree(tree, path, create = false) ?: return -1
        var descriptor = runCatching { resolver.openFileDescriptor(uri, mode) }.getOrNull()
        if (descriptor == null) {
            // The cached child id may be stale (provider recreated the file):
            // drop the cache and resolve once more before giving up.
            invalidateCache()
            uri = resolveInTree(tree, path, create = false) ?: return -1
            descriptor = runCatching { resolver.openFileDescriptor(uri, mode) }.getOrNull()
                ?: return -1
        }
        return descriptor.detachFd()
    }

    // sizeHint is part of the native CREATE_DOC op contract; SAF providers do
    // their own space reservation, so it is not used here.
    @Suppress("UNUSED_PARAMETER")
    private fun createDocument(treeUri: String, path: String, sizeHint: Long): Int {
        val tree = Uri.parse(treeUri)
        val parentPath = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        val parent = if (parentPath.isEmpty()) {
            DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        } else {
            resolveInTree(tree, parentPath, create = true) ?: return -1
        }
        existingChild(parent, name)?.let { existing ->
            runCatching { DocumentsContract.deleteDocument(resolver, existing) }
        }
        val created = DocumentsContract.createDocument(
            resolver,
            parent,
            "application/octet-stream",
            name,
        ) ?: return -1
        // The tree changed: cached ids for this parent are no longer trusted.
        invalidateCache()
        childCache[cacheKey(parent, name)] = created
        val descriptor = resolver.openFileDescriptor(created, "rw") ?: return -1
        return descriptor.detachFd()
    }

    private fun makeDirs(treeUri: String, path: String): Boolean {
        if (path.isEmpty()) return true
        return resolveInTree(Uri.parse(treeUri), path, create = true) != null
    }

    private fun documentExists(treeUri: String, path: String): Boolean {
        if (path.isEmpty()) return true
        return resolveInTree(Uri.parse(treeUri), path, create = false) != null
    }

    private fun delete(treeUri: String, path: String): Boolean {
        val uri = resolveInTree(Uri.parse(treeUri), path, create = false) ?: return true
        val removed = runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            .getOrDefault(false)
        if (removed) invalidateCache()
        return removed
    }

    // ------------------------------------------------------------------- trees

    private fun listTree(treeUri: String): Array<String> {
        val uri = Uri.parse(treeUri)
        val rootId = DocumentsContract.getTreeDocumentId(uri)
        val out = ArrayList<String>(512)
        walk(uri, rootId, "", out, 0)
        return out.toTypedArray()
    }

    private fun walk(
        treeUri: Uri,
        documentId: String,
        prefix: String,
        out: ArrayList<String>,
        depth: Int,
    ) {
        if (depth > 64) return
        val children = queryChildren(treeUri, documentId) ?: return
        for (child in children) {
            val path = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
            out.add("$path\u0001${child.size}\u0001${if (child.isDir) "d" else "f"}")
            if (child.isDir) walk(treeUri, child.id, path, out, depth + 1)
        }
    }

    private fun subTree(treeUri: String, path: String): String? {
        val tree = Uri.parse(treeUri)
        val uri = resolveInTree(tree, path, create = false) ?: return null
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        return DocumentsContract.buildTreeDocumentUri(tree.authority, id)?.toString()
    }

    // ----------------------------------------------------------------- helpers

    private fun resolveInTree(tree: Uri, path: String, create: Boolean): Uri? {
        var documentId = DocumentsContract.getTreeDocumentId(tree)
        for (segment in path.split('/').filter { it.isNotEmpty() }) {
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
            val child = existingChild(parent, segment)
            documentId = when {
                child != null -> DocumentsContract.getDocumentId(child)
                create -> {
                    val created = DocumentsContract.createDocument(
                        resolver,
                        parent,
                        DocumentsContract.Document.MIME_TYPE_DIR,
                        segment,
                    ) ?: DocumentsContract.createDocument(
                        resolver,
                        parent,
                        "application/octet-stream",
                        segment,
                    ) ?: return null
                    DocumentsContract.getDocumentId(created)
                }
                else -> return null
            }
        }
        return DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
    }

    private fun existingChild(parent: Uri, name: String): Uri? {
        childCache[cacheKey(parent, name)]?.let { cached -> return cached }
        val parentId = runCatching { DocumentsContract.getDocumentId(parent) }.getOrNull() ?: return null
        val children = queryChildren(parent, parentId) ?: return null
        val match = children.firstOrNull { it.name == name } ?: return null
        val uri = DocumentsContract.buildDocumentUriUsingTree(parent, match.id)
        childCache[cacheKey(parent, name)] = uri
        return uri
    }

    private data class Child(val id: String, val name: String, val isDir: Boolean, val size: Long)

    private fun queryChildren(treeOrDoc: Uri, documentId: String): List<Child>? {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeOrDoc, documentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val cursor: Cursor = runCatching { resolver.query(uri, projection, null, null, null) }
            .getOrNull() ?: return null
        cursor.use { c ->
            val out = ArrayList<Child>(c.count)
            val idIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            while (c.moveToNext()) {
                val childId = c.getString(idIndex) ?: continue
                val childName = c.getString(nameIndex) ?: continue
                out.add(
                    Child(
                        id = childId,
                        name = childName,
                        isDir = c.getString(mimeIndex) == DocumentsContract.Document.MIME_TYPE_DIR,
                        size = if (c.isNull(sizeIndex)) 0L else c.getLong(sizeIndex),
                    ),
                )
            }
            return out
        }
    }

    private fun displayName(uriString: String): String {
        val uri = Uri.parse(uriString)
        val fromProvider = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        if (!fromProvider.isNullOrEmpty()) return fromProvider
        if (DocumentsContract.isDocumentUri(appContext, uri) || DocumentsContract.isTreeUri(uri)) {
            val id = runCatching {
                if (DocumentsContract.isTreeUri(uri)) {
                    DocumentsContract.getTreeDocumentId(uri)
                } else {
                    DocumentsContract.getDocumentId(uri)
                }
            }.getOrNull()
            if (!id.isNullOrEmpty()) {
                val tail = id.substringAfterLast(':')
                return tail.ifEmpty { id }
            }
        }
        return uri.lastPathSegment ?: uriString
    }

    private fun baseName(uriString: String): String = displayName(uriString).substringAfterLast('/')

    /**
     * Free space of the volume that holds the selection.
     *
     * SAF does not expose statvfs, so this measures the primary shared storage
     * volume, which is where document trees live on stock Android.  Removing
     * the estimator entirely would let a conversion run out of space halfway
     * through, so a conservative figure is better than none.
     */
    private fun freeSpace(@Suppress("UNUSED_PARAMETER") uriString: String): Long {
        val candidates = buildList {
            add(Environment.getExternalStorageDirectory())
            add(appContext.getExternalFilesDir(null))
            add(appContext.filesDir)
        }
        for (file in candidates) {
            if (file == null) continue
            val stats = runCatching { StatFs(file.absolutePath) }.getOrNull() ?: continue
            val available = runCatching { stats.availableBytes }.getOrDefault(0L)
            if (available > 0) return available
        }
        return 0L
    }

    private companion object {
        const val TAG = "StorageBridge"

        const val OP_OPEN_READER = 1
        const val OP_OPEN_WRITER = 2
        const val OP_OPEN_TREE_FILE = 3
        const val OP_CREATE_DOC = 4
        const val OP_MAKE_DIRS = 5
        const val OP_EXISTS = 6
        const val OP_DELETE = 7
        const val OP_LIST_TREE = 8
        const val OP_SUB_TREE = 9
        const val OP_DISPLAY_NAME = 10
        const val OP_FREE_SPACE = 11
        const val OP_BASE_NAME = 12
        const val OP_OPEN_TREE_FILE_WRITE = 13
    }
}
