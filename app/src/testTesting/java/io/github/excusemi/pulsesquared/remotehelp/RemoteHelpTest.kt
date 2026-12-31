package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.plugin.jsruntime.RemoteSwitch
import io.github.excusemi.pulsesquared.smartalarm.DayKind
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import io.github.excusemi.pulsesquared.smartalarm.WatchAlarmState
import io.github.excusemi.pulsesquared.wakeup.Held
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.SlotValue
import io.github.excusemi.pulsesquared.wakeup.SmartValue
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeLevel
import io.github.excusemi.pulsesquared.wakeup.WakeOccurrence
import io.github.excusemi.pulsesquared.wakeup.WakeWhy
import io.github.excusemi.pulsesquared.wakeup.WatchWant
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteGateTest {
    private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val other = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val pub = Base64.getEncoder().encodeToString(pair.public.encoded)
    private val now = 1_800_000_000L
    private var stored = ""
    private var clockNow = now
    private val seen = SeenIds({ stored }, { stored = it }) { clockNow }
    private val gate = RemoteGate("ab12cd34", seen, pub) { now }

    private fun payload(id: String = "20261128t0900-ab12", device: String = "ab12cd34", issued: Long = now - 60, expires: Long = now + 3600, kind: String = "state", args: String = "{}") =
        """{"args":$args,"device":"$device","expires":$expires,"id":"$id","issued":$issued,"kind":"$kind","reason":"check the alarm","v":1}"""

    private fun line(p: String, key: java.security.PrivateKey = pair.private): String {
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(key); update(p.toByteArray()); Base64.getEncoder().encodeToString(sign()) }
        return JsonObject().apply { addProperty("payload", p); addProperty("sig", sig) }.toString()
    }

    private fun why(g: Gate) = (g as Gate.Refused).why

    @Test fun aSignedCommandForThisPhoneRuns() {
        val g = gate.check(line(payload(kind = "set_setting", args = """{"id":"auto_light","value":true}""")))
        val c = (g as Gate.Run).command
        assertEquals("20261128t0900-ab12", c.id)
        assertEquals("set_setting", c.kind)
        assertEquals("auto_light", c.args.get("id").asString)
        assertEquals("check the alarm", c.reason)
    }

    @Test fun aBadSignatureIsRefused() {
        assertEquals("bad signature", why(gate.check(line(payload(), other.private))))
        // The payload changed after signing: one byte is enough.
        val good = JsonParser.parseString(line(payload())).asJsonObject
        val bent = JsonObject().apply { addProperty("payload", payload().replace("state", "replan")); add("sig", good.get("sig")) }
        assertEquals("bad signature", why(gate.check(bent.toString())))
        assertEquals("no signature", why(gate.check("""{"payload":"{}"}""")))
        assertEquals("not a command line", why(gate.check("hello")))
    }

    @Test fun anotherDeviceOrAnExpiredOrTooLongCommandIsRefused() {
        assertEquals("for another device", why(gate.check(line(payload(device = "00000000")))))
        assertEquals("expired", why(gate.check(line(payload(issued = now - 7200, expires = now - 1)))))
        assertEquals("lives longer than 24 h", why(gate.check(line(payload(issued = now, expires = now + 25 * 3600)))))
        assertEquals("issued in the future", why(gate.check(line(payload(issued = now + 3600, expires = now + 7200)))))
        assertEquals("unknown kind reboot", why(gate.check(line(payload(kind = "reboot")))))
        // The refusal names the id when the line has one, so the receiver takes it off the queue.
        assertEquals("20261128t0900-ab12", (gate.check(line(payload(device = "00000000"))) as Gate.Refused).id)
    }

    @Test fun aCommandRunsOnce() {
        val l = line(payload())
        assertTrue(gate.check(l) is Gate.Run)
        seen.add("20261128t0900-ab12", now + 3600)
        assertEquals(Gate.Seen("20261128t0900-ab12"), gate.check(l))
    }

    /** An id is kept until its command expires, however many commands come after it. */
    @Test fun anIdIsKeptUntilItsCommandExpires() {
        val l = line(payload(expires = now + 20 * 3600))
        seen.add("20261128t0900-ab12", now + 20 * 3600)
        repeat(2000) { seen.add("id-$it", now + 600) }
        assertEquals(Gate.Seen("20261128t0900-ab12"), gate.check(l))
        // An hour on, the short ones are gone, the long one stays.
        clockNow = now + 3600
        seen.add("later-1", now + 7200)
        assertFalse("id-5" in seen)
        assertTrue("20261128t0900-ab12" in seen)
        assertTrue("later-1" in seen)
        assertEquals(2, stored.split(',').size)
    }

    @Test fun idsOfTheOlderFormAreKeptForADay() {
        stored = "old-1,old-2"
        seen.add("new-1", now + 600)
        assertTrue("old-1" in seen && "old-2" in seen && "new-1" in seen)
        clockNow = now + RemoteGate.MAX_LIFETIME_S + RemoteGate.SKEW_S + 1
        seen.add("new-2", clockNow + 600)
        assertFalse("old-1" in seen)
        assertTrue("new-2" in seen)
    }

    @Test fun theAppKnowsTheRemoteHelpKey() {
        // A real P-256 public key, as the PC tool checks too.
        val k = java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(Base64.getDecoder().decode(RemoteKey.PUBLIC)))
        assertEquals("EC", k.algorithm)
    }

    /** A line as the developer side of remote help writes it (it expired: only a test clock takes it). */
    @Test fun theToolsLinesPassWithTheAppsKey() {
        val line = """{"payload": "{\"args\":{\"id\":\"auto_light\",\"value\":true},\"device\":\"ab12cd34\",\"expires\":1795824824,\"id\":\"20261128t000744-c96df7\",\"issued\":1795824464,\"kind\":\"set_setting\",\"reason\":\"tool test\",\"v\":1}", "sig": "MEQCIDGJIIUR9eB0MeXRsOkpLaeAN05+X2EDntNgsb3OK/nDAiB6puLLT0r3A2Xl+zoH5Uiwlz3nvQd5dkw7OI72jMmZVg=="}"""
        val real = RemoteGate("ab12cd34", SeenIds({ "" }, {}), clock = { 1795824500L })
        assertEquals("auto_light", ((real.check(line) as Gate.Run).command.args.get("id").asString))
        assertEquals("expired", why(RemoteGate("ab12cd34", SeenIds({ "" }, {}), clock = { 1795828000L }).check(line)))
    }

    @Test fun aResultIsOneJsonLine() {
        val l = RemoteResult.text("20261128t0900-ab12", "replan", true, "planned", now).line("ab12cd34", "1.2.3")
        val o = JsonParser.parseString(l).asJsonObject
        assertEquals("20261128t0900-ab12", o.get("id").asString)
        assertTrue(o.get("ok").asBoolean)
        assertEquals("planned", o.get("output").asString)
        assertFalse('\n' in l)
    }

    @Test fun theCommandsAddressIsNextToTheUpload() {
        assertEquals("https://example.org/sq/commands/ab12cd34", RemoteHelp.commandsAddress("https://example.org/sq/logs", "ab12cd34"))
        assertEquals(null, RemoteHelp.commandsAddress("not an address", "ab12cd34"))
    }
}

