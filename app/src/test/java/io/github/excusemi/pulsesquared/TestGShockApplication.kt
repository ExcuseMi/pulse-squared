package io.github.excusemi.pulsesquared

import timber.log.Timber

/**
 * The app as Robolectric starts it: it takes Test<name of the app's class> by itself, for every test that names no other.
 *
 * Each test starts the app again, but in one JVM: what the app keeps for its process outlives the test's app. Its Timber
 * trees did, so the 700th picture test wrote (and masked) every log line 700 times and took 4 s instead of 0.2 s.
 */
class TestGShockApplication : GShockApplication() {
    override fun onCreate() {
        Timber.uprootAll()
        super.onCreate()
    }
}
