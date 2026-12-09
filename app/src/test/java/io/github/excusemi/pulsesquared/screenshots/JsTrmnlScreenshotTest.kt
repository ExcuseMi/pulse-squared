package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.plugin.api.PluginStrings
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginPreview
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginView
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsTexts
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginFiles
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginSettings
import io.github.excusemi.pulsesquared.plugin.jsruntime.StoredPlugin
import org.junit.Test

/** The page of the official JS TRMNL, with its settings, in the run's language. */
class JsTrmnlScreenshotTest : ScreenshotTest() {
    private val tags = System.getProperty("shots.locale").orEmpty().let { if (it.isEmpty()) listOf("en") else listOf(it, "en") }

    private fun view(p: StoredPlugin, values: Map<String, Any?>): JsPluginView {
        val m = (ManifestParser.parse(p.files.manifestText!!) as ManifestResult.Ok).manifest
        val texts = PluginStrings(JsTexts.table(m, p.files), tags)
        return JsPluginView(
            p.copy(on = true, approved = m.permissions.toSet()), m, status = "On", stats = "2 runs today, 0.4 ms avg, 0.9 ms max",
            settings = PluginSettings.of(m, p.files.files), values = values, label = { texts.t(it) },
        )
    }

    /** The official JS TRMNL as plugins-js/ has it. */
    private fun bundled(): StoredPlugin {
        val dir = java.io.File("../plugins-js/trmnl").takeIf { it.isDirectory } ?: java.io.File("plugins-js/trmnl")
        val files = dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).invariantSeparatorsPath to it.readText() }
        return StoredPlugin("trmnl", PluginFiles(files), on = false, approved = emptySet())
    }

    private val trmnl = view(bundled(), mapOf("mode" to "shared", "interval_min" to 10))

    @Test fun trmnlLight() = snap("js_trmnl_page", dark = false) { JsPluginPreview(trmnl) }
}
