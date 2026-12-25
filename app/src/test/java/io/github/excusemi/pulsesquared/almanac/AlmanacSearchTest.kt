package io.github.excusemi.pulsesquared.almanac

import android.Manifest
import android.app.Application
import android.location.Location
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.services.PhoneFix
import io.github.excusemi.pulsesquared.services.PhonePosition
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import org.avmedia.gshockapi.casio.WriteResult
import org.avmedia.gshockapi.io.AlmanacLocation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** When a time sync asks for a position, by Android's location setting: the person's own sync and an automatic one. Places are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26])
class AlmanacSearchTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val lm = app.getSystemService(LocationManager::class.java)
    private val jobs = mutableListOf<Job>()
    private val now = System.currentTimeMillis()

    @Before fun allow() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        AlmanacPlace.install(app)
    }

    @After fun end() { jobs.forEach { it.cancel(); done(it) } }

    private fun setting(network: Boolean, gps: Boolean) {
        // First: it turns every provider on or off.
        shadowOf(lm).setLocationEnabled(network || gps)
        shadowOf(lm).setProviderEnabled(LocationManager.NETWORK_PROVIDER, network)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, gps)
    }

    private fun kept(ageMs: Long) = PhonePosition.seen(app, PhoneFix(10.0, 20.0, null, now - ageMs))
    private fun automatic(): Boolean = AlmanacPlace.refresh(app, automaticSync = true).asked()
    private fun manual(): Boolean = AlmanacPlace.search(app, W).asked()

    /** Whether a request started; it is ended again. */
    private fun Job?.asked(): Boolean { this?.let { it.cancel(); done(it) }; return this != null }

    private fun done(job: Job) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!job.isCompleted && System.nanoTime() < until) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertTrue(job.isCompleted)
        // What runs on its end is a moment later.
        Thread.sleep(30)
    }

    @Test fun highAccuracyAndBatterySavingAskFromHalfAnHour() {
        for (gps in listOf(true, false)) {
            setting(network = true, gps = gps)
            assertTrue(automatic())
            assertTrue(manual())
        }
        kept(31 * 60_000L)
        assertTrue(automatic())
        assertTrue(manual())
    }

    @Test fun aYoungOneIsGoodEnough() {
        setting(network = true, gps = true)
        kept(29 * 60_000L)
        assertFalse(automatic())
        assertFalse(manual())
    }

    /** "Device only": the person's sync from half an hour, an automatic one from a day; the page alone never. */
    @Test fun gpsAlone() {
        setting(network = false, gps = true)
        kept(25 * HOUR)
        assertTrue(automatic())
        assertNull(AlmanacPlace.refresh(app))
        kept(23 * HOUR)
        assertFalse(automatic())
        assertTrue(manual())
    }

    /** After GPS gave nothing an automatic sync leaves it alone, the person's own does not. */
    @Test fun gpsThatGaveNothingRests() {
        setting(network = false, gps = true)
        val prefs = app.getSharedPreferences("location_provider_cache", 0)
        prefs.edit().putLong("gps_failed", now - 5 * HOUR).commit()
        assertFalse(automatic())
        assertTrue(manual())
        prefs.edit().putLong("gps_failed", now - 7 * HOUR).commit()
        assertTrue(automatic())
    }

    @Test fun offOrNotAllowedAsksNothing() {
        setting(network = false, gps = false)
        assertFalse(automatic())
        assertFalse(manual())
        setting(network = true, gps = true)
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        assertFalse(automatic())
        assertFalse(manual())
    }

    /** From Android 10 on only on the screen, in a workout or with "all the time": no crash, no prompt. */
    @Test @Config(sdk = [33]) fun inTheBackgroundOnlyWhenAndroidAllowsIt() {
        setting(network = true, gps = true)
        shadowOf(app.getSystemService(android.app.ActivityManager::class.java)).setProcesses(listOf(
            android.app.ActivityManager.RunningAppProcessInfo().apply { pid = android.os.Process.myPid(); importance = 125 }))
        assertFalse(automatic())
        assertFalse(manual())
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        assertTrue(manual())
    }

    /** Only the sync the person asked for searches, once; GPS alone finds it, and the next sync takes it. */
    @Test fun yourSyncFindsThePlaceOnce() {
        setting(network = false, gps = true)
        AlmanacLocation.onWritten!!(W, AlmanacLocation.Place(50.0, 8.0, "the time zone's city"), WriteResult(true, 0))
        assertNull("an automatic sync", AlmanacPlace.timeSent(app, W))
        AlmanacPlace.personAsked(W)
        val job = AlmanacPlace.timeSent(app, W)
        assertNotNull(job)
        assertTrue(AlmanacPlace.searching.value)
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!job!!.isCompleted && System.nanoTime() < until) {
            shadowOf(lm).simulateLocation(Location("gps").apply { latitude = 40.12345; longitude = 20.0; time = System.currentTimeMillis(); elapsedRealtimeNanos = 1; accuracy = 20f })
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        done(job)
        assertFalse(AlmanacPlace.searching.value)
        assertEquals(40.12, AlmanacPlace.placeFor(app, "CASIO DW-H5600", "Europe/Berlin")!!.latitude, 0.0)
        assertNull("done already", AlmanacPlace.timeSent(app, W))
        AlmanacPlace.personAsked(W)
        assertNull("the position is young now", AlmanacPlace.timeSent(app, W))
    }

    private companion object {
        const val W = "gshock-test"
        const val HOUR = 60 * 60_000L
    }
}
