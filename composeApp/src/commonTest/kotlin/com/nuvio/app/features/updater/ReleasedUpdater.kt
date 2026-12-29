package com.nuvio.app.features.updater

import kotlinx.serialization.json.Json

/**
 * The version parser and release selection exactly as released in 0.1.45-nuviodv.63, to check what installed apps make of a
 * new release. Do not update it with the app; delete it once no installed app is that old.
 */
internal object ReleasedUpdater {
    internal data class SemanticVersion(
        val major: Long,
        val minor: Long,
        val patch: Long,
        val prerelease: List<String>
    ) : Comparable<SemanticVersion> {
        override fun compareTo(other: SemanticVersion): Int {
            compareValues(major, other.major).takeIf { it != 0 }?.let { return it }
            compareValues(minor, other.minor).takeIf { it != 0 }?.let { return it }
            compareValues(patch, other.patch).takeIf { it != 0 }?.let { return it }

            if (prerelease.isEmpty() && other.prerelease.isEmpty()) return 0
            if (prerelease.isEmpty()) return 1
            if (other.prerelease.isEmpty()) return -1

            val sharedSize = minOf(prerelease.size, other.prerelease.size)
            for (index in 0 until sharedSize) {
                comparePrereleaseIdentifier(
                    prerelease[index],
                    other.prerelease[index]
                ).takeIf { it != 0 }?.let { return it }
            }
            return compareValues(prerelease.size, other.prerelease.size)
        }

        private fun comparePrereleaseIdentifier(left: String, right: String): Int {
            val leftNumeric = left.all(Char::isDigit)
            val rightNumeric = right.all(Char::isDigit)

            if (leftNumeric && rightNumeric) {
                val normalizedLeft = left.trimStart('0').ifEmpty { "0" }
                val normalizedRight = right.trimStart('0').ifEmpty { "0" }
                compareValues(normalizedLeft.length, normalizedRight.length)
                    .takeIf { it != 0 }
                    ?.let { return it }
                return normalizedLeft.compareTo(normalizedRight)
            }
            if (leftNumeric) return -1
            if (rightNumeric) return 1
            return left.compareTo(right)
        }
    }

    internal object VersionUtils {
        private val versionPattern = Regex(
            "^(\\d+)\\.(\\d+)\\.(\\d+)" +
                "(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?" +
                "(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?$"
        )

        fun normalize(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            return raw.trim().removePrefix("v").removePrefix("V")
        }

        fun parse(raw: String?): SemanticVersion? {
            val match = versionPattern.matchEntire(normalize(raw)) ?: return null
            return SemanticVersion(
                major = match.groupValues[1].toLongOrNull() ?: return null,
                minor = match.groupValues[2].toLongOrNull() ?: return null,
                patch = match.groupValues[3].toLongOrNull() ?: return null,
                prerelease = match.groupValues[4]
                    .takeIf(String::isNotEmpty)
                    ?.split('.')
                    .orEmpty()
            )
        }

        fun isPrerelease(raw: String?): Boolean = parse(raw)?.prerelease?.isNotEmpty() == true

        fun isRemoteNewer(remote: String?, local: String?): Boolean {
            val remoteVersion = parse(remote) ?: return false
            val localVersion = parse(local) ?: return false
            return remoteVersion > localVersion
        }

        // Desktop historically compares numeric version components and falls back to
        // treating a changed, non-empty release label as a new release.
        fun isRemoteNewerLegacy(remote: String?, local: String?): Boolean {
            val remoteParts = parseLegacyVersionParts(remote)
            val localParts = parseLegacyVersionParts(local)

            if (remoteParts == null || localParts == null) {
                val remoteValue = normalize(remote)
                val localValue = normalize(local)
                return remoteValue.isNotBlank() && localValue.isNotBlank() && remoteValue != localValue
            }

            val maxSize = maxOf(remoteParts.size, localParts.size)
            for (index in 0 until maxSize) {
                val remoteValue = remoteParts.getOrElse(index) { 0 }
                val localValue = localParts.getOrElse(index) { 0 }
                if (remoteValue != localValue) return remoteValue > localValue
            }
            return false
        }

        private fun parseLegacyVersionParts(raw: String?): List<Int>? {
            val normalized = normalize(raw)
            if (normalized.isBlank()) return null

            val parts = normalized.split('.', '-', '_')
                .filter { it.isNotBlank() }
                .mapNotNull { token -> token.takeWhile(Char::isDigit).toIntOrNull() }
            return parts.takeIf { it.isNotEmpty() }
        }
    }

    internal object ReleaseSelector {
        private val prereleaseNamePattern = Regex(
            "(?:^|[\\s._-])(alpha|beta|rc|preview)(?:[\\s._-]|$)",
            RegexOption.IGNORE_CASE
        )

