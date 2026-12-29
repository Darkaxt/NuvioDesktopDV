package com.nuvio.app.core.storage

internal actual object PlatformLocalAccountDataCleaner {
    actual val keepsDownloads: Boolean = false

    actual fun wipe() {
        DesktopStorage.wipe()
    }
}
