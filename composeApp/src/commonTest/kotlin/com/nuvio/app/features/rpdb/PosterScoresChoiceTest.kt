package com.nuvio.app.features.rpdb

import com.nuvio.app.core.poster.playbackPoster
import com.nuvio.app.core.poster.usedPosterPattern
import com.nuvio.app.core.poster.withCustomPosterUrl
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.toLibraryItem
import com.nuvio.app.features.rpdb.PosterScoresChoice.OFF
import com.nuvio.app.features.rpdb.PosterScoresChoice.OWN_LABELS
import com.nuvio.app.features.rpdb.PosterScoresChoice.RATING_SERVICE
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PosterScoresChoiceTest {
    private val ratingAddress = "https://API.RatingPosterDB.com/key/imdb/poster-default/{imdb_id}.jpg"
    private val otherAddress = "https://posters.example/{imdb_id}.jpg"

    private fun decide(address: Boolean, switch: Boolean?, mdbList: Boolean, stored: PosterScoresChoice? = null) =
        PosterScoresInputs(stored, switch, address, mdbList).decide()

    @Test
    fun everyRowOfTheTableAppliesOnce() {
        for (switch in listOf(true, false, null)) for (mdbList in listOf(true, false)) {
            assertEquals(PosterScoresDecision(RATING_SERVICE, isSettled = true), decide(true, switch, mdbList))
        }
        assertEquals(PosterScoresDecision(OWN_LABELS, isSettled = true), decide(false, true, mdbList = true))
        assertEquals(PosterScoresDecision(RATING_SERVICE, isSettled = true), decide(false, true, mdbList = false))
        assertEquals(OFF, decide(false, false, mdbList = true).choice)
        assertEquals(OFF, decide(false, false, mdbList = false).choice)
        assertEquals(PosterScoresDecision(OWN_LABELS, isSettled = false), decide(false, null, mdbList = true))
        assertEquals(PosterScoresDecision(OFF, isSettled = false), decide(false, null, mdbList = false))
    }

    @Test
    fun rpdbOnWaitsForAKeyOfMdbListThatIsStillOnItsWay() {
        val restored = PosterScoresInputs(null, true, hasRatingAddress = false, mdbListActive = false, mdbListAwaitsKey = true)
        assertEquals(PosterScoresDecision(RATING_SERVICE, isSettled = false), restored.decide())
        assertEquals(
            PosterScoresDecision(OWN_LABELS, isSettled = true),
            restored.copy(mdbListActive = true, mdbListAwaitsKey = false).decide(),
        )
        assertEquals(PosterScoresDecision(RATING_SERVICE, isSettled = true), restored.copy(mdbListAwaitsKey = false).decide())
        // The other rows do not wait.
        assertEquals(PosterScoresDecision(RATING_SERVICE, isSettled = true), restored.copy(hasRatingAddress = true).decide())
        assertEquals(OFF, restored.copy(rpdbSwitch = false).decide().choice)
    }

    @Test
    fun aStoredChoiceStaysWhateverElseChanges() {
        for (stored in PosterScoresChoice.entries) for (address in listOf(true, false)) {
            for (switch in listOf(true, false, null)) for (mdbList in listOf(true, false)) {
                assertEquals(PosterScoresDecision(stored, true), decide(address, switch, mdbList, stored))
            }
        }
    }

    @Test
    fun rpdbIsAskedOnlyForTheRatingServiceAndNotWhereOnlyAnOwnAddressWasUsed() {
        fun uses(choice: PosterScoresChoice, switch: Boolean?, address: Boolean) =
            PosterScoresInputs(choice, switch, address, mdbListActive = true).usesRpdb(choice)
        assertFalse(uses(OWN_LABELS, true, false))
        assertFalse(uses(OFF, true, false))
        assertTrue(uses(RATING_SERVICE, true, true))
        // Restored from another device without the switch or the key: RPDB's public key.
        assertTrue(uses(RATING_SERVICE, null, false))
        assertFalse(uses(RATING_SERVICE, null, true))
    }

    @Test
    fun aRatingServicesAddressIsOnlyUsedWithItsChoiceAndOtherAddressesAlways() {
        for (choice in PosterScoresChoice.entries) {
            assertEquals(otherAddress, usedPosterPattern(otherAddress, choice))
            assertEquals(if (choice == RATING_SERVICE) ratingAddress else "", usedPosterPattern(ratingAddress, choice))
        }
    }

    @Test
    fun aListLoadedBeforeTheChangeShowsNoPosterOfTheFormerChoice() {
        val address = ratingAddress.lowercase()
        val item = MetaPreview(id = "tt1", type = "movie", name = "Film", poster = "plain.jpg").withCustomPosterUrl(address)
        assertEquals(address.replace("{imdb_id}", "tt1"), item.poster)
        for (choice in listOf(OWN_LABELS, OFF)) {
            assertEquals("plain.jpg", item.resolveRpdbPosterSelection(RpdbSettings(choice = choice)).primaryUrl)
            assertEquals("plain.jpg", item.withChosenPosters(choice).poster)
        }
        // On its screens the own address goes before RPDB, with the normal poster after an error.
        val service = item.resolveRpdbPosterSelection(RpdbSettings(enabled = true))
        assertEquals(RpdbPosterSelection(item.poster, "plain.jpg"), service)
        val other = MetaPreview(id = "tt1", type = "movie", name = "Film", poster = "plain.jpg").withCustomPosterUrl(otherAddress)
        assertEquals("https://posters.example/tt1.jpg", other.withChosenPosters(OWN_LABELS).poster)
    }

    @Test
    fun nothingKeepsAnAddressOfARatingServiceBeyondTheScreenItWasMadeFor() {
        val address = ratingAddress.lowercase()
        val item = MetaPreview(id = "tt1", type = "movie", name = "Film", poster = "plain.jpg").withCustomPosterUrl(address)
        assertEquals("plain.jpg", item.toLibraryItem(savedAtEpochMs = 1).poster)
        val watching = ContinueWatchingItem(
            parentMetaId = "tt1", parentMetaType = "movie", videoId = "tt1", title = "Film", subtitle = "",
            imageUrl = "plain.jpg", poster = "plain.jpg", resumePositionMs = 1, durationMs = 2, progressFraction = 0.5f,
        )
        assertEquals("plain.jpg", watching.withCustomPosterUrl(address).playbackPoster())
        assertEquals("plain.jpg", watching.playbackPoster())
        assertNull(watching.copy(poster = null).playbackPoster())
    }
}
