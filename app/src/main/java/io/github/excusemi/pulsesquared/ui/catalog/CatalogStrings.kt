package io.github.excusemi.pulsesquared.ui.catalog

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.CatalogText
import io.github.excusemi.pulsesquared.catalog.Category
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.Measurement
import io.github.excusemi.pulsesquared.catalog.Section
import io.github.excusemi.pulsesquared.watchface.FaceNames

/**
 * The catalog's texts in the app's language: the key of [CatalogText] looked up in the resources (kept from
 * shrinking by res/raw/keep_catalog.xml), else the catalog's English. A missing key never fails.
 */
class CatalogStrings(private val context: Context) {
    @SuppressLint("DiscouragedApi") // the keys are derived from catalog ids; a fixed R reference per setting would be a second catalog
    fun get(key: String, english: String): String {
        val id = context.resources.getIdentifier(key, "string", context.packageName)
        return if (id == 0) english else context.resources.getString(id)
    }

    fun title(c: Category) = get(CatalogText.categoryTitle(c), c.title)
    fun subtitle(c: Category) = get(CatalogText.categorySubtitle(c), c.subtitle)
    fun title(c: Category, s: Section) = get(CatalogText.sectionTitle(c, s), s.title)
    fun note(c: Category, s: Section) = s.note?.let { get(CatalogText.sectionNote(c, s), it) }
    fun title(s: CatalogSetting) = get(CatalogText.title(s), s.title)
    fun subtitle(s: CatalogSetting) = get(CatalogText.subtitle(s), s.subtitle)

    /** Its name outside its section (Recent, the App log): [CatalogSetting.eventTitle], else its title. */
    fun eventTitle(s: CatalogSetting) = s.eventTitle?.let { get(CatalogText.eventTitle(s), it) } ?: title(s)
    fun reason(text: String?) = text?.takeIf { it.isNotBlank() }?.let { get(CatalogText.reason(it), it) } ?: text

    /** [text] (a kept English reason) in the app's language; null when there is no text for it (only English). */
    @SuppressLint("DiscouragedApi")
    fun reasonOrNull(text: String): String? {
        val id = context.resources.getIdentifier(CatalogText.reason(text), "string", context.packageName)
        return if (id == 0) null else context.resources.getString(id)
    }
    fun unit(unit: String?) = unit?.let { if (it in CatalogText.SAME_UNITS) it else get(CatalogText.unit(it), it) }
    fun measurement(m: Measurement) = get(CatalogText.measurement(m), m.title)

    /** A number [value] of [s] with its unit in the app's language: "8,000 steps", "8.000 stappen". */
    fun number(s: CatalogSetting, value: Any): String {
        val locale = context.resources.configuration.locales[0] ?: java.util.Locale.getDefault()
        val n = (value as? Number)?.let { io.github.excusemi.pulsesquared.catalog.CatalogValueText.whole(it, locale) } ?: return value.toString()
        return unit(s.unit)?.takeIf { it.isNotEmpty() }?.let { "$n $it" } ?: n
    }

    /** The label of [value] for a choice setting [s]. */
    fun option(s: CatalogSetting, value: Any): String {
        val english = (s.control as? Control.Choice)?.label(value) ?: value.toString()
        return if (CatalogText.optionTranslated(s, value)) get(CatalogText.option(s, value), english) else english
    }

    /** What [value] of the choice setting [s] means, for the list it is picked from; null without one. */
    fun line(s: CatalogSetting, value: Any): String? = (s.control as? Control.Choice)?.lines?.get(value)?.let { get(CatalogText.line(s, value), it) }

    /** How to pick a value of [s], above that list; null without one. */
    fun hint(s: CatalogSetting): String? = (s.control as? Control.Choice)?.hint?.let { get(CatalogText.hint(s), it) }

    /**
     * The name of the watch face [face] (a watch_face value; null: not read) with the Custom face's [item] (custom_slot;
     * null: not read): "Custom (Heart rate)", "Steps" ([io.github.excusemi.pulsesquared.watchface.FaceNames]).
     */
    fun face(face: Any?, item: Any?): String? {
        face ?: return null
        val faces = io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find(FaceNames.FACE)
        val items = io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find(FaceNames.ITEM)
        val word = faces?.let { option(it, face) } ?: face.toString()
        val itemWord = item?.let { i -> items?.let { option(it, i) } ?: i.toString() }
        return FaceNames.name(face.toString(), word, listOfNotNull(itemWord), get(FaceNames.WITH_ITEMS_KEY, FaceNames.WITH_ITEMS), context.resources.configuration.locales[0])
    }
}

/** [CatalogStrings] for the current composition (follows a language change). */
@Composable
fun catalogStrings(): CatalogStrings {
    LocalConfiguration.current
    return CatalogStrings(LocalContext.current)
}
