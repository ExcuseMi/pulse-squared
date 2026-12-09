package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.notifications.AppEntry
import io.github.excusemi.pulsesquared.notifications.AppFilter
import io.github.excusemi.pulsesquared.notifications.GroupMode
import io.github.excusemi.pulsesquared.ui.settings.AppFilterUi
import io.github.excusemi.pulsesquared.ui.settings.PhoneAppFilterContent
import io.github.excusemi.pulsesquared.ui.settings.PhoneNotificationsContent
import io.github.excusemi.pulsesquared.ui.settings.PhoneNotificationsUi
import org.junit.Test
import org.robolectric.annotation.Config

/** One chosen app's page (people, groups, words), an app that names no one, one not heard from yet, and the summary row. */
class PhoneAppFilterScreenshotTest : ScreenshotTest() {
    private val filter = AppFilter(listOf("Partner", "Mom"), GroupMode.NAMED, listOf("Family"), never = listOf("sale", "promo"),
        off = listOf("status"), style = BuzzPattern.IMPORTANT, typeStyles = mapOf("calls" to BuzzPattern.URGENT),
        personStyles = mapOf("partner" to BuzzPattern.URGENT), limitCount = 1, limitMinutes = 5)
    private val styles = BuzzPattern.DEFAULTS
    private val ui = AppFilterUi(filter, listOf("Mom", "Partner", "Bob"), listOf("Family", "Chess club"),
        types = listOf("msg" to "Messages", "group" to "Group messages", "calls" to "Calls", "status" to "Status updates"), styles = styles)

    @Composable private fun Page(ui: AppFilterUi) =
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { PhoneAppFilterContent(ui, {}) }

    @Test fun pageLight() = snap("phone_app_filter", false) { Page(ui) }
    @Test fun pageDark() = snap("phone_app_filter", true) { Page(ui) }
    @Test @Config(qualifiers = "+nl") fun pageDutch() = snap("phone_app_filter_nl", false) { Page(ui) }
    @Test fun noNamesLight() = snap("phone_app_filter_no_names", false) { Page(AppFilterUi(namesSenders = false)) }
    @Test fun notYetLight() = snap("phone_app_filter_not_yet", false) { Page(AppFilterUi(namesSenders = null)) }

    private val apps = listOf(AppEntry("com.whatsapp", "WhatsApp"), AppEntry("org.thoughtcrime.securesms", "Signal"), AppEntry("com.android.chrome", "Chrome"))
    private val listUi = PhoneNotificationsUi(true, apps, setOf("com.whatsapp", "org.thoughtcrime.securesms"),
        filters = mapOf("com.whatsapp" to AppFilter(listOf("Partner", "Mom"), GroupMode.DIRECT, style = BuzzPattern.IMPORTANT)),
        ownRules = setOf("org.thoughtcrime.securesms"), notWhileUsing = true)

    @Composable private fun List() =
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { PhoneNotificationsContent(listUi, {}, { _, _ -> }) }

    @Test fun summaryLight() = snap("phone_app_filter_summary", false) { List() }
    @Test fun summaryDark() = snap("phone_app_filter_summary", true) { List() }
    @Test @Config(qualifiers = "+nl") fun summaryDutch() = snap("phone_app_filter_summary_nl", false) { List() }
}
