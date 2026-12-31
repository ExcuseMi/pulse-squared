package io.github.excusemi.pulsesquared.i18n

import android.app.LocaleManager
import android.app.Service
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.utils.AppClock
import io.github.excusemi.pulsesquared.wakeup.WakeUpNotifications
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLocaleManager
import org.robolectric.shadows.ShadowSystemClock

/** A plain getString of the application and of each service is in the app's language, whatever Android has the process in. */
@RunWith(RobolectricTestRunner::class)
class PlainContextLanguageTest {
    @get:Rule val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val plain: Resources get() = (app as ContextWrapper).baseContext.resources
    private lateinit var before: LocaleList
    private val id = R.string.wakeup_title

    @Before fun start() {
        before = plain.configuration.locales
        if (android.os.Build.VERSION.SDK_INT >= 33) Shadow.extract<ShadowLocaleManager>(app.getSystemService(LocaleManager::class.java)).setCallerAsInstallerForPackage(app.packageName)
    }
    @After fun end() {
        process { setLocales(before) }
        AppClock.set(app, AppClock.Choice.AUTO)
        AppLanguage.changed()
    }

    @Suppress("DEPRECATION")
    private fun process(change: Configuration.() -> Unit) = plain.updateConfiguration(Configuration(plain.configuration).apply(change), plain.displayMetrics)
    private fun process(tag: String) = process { setLocales(LocaleList.forLanguageTags(tag)) }
    private fun text(tag: String) = (app as ContextWrapper).baseContext.createConfigurationContext(Configuration().apply { setLocales(LocaleList.forLanguageTags(tag)) }).getString(id)

    /** The app's own services by the manifest: a new one without the app's language fails here. */
    @Suppress("DEPRECATION")
    private fun services(): List<Class<*>> = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SERVICES or PackageManager.MATCH_DISABLED_COMPONENTS)
        .services.orEmpty().map { it.name }.filter { it.startsWith("io.github.excusemi.") }.map { Class.forName(it) }

    @Test fun theApplicationAndEachServiceAreInTheAppsLanguage() {
        assertNotEquals(text("en"), text("nl"))
        val all = services()
        assertEquals(all.toString(), 6, all.size)
        @Suppress("UNCHECKED_CAST")
        val contexts = listOf(app) + all.map { Robolectric.buildService(it as Class<Service>).get() }
        for (tag in listOf("nl", "en")) {
            AppLanguage.set(app, tag)
            for (now in listOf("de", "nl", "en")) {
                process(now)
                contexts.forEach { assertEquals("${it.javaClass.simpleName}, app $tag, process $now", text(tag), it.getString(id)) }
                assertEquals(text(tag), WakeUpNotifications.alertSummary(app).extras.getString("android.title"))
            }
        }
    }

    /** Set in Android's settings, not in the app, with the process already in that language: nothing tells the app. */
    @Test fun aLanguageChangedElsewhereIsFollowed() {
        AppLanguage.set(app, "en")
        process("nl")
        assertEquals(text("en"), app.getString(id))
        app.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags("nl")
        ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(LanguageResources.CHECK_MS))
        assertEquals(text("nl"), app.getString(id))
    }

    /** What Android does at a change of the phone's font size, colours and rotation, to resources that are held. */
    @Test fun coloursFontSizeAndRotationFollowThePhone() {
        AppLanguage.set(app, "nl")
        process("en")
        val held = app.resources
        assertEquals("nl", held.configuration.locales[0].language)
        val manager = Class.forName("android.app.ResourcesManager")
        val now = Configuration(plain.configuration).apply {
            fontScale = 1.5f
            uiMode = Configuration.UI_MODE_TYPE_NORMAL or Configuration.UI_MODE_NIGHT_YES
            orientation = Configuration.ORIENTATION_LANDSCAPE
        }
        manager.methods.first { it.name == "applyConfigurationToResources" && it.parameterCount == 2 }
            .invoke(manager.getMethod("getInstance").invoke(null), now, null)
        assertTrue("kept, not made anew", held === app.resources)
        val c = app.resources.configuration
        assertEquals(1.5f, c.fontScale)
        assertEquals(Configuration.UI_MODE_NIGHT_YES, c.uiMode and Configuration.UI_MODE_NIGHT_MASK)
        assertEquals(Configuration.ORIENTATION_LANDSCAPE, c.orientation)
        assertEquals("nl", c.locales[0].language)
    }

    /** Before the first unlock what the app keeps is closed, and an older Android has the language there. */
    @Test @Config(sdk = [32], application = android.app.Application::class) fun beforeTheFirstUnlockNothingFails() {
        var locked = true
        val base = object : ContextWrapper((app as ContextWrapper).baseContext) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
                if (locked) throw IllegalStateException("locked") else super.getSharedPreferences(name, mode)
        }
        AppLanguage.set(app, "nl")
        val resources = LanguageResources()
        assertEquals("en", resources.of(base, base.resources).configuration.locales[0].language)
        locked = false
        ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(LanguageResources.CHECK_MS))
        assertEquals("nl", resources.of(base, base.resources).configuration.locales[0].language)
        AppLanguage.set(app, null)
    }

    /** A receiver is given a context below the application, not in the app's language: nothing is made with it. */
    @Test fun aReceiversWorkIsTheApplications() {
        val used = ArrayList<String>()
        val given = object : ContextWrapper((app as ContextWrapper).baseContext) {
            override fun getApplicationContext(): Context = app
            override fun getSystemService(name: String): Any? = super.getSystemService(name).also { used += name }
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = super.getSharedPreferences(name, mode).also { used += "$name" }
            override fun getResources(): Resources = super.getResources().also { used += "resources" }
        }
        io.github.excusemi.pulsesquared.wakeup.WakeUpReceiver().onReceive(given, Intent("none"))
        assertEquals("wake-up", emptyList<String>(), used)
        val evening = io.github.excusemi.pulsesquared.services.EveningCheckReceiver()
        runCatching { evening.onReceive(given, Intent(io.github.excusemi.pulsesquared.services.EveningCheck.ACTION_RECONNECT)) }
        assertEquals("evening", emptyList<String>(), used)
    }

    /** A row's time asks the system for the phone's language only where nobody set 12 or 24 hours. */
    @Test fun theClockAsksTheSystemOnlyWhereItMust() {
        var asked = 0
        val counting = object : ContextWrapper(app) {
            override fun getSystemService(name: String): Any? { if (name == LOCALE_SERVICE) asked++; return super.getSystemService(name) }
        }
        val setting = androidx.compose.runtime.mutableStateOf(0)
        val shown = ArrayList<Boolean>()
        AppClock.set(app, AppClock.Choice.H24)
        compose.setContent { CompositionLocalProvider(LocalContext provides counting) { setting.value; shown += hour24() } }
        compose.waitForIdle()
        assertEquals(true, shown.last())
        assertEquals("the app's own choice", 0, asked)
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        AppClock.set(app, AppClock.Choice.AUTO)
        compose.waitForIdle()
        assertEquals(true, shown.last())
        assertEquals("the phone's own setting", 0, asked)
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, null)
        setting.value = 1
        compose.waitForIdle()
        assertTrue("asked where the language says it", asked > 0)
    }
}
