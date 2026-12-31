package com.nuvio.app.core.network

import android.content.Context
import android.content.SharedPreferences

internal actual object ByparrAddressStorage {
    private var prefs: SharedPreferences? = null
    fun initialize(context: Context) {
        prefs = context.getSharedPreferences("nuviodv_byparr", Context.MODE_PRIVATE)
    }
    actual fun load(): String? = prefs?.getString("address", null)
    actual fun save(address: String?) {
        prefs?.edit()?.putString("address", address)?.apply()
    }
}
