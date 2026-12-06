package com.nazatric.extractxiso

import com.nazatric.extractxiso.core.CompressionLevel
import com.nazatric.extractxiso.core.DestinationSelection
import com.nazatric.extractxiso.core.OutputKind
import com.nazatric.extractxiso.core.OverwritePolicy
import com.nazatric.extractxiso.core.QueueItem
import com.nazatric.extractxiso.core.QueueOps
import com.nazatric.extractxiso.core.QueueStatus
import com.nazatric.extractxiso.core.SourceSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueOpsTest {

    private fun item(
        name: String,
        target: OutputKind = OutputKind.Iso,
        status: QueueStatus = QueueStatus.Waiting,
    ) = QueueItem(
        id = name,
        source = SourceSelection.Document("content://doc/$name", "$name.iso"),
        destination = DestinationSelection("content://tree/out", "Out"),
        target = target,
        baseName = name,
        compression = CompressionLevel.Balanced,
        overwrite = OverwritePolicy.Ask,
        status = status,
    )

    @Test
    fun `add appends in order`() {
        val queue = QueueOps.add(QueueOps.add(emptyList(), item("a")), item("b"))
        assertEquals(listOf("a", "b"), queue.map { it.id })
    }

    @Test
    fun `remove drops only the requested item`() {
        val queue = listOf(item("a"), item("b"), item("c"))
        assertEquals(listOf("a", "c"), QueueOps.remove(queue, "b").map { it.id })
    }

    @Test
    fun `move up and down clamps at the ends`() {
        val queue = listOf(item("a"), item("b"), item("c"))
        assertEquals(listOf("b", "a", "c"), QueueOps.move(queue, "b", -1).map { it.id })
        assertEquals(listOf("a", "c", "b"), QueueOps.move(queue, "b", 1).map { it.id })
        assertEquals(listOf("a", "b", "c"), QueueOps.move(queue, "a", -1).map { it.id })
        assertEquals(listOf("a", "b", "c"), QueueOps.move(queue, "c", 5).map { it.id })
    }

    @Test
    fun `retry resets a failed job but keeps a finished one`() {
        val failed = item("a", status = QueueStatus.Failed).copy(progress = 0.4f, message = "boom")
        val done = item("b", status = QueueStatus.Done)
        val retried = QueueOps.retry(listOf(failed, done), "a").first()
        assertEquals(QueueStatus.Waiting, retried.status)
        assertEquals(0f, retried.progress, 0f)
        assertEquals("", retried.message)
        assertEquals(QueueStatus.Done, QueueOps.retry(listOf(done), "b").first().status)
    }

    @Test
    fun `retryAllFailed only touches retryable items`() {
        val queue = listOf(
            item("a", status = QueueStatus.Failed),
            item("b", status = QueueStatus.Done),
            item("c", status = QueueStatus.Cancelled),
            item("d", status = QueueStatus.Waiting),
        )
        val retried = QueueOps.retryAllFailed(queue)
        assertEquals(
            listOf(QueueStatus.Waiting, QueueStatus.Done, QueueStatus.Waiting, QueueStatus.Waiting),
            retried.map { it.status },
        )
    }

    @Test
    fun `clearFinished keeps pending work`() {
        val queue = listOf(
            item("a", status = QueueStatus.Done),
            item("b", status = QueueStatus.Waiting),
            item("c", status = QueueStatus.Failed),
        )
        assertEquals(listOf("b"), QueueOps.clearFinished(queue).map { it.id })
    }

    @Test
    fun `nextWaiting returns the head of the queue`() {
        val queue = listOf(item("a", status = QueueStatus.Done), item("b"), item("c"))
        assertEquals("b", QueueOps.nextWaiting(queue)?.id)
        assertNull(QueueOps.nextWaiting(listOf(item("a", status = QueueStatus.Done))))
    }

    @Test
    fun `summary counts done and failures`() {
        val queue = listOf(
            item("a", status = QueueStatus.Done),
            item("b", status = QueueStatus.Failed),
            item("c", status = QueueStatus.Waiting),
        )
        assertTrue(QueueOps.summary(queue).startsWith("1 of 3"))
        assertTrue(QueueOps.summary(queue).contains("1 failed"))
        assertEquals("Nothing queued", QueueOps.summary(emptyList()))
    }

    @Test
    fun `terminal states are recognised`() {
        assertTrue(item("a", status = QueueStatus.Done).isTerminal)
        assertTrue(item("a", status = QueueStatus.Skipped).isTerminal)
        assertTrue(!item("a", status = QueueStatus.Running).isTerminal)
    }
}
