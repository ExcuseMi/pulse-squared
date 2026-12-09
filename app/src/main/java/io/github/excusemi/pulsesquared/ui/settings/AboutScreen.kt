package io.github.excusemi.pulsesquared.ui.settings

import io.github.excusemi.pulsesquared.search.searchTarget
import AppText
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import AppTextLarge
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.plugins.ui.PluginsViewModel
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.common.AppCard
import io.github.excusemi.pulsesquared.ui.common.HorizontalSeparator
import io.github.excusemi.pulsesquared.ui.watchhealth.ValueRow
import org.avmedia.gshockapi.io.TideStations
import io.github.excusemi.pulsesquared.plugin.api.PluginApi

/** The credits About shows; the full notices (the app this one grew from, the fonts) are in the NOTICE file, also inside the app as an asset. */
internal val CREDITS: List<Pair<String, String>> = listOf(
    "G-Shock Smart Sync by Ivo Zivkov" to "Apache License 2.0. The app this one grew from: github.com/izivkov/CasioGShockSmartSync",
    "GShockAPI by Ivo Zivkov" to "MIT License. The library the app talks to the watch with.",
    "Tide data" to TideStations.ATTRIBUTION,
    "Weather and marine data" to "Open-Meteo.com, licensed CC BY 4.0.",
)

/** Settings > About: the versions, the updates and the licences. The App log and the rest for a bug report are under Troubleshooting. */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    var licences by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    if (licences) {
        val context = androidx.compose.ui.platform.LocalContext.current
        val text = androidx.compose.runtime.remember { noticeText(context) }
        BackHandler { licences = false }
        LicencesContent(text, onBack = { licences = false })
        return
    }
    AboutContent(BuildConfig.VERSION_NAME, BuildConfig.LIBRARY_VERSION, onBack, pluginApi = io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION,
        updates = { io.github.excusemi.pulsesquared.flavor.Flavor.updates.AboutGroup() }, onLicences = { licences = true })
}

/** The NOTICE inside the app (the repository's NOTICE as an asset); empty when it cannot be read. */
internal fun noticeText(context: android.content.Context): String =
    runCatching { context.assets.open("NOTICE").bufferedReader().use { it.readText() } }.getOrDefault("")

/** About > Licences: the whole NOTICE, the attributions and licence texts of the app and what it is made of. */
@Composable
internal fun LicencesContent(text: String, onBack: () -> Unit = {}) {
    io.github.excusemi.pulsesquared.ui.design.SwScreen(stringResource(R.string.settings2_licences_all), onBack = onBack) {
        io.github.excusemi.pulsesquared.ui.design.SwCard {
            Text(NoticeText.reflow(text), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("licences-text"))
        }
    }
}

/** The NOTICE as the page shows it. Pure. */
object NoticeText {
    /**
     * [text] with its hard line breaks inside a paragraph joined, so it wraps to the screen: blank lines, list items
     * ("- ", "* ", "1. ") and the "====" separators keep their own lines; the separators themselves are dropped.
     */
    fun reflow(text: String): String = text.replace("\r\n", "\n").split(Regex("\n\\s*\n")).joinToString("\n\n") { para ->
        val out = StringBuilder()
        for (raw in para.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.all { it == '=' }) continue
            val item = line.startsWith("- ") || line.startsWith("* ") || Regex("^\\d+\\. ").containsMatchIn(line)
            if (out.isNotEmpty()) out.append(if (item) "\n" else " ")
            out.append(line)
        }
        out.toString()
    }.replace(Regex("\n{3,}"), "\n\n").trim()
}

