package io.github.excusemi.pulsesquared.i18n

import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.LocaleList
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.services.ConnectionNotification
import io.github.excusemi.pulsesquared.utils.AppClock
import io.github.excusemi.pulsesquared.wakeup.WatchBuzzText
import io.mockk.every
import io.mockk.mockk
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * From Android 13 the application context's resources go between the app's language and the phone's as a window of the
 * app opens and closes: a text made outside an activity stays in the app's language all the same.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [33, 35])
class AppLanguageSteadyTest {
    private val plain = ApplicationProvider.getApplicationContext<Context>()
    private val locales = mockk<LocaleManager>()
    private val app: Context = object : ContextWrapper(plain) {
        override fun getApplicationContext(): Context = this
        override fun getSystemService(name: String): Any? = if (name == LOCALE_SERVICE) locales else super.getSystemService(name)
    }
    private lateinit var before: LocaleList

    @Before fun start() { before = LocaleList.getDefault() }
    @After fun end() {
        LocaleList.setDefault(before)
        // What was read last is kept: the phone of the next test is the real one again.
        AppLanguage.phoneLocales(plain)
    }

    private fun phone(tags: String, app: String = "") {
        every { locales.systemLocales } returns LocaleList.forLanguageTags(tags)
        every { locales.applicationLocales } returns LocaleList.forLanguageTags(app)
    }

    /** What the system does to the process as a window opens or closes. */
    @Suppress("DEPRECATION")
    private fun process(change: Configuration.() -> Unit) =
        plain.resources.updateConfiguration(Configuration(plain.resources.configuration).apply(change), plain.resources.displayMetrics)
    private fun process(tags: String) = process { setLocales(LocaleList.forLanguageTags(tags)) }

    private fun waiting() = ConnectionNotification.text(app, null, connected = false)
    private fun expected(tag: String, id: Int) =
        plain.createConfigurationContext(Configuration(plain.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }).getString(id)

    private fun steady(language: String) = listOf("nl-BE", "en", "nl", "en,nl-BE", "de").forEach { now ->
        process(now)
        assertEquals("process in $now", language, AppLanguage.resources(app).configuration.locales[0].language)
        assertEquals(expected(language, R.string.conn_notif_waiting), waiting())
        assertEquals(expected(language, R.string.wakeup_watch_title_ask), WatchBuzzText.of(app, WatchBuzzText.Kind.ASK, "").first)
        LocaleList.setDefault(LocaleList.forLanguageTags(now))
        AppLanguage.keepDefault(app)
        assertEquals("numbers with the process in $now", language, Locale.getDefault().language)
    }

    @Test fun englishOnADutchPhoneStaysEnglish() { phone("nl-BE", app = "en"); steady("en") }

    @Test fun dutchOnAnEnglishPhoneStaysDutch() { phone("en-GB", app = "nl"); steady("nl") }

    @Test fun automaticIsThePhones() { phone("nl-BE,en-GB"); steady("nl") }

    /** The region, the week and the units are the phone's, whatever the app's language (the process here is Robolectric's, en-US). */
    @Test fun thePhonesRegionStays() {
        phone("en-GB", app = "nl")
        process("nl")
        assertEquals("GB", AppLocale.read(app).region)
        assertEquals("GB", AppLanguage.phoneLocales()[0].country)
        assertEquals(java.time.DayOfWeek.MONDAY, AppLocale.read(app).firstDayOfWeek)
    }

    /** 12 or 24 hours never set on the phone: the phone's language says it, also while the process is in another. */
    @Test fun thePhonesClockStays() {
        for ((phone, h24) in listOf("nl-BE" to true, "en-US" to false)) {
            phone(phone, app = if (h24) "en" else "nl")
            for (now in listOf("en", "nl", "en-US", "nl-BE")) {
                process(now)
                assertEquals("phone in $phone, process in $now", h24, AppClock.phone24(app))
            }
        }
    }

    @Test fun onlyTheLanguageIsSet() {
        phone("nl-BE", app = "en")
        process { setLocales(LocaleList.forLanguageTags("nl-BE")); fontScale = 1.3f; uiMode = Configuration.UI_MODE_TYPE_NORMAL or Configuration.UI_MODE_NIGHT_YES }
        val given = ArrayList<Configuration>()
        val base = object : ContextWrapper(app) {
            override fun createConfigurationContext(c: Configuration): Context { given += Configuration(c); return super.createConfigurationContext(c) }
        }
        AppLanguage.wrap(base)
        val set = given.single()
        assertEquals("en", set.locales[0].language)
        assertEquals("the font size follows the phone", 0f, set.fontScale)
        assertEquals("the colours follow the phone", 0, set.uiMode)
        assertEquals(0, set.screenWidthDp + set.orientation + set.densityDpi)
    }

    @Test fun aContextInTheRightLanguageIsLeftAlone() {
        phone("nl-BE", app = "en")
        process("en,nl-BE")
        assertSame(app, AppLanguage.wrap(app))
    }
}
