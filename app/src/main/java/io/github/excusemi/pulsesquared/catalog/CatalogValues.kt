package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.watchvalues.WatchSettingVariables

/** The key under which the plugins (Home Assistant among them) read each catalog setting's value. */
object CatalogValues {
    fun keyOf(s: CatalogSetting): String = when (val src = s.source) {
        is Source.Coded -> WatchSettingVariables.valueKey(src.key)
        is Source.Classic -> "watch.settings." + when (src.field) {
            ClassicField.LANGUAGE -> "language"
            ClassicField.TIME_FORMAT -> "time_format"
            ClassicField.DATE_FORMAT -> "date_format"
            ClassicField.BUTTON_TONE -> "button_tone"
            ClassicField.KEY_VIBRATION -> "key_vibration"
            ClassicField.AUTO_LIGHT -> "auto_light"
            ClassicField.LIGHT_DURATION -> "light_duration"
            ClassicField.POWER_SAVING -> "power_saving"
            ClassicField.FONT -> "font"
            ClassicField.TIME_ADJUSTMENT -> "time_adjustment"
            ClassicField.ADJUSTMENT_MINUTES -> "adjustment_minutes"
            ClassicField.DO_NOT_DISTURB -> "do_not_disturb"
        }
        is Source.Phone -> "watch.settings." + when (src.key) {
            PhoneKey.TIME_ADJUSTMENT_NOTIFY -> "adjustment_notify"
            PhoneKey.FINE_ADJUSTMENT -> "fine_adjustment"
            PhoneKey.HR_SENSOR -> "hr_sensor"
            PhoneKey.LINK_IDLE_AFTER_TRANSFER -> "link_idle_after_transfer"
            PhoneKey.ALMANAC_LOCATION -> "almanac_location"
        }
    }
}
