package io.github.excusemi.pulsesquared.ui.catalog

import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog

/** The page a catalog category opens on. */
enum class CategoryPage {
    /** The generic page: the category's sections as the catalog lists them, with what the app adds after a section ([CategoryHook]). */
    GENERIC,
    /** Watch settings: the light, the heart rate sensor, the face and the time in one page. */
    WATCH_SETTINGS,
    /** The workouts: the list, its order and each one's settings. */
    WORKOUTS,
    /** Alarms: the wake-up alarms, with the watch's own alarms and the smart alarm. */
    ALARMS,
    /** Sound and vibration: the catalog's rows and the switch per event; the notification text's two rows are on Alerts. */
    SOUND,
    /** No category with that id. */
    UNKNOWN,
}

/** What the app adds on a generic page after one of its sections. */
enum class CategoryHook(val category: String, val section: String) {
    /** Usual bedtime and wake-up live on the Sleep page beside the sleep recording hours: a link under Profile and goals' Sleep. */
    SLEEP_TIMES(SettingsCatalog.HEALTH.id, "sleep"),
    /** The heart rate sensor lives on Watch settings: a link under Profile and goals' Fitness. */
    HR_SENSOR(SettingsCatalog.HEALTH.id, "heart"),
}

/**
 * The one place that says where a catalog category opens: every link to a category (the Watch tab's rows, a hint's
 * "open the setting", Today, Sleep) asks [routeOf], and the category route itself asks [pageOf]. So a category has
 * one page, wherever the link comes from; a card added to the page nobody opens is not possible.
 */
object CategoryPages {
    fun pageOf(categoryId: String): CategoryPage = when (categoryId) {
        SettingsCatalog.HEALTH.id -> CategoryPage.GENERIC
        SettingsCatalog.WATCH.id, SettingsCatalog.FACES.id -> CategoryPage.WATCH_SETTINGS
        SettingsCatalog.ACTIVITY.id -> CategoryPage.WORKOUTS
        SettingsCatalog.ALARMS.id -> CategoryPage.ALARMS
        SettingsCatalog.NOTIFICATIONS.id -> CategoryPage.SOUND
        else -> CategoryPage.UNKNOWN
    }

    /** The route that opens the page of [categoryId]; an unknown id goes to the category route, which says so. */
    fun routeOf(categoryId: String): String = when (pageOf(categoryId)) {
        CategoryPage.GENERIC, CategoryPage.UNKNOWN -> Screens.Category.route(categoryId)
        CategoryPage.WATCH_SETTINGS -> Screens.WatchSettings.route
        CategoryPage.WORKOUTS -> Screens.WorkoutSettings.route
        CategoryPage.ALARMS -> Screens.Alarms.route
        CategoryPage.SOUND -> Screens.NotificationSettings.route
    }

    /** What the app adds after section [sectionId] of the generic page of [categoryId]; null for nothing. */
    fun hookAfter(categoryId: String, sectionId: String): CategoryHook? =
        CategoryHook.entries.firstOrNull { it.category == categoryId && it.section == sectionId }
}
