package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.notifications.AppEntry
import io.github.excusemi.pulsesquared.notifications.NotificationAccessCheck
import io.github.excusemi.pulsesquared.ui.settings.PhoneNotificationsContent
import io.github.excusemi.pulsesquared.ui.settings.PhoneNotificationsUi
import org.junit.Test

/** Phone notifications: off (the default), on with the app list, the "Selected" filter, a search, loading, no access. */
class PhoneNotificationsScreenshotTest : ScreenshotTest() {
    private val apps = listOf(
        AppEntry("com.whatsapp", "WhatsApp"), AppEntry("org.thoughtcrime.securesms", "Signal"), AppEntry("com.android.chrome", "Chrome"),
        AppEntry("com.google.android.calendar", "Calendar"), AppEntry("com.google.android.gm", "Gmail"), AppEntry("com.spotify.music", "Spotify"),
    )
    private val chosen = setOf("com.whatsapp", "com.google.android.gm")

    /** Plain coloured squares as stand-in icons; Spotify stays on the placeholder (still loading). */
    private val icons: suspend (String) -> ImageBitmap? = { pkg ->
        if (pkg == "com.spotify.music") {
            null
        } else {
            val bitmap = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(bitmap).drawColor(android.graphics.Color.rgb(40 + (pkg.length * 29) % 180, 60 + (pkg.hashCode() and 0x7F), 100 + (pkg.length * 53) % 120))
            bitmap.asImageBitmap()
        }
    }

    @Composable private fun Screen(ui: PhoneNotificationsUi, adding: Boolean = false) =
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            PhoneNotificationsContent(ui, {}, { _, _ -> }, initialAdding = adding, iconLoader = icons)
        }

    @Test fun offLight() = snap("phone_notifications_off", false) { Screen(PhoneNotificationsUi(on = false)) }
    @Test fun offDark() = snap("phone_notifications_off", true) { Screen(PhoneNotificationsUi(on = false)) }
    @Test fun onLight() = snap("phone_notifications_on", false) { Screen(PhoneNotificationsUi(true, apps, chosen)) }
    @Test fun onDark() = snap("phone_notifications_on", true) { Screen(PhoneNotificationsUi(true, apps, chosen)) }
    @Test fun onNoAppsLight() = snap("phone_notifications_on_empty", false) { Screen(PhoneNotificationsUi(true, apps)) }
    @Test fun onNoAppsDark() = snap("phone_notifications_on_empty", true) { Screen(PhoneNotificationsUi(true, apps)) }
    @Test fun searchLight() = snap("phone_notifications_search", false) { Screen(PhoneNotificationsUi(true, apps, chosen), adding = true) }
    @Test fun searchDark() = snap("phone_notifications_search", true) { Screen(PhoneNotificationsUi(true, apps, chosen), adding = true) }
    @Test fun loadingLight() = snap("phone_notifications_loading", false) { Screen(PhoneNotificationsUi(true, null)) }
    @Test fun loadingDark() = snap("phone_notifications_loading", true) { Screen(PhoneNotificationsUi(true, null)) }
    @Test fun accessOffLight() = snap("phone_notifications_access_off", false) {
        Screen(PhoneNotificationsUi(true, apps, chosen, NotificationAccessCheck.WARNING))
    }
    @Test fun accessOffDark() = snap("phone_notifications_access_off", true) {
        Screen(PhoneNotificationsUi(true, apps, chosen, NotificationAccessCheck.WARNING))
    }

    // "Not on weekends": Gmail is quiet at the weekend; the window is Fri 18:00 to Mon 07:00 on a 24 hour clock.
    private val quietUi = PhoneNotificationsUi(true, apps, chosen, quiet = setOf("com.google.android.gm"), is24h = true)
    @Test fun weekendLight() = snap("phone_notifications_weekend", false) { Screen(quietUi) }
    @Test fun weekendDark() = snap("phone_notifications_weekend", true) { Screen(quietUi) }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun weekendDutchLight() = snap("phone_notifications_weekend_nl", false) { Screen(quietUi) }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun weekendDutchDark() = snap("phone_notifications_weekend_nl", true) { Screen(quietUi) }
}
