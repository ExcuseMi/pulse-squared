package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.phoneevents.PhoneStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class StartupLineTest {
    @Test
    fun theLineSaysVersionPermissionsAndTheKeptPhoneState() {
        assertEquals(
            "Start: version 0.1.252 (before it 0.1.251); full-screen alarm not allowed; companion association 1 watch; " +
                "phone state as kept: driving, awake, not known, in 1 area, activity in a vehicle",
            StartupLine.line("0.1.252", "0.1.251", false, 1, PhoneStatus(driving = true, asleep = false, areas = listOf("Work"), activity = "in a vehicle")),
        )
        assertEquals(
            "Start: version 0.1.252 (same version as the start before); full-screen alarm allowed; companion association none; " +
                "phone state as kept: not known, not known, at home, in 0 areas, activity not known",
            StartupLine.line("0.1.252", "0.1.252", true, 0, PhoneStatus(atHome = true)),
        )
        assertEquals(
            "Start: version 0.1.252 (first start with this line); full-screen alarm not known; companion association not known; phone state as kept: not read",
            StartupLine.line("0.1.252", null, null, null, null),
        )
    }

    @Test
    fun theProcessBeforeSaysWhyItEnded() {
        assertEquals(
            "Start: the process before ended at 21:58:16: low memory (lmk), it was foreground service [reason 3 LOW_MEMORY; importance 125, memory PSS 312 MB]",
            StartupLine.exitLine(StartupLine.Exit(1, 0, 3, "lmk", 125, 312L * 1024), java.time.LocalTime.of(21, 58, 16, 5)),
        )
        assertEquals(
            "Start: the process before ended at 09:00: not known, it was cached [reason 99 UNKNOWN; importance 400]",
            StartupLine.exitLine(StartupLine.Exit(1, 0, 99, " ", 400, 0), java.time.LocalTime.of(9, 0)),
        )
    }

    /** A kill with no description: the signal, the sub-reason, the memory and the phone's power state tell what it was. */
    @Test
    fun aKillBySignalSaysItsCodesAndThePhonesPowerState() {
        val text = "ApplicationExitInfo(timestamp=1 pid=1 realUid=1 packageUid=1 definingUid=1 user=0 process=app reason=2 (SIGNALED) " +
            "subreason=24 (KILL BACKGROUND) status=9 importance=125 pss=200MB rss=250MB description=null state=empty trace=NULL"
        assertEquals("24 (KILL BACKGROUND)", StartupLine.subReason(text))
        assertEquals(null, StartupLine.subReason("reason=2 subreason=0 (UNKNOWN) status=9"))
        val e = StartupLine.Exit(1, 0, 2, null, 125, 200L * 1024, status = 9, rssKb = 250L * 1024, subReason = StartupLine.subReason(text))
        assertEquals(
            "Start: the process before ended at 20:15:07: killed by a signal, it was foreground service " +
                "[reason 2 SIGNALED, signal 9 (SIGKILL), sub-reason 24 (KILL BACKGROUND); importance 125, memory PSS 200 MB, RSS 250 MB]; " +
                "phone now: battery saver on, background use not restricted, standby bucket rare",
            StartupLine.exitLine(e, java.time.LocalTime.of(20, 15, 7), StartupLine.Power(saver = true, restricted = false, bucket = 40)),
        )
        // A force stop and an app that ended itself.
        assertEquals(
            "Start: the process before ended at 20:15: stopped by the person (force stop) (stop app), it was cached [reason 11 USER_STOPPED; importance 400]",
            StartupLine.exitLine(StartupLine.Exit(1, 0, 11, "stop app", 400, 0), java.time.LocalTime.of(20, 15)),
        )
        assertEquals(
            "Start: the process before ended at 20:15: it ended itself, it was service [reason 1 EXIT_SELF, exit code 3; importance 300]",
            StartupLine.exitLine(StartupLine.Exit(1, 0, 1, null, 300, 0, status = 3), java.time.LocalTime.of(20, 15), StartupLine.Power(null, null, null)),
        )
    }

    private val utc = java.time.ZoneOffset.UTC
    private fun ms(text: String) = java.time.Instant.parse(text).toEpochMilli()
    private val before = StartupLine.Before(pid = 4321, startedMs = ms("2026-12-12T08:37:00Z"), aliveMs = ms("2026-12-12T10:23:40Z"))
    private val boot = ms("2026-12-12T10:31:05Z")
    private val now = ms("2026-12-12T10:33:00Z")

    /** The process before ended with the phone's shutdown: Android kept no record of it, only of an older one. */
    @Test
    fun anOlderProcessRecordIsNotTheProcessBefore() {
        val older = StartupLine.Exit(pid = 1234, atMs = ms("2026-12-12T08:36:39Z"), reason = 16, description = "killDueToPackageUpdate", importance = 125, pssKb = 0)
        assertEquals(null, StartupLine.exitOf(before, older))
        assertEquals(
            "Start: the process before ended without a reason from Android (last sign of life 10:23:40; the phone was restarted at 10:31:05)",
            StartupLine.beforeLine(before, older, boot, now, utc),
        )
        // The same pid again after the restart, yet a record from before that process started: not its end either.
        assertEquals(null, StartupLine.exitOf(before, older.copy(pid = 4321)))
        // Its own record is said as before.
        assertEquals(
            "Start: the process before ended at 10:23:41: low memory (lmk), it was foreground service [reason 3 LOW_MEMORY; importance 125]",
            StartupLine.beforeLine(before, StartupLine.Exit(4321, ms("2026-12-12T10:23:41Z"), 3, "lmk", 125, 0), ms("2026-12-12T07:00:00Z"), now, utc),
        )
        // Nothing kept of the process before (the first start with this line): the latest record.
        assertEquals(older, StartupLine.exitOf(null, older))
        // Last sign of life on another day, no restart since.
        assertEquals(
            "Start: the process before ended without a reason from Android (last sign of life Fri 22:10:00)",
            StartupLine.beforeLine(before.copy(startedMs = ms("2026-12-11T21:00:00Z"), aliveMs = ms("2026-12-11T22:10:00Z")), null, ms("2026-12-10T07:00:00Z"), now, utc),
        )
    }

    @Test
    fun theStartSaysWhatStartedIt() {
        fun cause(locked: Boolean = false, reason: Int? = null, action: String? = null, component: String? = null, updated: Boolean = false, bootMs: Long = boot) =
            StartupLine.causeLine(locked, reason, action, component, updated, bootMs, before, now, utc)
        assertEquals("Start: started by the phone's restart at 10:31:05 (locked boot, before the first unlock)", cause(locked = true))
        assertEquals("Start: started by the phone's restart at 10:31:05 (unlocked boot)", cause(reason = 1))
        assertEquals("Start: started by the phone's restart at 10:31:05 (unlocked boot)", cause(reason = 3, action = "android.intent.action.BOOT_COMPLETED"))
        assertEquals("Start: started by an app update", cause(reason = 3, action = "android.intent.action.MY_PACKAGE_REPLACED"))
        assertEquals("Start: started by opening the app", cause(reason = 6))
        assertEquals("Start: started by an alarm", cause(reason = 0))
        assertEquals("Start: started by a service (GShockCompanionDeviceService)", cause(reason = 10, component = "GShockCompanionDeviceService"))
        // Without Android's reason: a restart since the last sign of life, shortly before.
        assertEquals("Start: started by the phone's restart at 10:31:05", cause())
        val oldBoot = ms("2026-12-10T07:00:00Z")
        assertEquals("Start: started by an app update", cause(updated = true, bootMs = oldBoot))
        assertEquals("Start: what started the app is not known", cause(bootMs = oldBoot))
    }
}
