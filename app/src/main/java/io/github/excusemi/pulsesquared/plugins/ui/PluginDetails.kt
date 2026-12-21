package io.github.excusemi.pulsesquared.plugins.ui

import io.github.excusemi.pulsesquared.plugins.AccessGuard
import io.github.excusemi.pulsesquared.plugins.PluginPermissions

import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import AppText
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginStrings
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.i18n.AppLocale
import io.github.excusemi.pulsesquared.log.Words

/** One folded section of a plugin's details: a title, one short line, and what a tap on the row shows. */
data class DetailSection(val title: String, val line: String, val more: List<String> = emptyList())

/**
 * What a plugin's details page says, one short line per section (the rest behind a tap). Android-free: the words come
 * through [Words] (the screens pass the app's resources, RecentStringsTest checks each key in English and Dutch).
 */
object PluginDetails {
    val EVERYTHING = Words.English.t("detail_everything", "everything your watch provides")
    val ALL_CONTROLS = Words.English.t("detail_all_controls", "all watch settings and notifications")

    /** The first lines of [items], or "N more" beyond [shown]; the whole list goes behind the tap when cut. */
    private fun short(items: List<String>, none: String, w: Words, shown: Int = 2): Pair<String, List<String>> = when {
        items.isEmpty() -> none to emptyList()
        items.size <= shown -> items.joinToString() to emptyList()
        else -> w.t("detail_and_more", "%1\$s and %2\$d more", items.take(shown).joinToString(), items.size - shown) to items
    }

    fun reads(access: PluginAccess, w: Words = Words.English): DetailSection {
        val all = access.reads.sortedBy { it.ordinal }.map { AccessGuard.words(it, w) }
        val title = w.t("detail_reads", "Uses from the app")
        // Everything the watch gives: one line; each kind (also the phone's) behind the tap.
        if (access.reads.containsAll(DataUse.WATCH)) return DetailSection(title, w.t("detail_everything", "everything your watch provides"), all)
        val (line, more) = short(all, w.t("detail_nothing", "nothing"), w)
        return DetailSection(title, line, more)
    }

    fun controls(access: PluginAccess, w: Words = Words.English): DetailSection {
        val all = access.controls.sortedBy { it.ordinal }.map { AccessGuard.words(it, w) }
        val title = w.t("detail_controls", "Controls")
        if (access.controls.containsAll(Control.ALL)) return DetailSection(title, w.t("detail_all_controls", "all watch settings and notifications"), all)
        val (line, more) = short(all, w.t("detail_nothing", "nothing"), w)
        return DetailSection(title, line, more)
    }

    /** The plugin's list [items] of [kind] ("sends_to", "stores") in the app's language: "plugin.<kind>.<index>" of its texts. */
    private fun ownList(plugin: WatchPlugin, kind: String, items: List<String>): List<String> =
        items.mapIndexed { i, english -> own(plugin, "plugin.$kind.$i") { english } }

    fun sections(plugin: WatchPlugin, worksWith: List<String>, w: Words = Words.English): List<DetailSection> {
        val access = runCatching { plugin.access }.getOrNull() ?: PluginAccess()
        val permissions = PluginPermissions.required(access)
        val none = w.t("detail_none", "none")
        // Where it sends first, then what it uses from the app; a part with nothing in it is left out.
        return listOfNotNull(
            short(ownList(plugin, "sends_to", access.sendsTo), w.t("detail_nowhere", "nowhere"), w, shown = 1).let { (l, m) -> DetailSection(w.t("detail_sends_to", "Sends to"), l, m) },
            reads(access, w),
            controls(access, w).takeIf { access.controls.isNotEmpty() },
            short(ownList(plugin, "stores", access.stores), w.t("detail_nothing", "nothing"), w, shown = 1).let { (l, m) -> DetailSection(w.t("detail_stores", "Stores"), l, m) }
                .takeIf { access.stores.isNotEmpty() },
            // No "Works with": the app works only with the H5600 family, and a connection works with each of them.
            DetailSection(
                w.t("detail_permissions", "Permissions"),
                if (permissions.isEmpty()) none else short(permissions.map { it.reason }.distinct(), none, w).first,
                permissions.map { "${it.reason} (${it.name.substringAfterLast('.')})" },
            ),
            about(plugin, w),
        )
    }

