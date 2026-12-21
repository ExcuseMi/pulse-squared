package io.github.excusemi.pulsesquared.messages

import org.junit.Assert.assertEquals
import org.junit.Test

/** A web link's answer is read up to its limit only, never whole. */
class ReadAtMostTest {
    @Test fun readsUpToTheLimitAndNoMore() {
        var read = 0
        val endless = object : java.io.Reader() {
            override fun read(cbuf: CharArray, off: Int, len: Int): Int { java.util.Arrays.fill(cbuf, off, off + len, 'a'); read += len; return len }
            override fun close() {}
        }
        assertEquals(20_000, readAtMost(endless, 20_000).length)
        assertEquals("not past the limit", 20_000, read)
        assertEquals("short", readAtMost(java.io.StringReader("short"), 4000))
        assertEquals("sho", readAtMost(java.io.StringReader("short"), 3))
    }
}
