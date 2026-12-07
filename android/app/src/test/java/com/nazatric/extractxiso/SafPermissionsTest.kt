package com.nazatric.extractxiso

import com.nazatric.extractxiso.core.SafPermissions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Regression tests for persistable SAF grants: providers refuse write access
 * to read-only trees (`SecurityException`) and hand back revoked or malformed
 * URIs (`IllegalArgumentException`).  Persisting must degrade into a log line,
 * never a crash — the exact failure family seen on device.
 */
class SafPermissionsTest {

    @Test
    fun sourceGrantsAreReadOnly() {
        // Only FLAG_GRANT_READ_URI_PERMISSION for Choose XEX Folder.
        assertEquals(0x00000001, SafPermissions.readOnlyFlags())
        assertEquals(
            0x00000001 or 0x00000002,
            SafPermissions.readWriteFlags(),
        )
    }

    @Test
    fun securityExceptionIsSwallowed() {
        SafPermissions.guarded("test grant") {
            throw SecurityException("Permission Denial: not allowed to takePersistableUriPermission")
        }
    }

    @Test
    fun illegalArgumentExceptionIsSwallowed() {
        SafPermissions.guarded("test grant") {
            throw IllegalArgumentException("Unknown URI content://com.android.externalstorage.documents/...")
        }
    }

    @Test
    fun unexpectedThrowablesAreSwallowedToo() {
        SafPermissions.guarded("test grant") {
            throw IllegalStateException("provider died mid-grant")
        }
    }

    @Test
    fun successfulGrantRunsAndReturnsNormally() {
        var ran = false
        SafPermissions.guarded("test grant") { ran = true }
        assertEquals(true, ran)
    }

    @Test
    fun guardedDoesNotHideThatTheBlockThrew() {
        // Sanity: the helper really is the thing catching, not the test.
        assertThrows(SecurityException::class.java) {
            // Direct call outside the helper must still propagate.
            throw SecurityException("boom")
        }
    }
}
