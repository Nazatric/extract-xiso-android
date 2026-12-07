package com.nazatric.extractxiso

import com.nazatric.extractxiso.core.RootClass
import com.nazatric.extractxiso.core.SafChild
import com.nazatric.extractxiso.core.SourceInspector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the XEX folder selection crash: the inspector must
 * classify and walk a realistic Xbox 360 game folder without ever touching
 * the main thread, never throw on unreadable entries, and never load more
 * than a header's worth of launcher bytes.
 */
class SourceInspectorTest {

    private fun file(id: String, name: String, size: Long) = SafChild(id, name, isDir = false, size = size)
    private fun dir(id: String, name: String) = SafChild(id, name, isDir = true, size = 0)

    /**
     * The exact layout from the on-device repro:
     * WOB/game with $SystemUpdate, movies, packs, sound, default.xex
     * (14.53 MB), amalga.toc, game_shared.ini, README.md.
     */
    private fun nestedXexRoot(): List<SafChild> = listOf(
        dir("root/sys", "\$SystemUpdate"),
        dir("root/movies", "movies"),
        dir("root/packs", "packs"),
        dir("root/sound", "sound"),
        file("root/default.xex", "default.xex", 14_530_000L),
        file("root/amalga.toc", "amalga.toc", 2_048L),
        file("root/game_shared.ini", "game_shared.ini", 11L),
        file("root/README.md", "README.md", 512L),
    )

    private fun nestedChildrenOf(): (String) -> List<SafChild>? {
        val trees = mapOf(
            "root" to nestedXexRoot(),
            "root/sys" to listOf(file("root/sys/setup.exe", "setup.exe", 100L)),
            "root/movies" to listOf(file("root/movies/intro.mp4", "intro.mp4", 5_000L)),
            "root/packs" to listOf(file("root/packs/pack01", "pack01", 2_000L)),
            "root/sound" to listOf(file("root/sound/theme.wav", "theme.wav", 3_000L)),
        )
        return { id -> trees[id] }
    }

    // ------------------------------------------------------------- classification

    @Test
    fun nestedXexFolderClassifiesAsFolder() {
        val root = SourceInspector.classifyRoot(nestedXexRoot())
        assertTrue("expected FolderRoot, got $root", root is RootClass.FolderRoot)
        assertEquals("default.xex", (root as RootClass.FolderRoot).launcher.name)
    }

    @Test
    fun launcherMatchIsCaseInsensitive() {
        val children = listOf(file("root/DX", "Default.XEX", 1_000L))
        val root = SourceInspector.classifyRoot(children)
        assertTrue(root is RootClass.FolderRoot)
        assertEquals("Default.XEX", (root as RootClass.FolderRoot).launcher.name)
    }

    @Test
    fun defaultXbeClassifiesAsFolder() {
        val children = listOf(file("root/x", "DEFAULT.XBE", 900L))
        assertTrue(SourceInspector.classifyRoot(children) is RootClass.FolderRoot)
    }

    @Test
    fun godDataPartsWinOverLauncher() {
        // Matches DetectFormatFromPath: data parts are checked first.
        val children = listOf(
            file("root/d0", "data0000.ext", 4_096L),
            file("root/dx", "default.xex", 1_000L),
        )
        val root = SourceInspector.classifyRoot(children)
        assertTrue("expected GodRoot, got $root", root is RootClass.GodRoot)
    }

    @Test
    fun missingLauncherClassifiesAsUnknownAndDoesNotThrow() {
        val children = listOf(
            dir("root/a", "docs"),
            file("root/b", "notes.txt", 10L),
        )
        assertEquals(RootClass.UnknownRoot, SourceInspector.classifyRoot(children))
    }

    @Test
    fun emptyRootClassifiesAsUnknown() {
        assertEquals(RootClass.UnknownRoot, SourceInspector.classifyRoot(emptyList()))
    }

    // -------------------------------------------------------------------- walk