class RemoteEditsTest {
    private fun s(id: String) = SettingsCatalog.find(id)!!

    @Test fun aValueSetByHandCanBeHandedBackToTheWatch() {
        // `set resting_heart_rate_by_you false`: the watch measures the resting heart rate again.
        for (id in SettingsCatalog.MEASURED_BY_WATCH.values) {
            assertEquals(false, RemoteEdits.settingValue(s(id), JsonPrimitive(false)).getOrThrow())
            assertEquals(true, RemoteEdits.settingValue(s(id), JsonPrimitive("true")).getOrThrow())
        }
    }

    @Test fun settingValuesAreTakenAsTheScreenTakesThem() {
        assertEquals(true, RemoteEdits.settingValue(s("auto_light"), JsonPrimitive(true)).getOrThrow())
        assertEquals(false, RemoteEdits.settingValue(s("auto_light"), JsonPrimitive("off")).getOrThrow())
        assertTrue(RemoteEdits.settingValue(s("auto_light"), JsonPrimitive(3)).isFailure)
        assertEquals("06:30", RemoteEdits.settingValue(s("smart_alarm_time"), JsonPrimitive("06:30")).getOrThrow())
        assertTrue(RemoteEdits.settingValue(s("smart_alarm_time"), JsonPrimitive("6:30")).isFailure)
        assertEquals(180, RemoteEdits.settingValue(s("profile_height_cm"), JsonPrimitive(180)).getOrThrow())
        assertTrue(RemoteEdits.settingValue(s("profile_height_cm"), JsonPrimitive(400)).isFailure)
        val slider = io.github.excusemi.pulsesquared.catalog.CatalogSetting("slider", "Slider", "ms", io.github.excusemi.pulsesquared.catalog.Control.Slider(-1000..1000, 50),
            io.github.excusemi.pulsesquared.catalog.Source.Phone(io.github.excusemi.pulsesquared.catalog.PhoneKey.FINE_ADJUSTMENT))
        assertEquals(-50, RemoteEdits.settingValue(slider, JsonPrimitive("-50")).getOrThrow())
        assertTrue(RemoteEdits.settingValue(slider, JsonPrimitive(-55)).isFailure)
        // Its range starts at 100 and its steps are 500: 6,000 is a goal the screen's list of values has too.
        for (goal in listOf(6000, 6500, 100, 200000)) assertEquals(goal, RemoteEdits.settingValue(s("step_goal"), JsonPrimitive(goal)).getOrThrow())
        for (goal in listOf(6100, 0, 200500)) assertTrue(RemoteEdits.settingValue(s("step_goal"), JsonPrimitive(goal)).isFailure)
        val choice = s("light_duration")
        val first = (choice.control as io.github.excusemi.pulsesquared.catalog.Control.Choice).values.first()
        assertEquals(first, RemoteEdits.settingValue(choice, JsonPrimitive(first.toString())).getOrThrow())
        assertTrue(RemoteEdits.settingValue(choice, JsonPrimitive("blinding")).isFailure)
        assertTrue(RemoteEdits.settingValue(choice, null).isFailure)
    }

