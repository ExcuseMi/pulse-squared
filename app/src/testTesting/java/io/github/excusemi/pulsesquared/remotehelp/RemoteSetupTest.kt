package io.github.excusemi.pulsesquared.remotehelp

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.routines.WhileStore
import io.github.excusemi.pulsesquared.setupimport.SetupImport
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchIds
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import timber.log.Timber

/** A sealed setup applied by Remote help onto the app's own stores. Made-up places only. */
@RunWith(RobolectricTestRunner::class)
class RemoteSetupTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val lines = mutableListOf<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { synchronized(lines) { lines += message } }
    }
    private val address = "AA:BB:CC:00:11:22"

    private val file = """{"pulse_squared_import":2,"title":"Made-up setup",
        "places":[{"home":true,"lat":12.3456789,"lon":65.4321987},{"name":"Gym","lat":12.5551234,"lon":65.5559876,"radius_m":150}],
        "routines":[{"name":"Broken","trigger":{"type":"no_such_trigger"},"steps":[{"type":"buzz_watch"}]}],
        "watch_settings":[{"name":"Watch light","on":true,"settings":["auto_light"],
          "cases":[{"only_when":[{"type":"dark"}],"values":{"auto_light":"on"}}],"otherwise":{"auto_light":"off"}}]}"""

    @Before fun setUp() {
        Timber.plant(tree)
        PhonePlaces.of(context).restore(emptyList())
        LocalDataStorage.put(context, "LastDeviceAddress", address)
    }

    @After fun tearDown() { Timber.uproot(tree); PhonePlaces.of(context).restore(emptyList()) }

    private fun run(args: JsonObject) = runBlocking {
        val now = System.currentTimeMillis() / 1000
        RemoteRun.run(context, RemoteCommand("20261210t130000-abcdef", "abcd1234", now, now + 600, "setup_import", args, "setup"))
    }

    @Test fun aSealedSetupIsAppliedAsTheImportAppliesItAndCanBeUndone() {
        val box = SecretBox.seal(file, RemoteSecrets.keys(context).public)
        val r = run(JsonObject().apply { add("box", box) })

        val places = PhonePlaces.of(context)
        assertEquals(12.3456789, places.home()!!.lat, 1e-9)
        assertEquals(listOf("Gym"), places.areas().map { it.name })
        val watch = WatchIds.of(address)
        assertEquals(listOf("Watch light"), WhileStore(AppStores.watchStore(context)).all(watch).map { it.name })

        val out = r.output.asJsonObject
        assertFalse("a part was skipped", r.ok)
        assertEquals(listOf("place Home", "place Gym", "watch settings Watch light"), out.getAsJsonArray("applied").map { it.asString })
        val skipped = out.getAsJsonArray("skipped").single().asJsonObject
        // A routine without a trigger key is left out, the rest goes in.
        assertEquals("Broken", skipped.get("name").asString)
        assertEquals("routine", skipped.get("part").asString)
        assertTrue(skipped.toString(), skipped.get("why").asString.contains("missing"))

        val all = synchronized(lines) { lines.toList() }
        val line = all.singleOrNull { it.startsWith("Remote help: setup_import:") }
        assertNotNull(all.toString(), line)
        assertTrue(line, line!!.contains("applied 3") && line.contains("skipped 1"))
        assertFalse("one summary line, not the preview's too", all.any { it.startsWith("Import:") && it.contains("changes applied") })
        (all + out.toString() + r.line("abcd1234", "test")).forEach { l ->
            listOf("12.3", "65.4", "12.5", "65.5", "3456789").forEach { v -> assertFalse("$v in: $l", v in l) }
        }

        // The app offers Undo as for an import made on its page.
        val u = SetupImport.applied.value
        assertNotNull(u)
        SetupImport.appliedOffered()
        SetupImport.undo(context, u!!)
        assertTrue(places.all().isEmpty())
        assertTrue(WhileStore(AppStores.watchStore(context)).all(watch).isEmpty())
    }

    @Test fun anUnsealedOrRefusedFileChangesNothing() {
        val plain = run(JsonObject().apply { addProperty("file", file) })
        assertFalse(plain.ok)
        val notOurs = run(JsonObject().apply { add("box", SecretBox.seal("""{"places":[]}""", RemoteSecrets.keys(context).public)) })
        assertFalse(notOurs.ok)
        assertTrue(notOurs.output.toString(), notOurs.output.toString().contains("not an import"))
        assertTrue(PhonePlaces.of(context).all().isEmpty())
    }

    @Test fun theKindIsKnown() {
        assertTrue("setup_import" in RemoteGate.KINDS)
    }
}