    @Test
    fun fullWalkCountsNestedFilesAndBytes() {
        val stats = SourceInspector.walkStats("root", nestedChildrenOf())
        // 4 root files + one file in each of the four subfolders.
        assertEquals(8L, stats.fileCount)
        assertEquals(
            14_530_000L + 2_048L + 11L + 512L + 100L + 5_000L + 2_000L + 3_000L,
            stats.totalBytes,
        )
        assertTrue(stats.hasLauncher)
        assertEquals(0, stats.unreadableDirs)
    }

    @Test
    fun unreadableSubfolderIsSkippedNotFatal() {
        val children = nestedChildrenOf()
        val stats = SourceInspector.walkStats("root") { id ->
            if (id == "root/movies") null else children(id)
        }
        assertEquals(7L, stats.fileCount)
        assertEquals(1, stats.unreadableDirs)
        assertTrue(stats.hasLauncher)
    }

    @Test
    fun throwingProviderIsCaughtAndCounted() {
        val children = nestedChildrenOf()
        val stats = SourceInspector.walkStats("root") { id ->
            if (id == "root/sound") throw SecurityException("unreadable entry") else children(id)
        }
        assertEquals(7L, stats.fileCount)
        assertEquals(1, stats.unreadableDirs)
    }

    @Test
    fun unreadableRootReturnsZeroStatsWithoutThrowing() {
        val stats = SourceInspector.walkStats("root") { null }
        assertEquals(0L, stats.fileCount)
        assertEquals(0L, stats.totalBytes)
        assertEquals(0, stats.unreadableDirs) // the root is not "an unreadable subdir"
    }

    @Test
    fun missingDefaultXexWalkStillWorks() {
        val trees = mapOf("root" to listOf(file("root/n", "notes.txt", 42L)))
        val stats = SourceInspector.walkStats("root") { trees[it] }
        assertEquals(1L, stats.fileCount)
        assertEquals(42L, stats.totalBytes)
        assertFalse(stats.hasLauncher)
    }

    @Test
    fun cyclicTreeTerminatesInsteadOfSpinning() {
        // A provider that hands the root back as its own child must not hang.
        val cycles: (String) -> List<SafChild>? = { listOf(dir("root", "loop")) }
        val stats = SourceInspector.walkStats("root", cycles)
        assertEquals(0L, stats.fileCount)
    }

    @Test
    fun walkDepthIsCapped() {
        // A 500-deep chain: the walk must stop at MAX_DEPTH, not recurse forever.
        fun chain(depth: Int): (String) -> List<SafChild>? {
            return { id ->
                if (id == "root") listOf(dir("d1", "d1"))
                else {
                    val n = id.drop(1).toIntOrNull() ?: 0
                    if (n >= depth) listOf(file("f$n", "deep.bin", 1L))
                    else listOf(dir("d${n + 1}", "d${n + 1}"))
                }
            }
        }
        val stats = SourceInspector.walkStats("root", chain(500))
        // Depth cap reached before the file: no crash, no unbounded work.
        assertTrue("walk must terminate under the depth cap", stats.fileCount == 0L)
    }

    // ----------------------------------------------------------------- header

    @Test
    fun xex2HeaderIsValid() {
        val head = "XEX2".toByteArray() + ByteArray(12)
        assertTrue(SourceInspector.headerLooksValid("default.xex", head))
        assertTrue(SourceInspector.headerLooksValid("Default.XEX", head))
    }

    @Test
    fun xex1HeaderIsValid() {
        val head = "XEX1".toByteArray()
        assertTrue(SourceInspector.headerLooksValid("default.xex", head))
    }

    @Test
    fun xbeHeaderIsValid() {
        val head = "XBEH".toByteArray() + ByteArray(12)
        assertTrue(SourceInspector.headerLooksValid("default.xbe", head))
    }

    @Test
    fun garbageOrMissingHeaderIsRejectedWithoutThrowing() {
        assertFalse(SourceInspector.headerLooksValid("default.xex", null))
        assertFalse(SourceInspector.headerLooksValid("default.xex", ByteArray(0)))
        assertFalse(SourceInspector.headerLooksValid("default.xex", "NOPE".toByteArray()))
        assertFalse(SourceInspector.headerLooksValid("random.bin", "XEX2".toByteArray()))
    }
}
