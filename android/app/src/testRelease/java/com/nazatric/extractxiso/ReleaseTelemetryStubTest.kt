package com.nazatric.extractxiso

import com.nazatric.extractxiso.telemetry.Telemetry
import com.nazatric.extractxiso.telemetry.TelemetryChannel
import kotlinx.coroutines.EmptyCoroutineContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Release-variant guard: the shipped APK must carry the no-op telemetry
 * backend.  Compiled only for `testReleaseUnitTest`, so the debug variant's
 * full pipeline is never asserted against here.
 */
class ReleaseTelemetryStubTest {

    @Test
    fun releaseBackendIsDisabled() {
        assertFalse("release builds must not record telemetry", Telemetry.enabled)
    }

    @Test
    fun releaseCoroutineContextIsEmpty() {
        // The application scope gains no handler in release: zero overhead.
        assertEquals(EmptyCoroutineContext, Telemetry.coroutineContext())
    }

    @Test
    fun releaseChannelsStillDescribeTheReportFiles() {
        // File names live in main so both variants agree on the export
        // layout; only the debug backend writes them.
        assertEquals(3, TelemetryChannel.entries.size)
        assertTrue(TelemetryChannel.UI.fileName.startsWith("02_"))
        assertTrue(TelemetryChannel.ENGINE.fileName.startsWith("03_"))
        assertTrue(TelemetryChannel.CRASH.fileName.startsWith("04_"))
    }

    @Test
    fun loggingThroughTheFacadeIsANoOp() {
        // Must not throw and must not write anywhere.
        Telemetry.log(TelemetryChannel.UI, "should never be recorded")
        Telemetry.tap("main", "button", 1f, 2f)
        Telemetry.engine("should never be recorded")
        assertFalse(Telemetry.enabled)
    }
}
