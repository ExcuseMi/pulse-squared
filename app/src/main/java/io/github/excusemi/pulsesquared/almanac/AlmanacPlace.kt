package io.github.excusemi.pulsesquared.almanac

import android.content.Context
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watchvalues.PhoneLocation

/**
 * "Sunrise and sunset here" (the catalog's `phone_almanac_location`): while on, the time sync of an H5600 family watch
 * writes the phone's coarse place (0x24) for the watch's sunrise and sunset. The GBX-H5600 uses it while its own almanac
 * setting is LATEST POSITION (without a place it takes its home city there); with SAME AS TIDE SETTINGS it takes its
 * tide port's. Off until switched on; nothing is read or written while it is off. Its switch is on Watch settings, under
 * Time and button. Not checked on a watch yet.
 */
object AlmanacPlace {
    const val KEY = "almanac_from_phone"

    fun on(context: Context): Boolean = LocalDataStorage.get(context, KEY, "false") == "true"

    fun set(context: Context, on: Boolean) {
        LocalDataStorage.put(context, KEY, on.toString())
        current = on
    }

    /** The switch as last read or set, for the plugins' `watch.settings.almanac_location`; null before the app's start. */
    @Volatile var current: Boolean? = null
        private set

    /** The place for the watch [watchName]: null while off, for a watch without the capability, or without a phone fix. */
    fun placeFor(context: Context, watchName: String, on: Boolean = on(context), has: (String) -> Boolean = ::hasAlmanac): Pair<Double, Double>? =
        if (!on || !has(watchName)) null else PhoneLocation.coarse(context)

    /** The watch [watchName] takes the phone's place for its sunrise and sunset (the H5600 family). */
    fun hasAlmanac(watchName: String): Boolean =
        org.avmedia.gshockapi.driver.Keys.ALMANAC_LOCATION in org.avmedia.gshockapi.driver.Drivers.capabilities(watchName)

    /** At the app's start: the library asks for the place at each time sync. */
    fun install(context: Context) {
        val app = context.applicationContext
        current = runCatching { on(app) }.getOrNull()
        org.avmedia.gshockapi.io.AlmanacLocation.provider = { name -> runCatching { placeFor(app, name) }.getOrNull() }
    }
}
