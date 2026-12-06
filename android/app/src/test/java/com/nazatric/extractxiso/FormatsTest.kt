package com.nazatric.extractxiso

import com.nazatric.extractxiso.core.Compatibility
import com.nazatric.extractxiso.core.CompressionLevel
import com.nazatric.extractxiso.core.OutputKind
import com.nazatric.extractxiso.core.OverwritePolicy
import com.nazatric.extractxiso.core.SourceKind
import com.nazatric.extractxiso.core.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatsTest {

    @Test
    fun `source kinds decode the native codes`() {
        assertEquals(SourceKind.Unknown, SourceKind.fromCode(0))
        assertEquals(SourceKind.Iso, SourceKind.fromCode(1))
        assertEquals(SourceKind.God, SourceKind.fromCode(2))
        assertEquals(SourceKind.Cci, SourceKind.fromCode(3))
        assertEquals(SourceKind.Cso, SourceKind.fromCode(4))
        assertEquals(SourceKind.Zar, SourceKind.fromCode(5))
        assertEquals(SourceKind.Folder, SourceKind.fromCode(6))
        assertEquals(SourceKind.Unknown, SourceKind.fromCode(99))
    }

    @Test
    fun `output kinds decode the native codes`() {
        assertEquals(OutputKind.Extract, OutputKind.fromCode(0))
        assertEquals(OutputKind.Iso, OutputKind.fromCode(1))
        assertEquals(OutputKind.God, OutputKind.fromCode(2))
        assertEquals(OutputKind.Cci, OutputKind.fromCode(3))
        assertEquals(OutputKind.Cso, OutputKind.fromCode(4))
        assertEquals(OutputKind.Zar, OutputKind.fromCode(5))
    }

    @Test
    fun `compression levels are stable`() {
        assertEquals(CompressionLevel.Fast, CompressionLevel.fromCode(1))
        assertEquals(CompressionLevel.Balanced, CompressionLevel.fromCode(2))
        assertEquals(CompressionLevel.Maximum, CompressionLevel.fromCode(3))
    }

    @Test
    fun `overwrite policies round trip through their stored name`() {
        for (policy in OverwritePolicy.entries) {
            assertEquals(policy, OverwritePolicy.fromName(policy.name))
        }
        assertEquals(OverwritePolicy.Ask, OverwritePolicy.fromName(null))
        assertEquals(OverwritePolicy.Ask, OverwritePolicy.fromName("nonsense"))
    }

    @Test
    fun `every image source supports all six targets`() {
        val imageSources = listOf(SourceKind.Iso, SourceKind.God, SourceKind.Cci, SourceKind.Cso, SourceKind.Zar)
        for (source in imageSources) {
            assertEquals(6, Compatibility.targetsFor(source).size)
            for (target in OutputKind.entries) {
                assertTrue("$source -> $target", Compatibility.supports(source, target))
            }
        }
    }

    @Test
    fun `folder sources cannot extract but can pack`() {
        assertEquals(5, Compatibility.targetsFor(SourceKind.Folder).size)
        assertFalse(Compatibility.supports(SourceKind.Folder, OutputKind.Extract))
        assertTrue(Compatibility.supports(SourceKind.Folder, OutputKind.Iso))
    }

    @Test
    fun `unknown sources support nothing`() {
        assertTrue(Compatibility.targetsFor(SourceKind.Unknown).isEmpty())
        assertFalse(Compatibility.supports(SourceKind.Unknown, OutputKind.Iso))
    }

    @Test
    fun `helper text is always short and never empty`() {
        for (source in SourceKind.entries) {
            for (target in OutputKind.entries) {
                val text = Compatibility.helperText(source, target)
                assertTrue(text.isNotBlank())
                assertTrue("helper too long: $text", text.length < 110)
            }
        }
    }

    @Test
    fun `theme labels stay short enough for a three way group`() {
        for (mode in ThemeMode.entries) {
            assertTrue(mode.label.length <= 6)
        }
    }
}
