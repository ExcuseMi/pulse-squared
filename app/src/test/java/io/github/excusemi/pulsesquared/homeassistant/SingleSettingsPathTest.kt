package io.github.excusemi.pulsesquared.homeassistant


import io.github.excusemi.pulsesquared.watchvalues.RawWatchRequest
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.testutil.TestWatchLink
import org.avmedia.gshockapi.io.RawSettingIO
import org.avmedia.gshockapi.io.SettingLink
import org.avmedia.gshockapi.io.SettingWriteResult
import org.avmedia.gshockapi.io.WatchExchange
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * One request/answer path and one writer: the app's screens, Home Assistant and the library's own settings calls all
 * read and write through the watch's own link (moved from the old RawWatchRequestTest: the answer text, the busy rule).
 */
class SingleSettingsPathTest {
    private class FakeLink : SettingLink {
        var value = byteArrayOf(0x51, 1, 2, 2, 2, 2)
        var keeps = true
        /** False: the write result never comes (a busy link, a lost result); [keeps] still says what the watch did. */
        var confirms = true
        val requests = ArrayList<List<Int>>()
        val checked = ArrayList<List<Int>>()

        override fun sendRequest(bytes: ByteArray) {
            requests += bytes.map { it.toInt() and 0xFF }
            if (bytes[0] == value[0]) TestWatchLink.link.rawSettings.offer(value.joinToString(" ", "0x") { "%02X".format(it) })
        }

        override fun sendPacket(packet: IntArray) = Unit

        override suspend fun sendChecked(bytes: ByteArray): Boolean {
            checked += bytes.map { it.toInt() and 0xFF }
            if (keeps) value = bytes.copyOf()
            return confirms
        }
    }

    private val link = FakeLink()

    /** Each test's access; its read-back is stopped after the test, so a late read never lands on the next test's link. */
    private val accesses = ArrayList<WatchSettingsAccess>()
    private fun access() = WatchSettingsAccess().also { accesses += it }

    @Before fun install() {
        TestWatchLink.install().rawSettings.link = link
        TestWatchLink.link.rawSettings.settleMs = 0
    }

    @After fun release() {
        accesses.forEach { it.readBack.scope.cancel() }
        if (WatchExchange.mutex.isLocked) WatchExchange.mutex.unlock()
        TestWatchLink.release()
    }

    @Test fun theRawCacheGetsTheAnswerAsText() = runBlocking {
        assertEquals(listOf("0x51 01 02 02 02 02"), RawWatchRequest().request(0x51, 1_000))
    }

    @Test fun noAnswerIsNothing() = runBlocking {
        assertEquals(emptyList<String>(), RawWatchRequest().request(0x41, 200))
    }

    /**
     * The exchange lock is gone from the library: the link's job queue holds a read back while a transfer has the link
     * and sends it at the next block boundary (library guard SettingsReadTransferGateTest). The deprecated lock left
     * for the app must therefore not refuse a read.
     */
    @Test fun theOldExchangeLockNoLongerRefusesARawRead() = runBlocking {
        WatchExchange.mutex.lock()
        assertEquals(listOf("0x51 01 02 02 02 02"), RawWatchRequest().request(0x51, 1_000))
        assertEquals(1, link.requests.size)
    }

    @Test fun aFaceWriteFromTheScreensWriterIsByteExactAndReadBack() = runBlocking {
        val result = access().update(0x51, setOf(1), { f -> f.copyOf().also { it[1] = 3 } })
        assertEquals(SettingWriteResult.Done, result)
        assertEquals(listOf(listOf(0x51, 3, 2, 2, 2, 2)), link.checked)
        assertEquals(2, link.requests.size)
        assertArrayEquals(byteArrayOf(0x51, 3, 2, 2, 2, 2), link.value)
    }

    @Test fun aFaceThatTheWatchDoesNotKeepIsRefused() = runBlocking {
        link.keeps = false
        val result = access().update(0x51, setOf(1), { f -> f.copyOf().also { it[1] = 3 } })
        assertTrue(result is SettingWriteResult.Failed)
        assertEquals(1, link.checked.size)
    }

