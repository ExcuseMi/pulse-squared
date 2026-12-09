package io.github.excusemi.pulsesquared.ui.alarms

import io.github.excusemi.pulsesquared.session.WatchModelOverride
import io.github.excusemi.pulsesquared.watchvalues.SettingsSeam

/** The Alarms screen shows the smart alarm only for a watch whose driver has it (the H5600 family, 0x50). */
fun smartAlarmShownFor(watchName: String): Boolean = "smart_alarm.on" in SettingsSeam.capabilities(watchName)
