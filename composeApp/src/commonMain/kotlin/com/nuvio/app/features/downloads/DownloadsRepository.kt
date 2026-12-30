package com.nuvio.app.features.downloads

import com.nuvio.app.core.storage.PlatformLocalAccountDataCleaner
import com.nuvio.app.core.sync.AccountWrites
import com.nuvio.app.features.p2p.P2pSettingsRepository
import com.nuvio.app.features.p2p.buildP2pMagnetUri
import com.nuvio.app.features.player.SubtitleRequestExtras
import com.nuvio.app.features.player.addonSubtitleRequests
import com.nuvio.app.features.streams.StreamItem
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

object DownloadsRepository {
    private const val MaxDownloadAttempts = 3

    /** Replaced by tests. */
    internal var starter = DownloadStarter(DownloadsPlatformDownloader::start)

    private val _uiState = MutableStateFlow(DownloadsUiState())
    val uiState: StateFlow<DownloadsUiState> = _uiState.asStateFlow()

    private val _hasUnseenCompleted = MutableStateFlow(false)
    val hasUnseenCompleted: StateFlow<Boolean> = _hasUnseenCompleted.asStateFlow()

    /**
     * Held while the list or the tasks are read and changed, and until the list is saved: transfers report on threads
     * of their own. Never while a transfer is started or cancelled, or while the platform is told.
     */
    private val lock = SynchronizedObject()
    private val liveStatusLock = SynchronizedObject()
    private val tasks = DownloadTasks()
    private var isWiping = false
    private var hasLoaded = false
    private var nextDownloadOrdinal = 0L

    /**
     * Taken when the user asks for a download, before anything is looked up or prepared for it. Where the list
     * goes at a sign-out, the download is then only registered for the account that asked.
     */
    internal fun ticket(): Long = if (keepsDownloads) 0L else AccountWrites.ticket()

    private val keepsDownloads get() = PlatformLocalAccountDataCleaner.keepsDownloads

    fun ensureLoaded() {
        if (hasLoaded) return
        loadFromDisk()
    }

    fun onProfileChanged() {
        loadFromDisk()
    }

    fun markCompletedSeen() {
        _hasUnseenCompleted.value = false
    }

    /**
     * For a sign-out that takes the list along. Transfers lose their say before [wipeStorage] and nothing is read or
     * saved until it is over, so that neither they nor a screen bring the list back.
     */
    internal fun runAccountStorageWipe(wipeStorage: () -> Unit) {
        val handles = synchronized(lock) {
            isWiping = true
            hasLoaded = false
            _hasUnseenCompleted.value = false
            _uiState.value = DownloadsUiState()
            tasks.retireAll()
        }
        try {
            handles.forEach(DownloadsTaskHandle::cancel)
            handles.forEach(DownloadsTaskHandle::awaitStopped)
            notifyLiveStatusPlatform()
            wipeStorage()
        } finally {
            synchronized(lock) { isWiping = false }
        }
    }

    fun findPlayableDownloadByVideoId(videoId: String?): DownloadItem? {
        ensureLoaded()
        val normalizedVideoId = videoId?.trim().orEmpty()
        if (normalizedVideoId.isBlank()) return null
        return _uiState.value.items.firstOrNull { item ->
            item.videoId == normalizedVideoId && item.hasPlayableLocalFile()
        }
    }

    fun findPlayableDownload(
        parentMetaId: String,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        videoId: String? = null,
    ): DownloadItem? {
        ensureLoaded()
        val items = _uiState.value.items
        val normalizedParentMetaId = parentMetaId.trim()

        findPlayableDownloadByVideoId(videoId)?.let { return it }

        return if (seasonNumber != null && episodeNumber != null) {
            items.firstOrNull { item ->
                item.parentMetaId == normalizedParentMetaId &&
                    item.seasonNumber == seasonNumber &&
                    item.episodeNumber == episodeNumber &&
                    item.hasPlayableLocalFile()
            }
        } else {
            items.firstOrNull { item ->
                item.parentMetaId == normalizedParentMetaId &&
                    item.seasonNumber == null &&
                    item.episodeNumber == null &&
                    item.hasPlayableLocalFile()
            }
        }
    }

    fun playableLocalFileUri(item: DownloadItem): String? {
        ensureLoaded()
        if (item.status != DownloadStatus.Completed) return null
        val resolvedUri = DownloadsPlatformDownloader.resolveLocalFileUri(
            localFileUri = item.localFileUri,
            destinationFileName = item.fileName,
        ) ?: return null

        if (resolvedUri != item.localFileUri) {
            mutateItem(item.id) { current ->
                if (current.fileName == item.fileName) {
                    current.copy(
                        localFileUri = resolvedUri,
                        updatedAtEpochMs = DownloadsClock.nowEpochMs(),
                    )
                } else {
                    current
                }
            }
        }

        return resolvedUri
    }

