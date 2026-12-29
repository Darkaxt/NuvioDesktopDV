package com.nuvio.app.features.mdblist

import android.content.Context
import android.content.SharedPreferences

internal actual object PlatformMdbListScoresStorage : MdbListScoresStorage {
    private const val payloadKey = "payload"
    private var appContext: Context? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    // A file each: the quota changes with every answer, the scores are large.
    private fun preferences(name: String): SharedPreferences? =
        appContext?.getSharedPreferences(name, Context.MODE_PRIVATE)

    actual override fun read(name: String): String? = preferences(name)?.getString(payloadKey, null)

    actual override fun write(name: String, value: String) {
        preferences(name)?.edit()?.putString(payloadKey, value)?.apply()
    }

    actual override fun clear() = MdbListScoresStorage.names.forEach { name ->
        preferences(name)?.edit()?.clear()?.apply()
    }
}
