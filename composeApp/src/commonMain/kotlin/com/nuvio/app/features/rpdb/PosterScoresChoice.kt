package com.nuvio.app.features.rpdb

import com.nuvio.app.core.sync.decodeSyncString
import com.nuvio.app.core.sync.encodeSyncString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Where the scores on posters come from (docs/POSTER_SCORES_SPEC.md, L3). */
enum class PosterScoresChoice(internal val key: String) {
    /** Drawn by the app with MDBList's scores. */
    OWN_LABELS("own_labels"),

    /** Posters with printed scores: RPDB, or the user's own address of such a service. */
    RATING_SERVICE("rating_service"),
    OFF("off"),
    ;

    internal companion object {
        const val STORAGE_KEY = "poster_scores"

        fun fromKey(key: String?): PosterScoresChoice? = entries.firstOrNull { it.key == key?.trim() }

        /** Null when an older app wrote [payload], or a newer one a choice this app does not know. */
        fun fromSyncPayload(payload: JsonObject): PosterScoresChoice? =
            fromKey(payload.decodeSyncString(STORAGE_KEY))

        fun toSyncValue(key: String): JsonElement = encodeSyncString(key)
    }
}

/** What decides about posters; read from the storage itself, as the loaded settings show "off" for a switch never used. */
internal data class PosterScoresInputs(
    val stored: PosterScoresChoice?,
    /** Null when the switch was never used. */
    val rpdbSwitch: Boolean?,
    /** An own address of a rating service is set for at least one screen. */
    val hasRatingAddress: Boolean,
    val mdbListActive: Boolean,
    /**
     * MDBList is switched on without a key, an account or a server. After settings were restored its key can
     * still be on the way, as keys come after the settings.
     */
    val mdbListAwaitsKey: Boolean = false,
)

internal data class PosterScoresDecision(
    val choice: PosterScoresChoice,
    /** False while it still follows MDBList being connected, or its key; only a settled choice is stored. */
    val isSettled: Boolean,
)

/** The table of L3a; a stored choice always stays. */
internal fun PosterScoresInputs.decide(): PosterScoresDecision = when {
    stored != null -> PosterScoresDecision(stored, isSettled = true)
    hasRatingAddress -> PosterScoresDecision(PosterScoresChoice.RATING_SERVICE, isSettled = true)
    rpdbSwitch == true -> PosterScoresDecision(
        if (mdbListActive) PosterScoresChoice.OWN_LABELS else PosterScoresChoice.RATING_SERVICE,
        isSettled = !mdbListAwaitsKey,
    )
    rpdbSwitch == false -> PosterScoresDecision(PosterScoresChoice.OFF, isSettled = true)
    else -> PosterScoresDecision(
        if (mdbListActive) PosterScoresChoice.OWN_LABELS else PosterScoresChoice.OFF,
        isSettled = false,
    )
}

/** Someone who only used an own address on some screens gets no RPDB posters on the others after the update. */
internal fun PosterScoresInputs.usesRpdb(choice: PosterScoresChoice): Boolean =
    choice == PosterScoresChoice.RATING_SERVICE && (rpdbSwitch == true || !hasRatingAddress)
