package io.github.excusemi.pulsesquared.update

import io.github.excusemi.pulsesquared.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The testing build keeps its update.json channel (the testing server by default; the setting can name another). */
class TestingUpdateSourcesTest {
    @Test fun theTestingBuildReadsItsChannel() {
        assertTrue(UpdateSources.CHANNEL_SETTING)
        assertEquals(BuildConfig.UPDATE_URL, UpdateSources.defaultChannel)
        assertTrue(UpdateSources.defaultChannel.endsWith("/update.json"))
        assertTrue(UpdateSources.source("https://cloud.example/update.json") is ChannelSource)
    }

    @Test fun theChannelSourceReadsUpdateJson() {
        val json = """{"versionCode": 21, "versionName": "0.1.21", "url": "https://cloud.example/a.apk", "sha256": "${"a".repeat(64)}"}"""
        assertEquals(SourceAnswer.NoChannel, ChannelSource("").latest({ json }, 20))
        assertEquals(21, (ChannelSource("https://c/update.json").latest({ json }, 20) as SourceAnswer.Newest).info.versionCode)
        assertTrue(ChannelSource("https://c/update.json").latest({ null }, 20) is SourceAnswer.Failed)
        assertTrue(ChannelSource("https://c/update.json").latest({ "{}" }, 20) is SourceAnswer.Failed)
    }
}
