package io.github.excusemi.pulsesquared.plugin.jsruntime

/**
 * The one example plugin of the docs (AGENTS.md in the Plugins folder, the AI hand-off): text for people and AIs who
 * write a plugin. The app never installs it; plugins are only what the person adds.
 */
object DocsExample {
    const val ID = "button_note"

    val MANIFEST = """
# An example JS plugin: a note on the watch when its button is pressed.
id: button_note
name: Button note
version: 0.1.0
# The plugin interface version it was written for.
spi: 0.4.0
description: Shows a notification on the watch when you press its button.
author: Pulse Squared
permissions:
  events: [WATCH_BUTTON_PRESSED]
  actions: [watch.notify]
strings:
  en:
    pressed: Button pressed
  nl:
    pressed: Knop gedrukt""".trimIndent()

    val CODE = """
// Runs on each press of the watch button (permissions.events in manifest.yaml).
// t("pressed") is the text in the app's language: "Knop gedrukt" in Dutch, "Button pressed" in English.
on("WATCH_BUTTON_PRESSED", (event) => {
  watch.notify("Pulse Squared", t("pressed"), { reason: "example" });
});""".trimIndent()

    val files: Map<String, String> get() = mapOf(Manifest.FILE to MANIFEST + "\n", Manifest.DEFAULT_MAIN to CODE + "\n")

    /** As a stored plugin, off and not approved: for the docs and tests. */
    val plugin: StoredPlugin get() = StoredPlugin(ID, PluginFiles(files), on = false, approved = emptySet())
}
