package io.github.excusemi.pulsesquared.ui.routine

import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.RuntimePage
import io.github.excusemi.pulsesquared.providers.builtin.email.EMAIL_ADD_KEY
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NTFY_ADD_KEY
import io.github.excusemi.pulsesquared.routine.model.RefKinds

/**
 * The things a routine refers to that the person makes in the app first: their picker has a row [add] that opens the
 * page where one is made ([route]), and says [none] while there is none. A kind that is not here has no way to be made
 * from its picker (RefAddTest names the ones that need none).
 */
enum class RefAdd(val kind: String, val add: Int, val none: Int) {
    PLACE(RefKinds.PLACE, R.string.rp_add_place, R.string.rp_no_places),
    CALENDAR(RefKinds.CALENDAR, R.string.rp_add_calendar, R.string.rp_no_calendars),
    NTFY(RefKinds.NTFY, R.string.ntfy_add, R.string.rp_no_topics),
    EMAIL(RefKinds.EMAIL, R.string.email_add_title, R.string.rp_no_accounts);

    val route: String get() = when (this) {
        PLACE -> Screens.PhoneEvents.route
        CALENDAR -> Screens.UserPlugin.route(JsRuntimePlugin.RUNTIME_ID, RuntimePage.CALENDARS.id)
        NTFY -> Screens.Source.route(NTFY_ADD_KEY)
        EMAIL -> Screens.Source.route(EMAIL_ADD_KEY)
    }

    companion object {
        fun of(kind: String?): RefAdd? = entries.firstOrNull { it.kind == kind }
    }
}
