package io.github.excusemi.pulsesquared.ui.routines

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.CatalogText
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.routines.FaceRoutine
import io.github.excusemi.pulsesquared.routines.SettingChoices
import io.github.excusemi.pulsesquared.routines.SettingValue
import io.github.excusemi.pulsesquared.routines.SubjectRoutines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every setting a routine can set reads by its name and its values by their labels, in Dutch too; never by an id. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "nl")
class RoutineWordsTest {
    private val c = ApplicationProvider.getApplicationContext<Context>()
    private val w = RoutineWords(c)
    private val generic = setOf(c.getString(R.string.wr_other_setting), c.getString(R.string.wr_other_setting).lowercase(), c.getString(R.string.wr_other_value))

    /** The routine settings: those of the settings picker, the subjects' (the watch sound, heart rate sensor) and the face's. */
    private val settable: List<CatalogSetting> = (SettingChoices.any().map { it.setting.id } + SubjectRoutines.Subject.entries.flatMap { it.sets } + FaceRoutine.SETS)
        .distinct().map { id -> SettingsCatalog.find(id) ?: error("a routine sets $id, the catalog does not know it") }

    private fun has(key: String) = c.resources.getIdentifier(key, "string", c.packageName) != 0

    /** One raw value per value the setting can have (numbers: the ends of the range). */
    private fun raws(s: CatalogSetting): List<String> = when (val k = s.control) {
        Control.Switch -> listOf("on", "off")
        is Control.Choice -> k.values.map(SettingValue::encode)
        is Control.Stepper -> listOf(k.range.first, k.range.last).map(Int::toString)
        is Control.Slider -> listOf(k.range.first, k.range.last).map(Int::toString)
        is Control.Number -> listOf(k.range.first, k.range.last).map(Int::toString)
        Control.Time -> listOf("07:30")
        else -> emptyList()
    }

    @Test fun everyRoutineSettingHasANameAndValueLabels() {
        val bad = ArrayList<String>()
        for (s in settable) {
            val title = w.title(s.id)
            if (!has(CatalogText.title(s))) bad += "${s.id}: no Dutch name"
            if (title.isBlank() || title in generic || '_' in title) bad += "${s.id}: name \"$title\""
            val k = s.control
            if (k is Control.Choice) k.values.forEach { v ->
                if (CatalogText.optionTranslated(s, v) && !has(CatalogText.option(s, v))) bad += "${s.id}=$v: no Dutch label"
            }
            val raws = raws(s)
            if (raws.isEmpty()) bad += "${s.id}: a value a routine cannot say (${k::class.simpleName})"
            raws.forEach { raw ->
                val v = w.value(s.id, raw)
                if (v.isBlank() || v in generic || '_' in v) bad += "${s.id}=$raw: label \"$v\""
            }
        }
        assertEquals(emptyList<String>(), bad)
    }

    /** The watch sound's "custom_per_event" reads as its label, never as the stored word. */
    @Test fun theWatchSoundSaysItsLabel() {
        val v = w.value("notification_sound_mode", "custom_per_event")
        assertFalse(v, '_' in v || v in generic)
        assertEquals("Geluid, Trillen", w.titles(listOf("notification_sound_mode", "notification_vibration_mode")))
    }

    /** A setting or value the catalog does not know: a plain phrase, not its id. */
    @Test fun anUnknownSettingIsAPlainPhrase() {
        assertEquals(c.getString(R.string.wr_other_setting), w.title("no_such_setting"))
        assertEquals(c.getString(R.string.wr_other_setting).lowercase(), w.value("no_such_setting", "some_value"))
        assertEquals(c.getString(R.string.wr_other_value), w.value("notification_sound_mode", "no_such_value"))
    }

    /** Times as the "Last" row and Activity say them: no year in this year. */
    @Test fun aTimeThisYearHasNoYear() {
        val zone = java.time.ZoneId.of("Europe/Brussels")
        val today = java.time.LocalDate.of(2026, 12, 9)
        fun at(y: Int, m: Int, d: Int) = java.time.ZonedDateTime.of(y, m, d, 17, 28, 0, 0, zone).toInstant().toEpochMilli()
        val nl = java.util.Locale.forLanguageTag("nl")
        val thisYear = io.github.excusemi.pulsesquared.ui.activity.ActivityText.time(at(2026, 12, 8), today, zone, nl)
        assertFalse(thisYear, "2026" in thisYear)
        assertEquals(true, thisYear.endsWith("17:28") && "8" in thisYear)
        assertEquals(true, "2025" in io.github.excusemi.pulsesquared.ui.activity.ActivityText.time(at(2025, 12, 8), today, zone, nl))
    }
}
