package com.nuvio.app.core.network

import platform.Foundation.NSUserDefaults

internal actual object ByparrAddressStorage {
    actual fun load(): String? = NSUserDefaults.standardUserDefaults.stringForKey("nuviodv_byparr_address")
    actual fun save(address: String?) {
        val defaults = NSUserDefaults.standardUserDefaults
        if (address == null) defaults.removeObjectForKey("nuviodv_byparr_address")
        else defaults.setObject(address, forKey = "nuviodv_byparr_address")
    }
}
