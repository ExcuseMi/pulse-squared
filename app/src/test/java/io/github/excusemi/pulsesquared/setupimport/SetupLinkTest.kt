package io.github.excusemi.pulsesquared.setupimport

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The import link: made and read back, as Python's zlib makes it, raw deflate, plain base64, and what is refused. */
class SetupLinkTest {
    private val json = """{"pulse_squared_import":1,"title":"Ünïcode ✓","routines":[]}"""

    private fun b64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    @Test fun aLinkReadsBack() {
        val link = SetupLink.of(json)
        assertTrue(link.startsWith("pulsesquared://import?d="))
        assertTrue(SetupLink.isLink(link))
        assertEquals(json, SetupLink.decode(link))
    }

    /** Python: base64.urlsafe_b64encode(zlib.compress(data)).rstrip(b"="): zlib with its header. */
    @Test fun aZlibLinkAsPythonMakesItReads() {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, Deflater(6)).use { it.write(json.toByteArray()) }
        assertEquals(json, SetupLink.decode("pulsesquared://import?d=" + b64(out.toByteArray())))
    }

    @Test fun rawDeflateAndPlainBase64Read() {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, Deflater(6, true)).use { it.write(json.toByteArray()) }
        assertEquals(json, SetupLink.decode("pulsesquared://import?d=" + b64(out.toByteArray())))
        assertEquals(json, SetupLink.decode("pulsesquared://import?d=" + b64(json.toByteArray())))
        // Padding and the standard alphabet are taken too.
        assertEquals(json, SetupLink.decode("pulsesquared://import?d=" + Base64.getEncoder().encodeToString(json.toByteArray())))
    }

    @Test fun whatIsNoImportLinkGivesNothing() {
        assertFalse(SetupLink.isLink("https://example.org/?d=abc"))
        assertNull(SetupLink.decode("https://example.org/?d=abc"))
        assertNull(SetupLink.decode("pulsesquared://import"))
        assertNull(SetupLink.decode("pulsesquared://import?d=%%%"))
        assertNull(SetupLink.decode("pulsesquared://import?d=" + b64("hello".toByteArray())))
    }

    @Test fun aBombIsRefused() {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, Deflater(9)).use { it.write(ByteArray(SetupFormat.MAX_CHARS * 4) { ' '.code.toByte() }) }
        assertNull(SetupLink.decode("pulsesquared://import?d=" + b64(out.toByteArray())))
    }
}