    /** No write result is no refusal: the read after it decides (the screen never says "did not confirm"). */
    @Test fun aWriteWithoutWriteResultThatTheWatchKeptIsDone() = runBlocking {
        link.confirms = false
        val result = access().update(0x51, setOf(1), { f -> f.copyOf().also { it[1] = 3 } })
        assertEquals(SettingWriteResult.Done, result)
    }

    @Test fun aWriteWithoutWriteResultThatTheWatchDidNotKeepSaysNotKept() = runBlocking {
        link.confirms = false
        link.keeps = false
        val result = access().update(0x51, setOf(1), { f -> f.copyOf().also { it[1] = 3 } })
        assertEquals(SettingWriteResult.Failed(io.github.excusemi.pulsesquared.watchvalues.SettingReasons.LIB_NOT_KEPT), result)
    }

    /** The screens' and plugins' write: without a write result it is left to the later read-back, never a failure. */
    @Test fun aSettingWriteWithoutWriteResultGoesToTheReadBack() = runBlocking {
        link.confirms = false
        val face = io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry.find("watch_face")!!
        val access = access()
        val result = access.write(face, face.read(byteArrayOf(0x51, 3, 2, 2, 2, 2)) ?: error("face 3 unknown"))
        assertEquals(SettingWriteResult.Unconfirmed, result)
        assertTrue("the read-back checks it later", "watch_face" in access.readBack.checking.value)
    }

    private fun sources(vararg roots: String): List<File> =
        roots.flatMap { r -> File(r).walkTopDown().filter { it.extension == "kt" }.toList() }
            .also { assertTrue("sources not found from ${File(".").absolutePath}", it.isNotEmpty()) }

    private fun offenders(files: List<File>, needle: String, allowed: Set<String>): List<String> =
        files.filter { it.name !in allowed }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line -> if (needle in line) "${f.path}:${i + 1}" else null }
        }

    @Test fun onlyTheOneIoBuildsTheCheckedWriterAndWritesChecked() {
        val all = sources("src/main/java", "../api/src/main/java", "../plugins")
        assertEquals(emptyList<String>(), offenders(all, "SafeSettingWrite(", setOf("RawSettingIO.kt", "SafeSettingWrite.kt")))
        assertEquals(emptyList<String>(), offenders(all, "writeChecked(GetSetMode.SET", setOf("RawSettingIO.kt")))
    }

    @Test fun theFaceScreenAndHomeAssistantWriteThroughTheSameAccess() {
        // The face is a catalog setting now: the generic settings screen writes it through CatalogStore.
        // Plugins (Home Assistant's command_watch_setting) write through the hub's settings writer.
        val ha = File("src/main/java/io/github/excusemi/pulsesquared/plugins/PluginHubDelivery.kt").readText()
        assertTrue("Home Assistant commands write through access.write", "write = access::write" in ha)
        // access.write is the one coded write of the settings screens and the plugins: the settings seam, whose writes
        // (the driver's set, or the frame path) are access.update.
        val access = File("src/main/java/io/github/excusemi/pulsesquared/ui/watchhealth/WatchSettingsAccess.kt").readText()
        assertTrue("access.write goes through the seam", "suspend fun write(setting:" in access && "        seam.write(setting, value)" in access)
        assertTrue("the seam writes through access.update", "update(code, touched, change, expectedBack, matches, laterCheck = true)" in access)
        val seam = File("src/main/java/io/github/excusemi/pulsesquared/watchvalues/SettingsSeam.kt").readText()
        assertTrue("both paths of the seam end in its update", "update(code, touched, change, expectedBack, matches)" in seam && "return update(setting.code, setting.touched" in seam)
        assertTrue("the catalog store writes through access.write", "access.write(reg" in File("src/main/java/io/github/excusemi/pulsesquared/catalog/CatalogStore.kt").readText())
        assertTrue("the registry's watch_face entry is the driver's face", "coded(\"watch_face\"" in File("src/main/java/io/github/excusemi/pulsesquared/watchvalues/WatchSettingRegistry.kt").readText())
    }
}