    fun enqueueFromStream(
        contentType: String,
        videoId: String,
        parentMetaId: String,
        parentMetaType: String,
        title: String,
        logo: String?,
        poster: String?,
        background: String?,
        seasonNumber: Int?,
        episodeNumber: Int?,
        episodeTitle: String?,
        episodeThumbnail: String?,
        stream: StreamItem,
        account: Long = ticket(),
    ): DownloadEnqueueResult? {
        // What is stopped and deleted below to be replaced belongs to the account signed in now.
        if (!keepsDownloads && !AccountWrites.isCurrent(account)) return null
        ensureLoaded()

        val directUrl = stream.playableDirectUrl
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        val torrentSource = if (directUrl == null) {
            val infoHash = stream.p2pInfoHash ?: return DownloadEnqueueResult.MissingUrl
            if (!P2pSettingsRepository.isVisible) {
                return DownloadEnqueueResult.UnsupportedFormat
            }
            P2pSettingsRepository.ensureLoaded()
            if (!P2pSettingsRepository.uiState.value.p2pEnabled) {
                return DownloadEnqueueResult.P2pDisabled
            }
            DownloadTorrentSource(
                infoHash = infoHash,
                fileIdx = stream.p2pFileIdx,
                filename = stream.behaviorHints.filename,
                trackers = stream.p2pTrackers,
            )
        } else {
            null
        }
        val sourceUrl = directUrl
            ?: torrentSource?.let { buildP2pMagnetUri(it.infoHash, it.trackers) }
            ?: return DownloadEnqueueResult.MissingUrl

        // A ClearKey file would be stored encrypted, with no keys to play it back.
        if ((torrentSource == null && !sourceUrl.isSupportedDownloadUrl()) || stream.behaviorHints.clearKeys != null) {
            return DownloadEnqueueResult.UnsupportedFormat
        }

        val now = DownloadsClock.nowEpochMs()
        val logicalKey = buildLogicalKey(
            parentMetaId = parentMetaId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
        )

        val existing = _uiState.value.items.firstOrNull { it.logicalContentKey == logicalKey }
        if (existing != null) {
            stopTransfer(existing.id)
            DownloadsPlatformDownloader.removeFile(playableLocalFileUri(existing) ?: existing.localFileUri)
            DownloadsPlatformDownloader.removePartialFile(existing.fileName)
        }

        val downloadId = nextDownloadId(now)
        val fileName = buildFileName(
            title = title,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            episodeTitle = episodeTitle,
            fallbackTitle = stream.streamLabel,
            sourceUrl = sourceUrl,
            sourceFileName = stream.behaviorHints.filename,
            downloadId = downloadId,
        )

        val item = DownloadItem(
            id = downloadId,
            contentType = contentType,
            parentMetaId = parentMetaId,
            parentMetaType = parentMetaType,
            videoId = videoId,
            title = title,
            logo = logo,
            poster = poster,
            background = background,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            episodeTitle = episodeTitle,
            episodeThumbnail = episodeThumbnail,
            streamTitle = stream.streamLabel,
            streamSubtitle = stream.streamSubtitle,
            providerName = stream.addonName,
            providerAddonId = stream.addonId,
            sourceUrl = sourceUrl,
            sourceHeaders = sanitizeRequestHeaders(stream.behaviorHints.proxyHeaders?.request),
            sourceResponseHeaders = sanitizeResponseHeaders(stream.behaviorHints.proxyHeaders?.response),
            torrentSource = torrentSource,
            subtitleRequests = addonSubtitleRequests(
                type = contentType,
                videoId = videoId,
                extras = SubtitleRequestExtras.from(stream.behaviorHints, sourceUrl),
            ),
            sourceSubtitles = stream.externalSubtitles,
            localFileUri = null,
            fileName = fileName,
            status = DownloadStatus.Downloading,
            downloadedBytes = 0L,
            totalBytes = null,
            errorMessage = null,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )

        if (!startDownload(item, account) { items -> listOf(item) + items.filterNot { it.id == existing?.id } }) return null

        return if (existing != null) {
            DownloadEnqueueResult.Replaced
        } else {
            DownloadEnqueueResult.Started
        }
    }

