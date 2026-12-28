package com.nuvio.app.features.updater

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Regression: the live Darkaxt/NuvioDesktopDV release list returned .9 and .8
// above .14...10, so the desktop updater (ALL_RELEASES, first entry only)
// picked .9 -- the installed build -- and never offered an update.
class NuvioDvReleaseOrderTest {
    private val installed = "0.1.42-nuviodv.9"
    private val windowsSelector = AppUpdateAssetSelector(
        fileExtensions = listOf(".msi", ".exe"),
        preferredNameFragments = listOf("x64", "x86_64", "amd64", "windows", "win"),
        fallbackNameFragments = listOf("universal", "all"),
    )

    private fun release(n: Int) = """{"tag_name": "0.1.42-nuviodv.$n", "name": "0.1.42-nuviodv.$n",
        "draft": false, "prerelease": false, "assets": [
        {"name": "NuvioDV-Windows-x64-0.1.42-nuviodv.$n.msi", "content_type": "application/x-msi",
         "browser_download_url": "https://example.com/$n.msi"},
        {"name": "SHA256SUMS.txt", "content_type": "text/plain; charset=utf-8",
         "browser_download_url": "https://example.com/$n.sums"}]}"""

    // Exact GitHub order observed on 2026-12-14.
    private val liveOrderTo14 = listOf(9, 8, 14, 13, 12, 11, 10, 7, 6, 5)
    private val liveOrderTo10 = listOf(9, 8, 10, 7, 6, 5)

    private fun responseFor(channel: UpdateChannel, order: List<Int>): String =
        if (channel == UpdateChannel.STABLE) release(order.max())
        else order.joinToString(prefix = "[", postfix = "]", transform = ::release)

    private fun assertOffered(order: List<Int>, expected: Int, installed: String = this.installed) {
        UpdateChannel.entries.forEach { channel ->
            val update = AppUpdaterRepository.selectUpdate(
                responseBody = responseFor(channel, order),
                channel = channel,
                supportedAbis = emptyList(),
                selector = windowsSelector,
            )
            assertEquals("0.1.42-nuviodv.$expected", update?.tag, "channel $channel")
            assertEquals("NuvioDV-Windows-x64-0.1.42-nuviodv.$expected.msi", update?.assetName, "channel $channel")
            val newer = if (channel == UpdateChannel.ALL_RELEASES) {
                VersionUtils.isRemoteNewerLegacy(update?.tag, installed)
            } else {
                VersionUtils.isRemoteNewer(update?.tag, installed)
            }
            assertTrue(newer, "channel $channel must offer .$expected over $installed")
        }
    }

    @Test
    fun nineSeesFourteenOnEveryChannel() = assertOffered(liveOrderTo14, 14)

    @Test
    fun nineSeesTenOnEveryChannel() = assertOffered(liveOrderTo10, 10)

    @Test
    fun theReleaseCountMayGrowDigits() = listOf(99 to 100, 255 to 256, 999 to 1000).forEach { (old, new) ->
        assertOffered(listOf(old, new), new, installed = "0.1.42-nuviodv.$old")
    }
}
