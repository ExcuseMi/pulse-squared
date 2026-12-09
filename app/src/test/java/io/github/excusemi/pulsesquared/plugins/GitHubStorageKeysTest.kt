package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugin.jsruntime.GitHubFailure
import io.github.excusemi.pulsesquared.plugin.jsruntime.GitHubRepo
import io.github.excusemi.pulsesquared.plugin.jsruntime.GitHubSources
import io.github.excusemi.pulsesquared.plugin.jsruntime.GitHubState
import io.github.excusemi.pulsesquared.plugin.jsruntime.OfficialPlugins
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A repository's commit, number and backoff are kept under keys the app's storage takes (no "/" or ":"). */
class GitHubStorageKeysTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    @Test fun theKeysPassTheStorageRulesAndTheValuesAreKept() {
        val refused = mutableListOf<String>()
        val storage = NamespacedStorage(Mem(), "plugin.jsruntime.", log = { refused += it })
        for (r in listOf(GitHubRepo("ExcuseMi/pulse-squared-plugins"), OfficialPlugins.REPO, GitHubRepo("some-one/my.plugins_2"))) {
            listOf(GitHubSources.shaKey(r), GitHubSources.ridKey(r), GitHubSources.stateKey(r)).forEach { assertTrue(it, StorageRules.keyOk(it)) }
            GitHubSources.setSha(storage, r, "a".repeat(40))
            GitHubSources.setRepoId(storage, r, 42L)
            GitHubSources.setState(storage, r, GitHubState(GitHubFailure.NOT_PUBLIC, "404", 7L))
            assertEquals("a".repeat(40), GitHubSources.sha(storage, r))
            assertEquals(42L, GitHubSources.repoId(storage, r))
            assertEquals(GitHubFailure.NOT_PUBLIC, GitHubSources.state(storage, r)?.failure)
        }
        assertEquals("github.sha.ExcuseMi.pulse-squared-plugins", GitHubSources.shaKey(GitHubRepo("ExcuseMi/pulse-squared-plugins")))
        assertEquals(emptyList<String>(), refused)
    }
}
