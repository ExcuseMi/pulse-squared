package io.github.excusemi.pulsesquared.pairing

import kotlinx.coroutines.launch
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.os.Build
import java.util.regex.Pattern

/** What "Add a watch" asks Android's companion device chooser for. */
data class AssociationSpec(val namePattern: String, val singleDevice: Boolean)

/** The part of CompanionDeviceManager that adding a watch uses; a fake in tests. */
interface CompanionChooser {
    fun associate(spec: AssociationSpec, onChooser: (IntentSender) -> Unit, onError: (String) -> Unit)
}

/**
 * Adding a watch goes only through Android's companion device chooser: the association it creates gives the app its
 * background rights and the watch's presence events. The chooser lists the watches whose Bluetooth name starts with
 * "CASIO "; every such name is accepted, as the library talks to unlisted models in its generic mode.
 * CompanionDeviceManager has no filter that leaves out watches already associated: an answer for one is undone
 * ([AssociatedTwice]).
 */
object WatchAssociation {
    const val NAME_PATTERN = "CASIO .+"
    val SPEC = AssociationSpec(NAME_PATTERN, singleDevice = true)

    fun matches(name: String): Boolean = Pattern.compile(NAME_PATTERN, Pattern.CASE_INSENSITIVE).matcher(name).matches()

    fun start(chooser: CompanionChooser, onChooser: (IntentSender) -> Unit, onError: (String) -> Unit) =
        chooser.associate(SPEC, onChooser, onError)
}

/** The real chooser: CompanionDeviceManager.associate with a Bluetooth name filter. */
class SystemCompanionChooser(private val context: Context) : CompanionChooser {
    override fun associate(spec: AssociationSpec, onChooser: (IntentSender) -> Unit, onError: (String) -> Unit) {
        val cdm = context.getSystemService(CompanionDeviceManager::class.java)
            ?: return onError("CompanionDeviceManager not available")
        val request = AssociationRequest.Builder()
            .addDeviceFilter(
                BluetoothDeviceFilter.Builder().setNamePattern(Pattern.compile(spec.namePattern, Pattern.CASE_INSENSITIVE)).build(),
            )
            .setSingleDevice(spec.singleDevice)
            .build()
        val callback = object : CompanionDeviceManager.Callback() {
            @Deprecated("Deprecated in Java")
            override fun onDeviceFound(chooserLauncher: IntentSender) = onChooser(chooserLauncher)
            override fun onFailure(error: CharSequence?) = onError(error?.toString() ?: "Companion device pairing failed")
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) cdm.associate(request, context.mainExecutor, callback)
            else @Suppress("DEPRECATION") cdm.associate(request, callback, null)
        }.onFailure { onError(it.message ?: "Companion device pairing failed") }
    }
}

/**
 * "Add a watch" chose a watch the app had associated already (paired and advertising; the chooser cannot leave it
 * out): the chooser made it a second association (emu479b: Replace removed one, the other brought the watch back).
 */
object AssociatedTwice {
    /**
     * The association ids to remove for [address]: those this pairing made ([now] minus [before], by id), only while
     * an older one of it ([before]) is still there at the answer ([now]); none for a new watch, and none when the older
     * one went meanwhile (removed during the chooser: the new one is then its only association). Pure.
     */
    fun extraIds(address: String, before: Map<Int, String>, now: Map<Int, String>): List<Int> {
        fun of(e: Map.Entry<Int, String>) = e.value.equals(address, ignoreCase = true)
        val older = before.filter(::of).keys
        if (older.none { id -> now[id]?.equals(address, ignoreCase = true) == true }) return emptyList()
        return now.filter { e -> of(e) && e.key !in before }.keys.sorted()
    }
}

/**
 * The chooser's answer: a chosen watch goes to [onPaired] (it is stored and connected from there), a cancel to
 * [onCancelled]. An answer without a watch does nothing: some ROMs leave it out and the bond broadcast reports it.
 * True when the watch was handed on.
 */