    fun pauseDownload(downloadId: String) {
        ensureLoaded()
        val item = _uiState.value.items.firstOrNull { it.id == downloadId } ?: return
        if (item.status != DownloadStatus.Downloading) return

        stopTransfer(downloadId)
        mutateItem(downloadId) { current ->
            // It may have completed just before it was stopped.
            if (current.status != DownloadStatus.Downloading) return@mutateItem current
            current.copy(
                status = DownloadStatus.Paused,
                updatedAtEpochMs = DownloadsClock.nowEpochMs(),
                errorMessage = null,
            )
        }
    }

    fun pauseActiveDownloads() {
        ensureLoaded()
        _uiState.value.items
            .filter { it.status == DownloadStatus.Downloading }
            .map { it.id }
            .forEach(::pauseDownload)
    }

    fun resumePausedDownloads() {
        ensureLoaded()
        _uiState.value.items
            .filter { it.status == DownloadStatus.Paused }
            .map { it.id }
            .forEach(::resumeDownload)
    }

    fun resumeDownload(downloadId: String) {
        val account = ticket()
        ensureLoaded()
        val item = _uiState.value.items.firstOrNull { it.id == downloadId } ?: return
        if (item.status != DownloadStatus.Paused && item.status != DownloadStatus.Failed) return

        val reset = item.copy(
            status = DownloadStatus.Downloading,
            errorMessage = null,
            localFileUri = null,
            updatedAtEpochMs = DownloadsClock.nowEpochMs(),
        )

        stopTransfer(downloadId)
        startDownload(reset, account) { items -> items.replacing(reset) }
    }

    fun retryDownload(downloadId: String) {
        resumeDownload(downloadId)
    }

    internal fun reattachBackgroundDownload(downloadId: String) {
        val account = ticket()
        if (!hasLoaded) return
        val item = _uiState.value.items.firstOrNull { it.id == downloadId } ?: return
        stopTransfer(downloadId)
        val restored = DownloadsPlatformDownloader.restoreItem(item)
        if (restored.status == DownloadStatus.Downloading) {
            startDownload(restored, account) { items -> items.replacing(restored) }
        } else {
            mutateItem(downloadId) { restored }
        }
    }

    fun cancelDownload(downloadId: String) {
        ensureLoaded()
        val item = _uiState.value.items.firstOrNull { it.id == downloadId } ?: return

        stopTransfer(downloadId)
        DownloadsPlatformDownloader.removeFile(playableLocalFileUri(item) ?: item.localFileUri)
        DownloadsPlatformDownloader.removePartialFile(item.fileName)

        change { items -> items.filterNot { it.id == downloadId } }
    }

    private fun loadFromDisk() {
        val account = ticket()
        val started = synchronized(lock) {
            if (isWiping) return
            _hasUnseenCompleted.value = false
            hasLoaded = true
            val payload = DownloadsStorage.loadPayload().orEmpty().trim()
            val stored = if (payload.isEmpty()) emptyList() else DownloadsCodec.decodeItems(payload)
            val running = _uiState.value.items.filter { it.id in tasks }.associateBy { it.id }
            val items = stored.map { item ->
                normalizeCompletedLocalFileUri(running[item.id] ?: DownloadsPlatformDownloader.restoreItem(item))
            }
            _uiState.value = DownloadsUiState(items)
            if (items != stored) persist()
            items.filter { it.status == DownloadStatus.Downloading && it.id !in tasks }
                .map { it to tasks.begin(it.id, account) }
        }
        notifyLiveStatusPlatform()
        started.forEach { (item, task) -> startTransfer(item, task) }
    }

    /**
     * Puts [item] on the list with [place] and starts it. False if a sign-out took the list of [account] away, or if
     * [place] finds nothing to replace, as the item was removed meanwhile.
     */
    private fun startDownload(
        item: DownloadItem,
        account: Long,
        place: (List<DownloadItem>) -> List<DownloadItem>,
    ): Boolean {
        val register = {
            synchronized(lock) {
                val items = place(_uiState.value.items)
                if (item !in items || !publish(items)) null else tasks.begin(item.id, account)
            }
        }
        val task = (if (keepsDownloads) register() else AccountWrites.write(account, register)) ?: return false
        notifyLiveStatusPlatform()
        startTransfer(item, task)
        return true
    }

    /**
     * Where the list goes at a sign-out, its clean-up waits until a transfer that is just being started has its
     * handle, by which it is then cancelled. Once the clean-up has begun, nothing is started.
     */
    private fun startTransfer(item: DownloadItem, task: DownloadTask) {
        if (keepsDownloads) startPlatformTransfer(item, task) else AccountWrites.write(task.account) { startPlatformTransfer(item, task) }
    }

