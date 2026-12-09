package io.github.excusemi.pulsesquared.plugin.jsruntime

/** What a call asked of the watch button: hold it for [seconds] (so that presses go to this plugin only), or (null) let it go. */
data class HoldCommand(val seconds: Int?)

/**
 * How the app's watch button list ([io.github.excusemi.pulsesquared.watchbutton.WatchButton]) and the runtime meet: the
 * list says which plugins are bound, the plugin may hold the button while it is busy. A test, or an app without the
 * list, sets none: every plugin that listens gets the press the old way.
 */
interface ButtonLink {
    /** Whether the press goes through the list now (the watch has the button); else it reaches the listeners as an event. */
    fun planned(): Boolean
    /** Whether plugin [id]'s step is in the list. */
    fun bound(id: String): Boolean
    /** Plugin [id] holds the button for [ms]; it goes to it alone. */
    fun hold(id: String, ms: Long)
    /** Plugin [id] lets the button go (also when it stops). */
    fun release(id: String)
}

/** `button.*` for JS plugins: no permission, but only a plugin whose step is in the Watch button list may hold. */
object JsButton {
    const val HOLD = "button.hold"
    const val RELEASE = "button.release"
    const val MAX_SECONDS = 30 * 60
}