object AssociationResult {
    fun handle(ok: Boolean, address: String?, name: String?, onPaired: (String, String) -> Unit, onCancelled: () -> Unit): Boolean {
        if (!ok) { onCancelled(); return false }
        if (address.isNullOrBlank()) return false
        onPaired(address, name.orEmpty())
        return true
    }
}

/**
 * One pairing reports its watch twice: the chooser's answer, then the bond broadcast (the only report on some ROMs).
 * Only the first report of an address goes on, so one new pairing asks "Which watch is this?" once; [newPairing]
 * (Add a watch tapped) lets the next pairing through again.
 *
 * A bond broadcast counts only while a pairing started on the page is under way ([bondCounts]): from [newPairing]
 * until its first report, a cancel, the timeout or the page going ([ended]). Earbuds paired from the quick settings,
 * or a known watch bonding again, while the Devices page shows are no watch pairing.
 */
class PairingReports {
    private val seen = mutableSetOf<String>()
    private var open = false

    @Synchronized fun first(address: String): Boolean = seen.add(address.uppercase())

    @Synchronized fun newPairing() { seen.clear(); open = true }

    /** Whether a bond broadcast may be taken as this page's pairing now. */
    @Synchronized fun bondCounts(): Boolean = open

    /** The pairing ended (its watch reported, cancelled, timed out, the page left): later bonds are not it. */
    @Synchronized fun ended() { open = false }
}

/**
 * The 60 seconds Android's pairing gets after the chooser ([start], at createBond). The bond of the address being
 * bonded cancels it ([bonded]) whether or not its broadcast still counts as this page's pairing (after the chooser's
 * own report it does not); a new "Add a watch" cancels it too, so an old timeout never ends a newer pairing.
 */
class PairingTimeout(private val scope: kotlinx.coroutines.CoroutineScope, private val ms: Long) {
    private var job: kotlinx.coroutines.Job? = null
    private var address: String? = null

    @Synchronized fun start(address: String, onTimeout: () -> Unit) {
        job?.cancel()
        this.address = address.uppercase()
        job = scope.launch {
            kotlinx.coroutines.delay(ms)
            synchronized(this@PairingTimeout) { job = null; this@PairingTimeout.address = null }
            onTimeout()
        }
    }

    /** [address] bonded: the timeout of its pairing is over. */
    @Synchronized fun bonded(address: String) { if (address.equals(this.address, ignoreCase = true)) cancel() }

    @Synchronized fun cancel() { job?.cancel(); job = null; address = null }

    /** Whether a timeout runs now (for tests). */
    @get:Synchronized val running: Boolean get() = job?.isActive == true
}

/**
 * A new watch's pairing whose bond was not made (Android's pairing request cancelled or failed, createBond refused,
 * the time ran out): its card and association are undone, as the watch was never paired. A watch that had a card
 * before this pairing keeps it.
 */
class PairingUndo {
    private var pending: String? = null

    /** The bond of [address] was asked; [knownBefore]: it had a card before this pairing (nothing is undone for it). */
    @Synchronized fun bondAsked(address: String, knownBefore: Boolean) { pending = if (knownBefore) null else address.uppercase() }

    /** [address] bonded: nothing to undo. */
    @Synchronized fun bonded(address: String) { if (address.equals(pending, ignoreCase = true)) pending = null }

    /**
     * The bond failed for [address] (null: the pairing ended without saying which, as at its timeout): the address
     * whose card goes, once; null when none.
     */
    @Synchronized fun failed(address: String?): String? {
        val p = pending ?: return null
        if (address != null && !address.equals(p, ignoreCase = true)) return null
        pending = null
        return p
    }

    /**
     * The pairing's timeout ran out for [address]: the card goes as for [failed], unless the bond is still being made
     * ([bonding]: Android's dialog is open); then nothing goes and the bond's own end decides.
     */
    @Synchronized fun timedOut(address: String, bonding: Boolean): String? = if (bonding) null else failed(address)
}
