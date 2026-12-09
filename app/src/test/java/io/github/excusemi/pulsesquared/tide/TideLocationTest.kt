package io.github.excusemi.pulsesquared.tide

import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.watch.WatchStore
import org.junit.Assert.assertEquals
import org.junit.Test

/** A preset place wins over the phone's position (the phone is not asked); the choice is kept per watch. */
class TideLocationTest {
    @Test fun aPresetOverridesAutomatic() = runBlocking {
        val r = TideLocationRule.resolve(TideLocation.Preset(TideFixtures.BIARRITZ)) { PhoneFix.At(40.42, -3.70) }
        assertEquals(Resolved.Ok(TideFixtures.BIARRITZ), r)
    }

    @Test fun automaticUsesThePhoneRounded() = runBlocking {
        val r = TideLocationRule.resolve(TideLocation.Automatic) { PhoneFix.At(43.48321, -1.55912) }
        assertEquals(Resolved.Ok(Place(TideLocationRule.PHONE, 43.48, -1.56)), r)
    }

    @Test fun automaticWithoutPermissionSaysSo() = runBlocking {
        val r = TideLocationRule.resolve(TideLocation.Automatic) { PhoneFix.NoPermission }
        assertEquals(Resolved.Missing(PhoneFix.NoPermission), r)
        assertEquals(TideNotice.NoPermission, TideText.missing(PhoneFix.NoPermission))
    }

    @Test fun theChoiceIsKeptPerWatch() {
        val store = TideLocationStore(WatchStore(MemStore()))
        store.set("gshock-aa", TideLocation.Preset(TideFixtures.BIARRITZ))
        assertEquals(TideLocation.Preset(TideFixtures.BIARRITZ), store.get("gshock-aa"))
        assertEquals(TideLocation.Automatic, store.get("gshock-bb"))
        store.set("gshock-aa", TideLocation.Automatic)
        assertEquals(TideLocation.Automatic, store.get("gshock-aa"))
    }
}
