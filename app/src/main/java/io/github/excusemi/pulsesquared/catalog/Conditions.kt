package io.github.excusemi.pulsesquared.catalog

/**
 * The condition language of the settings catalog. A condition looks at other settings' values, the watch's
 * capabilities, its firmware, and the app's state, and combines with and / or / not. A setting whose value was not
 * read makes every comparison on it false.
 */
sealed interface Cond {
    /** Setting [setting] has [value]. */
    data class Eq(val setting: String, val value: Any) : Cond

    /** Setting [setting] has one of [values]. */
    data class In(val setting: String, val values: Set<Any>) : Cond

    /** Setting [setting] is a number from [min] to [max]. */
    data class Range(val setting: String, val min: Int, val max: Int) : Cond

    /** The watch has capability [name] (one of [Capabilities.KNOWN]). */
    data class Capability(val name: String) : Cond

    /** The watch's firmware is at least [min] and at most [max] (dotted numbers); false while the firmware is unknown. */
    data class Firmware(val min: String? = null, val max: String? = null) : Cond

    /** The app's state [key] (one of [AppStates.KNOWN]) is [value]. */
    data class AppState(val key: String, val value: Any = true) : Cond

    data class And(val all: List<Cond>) : Cond
    data class Or(val any: List<Cond>) : Cond
    data class Not(val cond: Cond) : Cond
}

fun all(vararg c: Cond): Cond = Cond.And(c.toList())
fun any(vararg c: Cond): Cond = Cond.Or(c.toList())
fun not(c: Cond): Cond = Cond.Not(c)

enum class Effect { HIDE, DISABLE }

/** While [whenTrue] holds, the setting gets [effect]; [reason] is the line shown in place of its subtitle. */
data class Rule(val whenTrue: Cond, val effect: Effect, val reason: String = "")

/** While [whenTrue] holds, only [values] may be picked (the first matching entry counts). */
data class AllowedWhen(val whenTrue: Cond, val values: List<Any>)

/** Everything a condition may look at. */
data class CondContext(
    val values: Map<String, Any?> = emptyMap(),
    val capabilities: Set<String> = emptySet(),
    val firmware: String? = null,
    val app: Map<String, Any?> = emptyMap(),
)

/** The capabilities a condition may name; an unknown one fails the catalog check. */
object Capabilities {
    /**
     * The watch has a data-file driver (every known model): its catalog capabilities are the driver's capability ids
     * and a setting shows by its driver key ([available]), not by the model table.
     */
    const val CODED_SETTINGS = "coded_settings"

    /** Never a capability of a watch without a data-file driver: a setting only a driver brings (do not disturb). */
    const val DRIVER_ONLY = "driver_only"
    const val TIDE_FACE = "face.tide"
    /** The beep style byte (the GBX-H5600 answers without it). */
    const val BEEP_STYLE = "notifications.pattern"
    /** The weekday language byte (the GBX-H5600 ignores it). */
    const val WEEKDAY_LANGUAGE = "time.weekday_language"

    /** The classic watch settings, named as in [io.github.excusemi.pulsesquared.ui.common.WatchFeatureManager]. */
    val CLASSIC = setOf(
        "settings.watch_settings", "locale.date_format", "locale.time_format", "locale.week_language", "settings.power_saving",
        "settings.multiple_fonts", "light.auto_light", "light.duration", "operation_tone.sound", "operation_tone.vibrate",
        "time_adjustment.supported", "time_adjustment.minutes",
    )
    val KNOWN: Set<String> = setOf(CODED_SETTINGS, DRIVER_ONLY, TIDE_FACE, BEEP_STYLE, WEEKDAY_LANGUAGE) + CLASSIC

    /**
     * The catalog capabilities of the watch named [watchName]. With a data-file driver: [CODED_SETTINGS] and the
     * driver's capability ids for that model (`time.adjustment`, `face.tide`, ...), nothing of the model table. Without
     * one: the classic features [classic] says it has ([CLASSIC], the model table), as before the drivers.
     */
    fun of(watchName: String, classic: (String) -> Boolean): Set<String> {
        val driver = io.github.excusemi.pulsesquared.watchvalues.SettingsSeam.capabilities(watchName)
        return if (io.github.excusemi.pulsesquared.watchvalues.SettingsSeam.hasDriver(watchName)) driver + CODED_SETTINGS
        else CLASSIC.filter(classic).toSet()
    }

    /** A watch has tides when its driver says so (the tide face of its data file), never by a model list. */
    fun hasTide(watchName: String): Boolean = TIDE_FACE in io.github.excusemi.pulsesquared.watchvalues.SettingsSeam.capabilities(watchName)
}

/** The app states a condition may name. */
object AppStates {
    const val CONNECTED = "connected"
    const val TRANSFER = "transfer"
    val KNOWN = setOf(CONNECTED, TRANSFER)
}

object Conditions {
    fun eval(c: Cond, ctx: CondContext): Boolean = when (c) {
        is Cond.Eq -> ctx.values[c.setting]?.let { same(it, c.value) } ?: false
        is Cond.In -> ctx.values[c.setting]?.let { v -> c.values.any { same(v, it) } } ?: false
        is Cond.Range -> (ctx.values[c.setting] as? Number)?.toInt()?.let { it in c.min..c.max } ?: false
        is Cond.Capability -> c.name in ctx.capabilities
        is Cond.Firmware -> ctx.firmware?.let { fw ->
            (c.min == null || compareVersions(fw, c.min) >= 0) && (c.max == null || compareVersions(fw, c.max) <= 0)
        } ?: false
        is Cond.AppState -> ctx.app[c.key]?.let { same(it, c.value) } ?: false
        is Cond.And -> c.all.all { eval(it, ctx) }
        is Cond.Or -> c.any.any { eval(it, ctx) }
        is Cond.Not -> !eval(c.cond, ctx)
    }

    private fun same(a: Any, b: Any): Boolean =
        if (a is Number && b is Number) a.toDouble() == b.toDouble() else a == b

    /** Dotted versions by their numbers ("1.10" after "1.9"); a missing part is 0. */
    fun compareVersions(a: String, b: String): Int {
        val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    /** The setting ids [c] reads. */
    fun settingsIn(c: Cond): Set<String> = when (c) {
        is Cond.Eq -> setOf(c.setting)
        is Cond.In -> setOf(c.setting)
        is Cond.Range -> setOf(c.setting)
        is Cond.And -> c.all.flatMap(::settingsIn).toSet()
        is Cond.Or -> c.any.flatMap(::settingsIn).toSet()
        is Cond.Not -> settingsIn(c.cond)
        else -> emptySet()
    }

    fun capabilitiesIn(c: Cond): Set<String> = when (c) {
        is Cond.Capability -> setOf(c.name)
        is Cond.And -> c.all.flatMap(::capabilitiesIn).toSet()
        is Cond.Or -> c.any.flatMap(::capabilitiesIn).toSet()
        is Cond.Not -> capabilitiesIn(c.cond)
        else -> emptySet()
    }

    fun appStatesIn(c: Cond): Set<String> = when (c) {
        is Cond.AppState -> setOf(c.key)
        is Cond.And -> c.all.flatMap(::appStatesIn).toSet()
        is Cond.Or -> c.any.flatMap(::appStatesIn).toSet()
        is Cond.Not -> appStatesIn(c.cond)
        else -> emptySet()
    }
}
