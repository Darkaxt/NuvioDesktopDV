package com.nuvio.app.features.mdblist

/**
 * Address and key of the scores server for each profile. A place of its own, because MDBList's settings and
 * keys are synchronised between devices and this pair must not be.
 */
internal expect object MdbListServerStorage {
    fun loadAddress(): String?
    fun loadKey(): String?
    fun save(address: String, key: String)
    fun removeProfile(profileId: Int)
}
