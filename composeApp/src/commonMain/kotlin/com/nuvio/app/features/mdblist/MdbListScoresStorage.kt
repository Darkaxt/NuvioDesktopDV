package com.nuvio.app.features.mdblist

/** Small documents by name, shared by all profiles. Called from background threads only. */
internal interface MdbListScoresStorage {
    fun read(name: String): String?
    fun write(name: String, value: String)

    /** Only for the owner of [name], under the lock of its writes, so that none of them comes after it. */
    fun clear(name: String)

    companion object {
        const val TITLES = "nuvio_mdblist_scores"
        const val QUOTA = "nuvio_mdblist_quota"
        const val SERVER_TITLES = "nuvio_server_title_numbers"
    }
}

internal expect object PlatformMdbListScoresStorage : MdbListScoresStorage {
    override fun read(name: String): String?
    override fun write(name: String, value: String)
    override fun clear(name: String)
}
