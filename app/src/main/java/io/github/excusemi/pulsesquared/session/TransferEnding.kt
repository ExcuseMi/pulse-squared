package io.github.excusemi.pulsesquared.session

import android.content.Context
import io.github.excusemi.pulsesquared.flavor.Flavor
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import org.avmedia.gshockapi.io.LifeLogEnding
import org.avmedia.gshockapi.io.TransferEndLink

/**
 * How a health or workout transfer ends. "close": the close sequence, then the two data channels off, so the watch may
 * keep the link. "echo": END echoed, after which the watch ends the link in about a minute. The build decides
 * ([Flavor.FULL_TRANSFER_CLOSE]); in a build with the full close Remote help can set the other one. Asked at the start of each transfer.
 */
object TransferEnding {
    private const val KEY = "transferEnding"
    const val DEFAULT = "default"
    val CHOICES = setOf(DEFAULT, "close", "echo")

    @Volatile var current: String = DEFAULT
        private set

    /** The ending of [choice] in a build whose own is the full close or not. Pure. */
    fun of(choice: String, fullClose: Boolean): LifeLogEnding =
        // A build without it stays without it, whatever a testing build before it kept.
        if (fullClose && choice != "echo") LifeLogEnding.CLOSE_AND_OFF else LifeLogEnding.ECHO

    suspend fun set(context: Context, choice: String) {
        require(choice in CHOICES) { "takes ${CHOICES.joinToString()}" }
        current = choice
        TransferEndLink.tryCloseAgain()
        LocalDataStorage.putAndWait(context, KEY, choice)
    }

    fun install(context: Context) {
        current = LocalDataStorage.get(context, KEY, DEFAULT)?.takeIf { it in CHOICES } ?: DEFAULT
        TransferEndLink.ending = { of(current, Flavor.FULL_TRANSFER_CLOSE) }
    }
}
