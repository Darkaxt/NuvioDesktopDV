package com.nuvio.app.features.mdblist

import io.ktor.http.encodeURLParameter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal sealed interface MdbListRatingsCredential {
    data class ApiKey(val value: String) : MdbListRatingsCredential {
        override fun toString(): String = "ApiKey()"
    }

    data class Account(val scope: MdbListAuthScope) : MdbListRatingsCredential
}

internal class MdbListRatingsClient(
    private val accountApi: MdbListApiClient,
    private val authStore: MdbListAuthStore,
    /** Sends a question with a key of its own. */
    private val post: suspend (String, String) -> MdbListHttpResponse,
) {
    fun checkCredential(credential: MdbListRatingsCredential) {
        if (credential is MdbListRatingsCredential.Account) authStore.checkScope(credential.scope)
    }

    suspend fun postMediaBatch(
        mediaType: String,
        ids: List<String>,
        credential: MdbListRatingsCredential,
        idProvider: String = "imdb",
    ): MdbListHttpResponse {
        val body = buildJsonObject {
            put("ids", JsonArray(ids.map(::JsonPrimitive)))
            put("append_to_response", buildJsonArray { add("keyword") })
        }.toString()
        return when (credential) {
            is MdbListRatingsCredential.ApiKey -> post(
                "https://api.mdblist.com/$idProvider/$mediaType/?apikey=${credential.value.encodeURLParameter()}",
                body,
            )
            is MdbListRatingsCredential.Account -> accountApi.post(
                "/$idProvider/$mediaType/",
                body = body,
                scope = credential.scope,
            )
        }
    }
}
