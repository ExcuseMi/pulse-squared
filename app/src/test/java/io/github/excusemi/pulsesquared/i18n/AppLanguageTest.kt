package io.github.excusemi.pulsesquared.i18n

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import androidx.test.core.app.ApplicationProvider
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.w3c.dom.Element

/** The app's languages come from locales_config.xml alone: their folders, their names, and how a tag finds its language. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AppLanguageTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun xmlTags(): List<String> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/xml/locales_config.xml")).getElementsByTagName("locale")
        return (0 until nodes.length).map { (nodes.item(it) as Element).getAttribute("android:name") }
    }

    /** "values-nl" is nl, "values-pt-rBR" is pt-BR; null: no language (values-night). */
    private fun tagOf(folder: String): String? = Regex("values-([a-z]{2,3})(?:-r([A-Z]{2}))?").matchEntire(folder)
        ?.destructured?.let { (l, r) -> if (l == "car") null else if (r.isEmpty()) l else "$l-$r" }

    @Test fun theListIsTheXmls() {
        assertEquals(xmlTags(), AppLanguage.tags(context))
        assertEquals("English is the default set", "en", xmlTags().first())
    }

    /** Every source set of every variant with texts to translate has each language of the xml, and no other. */
    @Test fun everyVariantHasTheFoldersOfTheXml() {
        val want = (xmlTags() - "en").toSet()
        val res = File("src").listFiles().orEmpty().map { File(it, "res") }.filter { it.isDirectory }
        var checked = 0
        for (r in res) {
            val have = r.listFiles().orEmpty().mapNotNull { tagOf(it.name) }.toSet()
            val own = StringTable.folder("values", listOf(r)).let { it.keys - it.notTranslated }
            if (own.isEmpty()) assertTrue("${r.path}: $have not in locales_config.xml", want.containsAll(have))
            else { assertEquals(r.path, want, have); checked++ }
        }
        assertTrue("too few resource folders: $checked", checked >= 5)
        assertEquals("the translation tests read each language", want.size, StringTable.translations.size)
        assertEquals("pt-BR", tagOf("values-pt-rBR"))
        assertNull(tagOf("values-night"))
    }

    @Test fun eachLanguageIsNamedInItselfWithACapital() {
        assertEquals(listOf("English", "Nederlands", "Deutsch"), listOf("en", "nl", "de").map(AppLanguage::name))
        assertTrue(AppLanguage.name("pt-BR"), AppLanguage.name("pt-BR").startsWith("Portugu\u00eas"))
    }

    @Test fun aTagIsFoundWholeThenByItsLanguage() {
        val tags = listOf("en", "nl", "de", "pt-BR", "pt")
        assertEquals("nl", AppLanguage.match("nl", tags))
        assertEquals("nl", AppLanguage.match("nl-BE", tags))
        assertEquals("pt-BR", AppLanguage.match("pt-BR", tags))
        assertEquals("pt", AppLanguage.match("pt-PT", tags))
        assertEquals("only a region of it", "pt-BR", AppLanguage.match("pt", listOf("en", "pt-BR")))
        assertNull(AppLanguage.match("fr", tags))
        assertNull(AppLanguage.match(null, tags))
        assertNull(AppLanguage.match("", tags))
    }

    @Test @Config(sdk = [32]) fun anOlderPhoneKeepsTheStoredChoice() {
        val prefs = context.getSharedPreferences("app_language", Context.MODE_PRIVATE)
        assertNull(AppLanguage.current(context))
        prefs.edit().putString("tag", "nl").commit()
        assertEquals("nl", AppLanguage.current(context))
        assertEquals("nl", AppLanguage.resources(context).configuration.locales[0].language)
        assertTrue("the activity starts again", AppLanguage.set(context, "de"))
        assertEquals("de", prefs.getString("tag", null))
        assertTrue(AppLanguage.set(context, null))
        assertNull(prefs.getString("tag", null))
        assertNull(AppLanguage.current(context))
    }

    @Test @Config(sdk = [33]) fun aNewerPhoneAsksAndroid() {
        val m = context.getSystemService(LocaleManager::class.java)
        // Robolectric asks for the installer even for the app's own languages.
        org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowLocaleManager>(m).setCallerAsInstallerForPackage(context.packageName)
        // A stored tag alone does not count here.
        context.getSharedPreferences("app_language", Context.MODE_PRIVATE).edit().putString("tag", "de").commit()
        assertNull(AppLanguage.current(context))
        assertEquals(false, AppLanguage.set(context, "nl"))
        assertEquals("nl", m.applicationLocales.toLanguageTags())
        assertEquals("nl", AppLanguage.current(context))
        m.applicationLocales = LocaleList.forLanguageTags("nl-BE")
        assertEquals("nl", AppLanguage.current(context))
        AppLanguage.set(context, null)
        assertTrue(m.applicationLocales.isEmpty)
        assertNull(AppLanguage.current(context))
    }
}