    private val work = WakeAlarm("w", time = LocalTime.of(6, 45), days = WakeAlarm.WORK_DAYS, free = FreeRule(Mode.OFF))
    private fun args(json: String) = JsonParser.parseString(json).asJsonObject

    @Test fun anAlarmIsPatchedAddedAndDeleted() {
        val patched = RemoteEdits.alarms(listOf(work), args("""{"patch":{"id":"w","time":"06:30","level":"WATCH_THEN_PHONE","heavy":true}}""")).getOrThrow()
        assertEquals(listOf(work.copy(time = LocalTime.of(6, 30), level = WakeLevel.WATCH_THEN_PHONE, heavy = true)), patched)
        val added = RemoteEdits.alarms(listOf(work), args("""{"patch":[{"id":"n","time":"08:00","days":"6,7"}]}""")).getOrThrow()
        assertEquals(listOf("w", "n"), added.map { it.id })
        assertEquals(setOf(java.time.DayOfWeek.SATURDAY, java.time.DayOfWeek.SUNDAY), added[1].days)
        assertEquals(emptyList<WakeAlarm>(), RemoteEdits.alarms(listOf(work), args("""{"patch":{"id":"w","delete":true}}""")).getOrThrow())
    }

    @Test fun beforeTheFirstAppointmentTakesAnyMinutesInRange() {
        fun before(v: String) = RemoteEdits.alarms(listOf(work), args("""{"patch":{"id":"w","appointment":{"before":$v}}}"""))
        assertEquals(25, before("25").getOrThrow().single().appointment?.before)
        assertEquals(480, before("480").getOrThrow().single().appointment?.before)
        for (bad in listOf("4", "481", "\"soon\"")) assertTrue(bad, before(bad).isFailure)
    }

    @Test fun aWrongAlarmFieldIsRefusedNotBent() {
        for (bad in listOf("""{"id":"w","time":"25:00"}""", """{"id":"w","level":"LOUD"}""", """{"id":"w","window":20}""", """{"id":"w","colour":"red"}""",
            """{"id":"w","days":"0,8"}""", """{"id":"w","free":"LATER,9"}""", """{"id":"x"}""", """{"time":"07:00"}""")) {
            assertTrue(bad, RemoteEdits.alarms(listOf(work), args("""{"patch":$bad}""")).isFailure)
        }
        assertTrue(RemoteEdits.alarms(listOf(work), args("{}")).isFailure)
        assertTrue(RemoteEdits.alarms(listOf(work), args("""{"list":[{"id":"a","time":"07:00"},{"id":"a","time":"08:00"}]}""")).isFailure)
    }

    @Test fun aListReplacesAll() {
        val out = RemoteEdits.alarms(listOf(work), args("""{"list":[{"id":"a","time":"07:00","days":"1,2,3,4,5","free":"OTHER,540","window":45}]}""")).getOrThrow()
        assertEquals(listOf(WakeAlarm("a", time = LocalTime.of(7, 0), days = WakeAlarm.WORK_DAYS, free = FreeRule(Mode.OTHER, 540), window = 45)), out)
    }

