package com.nuvio.app.features.downloads

/**
 * One transfer that was started. What it reports counts only as long as it is the current one of its download.
 * [account] is the ticket of who asked for it, which a retry keeps.
 */
internal class DownloadTask(val downloadId: String, val account: Long, val attempt: Int) {
    var handle: DownloadsTaskHandle? = null
    var retired = false
}

/** The transfers that run now. Every call is made with the lock of [DownloadsRepository] held. */
internal class DownloadTasks {
    private val current = mutableMapOf<String, DownloadTask>()

    operator fun contains(downloadId: String): Boolean = downloadId in current

    fun isCurrent(task: DownloadTask): Boolean = current[task.downloadId] === task

    /** Takes the place of a task that has ended. One that still runs has to be [retire]d first. */
    fun begin(downloadId: String, account: Long, attempt: Int = 1): DownloadTask =
        DownloadTask(downloadId, account, attempt).also { current[downloadId] = it }

    /** False if the task was retired before, so that it has nothing more to say. */
    fun finish(task: DownloadTask): Boolean = isCurrent(task).also { if (it) current.remove(task.downloadId) }

    /** Gives what the caller has to cancel after it let go of the lock: a cancelled transfer reports at once. */
    fun retire(downloadId: String): DownloadsTaskHandle? {
        val task = current.remove(downloadId) ?: return null
        task.retired = true
        return task.handle
    }

    fun retireAll(): List<DownloadsTaskHandle> = current.keys.toList().mapNotNull(::retire)
}
