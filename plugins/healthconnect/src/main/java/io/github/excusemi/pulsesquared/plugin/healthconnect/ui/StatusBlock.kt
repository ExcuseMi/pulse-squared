package io.github.excusemi.pulsesquared.plugin.healthconnect.ui

import io.github.excusemi.pulsesquared.plugin.healthconnect.HcTexts
import io.github.excusemi.pulsesquared.plugin.healthconnect.RecordType
import io.github.excusemi.pulsesquared.plugin.healthconnect.SinkStatus

/** The status block of the plugin's screen as label and value rows. Pure: the screen reads the inputs off the main thread. */
object StatusBlock {
    data class Row(val label: String, val value: String)

    /**
     * [wanted]: the types the paired watches can fill; [granted]: what Health Connect allows (empty when it could not
     * be asked); [counts]: records written so far; [lastWrite] an ISO local time or null.
     */
    fun rows(
        status: SinkStatus,
        wanted: Set<RecordType>,
        granted: Set<RecordType>,
        counts: Map<RecordType, Long>,
        lastWrite: String?,
        t: (String, Map<String, Any?>) -> String = HcTexts.english,
        routeGranted: Boolean = true,
    ): List<Row> = buildList {
        add(Row("Health Connect", permission(status, wanted, granted, t, routeGranted))) // same in every language
        add(Row(t("row.last_write", emptyMap()), lastWrite?.replace('T', ' ') ?: t("never", emptyMap())))
        val written = RecordType.entries.mapNotNull { r -> counts[r]?.takeIf { it > 0 }?.let { "${t("type.${r.name}", emptyMap())} $it" } }
        add(Row(t("row.written", emptyMap()), if (written.isEmpty()) t("nothing_yet", emptyMap()) else written.joinToString(", ")))
    }

    /** "allowed" only when every wanted type and the route ([routeGranted]) are allowed; else what is missing. */
    fun permission(
        status: SinkStatus, wanted: Set<RecordType>, granted: Set<RecordType>, t: (String, Map<String, Any?>) -> String = HcTexts.english,
        routeGranted: Boolean = true,
    ): String = when {
        status == SinkStatus.NOT_INSTALLED -> t("perm.not_installed", emptyMap())
        status == SinkStatus.UPDATE_REQUIRED -> t("perm.update", emptyMap())
        wanted.isEmpty() -> t("perm.no_watch", emptyMap())
        (wanted - granted).isEmpty() && routeGranted -> t(ALLOWED, emptyMap())
        (wanted intersect granted).isEmpty() -> t("perm.none", emptyMap())
        else -> t("perm.missing", mapOf("types" to (RecordType.entries.filter { it in wanted - granted }.map { t("type.${it.name}", emptyMap()) } +
            listOfNotNull(t("type.ROUTE", emptyMap()).takeIf { !routeGranted })).joinToString(", ")))
    }

    /** The key of the "allowed" state: the screen offers Allow until the first row says it. */
    const val ALLOWED = "perm.allowed"
}
