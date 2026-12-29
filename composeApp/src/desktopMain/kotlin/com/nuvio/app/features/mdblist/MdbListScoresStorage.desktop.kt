package com.nuvio.app.features.mdblist

import com.nuvio.app.core.storage.DesktopStorage

internal actual object PlatformMdbListScoresStorage : MdbListScoresStorage {
    private const val payloadKey = "payload"

    // A file each: the quota changes with every answer, the scores are large.
    actual override fun read(name: String): String? = DesktopStorage.store(name).getString(payloadKey)

    actual override fun write(name: String, value: String) = DesktopStorage.store(name).putString(payloadKey, value)

    actual override fun clear() = MdbListScoresStorage.names.forEach { DesktopStorage.store(it).clear() }
}