    /** The title of [about]'s section: the first-turn-on dialog leaves it out. */
    fun aboutTitle(w: Words = Words.English) = w.t("detail_about", "About this connection")

    /** Author, licence, source and issues; null when the plugin says none of them. */
    fun about(plugin: WatchPlugin, w: Words = Words.English): DetailSection? {
        val author = runCatching { plugin.author }.getOrDefault("")
        val license = runCatching { plugin.license }.getOrDefault("")
        val links = listOfNotNull(
            runCatching { plugin.sourceUrl }.getOrNull()?.takeIf { it.isNotBlank() }?.let { w.t("detail_source", "Code: %1\$s", it) },
            runCatching { plugin.issuesUrl }.getOrNull()?.takeIf { it.isNotBlank() }?.let { w.t("detail_issues", "Issues: %1\$s", it) },
        )
        val line = listOf(author.takeIf { it.isNotBlank() }?.let { w.t("detail_by", "by %1\$s", it) }, license.takeIf { it.isNotBlank() }).filterNotNull().joinToString("  ·  ")
        if (line.isBlank() && links.isEmpty()) return null
        return DetailSection(aboutTitle(w), line.ifBlank { w.t("detail_links", "links") }, links)
    }

    /**
     * [key] of the plugin's own texts ([WatchPlugin.strings]) in the app's language: "plugin.name", "plugin.summary",
     * "plugin.description", "plugin.setup_needs"; [fallback] (its English property) when it has no such text.
     */
    fun own(plugin: WatchPlugin, key: String, fallback: () -> String): String =
        runCatching { plugin.strings.takeIf { it.isNotEmpty() }?.let { PluginStrings(it, AppLocale.current).t(key) } }.getOrNull()
            ?.takeIf { it != key } ?: runCatching(fallback).getOrDefault("")

    /** The name the person sees, in the app's language when the plugin has one. */
    fun name(plugin: WatchPlugin): String = own(plugin, "plugin.name") { plugin.name }

    /** The text first on the page: the description, else the summary. */
    fun description(plugin: WatchPlugin): String =
        own(plugin, "plugin.description") { plugin.description }.ifBlank { own(plugin, "plugin.summary") { plugin.summary } }

    /** What the person must have ("your Home Assistant URL and a token"); null for none. The screen says "Needs ...". */
    fun needs(plugin: WatchPlugin): String? = own(plugin, "plugin.setup_needs") { plugin.setupNeeds }.takeIf { it.isNotBlank() }

    /** The guide link, only an http(s) one. */
    fun guide(plugin: WatchPlugin): String? = runCatching { plugin.infoUrl }.getOrNull()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
}

/**
 * A row that folds: [title] and [line]; a tap anywhere on the row shows [more] below it and a second tap folds it again.
 * Without [more] the row does not fold. A line of [more] that names a link ("Source: https://...") opens it on a tap.
 */
@Composable
internal fun FoldRow(title: String, line: String, more: List<String>, modifier: Modifier = Modifier, titleSize: Int = 12) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().let { m -> if (more.isEmpty()) m else m.clickable { open = !open } }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                AppText(text = title, fontSize = titleSize.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (line.isNotBlank()) AppText(text = line, fontSize = 14.sp)
            }
            if (more.isNotEmpty()) {
                Icon(
                    if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (open) "Fold $title" else "Open $title",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (open) more.forEach { item ->
            val link = item.substringAfter(": ", "").takeIf { it.startsWith("https://") || it.startsWith("http://") }
            AppText(
                text = item, fontSize = 14.sp,
                textDecoration = if (link != null) TextDecoration.Underline else null,
                modifier = Modifier.padding(start = 8.dp, bottom = 2.dp).let { m -> link?.let { l -> m.clickable { runCatching { uri.openUri(l) } } } ?: m },
            )
        }
    }
}

/** What the plugin reads, controls, sends and stores, its permissions and who made it: always shown, each section with its short line (a tap shows the rest). */
@Composable
internal fun PluginDetailSections(sections: List<DetailSection>) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag(PLUGIN_DETAILS_TAG)) {
        sections.forEach { FoldRow(it.title, it.line, it.more) }
    }
}

const val PLUGIN_DETAILS_TAG = "plugin-details"