    @Test fun oneOffDays() {
        val today = LocalDate.of(2026, 11, 28)
        val a = args("""{"date":"2026-11-30","time":"05:40","alarm":"w"}""")
        val set = RemoteEdits.oneOff(emptyList(), listOf(work), a, today).getOrThrow()
        assertEquals(listOf(OneOff(LocalDate.of(2026, 11, 30), "w", LocalTime.of(5, 40))), set)
        val skip = RemoteEdits.oneOff(set, listOf(work), args("""{"date":"2026-11-30","time":"skip","alarm":"w"}"""), today).getOrThrow()
        assertEquals(listOf(OneOff(LocalDate.of(2026, 11, 30), "w", null)), skip)
        assertEquals(emptyList<OneOff>(), RemoteEdits.oneOff(skip, listOf(work), args("""{"date":"2026-11-30","time":"clear","alarm":"w"}"""), today).getOrThrow())
        assertTrue(RemoteEdits.oneOff(emptyList(), listOf(work), args("""{"date":"2026-11-27","time":"skip"}"""), today).isFailure)
        assertTrue(RemoteEdits.oneOff(emptyList(), listOf(work), args("""{"date":"2026-11-30","time":"skip","alarm":"nope"}"""), today).isFailure)
        assertTrue(RemoteEdits.oneOff(emptyList(), listOf(work), args("""{"date":"2026-11-30","time":"later"}"""), today).isFailure)
    }
}

class RemoteStateTest {
    @Test fun theWakeUpPartShowsAlarmsNextAndWhatTheWatchHolds() {
        val zone = ZoneId.of("Europe/Brussels")
        val alarm = WakeAlarm("w", time = LocalTime.of(6, 45), days = WakeAlarm.WORK_DAYS)
        val at = ZonedDateTime.of(2026, 11, 30, 6, 45, 0, 0, zone)
        val occ = WakeOccurrence("w", at, WakeLevel.WATCH, 30, DayKind.WORK, WakeWhy.DAYS)
        val watch = WatchAlarmState(Held(SmartValue(true, 405, 30), respect = SmartValue(true, 400, 30)), slot = 3, backup = Held(SlotValue(true, 408), attempted = SlotValue(true, 408)), failed = true)
        val o = RemoteState.wake(listOf(alarm), listOf(OneOff(LocalDate.of(2026, 12, 1), null, null)), listOf(occ), watch, WatchWant(SmartValue(true, 405), SlotValue(true, 408), Instant.parse("2026-11-29T05:46:00Z")))
        assertEquals("w", o.getAsJsonArray("alarms")[0].asJsonObject.get("id").asString)
        assertEquals("skip", o.getAsJsonArray("oneOffs")[0].asJsonObject.get("time").asString)
        assertEquals("*", o.getAsJsonArray("oneOffs")[0].asJsonObject.get("alarm").asString)
        assertEquals("2026-11-30T06:45+01:00", o.getAsJsonArray("next")[0].asJsonObject.get("at").asString)
        val w = o.getAsJsonObject("watch")
        assertEquals("06:45", w.getAsJsonObject("smart").getAsJsonObject("known").get("time").asString)
        assertEquals("06:40", w.getAsJsonObject("smart").getAsJsonObject("respect").get("time").asString)
        assertTrue(w.getAsJsonObject("smart").get("attempted").isJsonNull)
        assertEquals(4, w.get("backupSlot").asInt)
        assertEquals("06:48", w.getAsJsonObject("backup").getAsJsonObject("attempted").get("time").asString)
        assertTrue(w.get("lastWriteFailed").asBoolean)
        assertEquals("2026-11-29T05:46:00Z", w.getAsJsonObject("wantNow").get("nextChange").asString)
    }

    @Test fun valuesBecomeJson() {
        assertEquals(JsonPrimitive(true), RemoteState.value(true))
        assertEquals(JsonPrimitive(3), RemoteState.value(3))
        assertEquals(JsonPrimitive("06:30"), RemoteState.value("06:30"))
        assertTrue(RemoteState.value(null).isJsonNull)
    }

    @Test fun aJsPluginsSwitchAnswers() {
        RemoteRun.jsOutcome("face_schedule", true, RemoteSwitch.Done("Wijzerplaatschema", null)).let { assertTrue(it.ok); assertEquals("face_schedule (Wijzerplaatschema, JS) on", it.summary) }
        RemoteRun.jsOutcome("face_schedule", false, RemoteSwitch.Done("Wijzerplaatschema", null)).let { assertTrue(it.ok); assertTrue(it.summary.endsWith(" off")) }
        RemoteRun.jsOutcome("face_schedule", true, RemoteSwitch.Done("Wijzerplaatschema", "Off: boom")).let { assertFalse(it.ok); assertTrue(it.summary.contains("not running: Off: boom")) }
        RemoteRun.jsOutcome("charge_reminder", true, RemoteSwitch.NotSeen).let { assertFalse(it.ok); assertTrue(it.summary.contains("never approved")) }
        RemoteRun.jsOutcome("x", true, RemoteSwitch.Missing).let { assertFalse(it.ok); assertEquals("no plugin x", it.summary) }
    }
}
