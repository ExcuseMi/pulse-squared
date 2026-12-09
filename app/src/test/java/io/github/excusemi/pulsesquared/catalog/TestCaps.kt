package io.github.excusemi.pulsesquared.catalog

import org.avmedia.gshockapi.driver.Keys

/** Catalog capabilities of real models for the tests, as the app computes them ([Capabilities.of]). */
object TestCaps {
    /** The watch named [model] ("GMW-B5000"): its driver's keys, or nothing of the model table. */
    fun of(model: String): Set<String> = Capabilities.of("CASIO $model") { false }

    /**
     * A GBX-H5600 as the page tests always had it (coded settings and the tide face): without the time sync, so no
     * Fine adjustment on Light and time (the app shows it, see DriverRowsTest).
     */
    val GBX_H5600: Set<String> get() = of("GBX-H5600") - Keys.TIME.id

    /** An H5600 with neither the tide face, the beep style nor the weekday language: the pages as the tests always had them. */
    val H5600_PLAIN: Set<String> get() = GBX_H5600 - Capabilities.TIDE_FACE
}