    private fun startPlatformTransfer(item: DownloadItem, task: DownloadTask) {
        if (!synchronized(lock) { tasks.isCurrent(task) }) return
        val handle = starter.start(
            request = DownloadPlatformRequest(item),
            onProgress = { downloadedBytes, totalBytes ->
                report(task, ends = false) { current ->
                    current.copy(
                        downloadedBytes = downloadedBytes.coerceAtLeast(0L),
                        totalBytes = totalBytes?.takeIf { it > 0L },
                        updatedAtEpochMs = DownloadsClock.nowEpochMs(),
                        errorMessage = null,
                    )
                }
            },
            onSuccess = { localFileUri, totalBytes ->
                report(task) { current ->
                    current.copy(
                        status = DownloadStatus.Completed,
                        localFileUri = localFileUri,
                        downloadedBytes = if (totalBytes != null && totalBytes > 0L) {
                            totalBytes
                        } else {
                            current.downloadedBytes
                        },
                        totalBytes = totalBytes?.takeIf { it > 0L } ?: current.totalBytes,
                        errorMessage = null,
                        updatedAtEpochMs = DownloadsClock.nowEpochMs(),
                    )
                }
            },
            onFailure = { message -> if (!retry(task)) fail(task, message) },
            onPaused = {
                report(task) { current -> current.copy(status = DownloadStatus.Paused, errorMessage = null) }
            },
        )

        val stoppedMeanwhile = synchronized(lock) {
            task.handle = handle
            task.retired
        }
        if (stoppedMeanwhile) handle.cancel()
    }

    private fun retry(task: DownloadTask): Boolean {
        val (item, next) = synchronized(lock) {
            if (!tasks.isCurrent(task) || task.attempt >= MaxDownloadAttempts) return false
            val item = _uiState.value.items
                .firstOrNull { it.id == task.downloadId && it.status == DownloadStatus.Downloading } ?: return false
            item to tasks.begin(item.id, task.account, task.attempt + 1)
        }
        startTransfer(item, next)
        return true
    }

    private fun fail(task: DownloadTask, message: String) {
        val shown = message.ifBlank { runBlocking { getString(Res.string.download_failed) } }
        report(task) { current ->
            current.copy(
                status = DownloadStatus.Failed,
                errorMessage = shown,
                updatedAtEpochMs = DownloadsClock.nowEpochMs(),
            )
        }
    }

    /** What the transfer of [task] says about its download. One that was stopped or replaced has no say. */
    private fun report(task: DownloadTask, ends: Boolean = true, transform: (DownloadItem) -> DownloadItem) {
        synchronized(lock) {
            if (!(if (ends) tasks.finish(task) else tasks.isCurrent(task))) return
            publish(
                _uiState.value.items.map { item ->
                    if (item.id == task.downloadId && item.status == DownloadStatus.Downloading) transform(item) else item
                },
            )
        }
        notifyLiveStatusPlatform()
    }

    private fun stopTransfer(downloadId: String) {
        synchronized(lock) { tasks.retire(downloadId) }?.cancel()
    }

    private fun mutateItem(downloadId: String, transform: (DownloadItem) -> DownloadItem) =
        change { items -> items.map { if (it.id == downloadId) transform(it) else it } }

    private fun List<DownloadItem>.replacing(item: DownloadItem): List<DownloadItem> =
        map { if (it.id == item.id) item else it }

    private fun change(transform: (List<DownloadItem>) -> List<DownloadItem>) {
        if (synchronized(lock) { publish(transform(_uiState.value.items)) }) notifyLiveStatusPlatform()
    }

    /** Shows and saves [items]; the caller holds the lock. False during the wipe of a sign-out. */
    private fun publish(items: List<DownloadItem>): Boolean {
        if (isWiping) return false
        val previous = _uiState.value.items
        if (items == previous) return true
        val previousStatuses = previous.associate { it.id to it.status }
        if (items.any { it.status == DownloadStatus.Completed && previousStatuses[it.id].let { status -> status != null && status != DownloadStatus.Completed } }) {
            _hasUnseenCompleted.value = true
        }
        _uiState.value = DownloadsUiState(
            items = items,
        )
        persist()
        return true
    }

    /** Reads the list under its own lock, so that the last call always tells the last list. */
    private fun notifyLiveStatusPlatform() = synchronized(liveStatusLock) {
        runCatching {
            DownloadsLiveStatusPlatform.onItemsChanged(_uiState.value.items)
        }
        Unit
    }

    private fun persist() {
        DownloadsStorage.savePayload(
            DownloadsCodec.encodeItems(_uiState.value.items),
        )
    }

