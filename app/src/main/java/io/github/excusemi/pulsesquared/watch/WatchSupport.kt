package io.github.excusemi.pulsesquared.watch

import android.content.Context
import io.github.excusemi.pulsesquared.utils.LocalDataStorage

/**
 * The watches the app works with: the H5600 family by its exact names (this list alone decides; the library's own name
 * table is wider). Another model is not paired, not connected and gets nothing from the app;
 * a paired one stays listed as "Not supported" with its data until it is removed.
 */
object WatchSupport {
    /** Only these. A name that merely holds "H5600" (DW-GH5600, GM-GH5600) is another watch: refused like any other model. */
    val SUPPORTED = listOf("DW-H5600", "GBX-H5600", "GM-H5600")

    /** True for a watch named [bleName] ("CASIO GBX-H5600") the app works with: the exact model name, as the library's. */
    fun isSupported(bleName: String): Boolean = WatchModels.familyName(bleName.trim()).uppercase() in SUPPORTED

    /**
     * A name that says its model and is not a supported one. A blank name, or "CASIO" alone (what the library names a
     * watch whose name Android does not know yet), says no model: it is not refused here, its link refuses it once
     * it says its name.
     */
    fun isOtherModel(name: String?): Boolean =
        !name.isNullOrBlank() && !name.trim().equals("CASIO", ignoreCase = true) && !isSupported(name.trim())

    /** Not [isOtherModel]: a supported watch, or one whose model is not known yet. */
    fun allows(name: String?): Boolean = !isOtherModel(name)

    /** [allows] for the stored name of the paired watch [address]. */
    fun allowsAddress(context: Context, address: String): Boolean =
        allows(runCatching { LocalDataStorage.getDeviceName(context, address.uppercase()) ?: LocalDataStorage.getDeviceName(context, address) }.getOrNull())

    /** How many of the paired watches named [names] the app works with: a refused model still paired (a GMW-B5000) is not one. */
    fun usableCount(names: List<String?>): Int = names.count(::allows)

    /** [usableCount] of the paired watches: what a watch choice ("Everything below is for this watch") counts. */
    fun usableCount(context: Context): Int = runCatching {
        LocalDataStorage.getDeviceAddresses(context).distinctBy { it.uppercase() }.count { allowsAddress(context, it) }
    }.getOrDefault(1)

    const val OTHER_MODELS_APP_URL = "https://github.com/izivkov/CasioGShockSmartSync"
}
