package io.github.excusemi.pulsesquared.providers.builtin.automations

import android.content.res.Resources
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.SettingType
import io.github.excusemi.pulsesquared.providers.core.ActionSpec
import io.github.excusemi.pulsesquared.providers.core.FieldSpec
import io.github.excusemi.pulsesquared.providers.core.FieldType
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderSupplier
import io.github.excusemi.pulsesquared.providers.core.Role
import io.github.excusemi.pulsesquared.providers.core.SourceKeys

/**
 * The app's own actions as a provider (`app:automations`), declared like a plugin's: ring the phone, buzz the watch,
 * a watch setting (through the same guards as every write), a notification on the phone, a message to people, and
 * the phone's flashlight, media keys, camera and a waypoint. Routines run them as steps ([io.github.excusemi.pulsesquared.routine.live.AppActions]).
 */
object AutomationsProvider {
    val ID = ProviderId("app:automations")

    const val RING = "ring_phone"
    const val BUZZ = "buzz_watch"
    const val SETTING = "watch_setting"
    const val PHONE = "phone_notification"
    /** A message to people: email, ntfy, Home Assistant, SMS, Telegram, Nextcloud Talk, a web link ([io.github.excusemi.pulsesquared.messages.MessageChannels]). */
    const val SEND = "send_message"
    const val FLASHLIGHT = "flashlight"
    const val PLAY_PAUSE = "media_play_pause"
    const val NEXT_TRACK = "media_next"
    const val PREVIOUS_TRACK = "media_previous"
    const val PHOTO = "photo"
    const val WAYPOINT = "waypoint"

    const val F_TITLE = "title"
    const val F_TEXT = "text"
    /** A buzz pattern's id ([io.github.excusemi.pulsesquared.notifications.BuzzPattern]). */
    const val F_PATTERN = "pattern"
    /** "Send a message": the watch's buzz when it went, and when it did not; None: not told. */
    const val F_SENT_PATTERN = io.github.excusemi.pulsesquared.messages.MessageStep.SENT_PATTERN
    const val F_FAILED_PATTERN = io.github.excusemi.pulsesquared.messages.MessageStep.FAILED_PATTERN
    /** "Send a message" of older steps: a switch per result, "false" read as the pattern None. */
    const val F_TELL_SENT = io.github.excusemi.pulsesquared.messages.MessageStep.TELL_SENT
    const val F_TELL_FAILED = io.github.excusemi.pulsesquared.messages.MessageStep.TELL_FAILED
    /** The fields that hold a pattern id: drawn as the pattern choice. */
    val PATTERN_FIELDS = setOf(F_PATTERN, F_SENT_PATTERN, F_FAILED_PATTERN)
    /** The pattern fields whose first choice is None (the watch is not told). */
    val NONE_FIELDS = setOf(F_SENT_PATTERN, F_FAILED_PATTERN)
    /** "Set watch settings" of before 0.5: one setting and its value; read as a group of one ([SettingsStep]). */
    /** "Set watch settings": the settings and their values, a JSON object ([SettingsStep]). */
    const val F_SETTINGS = SettingsStep.F_SETTINGS
    const val F_CHANNEL = io.github.excusemi.pulsesquared.messages.MessageStep.CHANNEL
    const val F_TO = io.github.excusemi.pulsesquared.messages.MessageStep.TO
    const val F_SUBJECT = io.github.excusemi.pulsesquared.messages.MessageStep.SUBJECT
    const val F_LOCATION = io.github.excusemi.pulsesquared.messages.MessageStep.LOCATION
    const val F_METHOD = io.github.excusemi.pulsesquared.messages.MessageStep.METHOD
    const val F_BODY = io.github.excusemi.pulsesquared.messages.MessageStep.BODY
    /** The flashlight step: on, off, or the other way round (a step without it toggles, as before). */
    const val F_TORCH = "torch"
    const val TORCH_TOGGLE = "toggle"
    const val TORCH_ON = "on"
    const val TORCH_OFF = "off"

    fun key(id: String) = SourceKeys.of(ID, id)

    /** The words of the provider in the app's language; tests give their own. */
    interface Words {
        fun t(key: String): String
    }

    /** The string of the app's own action [id]; null for another id. */
    fun actionNameId(id: String): Int? = when (id) {
        RING -> R.string.bind_act_ring
        BUZZ -> R.string.bind_act_buzz
        SETTING -> R.string.bind_act_setting
        PHONE -> R.string.bind_act_phone
        SEND -> R.string.bind_act_send
        FLASHLIGHT -> R.string.torch_step
        PLAY_PAUSE -> io.github.excusemi.pulsesquared.watchbutton.MediaKeys.titleOf(io.github.excusemi.pulsesquared.watchbutton.MediaKey.PLAY_PAUSE)
        NEXT_TRACK -> io.github.excusemi.pulsesquared.watchbutton.MediaKeys.titleOf(io.github.excusemi.pulsesquared.watchbutton.MediaKey.NEXT)
        PREVIOUS_TRACK -> io.github.excusemi.pulsesquared.watchbutton.MediaKeys.titleOf(io.github.excusemi.pulsesquared.watchbutton.MediaKey.PREVIOUS)
        PHOTO -> R.string.photo_action
        WAYPOINT -> R.string.wp_action
        else -> null
    }

