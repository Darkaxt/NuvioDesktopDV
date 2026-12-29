package com.nuvio.app.features.mdblist

import platform.Foundation.NSUserDefaults

internal actual object PlatformMdbListScoresStorage : MdbListScoresStorage {
    private const val payloadKey = "payload"

    actual override fun read(name: String): String? = NSUserDefaults(suiteName = name).stringForKey(payloadKey)

    actual override fun write(name: String, value: String) {
        NSUserDefaults(suiteName = name).setObject(value, forKey = payloadKey)
    }

    actual override fun clear() = MdbListScoresStorage.names.forEach { name ->
        NSUserDefaults(suiteName = name).removePersistentDomainForName(name)
    }
}
