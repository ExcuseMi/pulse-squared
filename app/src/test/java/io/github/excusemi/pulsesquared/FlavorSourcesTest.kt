package io.github.excusemi.pulsesquared

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The github build is made of app/src/main, its own folder, the plugin modules and the shared folders app/src/updater
 * and app/src/gms: none of it may hold the testing build's support code (log upload, remote help). That code lives
 * under app/src/testing only. No build, the testing one included, names the testing server's host. There are three
 * flavors (beta, github and foss); foss has neither the updater nor Google Play services.
 */
class FlavorSourcesTest {
    private val repo = File("..").canonicalFile
    private val roots = listOf("app/src/main", "app/src/github", "app/src/foss", "app/src/updater", "app/src/gms").map { File(repo, it) } +
        (File(repo, "plugins").listFiles().orEmpty().map { File(it, "src/main") }) + File(repo, "plugin-api/src/main")

    /** The testing server's host, from where the build reads it (never from the repo); empty where it is not set. */
    private val host: String = run {
        fun prop(f: File) = if (f.isFile) java.util.Properties().apply { f.inputStream().use { load(it) } }.getProperty("pulsesquared.betaServer") else null
        val url = prop(File(repo, "local.properties")) ?: prop(File(System.getProperty("user.home"), ".gradle/gradle.properties"))
            ?: System.getenv("PULSESQUARED_BETA_SERVER") ?: ""
        url.trim().substringAfter("://").substringBefore("/").substringBefore(":")
    }

    private fun files() = roots.filter { it.isDirectory }.flatMap { r -> r.walkTopDown().filter { it.isFile }.toList() }
    private fun rel(f: File) = f.canonicalFile.relativeTo(repo).path

    @Test fun thePublicBuildsHaveNoSupportPackages() {
        val dirs = roots.filter { it.isDirectory }.flatMap { r -> r.walkTopDown().filter { it.isDirectory && it.name in setOf("logupload", "remotehelp") }.toList() }
        assertEquals(emptyList<String>(), dirs.map(::rel))
        val refs = Regex("""pulsesquared\.(logupload|remotehelp)\b""")
        val found = files().filter { it.extension in setOf("kt", "java", "xml") && refs.containsMatchIn(it.readText()) }.map(::rel)
        assertEquals(emptyList<String>(), found)
    }

    /**
     * No build names the testing server: its address is put in at build time (pulsesquared.betaServer, outside the repo).
     * Every source folder of every flavor, the plugins, the build files, tools and docs are checked.
     */
    @Test fun noBuildNamesTheTestingServer() {
        org.junit.Assume.assumeTrue("pulsesquared.betaServer is not set here", host.isNotEmpty())
        val skip = setOf("build", ".gradle", ".git", "gshockapi", ".claude", "node_modules")
        val searched = listOf("app/src", "plugins", "plugin-api", "plugins-js", "tools", "docs", ".github", "channel")
            .map { File(repo, it) }.filter { it.exists() } +
            listOf("app/build.gradle", "build.gradle", "settings.gradle", "gradle.properties", "README.md").map { File(repo, it) }.filter { it.isFile }
        val text = setOf("kt", "kts", "java", "xml", "json", "md", "properties", "gradle", "pro", "py", "sh", "yml", "yaml", "js", "txt", "html")
        val found = searched.flatMap { r -> r.walkTopDown().onEnter { it.name !in skip }.filter { it.isFile && it.extension in text }.toList() }
            .filter { host in it.readText() }.map(::rel).toSet()
        assertEquals(emptySet<String>(), found)
        // The beta build reads it from a property with no default.
        val gradle = File(repo, "app/build.gradle").readText()
        assertTrue("pulsesquared.betaServer" in gradle)
    }

    /** The public builds use the bundled watch definitions (no channel); only beta names its server. Plugins come from GitHub in every build. */
    @Test fun thePublicBuildsReadTheirChannelsFromGitHub() {
        assertTrue(io.github.excusemi.pulsesquared.plugin.jsruntime.OfficialPlugins.REPO.repo == "ExcuseMi/pulse-squared-official-plugins")
        val flavor = File(repo, "app/src/github/java/io/github/excusemi/pulsesquared/flavor/Flavor.kt").readText()
        assertTrue("val definitionsUrl: String? = null" in flavor)
        val foss = File(repo, "app/src/foss/java/io/github/excusemi/pulsesquared/flavor/Flavor.kt").readText()
        assertTrue("val definitionsUrl: String? = null" in foss)
        for (f in listOf("github", "foss", "testing")) assertTrue(f, "pluginChannelUrl" !in File(repo, "app/src/$f/java/io/github/excusemi/pulsesquared/flavor/Flavor.kt").readText())
    }

    /** "Switch to stable" is in the testing build alone. */
    @Test fun thePublicBuildsHaveNoSwitchToStable() {
        val found = files().filter { it.extension in setOf("kt", "xml") && Regex("StableSwitch|stable_row").containsMatchIn(it.readText()) }.map(::rel)
        assertEquals(emptyList<String>(), found)
        assertTrue(File(repo, "app/src/testing/java/io/github/excusemi/pulsesquared/update/StableSwitch.kt").isFile)
    }

    @Test fun theSupportCodeIsInTheTestingFolder() {
        for (p in listOf("logupload", "remotehelp")) assertTrue(p, File(repo, "app/src/testing/java/io/github/excusemi/pulsesquared/$p").isDirectory)
        for (f in listOf("github", "foss", "testing")) assertTrue(f, File(repo, "app/src/$f/java/io/github/excusemi/pulsesquared/flavor/Flavor.kt").isFile)
    }

