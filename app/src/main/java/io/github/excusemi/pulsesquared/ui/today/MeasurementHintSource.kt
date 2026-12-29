package io.github.excusemi.pulsesquared.ui.today

import android.content.Context
import io.github.excusemi.pulsesquared.catalog.CatalogValues
import io.github.excusemi.pulsesquared.catalog.FamilyProfiles
import io.github.excusemi.pulsesquared.catalog.Hint
import io.github.excusemi.pulsesquared.catalog.MeasurementHints
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import io.github.excusemi.pulsesquared.plugin.api.WatchId

/** The empty-value hints of the current watch: its family profile and its settings as read last. */
object MeasurementHintSource {
    fun forCurrentWatch(context: Context, hub: PluginHub): (String) -> Hint? {
        val key = io.github.excusemi.pulsesquared.session.ScreenWatch.key().takeIf { it.isNotBlank() } ?: return { null }
        val watch = WatchId(key)
        val family = FamilyProfiles.family(FamilyProfiles.get(context), hub.watchName(watch).orEmpty()) ?: return { null }
        val kept = hub.values.kept(watch).values
        val settings = SettingsCatalog.ALL.associate { it.id to kept[CatalogValues.keyOf(it)] }
        val words = io.github.excusemi.pulsesquared.ui.recent.ResWords(context)
        return { id -> MeasurementHints.hint(id, family, settings, words) }
    }

    /** The measurements the current watch never gives, by its family profile; empty while the family is not known. */
    fun notOnCurrentWatch(context: Context, hub: PluginHub): Set<String> {
        val key = io.github.excusemi.pulsesquared.session.ScreenWatch.key().takeIf { it.isNotBlank() } ?: return emptySet()
        val family = FamilyProfiles.family(FamilyProfiles.get(context), hub.watchName(WatchId(key)).orEmpty()) ?: return emptySet()
        return TodayCards.MEASUREMENT.values.filter { family.of(it)?.supported == false }.toSet()
    }

    /** The catalog settings of the current watch as read last, by setting id (a value not read is null); no watch read. */
    fun settingsOfCurrentWatch(hub: PluginHub): Map<String, Any?> {
        val key = io.github.excusemi.pulsesquared.session.ScreenWatch.key().takeIf { it.isNotBlank() } ?: return emptyMap()
        val kept = hub.values.kept(WatchId(key)).values
        return SettingsCatalog.ALL.associate { it.id to kept[CatalogValues.keyOf(it)] }
    }

    /** The category screen that holds setting [id], for "Open ...". */
    fun categoryOf(id: String): String? = SettingsCatalog.placeOf(id)?.first?.id
}