    class ResWords(private val res: Resources) : Words {
        override fun t(key: String): String = when (key) {
            "name" -> res.getString(R.string.bind_provider)
            RING -> res.getString(R.string.bind_act_ring)
            BUZZ -> res.getString(R.string.bind_act_buzz)
            SETTING -> res.getString(R.string.bind_act_setting)
            PHONE -> res.getString(R.string.bind_act_phone)
            F_TITLE -> res.getString(R.string.bind_f_title)
            F_TEXT -> res.getString(R.string.bind_f_text)
            F_PATTERN -> res.getString(R.string.bz_pattern)
            BuzzPattern.NONE -> res.getString(R.string.bz_none_tell)
            F_SENT_PATTERN, F_TELL_SENT -> res.getString(R.string.bz_sent)
            F_FAILED_PATTERN, F_TELL_FAILED -> res.getString(R.string.bz_failed)
            F_SETTINGS -> res.getString(R.string.bind_f_settings)
            SEND -> res.getString(R.string.bind_act_send)
            F_CHANNEL -> res.getString(R.string.bind_f_channel)
            F_TO -> res.getString(R.string.bind_f_to)
            "to_about" -> res.getString(R.string.bind_f_to_about)
            F_SUBJECT -> res.getString(R.string.bind_f_subject)
            F_LOCATION -> res.getString(R.string.bind_f_location)
            "location_about" -> res.getString(R.string.bind_f_location_about)
            F_METHOD -> res.getString(R.string.bind_f_method)
            F_BODY -> res.getString(R.string.bind_f_body)
            F_TORCH -> res.getString(R.string.torch_f_mode)
            TORCH_TOGGLE -> res.getString(R.string.torch_toggle)
            TORCH_ON -> res.getString(R.string.torch_on)
            TORCH_OFF -> res.getString(R.string.torch_off)
            "body_about" -> res.getString(R.string.bind_f_body_about)
            else -> actionNameId(key)?.let(res::getString) ?: key
        }
    }

    /**
     * [settings]: the watch settings an action may set on the watch shown (key to its name); empty: none offered.
     * [channels]: the ways to send
     * a message that exist (id to label), the choices of "Send a message". [patterns]: the buzz patterns (id to label),
     * the choices of every buzz.
     */
    fun provider(w: Words, settings: List<SettingInfo> = emptyList(), channels: List<Pair<String, String>> = emptyList(),
        patterns: List<Pair<String, String>> = DEFAULT_PATTERNS): Provider = Provider(
        ID, w.t("name"), setOf(Role.ACTION),
        actions = listOf(
            ActionSpec(BUZZ, w.t(BUZZ), watch = true, fields = listOf(
                FieldSpec(F_PATTERN, w.t(F_PATTERN), FieldType.CHOICE, BuzzPattern.IMPORTANT, choices = patterns),
            )),
            // Any setting or a group of them, each with the control of its settings page (its own rows on the step).
            ActionSpec(SETTING, w.t(SETTING), watch = true, fields = listOf(
                FieldSpec(F_SETTINGS, w.t(F_SETTINGS), FieldType.TEXT, required = true),
            )),
            ActionSpec(RING, w.t(RING)),
            ActionSpec(SEND, w.t(SEND), fields = listOf(
                // Asked first, never picked for the person: the fields after it differ by the way.
                FieldSpec(F_CHANNEL, w.t(F_CHANNEL), FieldType.CHOICE, choices = channels, required = true),
                FieldSpec(F_TO, w.t(F_TO), FieldType.TEXT, description = w.t("to_about"), required = true, after = F_CHANNEL),
                FieldSpec(F_SUBJECT, w.t(F_SUBJECT), FieldType.TEXT, after = F_CHANNEL),
                FieldSpec(F_TEXT, w.t(F_TEXT), FieldType.TEXT),
                // A web link's own: GET or POST, and the body ({text} is the message).
                FieldSpec(F_METHOD, w.t(F_METHOD), FieldType.CHOICE, io.github.excusemi.pulsesquared.messages.WebSend.POST,
                    choices = listOf(io.github.excusemi.pulsesquared.messages.WebSend.POST to "POST", io.github.excusemi.pulsesquared.messages.WebSend.GET to "GET"), after = F_CHANNEL),
                FieldSpec(F_BODY, w.t(F_BODY), FieldType.TEXT, description = w.t("body_about"), after = F_CHANNEL),
                FieldSpec(F_LOCATION, w.t(F_LOCATION), FieldType.SWITCH, "false", description = w.t("location_about")),
                // How the watch is told of each result, None first (not told).
                FieldSpec(F_SENT_PATTERN, w.t(F_SENT_PATTERN), FieldType.CHOICE, BuzzPattern.NONE, choices = listOf(BuzzPattern.NONE to w.t(BuzzPattern.NONE)) + patterns),
                FieldSpec(F_FAILED_PATTERN, w.t(F_FAILED_PATTERN), FieldType.CHOICE, BuzzPattern.IMPORTANT, choices = listOf(BuzzPattern.NONE to w.t(BuzzPattern.NONE)) + patterns),
            )),
            ActionSpec(PHONE, w.t(PHONE), fields = listOf(
                FieldSpec(F_TITLE, w.t(F_TITLE), FieldType.TEXT),
                FieldSpec(F_TEXT, w.t(F_TEXT), FieldType.TEXT),
            )),
            ActionSpec(FLASHLIGHT, w.t(FLASHLIGHT), fields = listOf(
                FieldSpec(F_TORCH, w.t(F_TORCH), FieldType.CHOICE, TORCH_TOGGLE,
                    choices = listOf(TORCH_ON to w.t(TORCH_ON), TORCH_OFF to w.t(TORCH_OFF), TORCH_TOGGLE to w.t(TORCH_TOGGLE))),
            )),
            ActionSpec(PLAY_PAUSE, w.t(PLAY_PAUSE)),
            ActionSpec(NEXT_TRACK, w.t(NEXT_TRACK)),
            ActionSpec(PREVIOUS_TRACK, w.t(PREVIOUS_TRACK)),
            ActionSpec(PHOTO, w.t(PHOTO)),
            ActionSpec(WAYPOINT, w.t(WAYPOINT)),
        ),
    )

