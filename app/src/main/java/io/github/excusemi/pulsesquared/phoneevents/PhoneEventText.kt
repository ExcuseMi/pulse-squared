package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.log.Words

/** The words of the phone sources' events (Recent, App log), in the language of [Words]. Pure. */
object PhoneEventText {
    fun words(e: Event, w: Words = Words.English): String? {
        val f = e.fields
        fun s(key: String) = f[key]?.value as? String
        return when (e.kind) {
            EventKind.DRIVING_STARTED -> if (s(PhoneEventKinds.VIA) == DrivingDetector.VIA_CAR) w.t("phone_ev_driving_auto", "Driving (Android Auto)")
                else w.t("phone_ev_driving", "Driving")
            EventKind.DRIVING_STOPPED -> w.t("phone_ev_stopped_driving", "Stopped driving")
            EventKind.PHONE_ACTIVITY_CHANGED -> s(PhoneEventKinds.ACTIVITY)?.let { w.t("phone_ev_now", "Now %1\$s", activity(it, w)) }
            EventKind.SLEEP_STARTED -> if (s(PhoneEventKinds.BASIS) == SleepDetector.BASIS_HEART_RATE) w.t("phone_ev_asleep_hr", "Asleep (phone and heart rate)")
                else w.t("phone_ev_asleep", "Asleep")
            EventKind.SLEEP_STOPPED -> (f[PhoneEventKinds.MINUTES]?.value as? Number)?.toLong()?.let {
                w.t("phone_ev_awake_slept", "Awake, slept %1\$d h %2\$s", it / 60, "%02d".format(it % 60))
            } ?: when (s(PhoneEventKinds.BASIS)) {
                AwakeSigns.BASIS_WATCH_BUTTON -> w.t("phone_ev_awake_button", "Awake (watch button)")
                AwakeSigns.BASIS_PHONE_USED -> w.t("phone_ev_awake_phone", "Awake (phone in use)")
                AwakeSigns.BASIS_WATCH_STEPS -> w.t("phone_ev_awake_steps", "Awake (steps on the watch)")
                AwakeSigns.BASIS_WAKE_UP -> w.t("phone_ev_awake_wake_up", "Awake (wake-up alarm)")
                AwakeSigns.BASIS_NIGHT_READ -> w.t("phone_ev_awake_night_read", "Awake (the watch's night read)")
                else -> w.t("phone_ev_awake", "Awake")
            }
            EventKind.HOME_ENTERED -> w.t("phone_ev_arrived_home", "Arrived home")
            EventKind.HOME_LEFT -> w.t("phone_ev_left_home", "Left home")
            EventKind.AREA_ENTERED -> s(PhoneEventKinds.AREA)?.let { w.t("phone_ev_arrived_at", "Arrived at %1\$s", it) }
            EventKind.AREA_LEFT -> s(PhoneEventKinds.AREA)?.let { w.t("phone_ev_left", "Left %1\$s", it) }
            EventKind.DND_CHANGED -> s(PhoneEventKinds.MODE)?.let { m ->
                if (m == "ALL") w.t("phone_ev_dnd_off", "Do Not Disturb off") else w.t("phone_ev_dnd_on", "Do Not Disturb on (%1\$s)", dnd(m, w))
            }
            EventKind.HOLIDAY_STARTED -> s(PhoneEventKinds.UNTIL)?.let { u ->
                runCatching { java.time.LocalDate.parse(u) }.getOrNull()?.let { w.t("phone_ev_holiday_until", "Holiday started, until %1\$s", io.github.excusemi.pulsesquared.notifications.HolidayText.day(it)) }
            } ?: w.t("phone_ev_holiday", "Holiday started")
            EventKind.HOLIDAY_ENDED -> w.t("phone_ev_holiday_ended", "Holiday ended")
            EventKind.CHARGING_CHANGED -> if (f[PhoneEventKinds.CHARGING]?.value == true) {
                s(PhoneEventKinds.PLUG)?.let { w.t("phone_ev_charging_plug", "Phone charging (%1\$s)", plug(it, w)) } ?: w.t("phone_ev_charging", "Phone charging")
            } else w.t("phone_ev_not_charging", "Phone not charging")
            EventKind.PHONE_BATTERY_CHANGED -> (f[PhoneEventKinds.LEVEL]?.value as? Number)?.let { w.t("phone_ev_battery", "Phone battery %1\$d%%", it.toInt()) }
            else -> null
        }
    }

    /** "walking", "on a bicycle", ... */
    fun activity(name: String, w: Words = Words.English): String = when (name) {
        "STILL" -> w.t("phone_ev_still", "still")
        "WALKING" -> w.t("phone_ev_walking", "walking")
        "RUNNING" -> w.t("phone_ev_running", "running")
        "ON_BICYCLE" -> w.t("phone_ev_bicycle", "on a bicycle")
        "IN_VEHICLE" -> w.t("phone_ev_vehicle", "in a vehicle")
        else -> name.lowercase().replace('_', ' ')
    }

    /** A DND mode in words: "off", "priority only", "alarms only", "total silence". */
    fun dnd(mode: String, w: Words = Words.English): String = when (mode) {
        "ALL" -> w.t("phone_ev_dnd_mode_off", "off")
        "PRIORITY" -> w.t("phone_ev_dnd_priority", "priority only")
        "ALARMS" -> w.t("phone_ev_dnd_alarms", "alarms only")
        "NONE" -> w.t("phone_ev_dnd_silence", "total silence")
        else -> mode.lowercase()
    }

    private fun plug(p: String, w: Words): String = when (p.uppercase()) {
        "AC" -> w.t("phone_ev_plug_mains", "mains")
        "WIRELESS" -> w.t("phone_ev_plug_wireless", "wireless")
        else -> p.lowercase()
    }
}
