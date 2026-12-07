package com.nazatric.extractxiso

import com.nazatric.extractxiso.core.DestinationSelection
import com.nazatric.extractxiso.core.OutputKind
import com.nazatric.extractxiso.core.OutputResolver
import com.nazatric.extractxiso.core.OverwritePolicy
import com.nazatric.extractxiso.core.QueueItem
import com.nazatric.extractxiso.core.SourceSelection
import com.nazatric.extractxiso.core.StorageBridgeHolder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OutputResolverTest {

    private var existing = mutableSetOf<String>()

    private fun item(target: OutputKind, policy: OverwritePolicy) = QueueItem(
        id = "id",
        source = SourceSelection.Document("content://doc/game.iso", "game.iso"),
        destination = DestinationSelection("content://tree/out", "Out"),
        target = target,
        baseName = "game",
        overwrite = policy,
    )

    @Before
    fun installFake() {
        existing = mutableSetOf()
        StorageBridgeHolder.testNames = { name -> existing.contains(name) }
    }

    @After
    fun removeFake() {
        StorageBridgeHolder.testNames = null
    }

    @Test
    fun `no clash keeps the name`() {
        val result = OutputResolver.resolve(item(OutputKind.Iso, OverwritePolicy.Ask))
        assertEquals("game", result.baseName)
        assertNull(result.error)
        assertTrue(!result.skip)
    }

    @Test
    fun `resolved item carries the renamed base name`() {
        existing.add("game.1.iso")
        val original = item(OutputKind.Iso, OverwritePolicy.Rename)
        val result = OutputResolver.resolve(original)
        assertEquals("game (2)", result.item.baseName)
        assertEquals("game (2)", result.baseName)
        assertEquals(original.id, result.item.id)
    }

    @Test
    fun `ask refuses to clobber and explains why`() {
        existing.add("game.1.iso")
        val result = OutputResolver.resolve(item(OutputKind.Iso, OverwritePolicy.Ask))
        assertNotNull(result.error)
        assertTrue(result.error!!.contains("game.1.iso"))
    }

    @Test
    fun `skip marks the job as skipped`() {
        existing.add("game.1.iso")
        val result = OutputResolver.resolve(item(OutputKind.Iso, OverwritePolicy.Skip))
        assertTrue(result.skip)
        assertNull(result.error)
    }

    @Test
    fun `overwrite keeps the original name`() {
        existing.add("game.1.iso")
        val result = OutputResolver.resolve(item(OutputKind.Iso, OverwritePolicy.Overwrite))
        assertEquals("game", result.baseName)
        assertNull(result.error)
        assertTrue(!result.skip)
    }

    @Test
    fun `rename finds the first free suffix`() {
        existing.add("game.1.iso")
        existing.add("game (2).1.iso")
        val result = OutputResolver.resolve(item(OutputKind.Iso, OverwritePolicy.Rename))
        assertEquals("game (3)", result.baseName)
    }

    @Test
    fun `zar and god use their own clash names`() {
        assertEquals(listOf("game.zar"), OutputResolver.producedNames("game", OutputKind.Zar, true))
        assertEquals(
            listOf("00007000/game", "00007000/game.data"),
            OutputResolver.producedNames("game", OutputKind.God, true),
        )
        assertEquals(
            listOf("00005000/game", "00005000/game.data"),
            OutputResolver.producedNames("game", OutputKind.God, false),
        )
        // A GOD clash is detected on the header file, not only on the payload.
        existing.add("00007000/game")
        val result = OutputResolver.resolve(item(OutputKind.God, OverwritePolicy.Rename))
        assertEquals("game (2)", result.baseName)
    }

    @Test
    fun `multi part iso names each part`() {
        assertEquals(
            listOf("game.1.iso", "game.2.iso", "game.3.iso"),
            OutputResolver.producedNames("game", OutputKind.Iso, true, parts = 3),
        )
        // Extraction creates one folder (the engine's `root` is the base name),
        // whatever the part count of the containers would have been.
        assertEquals(
            listOf("game"),
            OutputResolver.producedNames("game", OutputKind.Extract, true, parts = 3),
        )
    }

    @Test
    fun `splitting a second part is detected as a clash`() {
        // The engine cuts at 4080 MiB, so a large image produces "game.2.iso"
        // while part one is untouched.  The plan must know that.
        val names = OutputResolver.producedNames("game", OutputKind.Iso, true, parts = 2)
        assertEquals(listOf("game.1.iso", "game.2.iso"), names)
        existing.add("game.2.iso")
        val result = OutputResolver.resolve(
            item(OutputKind.Iso, OverwritePolicy.Rename).copy(split = true, parts = 2),
        )
        assertEquals("game (2)", result.baseName)
    }

    @Test
    fun `only single container images are splittable`() {
        assertTrue(OutputKind.Iso.isSplittable)
        assertTrue(OutputKind.Cci.isSplittable)
        assertTrue(OutputKind.Cso.isSplittable)
        assertTrue(!OutputKind.God.isSplittable)
        assertTrue(!OutputKind.Zar.isSplittable)
        assertTrue(!OutputKind.Extract.isSplittable)
    }

    @Test
    fun `extract clashes on the folder name`() {
        existing.add("game")
        val result = OutputResolver.resolve(item(OutputKind.Extract, OverwritePolicy.Skip))
        assertTrue(result.skip)
    }
}