    /** The updater files live in the shared folder only; main keeps UpdatedReceiver. */
    private val updaterFiles = listOf("InstallStatus", "SelfInstaller", "UpdateCheck", "UpdateFileProvider",
        "UpdateManifest", "UpdateRows", "UpdateWorker", "Updater")

    @Test fun theUpdaterIsInItsSharedFolder() {
        val pkg = "java/io/github/excusemi/pulsesquared/update"
        for (f in updaterFiles) {
            assertTrue(f, File(repo, "app/src/updater/$pkg/$f.kt").isFile)
            assertFalse(f, File(repo, "app/src/main/$pkg/$f.kt").exists())
        }
        assertEquals(setOf("UpdatedReceiver.kt"), File(repo, "app/src/main/$pkg").list().orEmpty().toSet())
        // Each build names its source.
        for (f in listOf("testing", "github")) assertTrue(f, File(repo, "app/src/$f/$pkg/UpdateSources.kt").isFile)
        val gradle = File(repo, "app/build.gradle").readText()
        for (s in listOf("java.srcDirs = ['src/testing/java', 'src/updater/java', 'src/gms/java']", "java.srcDirs = ['src/github/java', 'src/updater/java', 'src/gms/java']")) assertTrue(s, s in gradle)
    }

    @Test fun thereAreThreeFlavors() {
        val gradle = File(repo, "app/build.gradle").readText()
        val flavors = gradle.substringAfter("productFlavors {").substringBefore("\n    }")
        assertEquals(listOf("beta", "github", "foss"), Regex("""^        (\w+) \{""", RegexOption.MULTILINE).findAll(flavors).map { it.groupValues[1] }.toList())
        assertFalse(File(repo, "app/src/fdroid").exists())
    }

    @Test fun theUpdaterIsDeclaredByEachBuild() {
        // No install permission, receiver or provider in main's manifest: each build declares them.
        val entries = listOf("REQUEST_INSTALL_PACKAGES", "UPDATE_PACKAGES_WITHOUT_USER_ACTION", ".update.InstallStatusReceiver", ".update.UpdateFileProvider")
        val main = File(repo, "app/src/main/AndroidManifest.xml").readText()
        for (e in entries) assertFalse(e, e in main)
        // The two builds declare the same entries.
        fun updaterEntries(path: String) = File(repo, path).readLines().map { it.trim() }
            .filter { l -> entries.any { it in l } || "update_paths" in l || "\${applicationId}.updates" in l }
        assertEquals(updaterEntries("app/src/testing/AndroidManifest.xml"), updaterEntries("app/src/github/AndroidManifest.xml"))
        assertEquals(6, updaterEntries("app/src/github/AndroidManifest.xml").size)
        // The foss build has no updater: none of its entries.
        assertEquals(emptyList<String>(), updaterEntries("app/src/foss/AndroidManifest.xml"))
        // The updater's texts live in its folder.
        for (lang in listOf("values", "values-nl", "values-de")) {
            val misc = File(repo, "app/src/main/res/$lang/strings_misc.xml").readText()
            for (n in listOf("misc_check_updates", "update_ready", "misc_install_update")) assertFalse("$lang $n", "name=\"$n\"" in misc)
            assertTrue(File(repo, "app/src/updater/res/$lang/strings_update.xml").isFile)
        }
    }

    /** A github release build without the release key stops; only beta signs a release with the test key. */
    @Test fun onlyTheTestingBuildSignsAReleaseWithTheTestKey() {
        val gradle = File(repo, "app/build.gradle").readText()
        val beta = gradle.substringAfter("        beta {").substringBefore("\n        }")
        assertTrue(beta, "signingConfig signingConfigs.testApk" in beta)
        val release = gradle.substringAfter("    buildTypes {").substringAfter("        release {").substringBefore("\n        }")
        assertFalse(release, "signingConfigs.testApk" in release)
        val github = gradle.substringAfter("        github {").substringBefore("\n        }")
        assertFalse(github, "signingConfig" in github)
        val foss = gradle.substringAfter("        foss {").substringBefore("\n        }")
        assertFalse(foss, "signingConfig" in foss)
        assertTrue("pre(Github|Foss)ReleaseBuild" in gradle && "throw new GradleException(message)" in gradle)
    }

    /**
     * The foss build is made of main and its own folder only: no updater, no Google Play services (no dependency, no
     * import, no Play services permission), its own sensing and an APK check after every foss build.
     */
    @Test fun theFossBuildHasNoUpdaterAndNoPlayServices() {
        val gradle = File(repo, "app/build.gradle").readText()
        val sets = gradle.substringAfter("    sourceSets {").substringBefore("\n    }")
        val foss = sets.substringAfter("        foss {").substringBefore("\n        }")
        assertEquals(listOf("java.srcDirs = ['src/foss/java']", "res.srcDirs = ['src/foss/res']"), foss.lines().map { it.trim() }.filter { it.isNotEmpty() })
        assertFalse(Regex("""(?m)^\s*(implementation|fossImplementation)\(libs\.play""").containsMatchIn(gradle))
        assertFalse("fossImplementation" in gradle)
        val google = Regex("""com\.google\.(android\.gms|firebase)""")
        val dir = File(repo, "app/src/foss")
        val found = dir.walkTopDown().filter { it.isFile && google.containsMatchIn(it.readText()) }.map(::rel).toList()
        assertEquals(emptyList<String>(), found)
        assertTrue(File(repo, "app/src/foss/java/io/github/excusemi/pulsesquared/phoneevents/PlatformSensing.kt").isFile)
        assertTrue("REQUEST_INSTALL_PACKAGES" !in File(dir, "AndroidManifest.xml").readText())
        assertTrue("tasks.register(\"checkFoss\${type}\", CheckFossApk)" in gradle && "finalizedBy(check)" in gradle)
    }
}
