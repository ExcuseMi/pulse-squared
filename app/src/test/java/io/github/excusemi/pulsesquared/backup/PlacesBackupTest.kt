package io.github.excusemi.pulsesquared.backup

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.routines.WhileStore
import io.github.excusemi.pulsesquared.watch.AppStores
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Home and the areas (kept outside the settings store) travel in a backup and come back on a fresh install. */
@RunWith(RobolectricTestRunner::class)
class PlacesBackupTest {
    /** The settings store outlives a test in this process: a watch an earlier test left (its history file) is not exported here on the main thread. */
    @org.junit.Before fun emptyStore() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        .let { io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(it) }.let { s -> s.putAll(s.keys().associateWith { null }) }

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val places get() = PhonePlaces.of(context)
    private fun kv() = AppStores.LocalKeyValueStore(context)

    private val home = Place(PhonePlaces.HOME_ID, "Home", 51.05, 3.72, 150)
    private val work = Place("area:878f16e8-06a7-400d-8806-17677a7b20de", "Work", 51.20, 4.40, 300)
    private val gym = Place("area:2c1d9a40-5b7e-4f21-9c3a-0e6f1d2b8a77", "Gym", 51.10, 3.80, 100)

    private val routines get() = WhileStore(AppStores.watchStore(context))
    private val faceRoutine = WhileRoutine(
        WhileRoutine.FACE, "Watch face", listOf("watch_face"),
        ValueRules(listOf(ValueRule(mapOf("watch_face" to "custom"), Rule(listOf(Condition.InArea(work.id))))), mapOf("watch_face" to "time_only")),
        on = true,
    )

    private fun freshInstall() {
        kv().let { s -> s.putAll(s.keys().associateWith { null }) }
        File(context.noBackupFilesDir, "phone_places.json").delete()
    }

    private fun backup(): AppDataContent {
        val file = File(context.cacheDir, "export.zip")
        AppDataFiles.export(context, Uri.fromFile(file))
        return (AppDataFiles.read(context, Uri.fromFile(file)) as ArchiveRead.Ok).content
    }

    @Test fun aRestoreOnAFreshInstallWithTheWatchPairedAgainBringsBackHomeAndAreas() {
        kv().putAll(mapOf("DeviceAddresses" to "AA:BB:CC:DD:06:3D", "DeviceName_AA:BB:CC:DD:06:3D" to "CASIO GBX-H5600",
            "watch.id.AABBCCDD063D" to "gshock-aabbccdd063d"))
        places.restore(listOf(home, work, gym))
        routines.save("gshock-aabbccdd063d", listOf(faceRoutine))
        val content = backup()

        freshInstall()
        // The watch is paired again under a new address before the restore.
        kv().putAll(mapOf("DeviceAddresses" to "11:22:33:44:23:A5", "DeviceName_11:22:33:44:23:A5" to "CASIO GBX-H5600",
            "watch.id.1122334423A5" to "gshock-1122334423a5"))
        AppDataFiles.import(context, content, emptyMap())

        assertEquals(home, places.home())
        // The while-routines came back on the watch as linked now, the one naming an area with it.
        assertEquals(listOf(faceRoutine), routines.all("gshock-1122334423a5"))
        assertEquals(listOf(work, gym), places.areas())

        // Restoring the same file again changes nothing: no second Work.
        AppDataFiles.import(context, content, emptyMap())
        assertEquals(listOf(home, work, gym), places.all())
        assertEquals(listOf(faceRoutine), routines.all("gshock-1122334423a5"))
    }

    /** A routine naming an area travels even when the area does not (a file from before places were exported). */
    @Test fun aRoutineNamingAnAreaIsNeverLeftOutOfABackup() {
        kv().putAll(mapOf("DeviceAddresses" to "AA:BB:CC:DD:06:3D", "watch.id.AABBCCDD063D" to "gshock-aabbccdd063d"))
        routines.save("gshock-aabbccdd063d", listOf(faceRoutine))
        val content = backup().let { it.copy(places = emptyList()) }
        assertEquals(emptyList<String>(), content.manifest.leftOut)

        freshInstall()
        AppDataFiles.import(context, content, emptyMap())
        assertEquals(listOf(faceRoutine), routines.all("gshock-aabbccdd063d"))
        assertEquals(null, places.name(work.id))
    }

    @Test fun anAreaIdIsNoSecretButATokenStillIs() {
        assertEquals(ExportRules.Verdict.EXPORT, ExportRules.verdict("while.list@w", """{"v":"[{\"cases\":\"in area:878f16e8-06a7-400d-8806-17677a7b20de\"}]"}"""))
        assertEquals(ExportRules.Verdict.SECRET, ExportRules.verdict("x", "878f16e8-06a7-400d-8806-17677a7b20de"))
        assertEquals(ExportRules.Verdict.SECRET, ExportRules.verdict("x", "area:878f16e8 ghp_A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8"))
    }

    @Test fun anAreaMadeAgainHereByTheSameNameTakesTheFilesAndOthersStay() {
        val here = listOf(
            Place(PhonePlaces.HOME_ID, "Home", 52.0, 4.0, 200),
            Place("area:new", "work", 51.21, 4.41, 250),
            Place("area:3333", "Shop", 51.0, 3.0, 100),
        )
        val merged = AppDataTransfer.mergePlaces(here, listOf(home, work, gym))
        assertEquals(listOf(home, work, gym, Place("area:3333", "Shop", 51.0, 3.0, 100)), merged)
        // A damaged place in a file is not taken.
        assertEquals(here, AppDataTransfer.mergePlaces(here, listOf(Place("area:x", " ", 1.0, 1.0, 100), Place("", "X", Double.NaN, 1.0, 100))))
    }
}
