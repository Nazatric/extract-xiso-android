package com.nazatric.extractxiso

import com.nazatric.extractxiso.core.readUpTo
import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The launcher header read used to call `InputStream.readNBytes`, which is a
 * Java 9 method that only arrived on Android in 13 — on Android 8 through 12
 * it throws NoSuchMethodError, exactly where the header check runs.  These
 * tests pin the portable replacement's contract: never read past the limit,
 * never throw on a short stream, hand back just the bytes that exist.
 */
class ReadUpToTest {

    /** Counts every byte the helper actually pulls, to prove we stop at the limit. */
    private class CountingStream(private val payload: ByteArray) : InputStream() {
        var consumed = 0
        private var index = 0

        override fun read(): Int =
            if (index >= payload.size) -1 else payload[index++].toInt().also { consumed++ }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (index >= payload.size) return -1
            val count = minOf(len, payload.size - index)
            System.arraycopy(payload, index, b, off, count)
            index += count
            consumed += count
            return count
        }
    }

    @Test
    fun `reads the whole header when the stream is long enough`() {
        val payload = ByteArray(64) { it.toByte() }
        val stream = CountingStream(payload)

        val header = readUpTo(stream, 16)

        assertArrayEquals(payload.copyOf(16), header)
        assertEquals("must not read past the limit", 16, stream.consumed)
    }

    @Test
    fun `stops early on a stream shorter than the limit`() {
        val payload = "XEX2".toByteArray()

        val header = readUpTo(ByteArrayInputStream(payload), 16)

        assertArrayEquals(payload, header)
    }

    @Test
    fun `handles an empty stream without throwing`() {
        val header = readUpTo(ByteArrayInputStream(ByteArray(0)), 16)

        assertEquals(0, header.size)
    }

    @Test
    fun `returns exactly the limit when the stream is exactly that long`() {
        val payload = ByteArray(16) { (it + 1).toByte() }

        assertArrayEquals(payload, readUpTo(ByteArrayInputStream(payload), 16))
    }

    @Test
    fun `walks a dribbling stream that returns one byte per read`() {
        val payload = ByteArray(40) { (it * 3).toByte() }
        // ByteArrayInputStream honours the requested length, so wrap it in a
        // stream that hands back a single byte at a time instead.
        val dribble = object : InputStream() {
            private val inner = ByteArrayInputStream(payload)
            override fun read(): Int = inner.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                if (len == 0) 0 else inner.read(b, off, 1)
        }

        assertArrayEquals(payload.copyOf(16), readUpTo(dribble, 16))
    }
}
