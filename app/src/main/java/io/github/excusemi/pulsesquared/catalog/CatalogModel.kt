package io.github.excusemi.pulsesquared.catalog

import org.avmedia.gshockapi.driver.Key
import org.avmedia.gshockapi.driver.Keys

/**
 * The settings catalog: every watch setting the app shows, once. A category is one screen opened from Device; it
 * holds sections, a section holds settings, in the order written. The generic settings screen, Home Assistant and
 * the plugins all read the settings from here.
 */
data class Category(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: CategoryIcon,
    /** A colour of design/tokens.json by name ("accent", "heart", "steps", "tide"). */
    val color: String,
    val sections: List<Section>,
    /** False: a hand-designed screen shows these settings (alarms); the generic screen is not used. */
    val generic: Boolean = true,
) {
    val settings: List<CatalogSetting> get() = sections.flatMap { it.settings }
}

enum class CategoryIcon { WATCH, HEART, ACTIVITY, FACE, ALARM, NOTIFICATIONS }

data class Section(val id: String, val title: String, val settings: List<CatalogSetting>, val note: String? = null)

/** How a setting is changed on screen, and what values it takes. */
sealed interface Control {
    data object Switch : Control

    /**
     * One of [values] (canonical: a lower-case word or a whole number); [labels] are the words shown. Only where one is
     * picked by hand: [lines], what a value means, under its label, and [hint], how to pick, above them all.
     */
    data class Choice(
        val values: List<Any>, val labels: List<String> = values.map { it.toString() },
        val lines: Map<Any, String> = emptyMap(), val hint: String? = null,
    ) : Control {
        fun label(value: Any?): String? = values.indexOf(value).takeIf { it >= 0 }?.let { labels.getOrElse(it) { values[it].toString() } }

        /** The lowest to the highest value when all are whole numbers (a length in minutes); null for words. */
        val numbers: IntRange? get() = values.takeIf { v -> v.isNotEmpty() && v.all { it is Int } }?.let { v -> v.minOf { it as Int }..v.maxOf { it as Int } }
    }

    data class Stepper(val range: IntRange, val step: Int = 1) : Control
    data class Slider(val range: IntRange, val step: Int = 1) : Control

    /** `HH:MM`. */
    data object Time : Control

    /** `YYYY-MM-DD`. */
    data object Date : Control

    /** A whole number typed in, inside [range]. */
    data class Number(val range: IntRange) : Control

    /** Text typed in; [problem] says why a text is refused (null: taken). */
    class Text(val problem: (String) -> String?) : Control
}

/** Where a setting's value lives. */
sealed interface Source {
    /** A coded watch setting ([io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry] key [key]). */
    data class Coded(val key: String) : Source

    /** A field of the classic settings ([org.avmedia.gshockapi.model.Settings]). */
    data class Classic(val field: ClassicField) : Source

    /** A value the app keeps on the phone for the watch. */
    data class Phone(val key: PhoneKey) : Source
}

/**
 * A classic setting's field; [onOff] for a true on/off (the only kind a switch may show, [CatalogCheck]). [driverKey]:
 * the same setting on a watch with a data-file driver, read and written through the driver ([ClassicViaDriver]); none
 * where the catalog has a coded twin (auto light, light duration, time format: a driver watch shows
 * the coded one), or no row (the weekday language: no supported watch has it; the button vibration: no driver has it).
 */
enum class ClassicField(val onOff: Boolean = false, val driverKey: Key<*>? = null) {
    LANGUAGE, TIME_FORMAT, DATE_FORMAT(driverKey = Keys.DATE_FORMAT), BUTTON_TONE(true, Keys.BUTTON_TONE), KEY_VIBRATION(true),
    AUTO_LIGHT(true), LIGHT_DURATION, POWER_SAVING(true, Keys.POWER_SAVING), FONT(driverKey = Keys.FONT),
    TIME_ADJUSTMENT(true, Keys.TIME_ADJUSTMENT), ADJUSTMENT_MINUTES(driverKey = Keys.TIME_ADJUSTMENT_MINUTES),
    DO_NOT_DISTURB(true, Keys.DO_NOT_DISTURB),
}

/** A value kept on the phone; [onOff] for a true on/off. */
enum class PhoneKey(val onOff: Boolean = false) { TIME_ADJUSTMENT_NOTIFY(true), FINE_ADJUSTMENT, HR_SENSOR, LINK_IDLE_AFTER_TRANSFER }

enum class Access { READ_WRITE, READ_ONLY }

data class CatalogSetting(
    /** Unique; for a coded setting the registry key, so Home Assistant and the screen name it the same. */
    val id: String,
    val title: String,
    /** One line under the title. */
    val subtitle: String,
    val control: Control,
    val source: Source,
    val unit: String? = null,
    /** A watch without a data-file driver must have this capability, else the setting is hidden. */
    val capability: String? = null,
    /**
     * The driver capability (a key id of the data files, `time.adjustment`) a watch with a data-file driver must list,
     * else the setting is hidden there; null: never on such a watch. See [available].
     */
    val driverKey: String? = null,
    val access: Access = Access.READ_WRITE,
    val rules: List<Rule> = emptyList(),
    val allowed: List<AllowedWhen> = emptyList(),
    /** False: not a row on the watch's pages (another setting of the app sets it), still there for plugins and Home Assistant. */
    val onPage: Boolean = true,
    /**
     * Its name outside its section, in the Recent lines and the App log, when [title] alone says too little there
     * ("Time" of the smart alarm: "Smart alarm time"); null: [title].
     */
    val eventTitle: String? = null,
)

/**
 * True when the watch with catalog [capabilities] has [setting]: by the setting's [CatalogSetting.driverKey] on a watch
 * with a data-file driver ([Capabilities.CODED_SETTINGS] with the driver's capability ids), else by its
 * [CatalogSetting.capability] (the model table, as before the drivers). A setting that needs neither is on every watch.
 */
fun available(setting: CatalogSetting, capabilities: Set<String>): Boolean =
    if (Capabilities.CODED_SETTINGS in capabilities) setting.driverKey?.let { it in capabilities } ?: (setting.capability == null)
    else setting.capability == null || setting.capability in capabilities

/** How a setting shows now: hidden, disabled with a reason, and the values that may be picked. */
data class Presentation(val visible: Boolean, val enabled: Boolean, val reason: String?, val values: List<Any>?)

object Present {
    /** The reason a read-only setting shows. */
    const val READ_ONLY = "Read from the watch, not changed here"

    /** [setting] in [ctx], with [global] rules first (not connected, a transfer running). */
    fun of(setting: CatalogSetting, ctx: CondContext, global: List<Rule> = emptyList()): Presentation {
        val capOk = available(setting, ctx.capabilities)
        val firing = (global + setting.rules).filter { Conditions.eval(it.whenTrue, ctx) }
        val hidden = !capOk || firing.any { it.effect == Effect.HIDE }
        val disable = firing.firstOrNull { it.effect == Effect.DISABLE }
        val readOnly = setting.access == Access.READ_ONLY
        val values = (setting.control as? Control.Choice)?.let { choice ->
            setting.allowed.firstOrNull { Conditions.eval(it.whenTrue, ctx) }?.values ?: choice.values
        }
        return Presentation(
            visible = !hidden,
            enabled = !hidden && disable == null && !readOnly,
            reason = disable?.reason ?: if (readOnly) READ_ONLY else null,
            values = values,
        )
    }
}
