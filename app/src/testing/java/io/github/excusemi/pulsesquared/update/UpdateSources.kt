package io.github.excusemi.pulsesquared.update

import io.github.excusemi.pulsesquared.BuildConfig

/**
 * The testing build's update source: an update.json channel ([ChannelSource]), by default the testing server's
 * (BuildConfig.UPDATE_URL); the person can name another in Settings > About.
 */
object UpdateSources {
    /** The channel can be changed in Settings > About. */
    const val CHANNEL_SETTING = true

    val defaultChannel: String get() = BuildConfig.UPDATE_URL

    fun source(channelUrl: String): UpdateSource = ChannelSource(channelUrl)
}
