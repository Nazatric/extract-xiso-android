package com.nazatric.extractxiso.core

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.util.Log

/**
 * Persistable SAF grants, hardened against the ways they fail on real
 * devices: providers that refuse write access to a read-only tree
 * (`SecurityException`), malformed or revoked URIs
 * (`IllegalArgumentException`), and anything else the platform decides to
 * throw.  Nothing here ever propagates — a failed grant degrades into a log
 * line, never a crash.
 */
object SafPermissions {

    private const val TAG = "SafPermissions"

    /** Read-only grant for source trees (Choose XEX Folder, picked documents). */
    fun readOnlyFlags(): Int = Intent.FLAG_GRANT_READ_URI_PERMISSION

    /** Read + write grant for destination trees the engine writes into. */
    fun readWriteFlags(): Int =
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    /**
     * Runs [block] swallowing every platform failure mode.  Extracted as the
     * testable core so the JVM tests can simulate `SecurityException` /
     * `IllegalArgumentException` without a device or a Uri instance.
     */
    fun guarded(label: String, block: () -> Unit) {
        try {
            block()
        } catch (e: SecurityException) {
            Log.w(TAG, "persistable grant refused ($label): ${e.message}")
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "persistable grant invalid ($label): ${e.message}")
        } catch (t: Throwable) {
            Log.e(TAG, "persistable grant failed ($label)", t)
        }
    }

    /**
     * Calls [take] (normally `contentResolver::takePersistableUriPermission`)
     * swallowing the platform's failure modes — a failed grant degrades into a
     * log line, never a crash.
     */
    fun takePersistable(take: (Uri, Int) -> Unit, uri: Uri, flags: Int) {
        guarded("$uri flags=$flags") { take(uri, flags) }
    }

    /** Convenience wrapper over a [ContentResolver]. */
    fun takePersistable(resolver: ContentResolver, uri: Uri, flags: Int) {
        takePersistable({ u, f -> resolver.takePersistableUriPermission(u, f) }, uri, flags)
    }

    /** Read-only source grant (never forces write onto a source tree). */
    fun persistSource(resolver: ContentResolver, uri: Uri) {
        takePersistable(resolver, uri, readOnlyFlags())
    }

    /** Read + write destination grant. */
    fun persistDestination(resolver: ContentResolver, uri: Uri) {
        takePersistable(resolver, uri, readWriteFlags())
    }
}
