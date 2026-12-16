package io.github.excusemi.pulsesquared.backup

import android.app.AlarmManager
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeLevel
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import java.io.File
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Export data carries the settings kept in their own preference files (wake-up alarms, zones, insights, ...); import puts them back and plans. */
@RunWith(RobolectricTestRunner::class)
class PrefsExportTest {
    /** The settings store outlives a test in this process: a watch an earlier test left (its history file) is not exported here on the main thread. */
    @org.junit.Before fun emptyStore() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        .let { io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(it) }.let { s -> s.putAll(s.keys().associateWith { null }) }

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    @Test fun onlyTheKnownFilesAndNeverTheAlarmsRunningState() {
        val out = AppDataTransfer.exportPrefs(mapOf(
            "wake_up" to mapOf("alarms" to "[]", "state" to "ring,1", "steps" to 30),
            "ntfy_secrets" to mapOf("token" to "x"),
            "heart_zones" to mapOf("method" to "OWN"),
        ))
        assertEquals(setOf("wake_up", "heart_zones"), out.keys)
        assertEquals(setOf("alarms", "steps"), out["wake_up"]!!.keys)
        // A hand-made file cannot write another preference file or the running state.
        val back = AppDataTransfer.importPrefs(mapOf("ntfy_secrets" to mapOf("token" to PrefValue("s", "x")),
            "wake_up" to mapOf("state" to PrefValue("s", "ring"), "snoozes" to PrefValue("i", "1"))))
        assertEquals(mapOf("wake_up" to mapOf("snoozes" to PrefValue("i", "1"))), back)
    }

    @Test fun roundTripPutsThemBackAndPlansTheAlarm() {
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val store = WakeUpStore(context)
        store.saveAlarms(listOf(WakeAlarm("wake-1", time = LocalTime.of(6, 45), level = WakeLevel.WATCH_THEN_PHONE)))
        store.saveWake(io.github.excusemi.pulsesquared.wakeup.Wake())
        prefs("wake_up").edit().putInt("steps", 50).commit()
        prefs("heart_zones").edit().putString("method", "OWN").putInt("own_max", 187).commit()
        prefs("insights").edit().putBoolean("readiness", true).commit()
        val file = File(context.cacheDir, "export.zip")
        val manifest = AppDataFiles.export(context, Uri.fromFile(file))
        assertNotNull(manifest)

        listOf("wake_up", "heart_zones", "insights").forEach { prefs(it).edit().clear().commit() }
        context.getSystemService(AlarmManager::class.java).let { m ->
            m.cancel(io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.broadcast(context, io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.CODE_FIRE,
                io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.ACTION_FIRE, null))
            assertNull(m.nextAlarmClock)
        }

        val read = AppDataFiles.read(context, Uri.fromFile(file)) as ArchiveRead.Ok
        assertFalse(read.content.prefs["wake_up"]!!.containsKey("state"))
        AppDataFiles.import(context, read.content, emptyMap())
        assertEquals(listOf("wake-1"), WakeUpStore(context).alarms().map { it.id })
        assertEquals(50, prefs("wake_up").getInt("steps", 0))
        assertEquals("OWN", prefs("heart_zones").getString("method", null))
        assertEquals(187, prefs("heart_zones").getInt("own_max", 0))
        assertTrue(prefs("insights").getBoolean("readiness", false))
        // Planned on import.
        assertNotNull(context.getSystemService(AlarmManager::class.java).nextAlarmClock)
    }
}