    /** What a value of [s] looks like ("on or off", "0 to 10", "HH:MM", "one of ..."). */
    fun hint(s: SettingInfo): String = when (s.type) {
        SettingType.BOOL -> "on / off"
        SettingType.WHOLE -> s.only?.sorted()?.joinToString(", ") ?: s.range?.let { "${it.first}..${it.last}" } ?: "0"
        SettingType.TIME -> "HH:MM"
        SettingType.CHOICE -> s.choices.joinToString(", ")
    }

    /** [raw] as a write of [info] takes it, or why not. Pure. */
    fun parse(info: SettingInfo, raw: String): Result<Any> {
        val p = raw.trim()
        fun no(why: String) = Result.failure<Any>(IllegalArgumentException("${info.label}: $why"))
        if (p.isEmpty()) return no(io.github.excusemi.pulsesquared.log.StepReasons.NO_VALUE)
        return when (info.type) {
            SettingType.CHOICE -> info.choices.firstOrNull { it.equals(p, ignoreCase = true) }?.let { Result.success(it) } ?: no(io.github.excusemi.pulsesquared.log.StepReasons.oneOf(info.choices.joinToString(", ")))
            SettingType.BOOL -> when (p.lowercase()) {
                "on", "true", "1", "yes", "aan", "ja" -> Result.success(true)
                "off", "false", "0", "no", "uit", "nee" -> Result.success(false)
                else -> no(io.github.excusemi.pulsesquared.log.StepReasons.ON_OR_OFF)
            }
            SettingType.WHOLE -> {
                val n = p.toIntOrNull()
                when {
                    n == null -> no(io.github.excusemi.pulsesquared.log.StepReasons.A_WHOLE_NUMBER)
                    info.range != null && n !in info.range!! -> no(io.github.excusemi.pulsesquared.log.StepReasons.range(info.range!!.first, info.range!!.last))
                    info.only != null && n !in info.only!! -> no(io.github.excusemi.pulsesquared.log.StepReasons.oneOf(info.only!!.sorted().joinToString(", ")))
                    else -> Result.success(n)
                }
            }
            SettingType.TIME -> Regex("^([01]?[0-9]|2[0-3]):([0-5][0-9])$").matchEntire(p)
                ?.let { Result.success(it.groupValues[1].padStart(2, '0') + ":" + it.groupValues[2]) } ?: no(io.github.excusemi.pulsesquared.log.StepReasons.A_TIME)
        }
    }

    /** The registry's supplier: names in the app's language, the settings of the watch shown. */
    fun supplier(words: () -> Words, settings: () -> List<SettingInfo>,
        channels: () -> List<Pair<String, String>> = { io.github.excusemi.pulsesquared.messages.MessageChannels.choices() },
        patterns: () -> List<Pair<String, String>> = { DEFAULT_PATTERNS }) = ProviderSupplier {
        listOf(provider(words(), runCatching { settings() }.getOrDefault(emptyList()),
            runCatching { channels() }.getOrDefault(emptyList()), runCatching { patterns() }.getOrDefault(DEFAULT_PATTERNS)))
    }

    /** The built-in patterns by id, where no words are at hand (tests). */
    val DEFAULT_PATTERNS: List<Pair<String, String>> = BuzzPattern.BUILT_IN.map { it to it }
}
