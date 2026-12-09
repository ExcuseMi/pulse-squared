package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonPrimitive
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H2
import io.github.excusemi.pulsesquared.session.LinkIdleSetting
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The testing build's support tools on the app's own parts: settings as text, the probe, every watch's session. */
class RemoteHelpPartsTest {
    @Test fun remoteHelpSetsTheLinkShapeAsText() {
        val s = SettingsCatalog.find(LinkIdleSetting.ID)!!
        assertFalse("not on a page", s.onPage)
        assertEquals("300,300,0,15000", RemoteEdits.settingValue(s, JsonPrimitive("300,300,0,15000")).getOrThrow())
        assertEquals("default", RemoteEdits.settingValue(s, JsonPrimitive("default")).getOrThrow())
        val refused = RemoteEdits.settingValue(s, JsonPrimitive("300,200,0,15000")).exceptionOrNull()?.message.orEmpty()
        assertTrue(refused, refused.startsWith("link_idle_after_transfer: min interval over max interval"))
    }

    @Test fun probeIsACommandKind() {
        assertTrue("probe" in RemoteGate.KINDS)
    }
}

/** Remote help's state lists every watch's session; B's failure is only in B's part. */
@RunWith(RobolectricTestRunner::class)
class RemoteStateSessionsTest {
    private lateinit var w: TwoWatches
    private val a = H1.address
    private val b = H2.address

    @Before fun setUp() { w = TwoWatches(H1, H2) }

    @After fun tearDown() = w.close()

    @Test fun everySessionIsListedAndBsFailureOnlyInBsPart() {
        w.connect(a)
        w.connect(b)
        w.error(b, "init failed")
        val json = RemoteState.sessions(w.sessions)
        assertTrue(json.toString(), json.has(a) && json.has(b))
        assertFalse("A's part has no error: ${json.get(a)}", json.get(a).toString().contains("init failed"))
        assertTrue("B's part has its error: ${json.get(b)}", json.get(b).toString().contains("init failed"))
    }
}
