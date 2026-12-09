package io.github.excusemi.pulsesquared.catalog

/**
 * The measurements of a watch's family as one watch value ([KEY]), so plugins read them through the values they
 * already get: measurement id to supported (true, false, null = unknown), gathering, when, requirements in words with
 * the settings they read, steps to start it on the watch, minutes until available, and the value keys that hold it.
 */
object MeasurementsValue {
    const val KEY = "watch.measurements"

    fun of(profiles: List<FamilyProfile>, watchName: String): Map<String, Map<String, Any?>> {
        val family = FamilyProfiles.family(profiles, watchName)
        return Measurements.ALL.associate { m ->
            val f = family?.of(m.id)
            m.id to linkedMapOf(
                "title" to m.title,
                "unit" to m.unit,
                "kind" to m.kind.name.lowercase(),
                "values" to m.values,
                "supported" to f?.supported,
                "gathering" to f?.gathering?.name?.lowercase(),
                "when" to f?.whenGathered?.name?.lowercase(),
                "requirements" to f?.let { p ->
                    p.requirements.map(MeasurementHints::describe) +
                        p.history.map { MeasurementHints.history(it) }
                }.orEmpty(),
                "required_settings" to f?.requirements?.flatMap { Conditions.settingsIn(it) }?.distinct().orEmpty(),
                "steps" to family?.let { fam -> f?.steps?.map { MeasurementHints.step(it, fam) } }.orEmpty(),
                "available_after_min" to f?.availableAfter?.first,
                "available_after_max" to f?.availableAfter?.last,
            )
        }
    }

    /** The same as the interface's measurement catalogue ([io.github.excusemi.pulsesquared.plugin.api.PluginHost.measurementCatalog]). */
    fun infos(profiles: List<FamilyProfile>, watchName: String): List<io.github.excusemi.pulsesquared.plugin.api.MeasurementInfo> =
        of(profiles, watchName).map { (id, m) ->
            fun strings(key: String) = (m[key] as? List<*>).orEmpty().map { it.toString() }
            val min = m["available_after_min"] as? Int
            val max = m["available_after_max"] as? Int
            io.github.excusemi.pulsesquared.plugin.api.MeasurementInfo(
                id = id, title = m["title"] as String, unit = m["unit"] as String?, kind = m["kind"] as String,
                valueKeys = strings("values"), supported = m["supported"] as Boolean?,
                gathering = m["gathering"] as String?, whenGathered = m["when"] as String?,
                requirements = strings("requirements"), requiredSettings = strings("required_settings").toSet(),
                steps = strings("steps"), availableAfterMinutes = if (min != null && max != null) min..max else null,
            )
        }
}
