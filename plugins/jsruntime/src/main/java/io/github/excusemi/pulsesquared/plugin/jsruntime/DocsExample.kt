package io.github.excusemi.pulsesquared.plugin.jsruntime

/**
 * The one example plugin of the docs (AGENTS.md in the Plugins folder, the AI hand-off): text for people and AIs who
 * write a plugin. The app never installs it; plugins are only what the person adds.
 */
object DocsExample {
    const val ID = "button_note"

    val MANIFEST = """
# An example JS plugin: a trigger for routines when the watch button is pressed, and a suggested routine.
id: button_note
name: Button note
version: 0.2.0
# The plugin interface version it was written for.
spi: 0.5.0
description: A trigger for your routines when you press the watch button, and a ready-made routine that shows a note.
author: Pulse Squared
permissions:
  events: [WATCH_BUTTON_PRESSED]
provides:
  triggers:
    - {id: pressed, group: watch, name: t_pressed, sentence: t_pressed_s, values: [{id: at, type: time, label: v_at}]}
  suggestions:
    - id: note
      group: watch
      title: sg_note
      about: sg_note_about
      routine:
        trigger: {key: pressed}
        steps: [{key: "app:watch/message", args: {title: sg_note_title, text: sg_note_text}}]
strings:
  en:
    t_pressed: Button pressed
    t_pressed_s: If the watch button is pressed
    v_at: Time
    sg_note: A note on the watch
    sg_note_about: Shows a note when you press the button.
    sg_note_title: Pulse Squared
    sg_note_text: Button pressed at {at}
  nl:
    t_pressed: Knop gedrukt
    t_pressed_s: Als de knop van het horloge gedrukt wordt
    v_at: Tijd
    sg_note: Een briefje op het horloge
    sg_note_about: Toont een briefje als je op de knop drukt.
    sg_note_title: Pulse Squared
    sg_note_text: Knop gedrukt om {at}""".trimIndent()

    val CODE = """
// Runs on each press of the watch button (permissions.events in manifest.yaml) and fires the trigger "pressed".
// The plugin never sends to the watch itself: the person's routines on "pressed" do (the suggestion "note" is one).
on("WATCH_BUTTON_PRESSED", (event) => {
  const now = Date.now();
  triggers.fire("pressed", { key: "press:" + now, values: { at: now } });
});""".trimIndent()

    val files: Map<String, String> get() = mapOf(Manifest.FILE to MANIFEST + "\n", Manifest.DEFAULT_MAIN to CODE + "\n")

    /** As a stored plugin, off and not approved: for the docs and tests. */
    val plugin: StoredPlugin get() = StoredPlugin(ID, PluginFiles(files), on = false, approved = emptySet())
}
