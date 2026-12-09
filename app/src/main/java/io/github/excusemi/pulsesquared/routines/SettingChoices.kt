package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.catalog.Access
import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.Category
import io.github.excusemi.pulsesquared.catalog.CondContext
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.Present
import io.github.excusemi.pulsesquared.catalog.Section
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.Source

/** A setting a routine may set, with where its settings page shows it. */
data class SettingChoice(val setting: CatalogSetting, val category: Category, val section: Section)

/**
 * The settings a routine or "Set watch settings" may set on a watch: those of the Watch settings pages this watch has
 * (in catalog order, by page and section), on the watch itself (not the phone's), changeable, with a value a row can
 * pick; none another page owns (the step reminder's rules). [coded]: only the coded ones ("Set watch settings" writes
 * through the plugins' settings writer). Pure.
 */
object SettingChoices {
    fun of(capabilities: Set<String>, coded: Boolean = false): List<SettingChoice> {
        val ctx = CondContext(capabilities = capabilities)
        return any(coded).filter { Present.of(it.setting, ctx).visible }
    }

    /** What [of] gives on some watch: every setting a routine may set on a watch that has it. */
    fun any(coded: Boolean = false): List<SettingChoice> = SettingsCatalog.CATEGORIES.flatMap { c ->
        c.sections.flatMap { sec ->
            sec.settings.filter { s ->
                sec.id !in PERSONAL_SECTIONS && s.id !in PERSONAL && s.onPage && s.access == Access.READ_WRITE && s.source !is Source.Phone && s.id !in SettingsCatalog.OWN_PAGE &&
                    s.control !is Control.Text && s.control != Control.Date && (!coded || s.source is Source.Coded)
            }.map { SettingChoice(it, c, sec) }
        }
    }

    /** Who the person is (height, weight, birthday, the heart rate marks they told): no routine switches these. */
    val PERSONAL_SECTIONS = setOf("profile")
    val PERSONAL = setOf("max_heart_rate", "resting_heart_rate", "vo2max", "max_heart_rate_by_you", "resting_heart_rate_by_you", "vo2max_by_you", "training_background")

    /** "Often set together": after the first pick, the other settings of its section not picked yet. */
    fun often(choices: List<SettingChoice>, picked: List<String>): List<SettingChoice> {
        val first = choices.firstOrNull { it.setting.id == picked.firstOrNull() } ?: return emptyList()
        return choices.filter { it.section == first.section && it.category == first.category && it.setting.id !in picked }
    }
}
