package io.github.excusemi.pulsesquared.widget

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.today.TodayOpen
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.KeyValueStore

/**
 * A value the home screen widget can show. [id] is what is stored: never change one. [title]: its full name, as the app has it
 * elsewhere. [opens]: its page, which the small window's arrow opens ([WidgetWindowActivity]). [icon]: as on the widget and in that window.
 */
enum class WidgetValue(val id: String, val title: Int, val opens: TodayOpen.Page, val icon: Int) {
    RECOVERY("recovery", R.string.recovery_title, TodayOpen.Page.SLEEP, R.drawable.ic_widget_recovery),
    SLEEP("sleep", R.string.sleep_title, TodayOpen.Page.SLEEP, R.drawable.ic_widget_sleep),
    SCORE("sleep_score", R.string.today_card_score, TodayOpen.Page.SLEEP, R.drawable.ic_widget_score),
    HRV("hrv", R.string.recovery_hrv, TodayOpen.Page.SLEEP, R.drawable.ic_widget_hrv),
    READINESS("readiness", R.string.insight_settings_readiness, TodayOpen.Page.SLEEP, R.drawable.ic_widget_readiness),
    HEART("heart_rate", R.string.today_heart_rate, TodayOpen.Page.HEART, R.drawable.ic_widget_heart),
    RESTING("resting_heart_rate", R.string.resting_heart_rate, TodayOpen.Page.HEART, R.drawable.ic_widget_resting),
    STEPS("steps", R.string.steps, TodayOpen.Page.STEPS, R.drawable.ic_widget_steps),
    STRAIN("strain", R.string.cardio_strain, TodayOpen.Page.CARDIO, R.drawable.ic_widget_strain);

    /** Of last night: gone when the night is over. */
    val ofNight: Boolean get() = this == RECOVERY || this == SLEEP || this == SCORE || this == HRV || this == READINESS
}

/**
 * What each placed home screen widget shows (holding it, or App settings > Home screen widget): four spots in a fixed order,
 * each with a [WidgetValue] or null, nothing. No value stands twice and at least one spot is filled. Kept under the
 * launcher's id of the widget, which means nothing on another phone: a backup leaves it out and an import leaves the ones here
 * alone. What Android's own restore brings is set [aside] until the launcher says which new id each old one has ([restored]).
 */
object HomeWidgetValues {
    /** Before the widget's id. */
    const val PREFIX = "home_widget_values."
    /** Before the id a widget had on the phone the data came from. */
    const val ASIDE = "home_widget_restored."
    const val SPOTS = 4
    private const val NOTHING = "nothing"

    val DEFAULT: List<WidgetValue?> = listOf(WidgetValue.RECOVERY, WidgetValue.SLEEP, WidgetValue.HEART, WidgetValue.STEPS)

    /** What the widget [id] shows. */
    fun spots(context: Context, id: Int): List<WidgetValue?> = of(LocalDataStorage.get(context, PREFIX + id))

    /** The standard choice is stored as none. */
    fun set(context: Context, id: Int, spots: List<WidgetValue?>) {
        if (!valid(spots)) return
        store(context, id, text(spots).takeIf { spots != DEFAULT })
        HomeWidget.poke(context)
    }

    private fun store(context: Context, id: Int, text: String?) {
        if (text == null) LocalDataStorage.delete(context, PREFIX + id) else LocalDataStorage.put(context, PREFIX + id, text)
    }

    /** The widgets [ids] were taken off the home screen: their choices go with them. */
    fun forget(context: Context, ids: IntArray) = ids.forEach { store(context, it, null) }

    /** At the first start with another phone's data: its widgets' choices wait for their new ids ([restored]). */
    fun aside(kv: KeyValueStore) = kv.putAll(kv.keys().filter { it.startsWith(PREFIX) }
        .flatMap { listOf(ASIDE + it.removePrefix(PREFIX) to kv.get(it), it to null) }.toMap())

    /**
     * The launcher put restored widgets back: each of [old] is the one of [new] at its place now. A choice of a widget that is
     * on this home screen ([here]) under an old one's id is that widget's own and stays; what is not known is the standard.
     */
    fun restored(context: Context, old: IntArray, new: IntArray, here: Set<Int>) {
        val own = here - new.toSet()
        val texts = old.map { id -> LocalDataStorage.get(context, ASIDE + id) ?: LocalDataStorage.get(context, PREFIX + id).takeIf { id !in own } }
        old.forEach { id ->
            LocalDataStorage.delete(context, ASIDE + id)
            if (id !in own) store(context, id, null)
        }
        new.forEachIndexed { i, id -> store(context, id, texts.getOrNull(i)) }
    }

    /** What is stored for [spots]. Pure. */
    fun text(spots: List<WidgetValue?>): String = spots.joinToString(",") { it?.id ?: NOTHING }

    /** The spots of a [stored] text; anything that is not a whole choice is the standard one. A test build put ";window" behind it: left out. Pure. */
    fun of(stored: String?): List<WidgetValue?> {
        val ids = stored?.substringBefore(';')?.split(',') ?: return DEFAULT
        if (ids.any { id -> id != NOTHING && WidgetValue.entries.none { it.id == id } }) return DEFAULT
        return ids.map { id -> WidgetValue.entries.firstOrNull { it.id == id } }.takeIf(::valid) ?: DEFAULT
    }

    private fun valid(spots: List<WidgetValue?>): Boolean =
        spots.size == SPOTS && spots.filterNotNull().let { it.isNotEmpty() && it.toSet().size == it.size }

    /** [spots] with [value] at [at]: one that stands in another spot swaps with what was here; the last value left stays. Pure. */
    fun with(spots: List<WidgetValue?>, at: Int, value: WidgetValue?): List<WidgetValue?> {
        val other = if (value == null) -1 else spots.indexOf(value)
        return spots.toMutableList().also {
            if (other >= 0) it[other] = spots[at]
            it[at] = value
        }.takeIf(::valid) ?: spots
    }

    /** What a widget with room for [most] shows of [shown]: the last ones give way; of the standard choice the heart rate. Pure. */
    fun fitting(shown: List<WidgetValue>, most: Int): List<WidgetValue> =
        if (shown.size > most) givesWay(shown).let { gone -> shown.filter { it != gone } }.take(most) else shown

    /** The first of [shown] that a very low widget leaves out. */
    fun givesWay(shown: List<WidgetValue>): WidgetValue = if (shown == DEFAULT) WidgetValue.HEART else shown.last()
}