    private fun nextDownloadId(nowEpochMs: Long): String {
        nextDownloadOrdinal += 1L
        return buildString {
            append(nowEpochMs.toString(36))
            append('_')
            append(nextDownloadOrdinal.toString(36))
        }
    }

    private fun normalizeCompletedLocalFileUri(item: DownloadItem): DownloadItem {
        if (item.status != DownloadStatus.Completed) return item
        val resolvedUri = DownloadsPlatformDownloader.resolveLocalFileUri(
            localFileUri = item.localFileUri,
            destinationFileName = item.fileName,
        ) ?: return item
        return if (resolvedUri != item.localFileUri) {
            item.copy(localFileUri = resolvedUri)
        } else {
            item
        }
    }

    private fun DownloadItem.hasPlayableLocalFile(): Boolean =
        status == DownloadStatus.Completed &&
            DownloadsPlatformDownloader.resolveLocalFileUri(
                localFileUri = localFileUri,
                destinationFileName = fileName,
            ) != null
}

@Serializable
private data class StoredDownloadsPayload(
    val items: List<DownloadItem> = emptyList(),
)

private object DownloadsCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun decodeItems(payload: String): List<DownloadItem> =
        runCatching {
            json.decodeFromString<StoredDownloadsPayload>(payload).items
        }.getOrDefault(emptyList())

    fun encodeItems(items: Collection<DownloadItem>): String =
        json.encodeToString(
            StoredDownloadsPayload(
                items = items.toList(),
            ),
        )
}

private fun sanitizeRequestHeaders(headers: Map<String, String>?): Map<String, String> =
    headers
        .orEmpty()
        .mapNotNull { (key, value) ->
            val normalizedKey = key.trim()
            val normalizedValue = value.trim()
            if (
                normalizedKey.isBlank() ||
                normalizedValue.isBlank() ||
                normalizedKey.equals("Accept-Encoding", ignoreCase = true) ||
                normalizedKey.equals("Range", ignoreCase = true)
            ) {
                null
            } else {
                normalizedKey to normalizedValue
            }
        }
        .toMap()

private fun sanitizeResponseHeaders(headers: Map<String, String>?): Map<String, String> =
    headers
        .orEmpty()
        .mapNotNull { (key, value) ->
            val normalizedKey = key.trim()
            val normalizedValue = value.trim()
            if (normalizedKey.isBlank() || normalizedValue.isBlank()) {
                null
            } else {
                normalizedKey to normalizedValue
            }
        }
        .toMap()

private fun buildLogicalKey(
    parentMetaId: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
): String = if (seasonNumber != null && episodeNumber != null) {
    "${parentMetaId.trim()}|$seasonNumber|$episodeNumber"
} else {
    "${parentMetaId.trim()}|movie"
}

private fun buildFileName(
    title: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
    episodeTitle: String?,
    fallbackTitle: String,
    sourceUrl: String,
    sourceFileName: String?,
    downloadId: String,
): String {
    val baseTitle = if (seasonNumber != null && episodeNumber != null) {
        buildString {
            append(title)
            append(" S")
            append(seasonNumber.toString().padStart(2, '0'))
            append('E')
            append(episodeNumber.toString().padStart(2, '0'))
            if (!episodeTitle.isNullOrBlank()) {
                append(' ')
                append(episodeTitle)
            }
        }
    } else {
        title.ifBlank { fallbackTitle }
    }

    val extension = sourceUrl.fileExtensionFromUrl()
        ?: sourceFileName?.fileExtensionFromUrl()
        ?: "mp4"
    return buildString {
        append(baseTitle.sanitizeFileName().ifBlank { "download" }.take(92))
        append('_')
        append(downloadId)
        append('.')
        append(extension)
    }
}

private fun String.sanitizeFileName(): String =
    trim().replace(Regex("[^A-Za-z0-9._ -]"), "_")

private fun String.fileExtensionFromUrl(): String? {
    val withoutQuery = substringBefore('?').substringBefore('#')
    val suffix = withoutQuery.substringAfterLast('.', missingDelimiterValue = "")
        .lowercase()
        .trim()

    return suffix.takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) }
}

private fun String.isSupportedDownloadUrl(): Boolean {
    val normalized = trim().lowercase()
    if (normalized.startsWith("magnet:")) return false
    if (normalized.endsWith(".m3u8") || normalized.contains(".m3u8?")) return false
    if (normalized.endsWith(".mpd") || normalized.contains(".mpd?")) return false
    if (normalized.endsWith(".torrent") || normalized.contains(".torrent?")) return false
    return normalized.startsWith("http://") || normalized.startsWith("https://")
}