        fun eligibleReleases(
            releases: List<GitHubReleaseDto>,
            channel: UpdateChannel
        ): List<GitHubReleaseDto> {
            if (channel == UpdateChannel.ALL_RELEASES) {
                return releases.filterNot(GitHubReleaseDto::draft)
            }

            return releases
                .asSequence()
                .filterNot(GitHubReleaseDto::draft)
                .mapNotNull { release ->
                    val version = releaseVersion(release) ?: return@mapNotNull null
                    ReleaseCandidate(
                        release = release,
                        version = version,
                        prerelease = isPrerelease(release, version)
                    )
                }
                .filter { candidate -> channel == UpdateChannel.BETA || !candidate.prerelease }
                .sortedByDescending(ReleaseCandidate::version)
                .map(ReleaseCandidate::release)
                .toList()
        }

        private fun releaseVersion(release: GitHubReleaseDto): SemanticVersion? =
            VersionUtils.parse(release.tagName) ?: VersionUtils.parse(release.name)

        private fun isPrerelease(
            release: GitHubReleaseDto,
            version: SemanticVersion
        ): Boolean = release.prerelease ||
            (version.prerelease.isNotEmpty() && !isForkBuildLabel(version)) ||
            prereleaseNamePattern.containsMatchIn(release.name.orEmpty())

        // NuvioDV publishes full releases as `<upstream>-nuviodv.N`; that suffix is a
        // fork build counter, not a prerelease marker, so stable must still see it.
        private fun isForkBuildLabel(version: SemanticVersion): Boolean =
            version.prerelease.firstOrNull().equals("nuviodv", ignoreCase = true)

        private data class ReleaseCandidate(
            val release: GitHubReleaseDto,
            val version: SemanticVersion,
            val prerelease: Boolean
        )
    }

    internal object AppUpdaterRepository {
        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        // GitHub's release list is not ordered by version: editing or re-publishing
        // an older release can move it to the top (NuvioDV .9 sat above .10-.14), so
        // "first in the list" can be the running build and no update is ever offered.
        // When the first release carries a semantic version, the newest version wins;
        // an unversioned first release keeps the original first-in-order behaviour.
        private fun newestAllReleasesCandidate(releases: List<GitHubReleaseDto>): GitHubReleaseDto? {
            val first = releases.firstOrNull() ?: return null
            if (VersionUtils.parse(first.tagName ?: first.name) == null) return first
            return releases
                .mapNotNull { release -> VersionUtils.parse(release.tagName ?: release.name)?.let { release to it } }
                .maxByOrNull { it.second }
                ?.first
                ?: first
        }

        internal fun selectUpdate(
            responseBody: String,
            channel: UpdateChannel,
            supportedAbis: List<String>,
            selector: AppUpdateAssetSelector = AppUpdateAssetSelector(
                fileExtensions = listOf(".apk"),
                contentTypes = listOf("application/vnd.android.package-archive"),
                preferredNameFragments = supportedAbis,
                fallbackNameFragments = listOf("universal", "all"),
            ),
        ): AppUpdate? {
            val releases = when (channel) {
                UpdateChannel.STABLE -> listOf(json.decodeFromString<GitHubReleaseDto>(responseBody))
                UpdateChannel.BETA, UpdateChannel.ALL_RELEASES ->
                    json.decodeFromString<List<GitHubReleaseDto>>(responseBody)
            }
            val eligibleReleases = ReleaseSelector.eligibleReleases(releases, channel)
            val releasesToCheck = if (channel == UpdateChannel.ALL_RELEASES) {
                listOfNotNull(newestAllReleasesCandidate(eligibleReleases))
            } else {
                eligibleReleases
            }
            return releasesToCheck.firstNotNullOfOrNull { release ->
                val asset = selectBestUpdateAsset(
                    assets = release.assets.map { candidate ->
                        AppUpdateAssetCandidate(
                            name = candidate.name,
                            downloadUrl = candidate.browserDownloadUrl,
                            size = candidate.size,
                            contentType = candidate.contentType,
                        )
                    },
                    selector = selector,
                ) ?: return@firstNotNullOfOrNull null
                val tag = if (channel == UpdateChannel.ALL_RELEASES) {
                    release.tagName?.takeIf(String::isNotBlank)
                        ?: release.name?.takeIf(String::isNotBlank)
                        ?: return@firstNotNullOfOrNull null
                } else {
                    release.tagName?.takeIf { VersionUtils.parse(it) != null }
                        ?: release.name.orEmpty()
                }
                AppUpdate(
                    tag = tag,
                    title = release.name?.takeIf { it.isNotBlank() } ?: tag,
                    notes = release.body.orEmpty(),
                    releaseUrl = release.htmlUrl,
                    assetName = asset.name,
                    assetUrl = asset.downloadUrl,
                    assetSizeBytes = asset.size,
                )
            }
        }
    }
}
