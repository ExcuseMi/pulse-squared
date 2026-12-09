package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.watchvalues.SettingType
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry

/**
 * What is wrong with a catalog, in words; empty when nothing is. CatalogCheckTest runs it on [SettingsCatalog]:
 * a wrong catalog fails the build.
 */
object CatalogCheck {
    fun problems(categories: List<Category>, registryKeys: Set<String>? = WatchSettingRegistry.ALL.map { it.key }.toSet()): List<String> {
        val out = mutableListOf<String>()
        val all = categories.flatMap { it.settings }
        val ids = all.map { it.id }
        ids.groupBy { it }.filter { it.value.size > 1 }.keys.forEach { out += "$it: listed twice" }
        categories.map { it.id }.groupBy { it }.filter { it.value.size > 1 }.keys.forEach { out += "category $it: listed twice" }
        val known = ids.toSet()

        for (s in all) {
            val conds = s.rules.map { it.whenTrue } + s.allowed.map { it.whenTrue }
            for (c in conds) {
                Conditions.settingsIn(c).filter { it !in known }.forEach { out += "${s.id}: condition names unknown setting $it" }
                Conditions.capabilitiesIn(c).filter { it !in Capabilities.KNOWN }.forEach { out += "${s.id}: unknown capability $it" }
                Conditions.appStatesIn(c).filter { it !in AppStates.KNOWN }.forEach { out += "${s.id}: unknown app state $it" }
            }
            if (s.capability != null && s.capability !in Capabilities.KNOWN) out += "${s.id}: unknown capability ${s.capability}"
            if (s.rules.any { it.effect == Effect.DISABLE && it.reason.isBlank() }) out += "${s.id}: a disabling rule without a reason"
            val choice = s.control as? Control.Choice
            if (choice != null) {
                if (choice.labels.size != choice.values.size) out += "${s.id}: ${choice.values.size} values, ${choice.labels.size} labels"
                s.allowed.flatMap { it.values }.filter { it !in choice.values }.forEach { out += "${s.id}: allowed value $it is not one of its values" }
            } else if (s.allowed.isNotEmpty()) out += "${s.id}: allowed values on a setting that is not a choice"
            if (s.title.isBlank() || s.subtitle.isBlank()) out += "${s.id}: title and subtitle are needed"
            switchProblem(s)?.let { out += "${s.id}: $it" }
            val src = s.source
            if (src is Source.Coded && registryKeys != null) {
                if (src.key !in registryKeys) out += "${s.id}: no coded setting ${src.key}"
                if (src.key != s.id) out += "${s.id}: a coded setting has the registry key as its id (${src.key})"
                val reg = WatchSettingRegistry.find(src.key)
                if (reg != null) codecMismatch(s, reg.type)?.let { out += "${s.id}: $it" }
            }
        }
        if (registryKeys != null) {
            val coded = all.mapNotNull { (it.source as? Source.Coded)?.key }.toSet()
            (registryKeys - coded).forEach { out += "coded setting $it is in no category" }
        }
        cycle(all)?.let { out += "condition cycle: " + it.joinToString(" -> ") }
        return out
    }

    /**
     * A switch is only for a true on/off. A choice between values (km or miles, short or long, 12 or 24 h), even of
     * two, is a [Control.Choice] that shows the values. Coded settings are checked against their codec type.
     */
    fun switchProblem(s: CatalogSetting): String? {
        if (s.control != Control.Switch) return null
        val onOff = when (val src = s.source) {
            is Source.Classic -> src.field.onOff
            is Source.Phone -> src.key.onOff
            is Source.Coded -> return null
        }
        return if (onOff) null else "a switch on a setting that is not on/off (use a choice that shows the values)"
    }

    /** The control must take what the codec takes. */
    private fun codecMismatch(s: CatalogSetting, type: SettingType): String? = when (val c = s.control) {
        is Control.Choice -> when (type) {
            is SettingType.Choice -> c.values.filter { it !in type.values }.takeIf { it.isNotEmpty() }?.let { "values $it are not the codec's ${type.values}" }
            is SettingType.Whole -> c.values.filter { it !is Int || it !in type.range || (type.only != null && it !in type.only) }
                .takeIf { it.isNotEmpty() }?.let { "values $it are outside the codec's numbers" }
            else -> "a choice on a ${type::class.simpleName} setting"
        }
        Control.Switch -> if (type != SettingType.Bool) "a switch on a non on/off setting" else null
        Control.Time -> if (type != SettingType.Time) "a time on a non time setting" else null
        Control.Date -> if (type != SettingType.Date) "a date on a non date setting" else null
        is Control.Stepper -> rangeMismatch(c.range, type)
        is Control.Slider -> rangeMismatch(c.range, type)
        is Control.Number -> rangeMismatch(c.range, type)
        is Control.Text -> "text on a watch setting"
    }

    private fun rangeMismatch(r: IntRange, type: SettingType): String? =
        if (type !is SettingType.Whole) "a number on a non number setting"
        else if (r.first < type.range.first || r.last > type.range.last) "range $r is outside the codec's ${type.range}" else null

    /** A loop of settings whose conditions read each other (a setting reading itself counts), or null. */
    fun cycle(settings: List<CatalogSetting>): List<String>? {
        val edges = settings.associate { s -> s.id to (s.rules.map { it.whenTrue } + s.allowed.map { it.whenTrue }).flatMap { Conditions.settingsIn(it) }.toSet() }
        val state = HashMap<String, Int>() // 1 on the path, 2 done
        val path = ArrayList<String>()
        fun visit(id: String): List<String>? {
            when (state[id]) {
                1 -> return path.subList(path.indexOf(id), path.size) + id
                2 -> return null
            }
            state[id] = 1
            path += id
            for (next in edges[id].orEmpty()) visit(next)?.let { return it }
            path.removeAt(path.size - 1)
            state[id] = 2
            return null
        }
        for (id in edges.keys) visit(id)?.let { return it }
        return null
    }
}
