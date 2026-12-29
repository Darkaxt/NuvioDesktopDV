package com.nuvio.app.features.updater

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// NuvioDV versions are `<upstream version>.<n>` since December 2026, and were `<upstream version>-nuviodv.<n>` before.
// Installed apps cannot read the new tag, so the release title keeps the old form until they are all updated.
class NuvioDvVersionNumbersTest {
    private val selector = AppUpdateAssetSelector(fileExtensions = listOf(".msi"))

    private fun oldForm(version: String) =
        if ("nuviodv" in version) version else version.substringBeforeLast('.') + "-nuviodv." + version.substringAfterLast('.')

    private fun release(version: String, title: String = oldForm(version)) = """{"tag_name": "$version", "name": "$title",
        "assets": [{"name": "NuvioDV-Windows-x64-$version.msi", "browser_download_url": "https://example.com/$version"}]}"""

    private fun body(channel: UpdateChannel, releases: List<String>) =
        if (channel == UpdateChannel.STABLE) releases.first() else releases.toString()

    private fun select(channel: UpdateChannel, releases: List<String>) =
        AppUpdaterRepository.selectUpdate(body(channel, releases), channel, emptyList(), selector)

    private fun isNewer(channel: UpdateChannel, tag: String?, installed: String) =
        if (channel == UpdateChannel.ALL_RELEASES) VersionUtils.isRemoteNewerLegacy(tag, installed)
        else VersionUtils.isRemoteNewer(tag, installed)

    private fun selectAsReleased(channel: UpdateChannel, releases: List<String>) =
        ReleasedUpdater.AppUpdaterRepository.selectUpdate(body(channel, releases), channel, emptyList(), selector)

    private fun isNewerAsReleased(channel: UpdateChannel, tag: String?, installed: String) =
        if (channel == UpdateChannel.ALL_RELEASES) ReleasedUpdater.VersionUtils.isRemoteNewerLegacy(tag, installed)
        else ReleasedUpdater.VersionUtils.isRemoteNewer(tag, installed)

    private val steps = listOf(
        "0.1.45-nuviodv.63" to "0.1.45.64",
        "0.1.45-nuviodv.9" to "0.1.45.10",
        "0.1.45.9" to "0.1.45.10",
        "0.1.45.99" to "0.1.45.100",
        "0.1.45.255" to "0.1.45.256",
        "0.1.45.999" to "0.1.45.1000",
        "0.1.45.64" to "0.1.46.1",
    )

    @Test
    fun everyChannelOffersTheNextVersion() = steps.forEach { (installed, next) ->
        UpdateChannel.entries.forEach { channel ->
            val update = select(channel, listOf(release(next), release(installed)))
            assertEquals("$next", update?.tag, "$channel")
            assertEquals(next, update?.title, "$channel shows the version, not the old title")
            assertTrue(isNewer(channel, update?.tag, installed), "$channel: $installed -> $next")
            assertFalse(isNewer(channel, update?.tag, next), "$channel: $next offered to itself")
        }
    }

    @Test
    fun bothFormsAreOneVersionAndNeitherIsABeta() {
        listOf("0.1.45.54" to "0.1.45-nuviodv.54", "v0.1.45.54" to "0.1.45-nuviodv.54").forEach { (new, old) ->
            assertTrue(VersionUtils.isSameVersion(new, old))
            assertFalse(VersionUtils.isRemoteNewer(new, old))
            assertFalse(VersionUtils.isRemoteNewer(old, new))
            assertFalse(VersionUtils.isPrerelease(new))
            assertFalse(VersionUtils.isPrerelease(old))
        }
        assertFalse(VersionUtils.isSameVersion(null, null))
        assertFalse(VersionUtils.isSameVersion("0.1.45.54", "0.1.45.55"))
        assertTrue(VersionUtils.isSameVersion("preview", "preview"))
        assertFalse(VersionUtils.isSameVersion("preview", "nightly"))
    }

    @Test
    fun theFourthNumberCountsAboveThePlainVersionAndItsBetas() {
        listOf("0.1.45", "0.1.45-beta.70", "0.1.45-rc.1").forEach { lower ->
            assertTrue(VersionUtils.isRemoteNewer("0.1.45.1", lower), lower)
            assertFalse(VersionUtils.isRemoteNewer(lower, "0.1.45.1"), lower)
        }
        assertTrue(VersionUtils.isPrerelease("0.1.45-beta.1"))
        assertNull(VersionUtils.parse("0.1.45.1.2"))
    }

    @Test
    fun theReleasedAppFindsTheNewVersionThroughTheOldTitle() {
        val installed = "0.1.45-nuviodv.63"
        UpdateChannel.entries.forEach { channel ->
            val update = selectAsReleased(channel, listOf(release("0.1.45.64"), release(installed)))
            assertEquals("https://example.com/0.1.45.64", update?.assetUrl, "$channel")
            assertTrue(isNewerAsReleased(channel, update?.tag, installed), "$channel")
        }
    }

    @Test
    fun theReleasedAppNeedsTheOldTitleAndTheNewReleaseFirstInTheList() {
        val old = release("0.1.45-nuviodv.63")
        assertNull(selectAsReleased(UpdateChannel.STABLE, listOf(release("0.1.45.64", title = "0.1.45.64"))))
        // "All releases", the only channel Desktop uses, cannot sort a tag it cannot read.
        val update = selectAsReleased(UpdateChannel.ALL_RELEASES, listOf(old, release("0.1.45.64")))
        assertEquals("0.1.45-nuviodv.63", update?.tag)
        // The new app sorts both forms.
        assertEquals("0.1.45.64", select(UpdateChannel.ALL_RELEASES, listOf(old, release("0.1.45.64")))?.tag)
    }

    @Test
    fun allReleasesAgreesWithTheOtherChannelsOnBetas() {
        assertFalse(VersionUtils.isRemoteNewerLegacy("0.1.45-beta.70", "0.1.45.64"))
        assertTrue(VersionUtils.isRemoteNewerLegacy("0.1.46-beta.1", "0.1.45.64"))
    }
}
