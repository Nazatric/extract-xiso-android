package com.nazatric.extractxiso

import com.nazatric.extractxiso.core.CompressionLevel
import com.nazatric.extractxiso.core.DestinationSelection
import com.nazatric.extractxiso.core.OutputKind
import com.nazatric.extractxiso.core.OverwritePolicy
import com.nazatric.extractxiso.core.QueueItem
import com.nazatric.extractxiso.core.QueueRepository
import com.nazatric.extractxiso.core.QueueStatus
import com.nazatric.extractxiso.core.SourceSelection
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The queue must come back identical after a process restart, and anything that
 * was mid-flight must be marked as interrupted rather than silently lost.
 */
class QueueRepositoryTest {

    @get:Rule
    val folder = TemporaryFolder()

    // A path that does not exist yet, like the app's own queue file on first
    // launch: the repository must create it, not require it.
    private fun repository(): QueueRepository =
        QueueRepository(File(folder.root, QueueRepository.QUEUE_FILE_NAME))

    private fun documentItem(name: String) = QueueItem(
        id = name,
        source = SourceSelection.Document("content://doc/$name", "$name.iso"),
        destination = DestinationSelection("content://tree/out", "Out"),
        target = OutputKind.Iso,
        baseName = name,
    )

    @Test
    fun `round trip keeps every field`() = runTest {
        val repo = repository()
        val items = listOf(
            QueueItem(
                id = "a",
                source = SourceSelection.Document("content://doc/a", "a.iso"),
                destination = DestinationSelection("content://tree/out", "Out"),
                target = OutputKind.Cci,
                baseName = "a",
                compression = CompressionLevel.Maximum,
                split = true,
                scrub = false,
                skipSystemUpdate = true,
                verify = false,
                xbox360 = false,
                overwrite = OverwritePolicy.Rename,
                status = QueueStatus.Done,
                message = "verified",
                outputs = listOf("a.1.cci"),
            ),
            QueueItem(
                id = "b",
                source = SourceSelection.Folder("content://tree/game", "game"),
                destination = DestinationSelection("content://tree/out", "Out"),
                target = OutputKind.God,
                baseName = "game",
            ),
        )
        repo.replace(items)

        // A second repository over the same file is what a fresh process sees.
        val reloaded = repository()
        reloaded.load()
        assertEquals(items.size, reloaded.items.value.size)
        val first = reloaded.items.value[0]
        assertEquals(
            items[0].copy(status = QueueStatus.Done),
            first,
        )
        assertEquals(SourceSelection.Folder("content://tree/game", "game"), reloaded.items.value[1].source)
        assertEquals(OutputKind.God, reloaded.items.value[1].target)
    }

    @Test
    fun `interrupted jobs are marked interrupted on reload`() = runTest {
        val repo = repository()
        val item = documentItem("a")
        repo.replace(
            listOf(
                item.copy(status = QueueStatus.Running),
                item.copy(id = "b", status = QueueStatus.Verifying),
                item.copy(id = "c", status = QueueStatus.Waiting),
            ),
        )

        val reloaded = repository()
        reloaded.load()
        val restored = reloaded.items.value.associateBy { it.id }
        assertEquals(QueueStatus.Interrupted, restored.getValue("a").status)
        assertEquals(QueueStatus.Interrupted, restored.getValue("b").status)
        assertTrue(restored.getValue("a").canRetry)
        assertTrue(restored.getValue("a").message.isNotBlank())
        assertEquals(QueueStatus.Waiting, restored.getValue("c").status)
    }

    @Test
    fun `text fields with separators survive the round trip`() = runTest {
        val repo = repository()
        val awkward = documentItem("a").copy(
            message = "failed: 50% done\nsecond line = with equals",
            outputs = listOf("a.1.iso", "nested/dir/a.2.iso"),
            parts = 3,
            split = true,
        )
        repo.replace(listOf(awkward))
        val reloaded = repository()
        reloaded.load()
        val restored = reloaded.items.value.single()
        assertEquals(3, restored.parts)
        assertEquals(listOf("a.1.iso", "nested/dir/a.2.iso"), restored.outputs)
        assertTrue(restored.message.contains("50% done"))
    }

    @Test
    fun `missing file loads an empty queue`() = runTest {
        val repo = repository()
        assertTrue(repo.items.value.isEmpty())
        repo.load()
        assertTrue(repo.items.value.isEmpty())
    }

    @Test
    fun `corrupt file loads an empty queue instead of crashing`() = runTest {
        val file = File(folder.root, QueueRepository.QUEUE_FILE_NAME)
        file.writeText("{not json")
        val repo = QueueRepository(file)
        repo.load()
        assertTrue(repo.items.value.isEmpty())
    }

    @Test
    fun `every replace is on disk for the next process`() = runTest {
        val repo = repository()
        repo.replace(listOf(documentItem("a")))
        repo.replace(listOf(documentItem("a"), documentItem("b")))

        val reloaded = repository()
        reloaded.load()
        assertEquals(listOf("a", "b"), reloaded.items.value.map { it.id })
    }
}