@Composable
internal fun AboutContent(
    appVersion: String,
    libraryVersion: String,
    onBack: () -> Unit = {},
    updates: @Composable () -> Unit = {},
    /** The plugin interface's version, for plugin makers; under Details beside the library's. */
    pluginApi: String? = null,
    /** Opens About > Licences (the whole NOTICE). */
    onLicences: () -> Unit = {},
) {
    io.github.excusemi.pulsesquared.ui.design.SwScreen(stringResource(R.string.settings2_about), onBack = onBack) {
        // The app's version is what a person is asked for; the library's is for a bug report, behind "Details".
        val details = androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
        io.github.excusemi.pulsesquared.ui.design.GroupCard(title = stringResource(R.string.settings2_versions), rows = listOf<@Composable () -> Unit>(
            { io.github.excusemi.pulsesquared.ui.watchhealth.ValueLine(stringResource(R.string.settings2_app_version), appVersion) },
            { SwListRow(stringResource(R.string.misc_details), subtitle = stringResource(R.string.settings2_details_sub), onClick = { details.value = !details.value },
                modifier = androidx.compose.ui.Modifier.testTag("about-details").searchTarget("about/details")) },
        ) + if (!details.value) emptyList() else listOf<@Composable () -> Unit>(
            { io.github.excusemi.pulsesquared.ui.watchhealth.ValueLine(stringResource(R.string.settings2_library_version), libraryVersion) },
        ) + listOfNotNull<@Composable () -> Unit>(pluginApi?.takeIf { details.value }?.let { v ->
            { io.github.excusemi.pulsesquared.ui.watchhealth.ValueLine(stringResource(R.string.settings2_plugin_interface), v) }
        }))
        WatchesGroup()
        updates()
        io.github.excusemi.pulsesquared.ui.design.SectionLabel(stringResource(R.string.settings2_licences))
        io.github.excusemi.pulsesquared.ui.design.SwCard {
            CREDITS.forEach { (title, text) ->
                Column {
                    Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(text, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        GroupCard(rows = listOf<@Composable () -> Unit> {
            SwListRow(stringResource(R.string.settings2_licences_all), subtitle = stringResource(R.string.settings2_licences_all_sub), onClick = onLicences,
                modifier = Modifier.testTag("about-licences").searchTarget("about/licences/all"))
        })
    }
}

/** About > Watches: the watches the app works with, and where owners of other models go. */
@Composable
internal fun WatchesGroup() {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    GroupCard(title = stringResource(R.string.watches_title), rows = listOf<@Composable () -> Unit>(
        { SwListRow(stringResource(R.string.watches_supported), subtitle = stringResource(R.string.watches_supported_sub), subtitleLines = 2) },
        { SwListRow(stringResource(R.string.watches_other), subtitle = stringResource(R.string.watches_other_sub), subtitleLines = 4,
            onClick = { runCatching { uri.openUri(io.github.excusemi.pulsesquared.watch.WatchSupport.SMART_SYNC_URL) } },
            modifier = Modifier.testTag("about-smart-sync")) },
    ))
}

/**
 * Settings > Troubleshooting: what helps the developer find a problem. The App log (with the raw watch frames),
 * and in the testing build sending the logs, sharing the watch's data and remote help. The update channel is in About only.
 */
@Composable
fun TroubleshootingScreen(onBack: () -> Unit, onOpenAppLog: () -> Unit) {
    TroubleshootingContent(onBack, onOpenAppLog, upload = { io.github.excusemi.pulsesquared.flavor.Flavor.support.TroubleshootingRows() })
}

@Composable
internal fun TroubleshootingContent(
    onBack: () -> Unit = {},
    onOpenAppLog: () -> Unit = {},
    upload: @Composable () -> Unit = {},
) {
    io.github.excusemi.pulsesquared.ui.design.SwScreen(stringResource(R.string.settings2_troubleshooting), onBack = onBack) {
        GroupCard(rows = listOf {
            SwListRow(stringResource(R.string.settings2_app_log), subtitle = stringResource(R.string.settings_app_log_sub), onClick = onOpenAppLog,
                modifier = androidx.compose.ui.Modifier.testTag("troubleshooting-app-log").searchTarget("troubleshooting/log"))
        })
        upload()
    }
}
