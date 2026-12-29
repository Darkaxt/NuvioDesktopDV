package com.nuvio.app.features.trakt

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.nuvio.app.features.addons.RawHttpResponse
import com.nuvio.app.isDesktop
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** Trakt's answers that arrive after the profile was switched. */
class TraktLoginSwitchTest {
    private val auth = TraktAuthRepository
    private val defaultActive = auth.activeProfileId
    private val defaultLoad = auth.loadPayload
    private val defaultSave = auth.savePayload
    private val defaultGet = auth.getText
    private val defaultPost = auth.postJson
    private val defaultPostRaw = auth.postRaw
    private val defaultPollWait = auth.devicePollWait
    private val defaultCredentials = auth.credentialsConfigured
    private val defaultText = auth.localizedString

    private val payloads = mutableMapOf<Int, String>()
    private lateinit var syncStore: MemoryTraktSyncStore

    @BeforeTest
    fun setUp() {
        syncStore = resetTraktSyncRepository()
        auth.loadPayload = { payloads[it] }
        auth.savePayload = { profileId, payload -> payloads[profileId] = payload }
        auth.credentialsConfigured = { true }
        auth.devicePollWait = {}
        auth.localizedString = { "text" }
        // A sign-in makes the library refresh itself in the background; without headers it asks nothing.
        TraktLibraryRepository.headers = { null }
        payloads[1] = login("alice")
        payloads[2] = login("bob")
        switchTo(1)
    }

    @AfterTest
    fun tearDown() {
        auth.loadPayload = { null }
        auth.savePayload = { _, _ -> }
        auth.clearLocalState()
        stopTraktLibrary()
        auth.activeProfileId = defaultActive
        auth.loadPayload = defaultLoad
        auth.savePayload = defaultSave
        auth.getText = defaultGet
        auth.postJson = defaultPost
        auth.postRaw = defaultPostRaw
        auth.devicePollWait = defaultPollWait
        auth.credentialsConfigured = defaultCredentials
        auth.localizedString = defaultText
    }

    @Test
    fun `settings that arrive after a switch name only the profile that asked`() = runBlocking {
        auth.getText = { _, headers ->
            assertEquals("Bearer alice-token", headers["Authorization"])
            switchTo(2)
            """{"user":{"username":"Alice","ids":{"slug":"alice-new"}}}"""
        }

        auth.refreshUserSettings(1)

        assertEquals("bob", auth.uiState.value.username)
        assertEquals("bob", stored(2).userSlug)
        assertEquals("alice-new", stored(1).userSlug)
        assertEquals("alice-token", stored(1).accessToken)
    }

    @Test
    fun `a disconnect that ends after a switch leaves the other profile signed in`() = runBlocking {
        syncStore.seed(syncedSnapshot(shows = listOf(truthBeTold)), profileId = 2)
        auth.postJson = { url, _ ->
            assertTrue(url.endsWith("/oauth/revoke"))
            assertFalse(stored(1).isAuthenticated)
            syncStore.profile = 2
            switchTo(2)
            "{}"
        }

        auth.disconnect(1)

        assertTrue(auth.isAuthenticated.value)
        assertFalse(auth.uiState.value.isLoading)
        assertNull(auth.uiState.value.statusMessage)
        assertTrue(stored(2).isAuthenticated)
        assertTrue(syncStore.payloads.containsKey(2))
    }

    @Test
    fun `a sign-in that ends after a switch belongs to the profile that started it`() = runBlocking {
        payloads[1] = traktTestJson.encodeToString(TraktAuthState(pendingAuthorizationState = "attempt"))
        switchTo(1)
        auth.postJson = { _, _ ->
            switchTo(2)
            """{"access_token":"carol-token","refresh_token":"r","token_type":"bearer","expires_in":86400,"created_at":4000000000}"""
        }
        auth.getText = { _, headers ->
            assertEquals("Bearer carol-token", headers["Authorization"])
            """{"user":{"username":"carol","ids":{"slug":"carol"}}}"""
        }

        auth.exchangeAuthorizationCode("code", 1, "attempt")

        assertEquals("bob", auth.uiState.value.username)
        assertEquals("bob-token", stored(2).accessToken)
        assertEquals("carol-token", stored(1).accessToken)
        assertEquals("carol", stored(1).userSlug)
    }

    @Test
    fun `a callback counts only for the sign-in the active profile waits for`() {
        fun callback(state: String) = auth.answerToPending("${TraktConfig.REDIRECT_URI}?code=c$state", auth.activeProfileId())
        fun waitFor(profileId: Int, attempt: String) {
            payloads[profileId] = traktTestJson.encodeToString(TraktAuthState(pendingAuthorizationState = attempt))
            switchTo(profileId)
        }
        waitFor(1, "attempt")
        assertEquals("c", callback("&state=attempt")?.get("code"))
        // The same link delivered again, as when Android rebuilds the screen.
        assertNull(callback("&state=attempt"))
        assertNull(callback(""))
        assertNull(callback("&state="))

        switchTo(2)
        assertNull(callback("&state=attempt"))
        assertNull(callback(""))
        assertEquals("bob-token", stored(2).accessToken)

        waitFor(1, "newer")
        assertNull(callback("&state=attempt"))
        assertEquals("newer", stored(1).pendingAuthorizationState)

        auth.onCancelAuthorization(1)
        assertNull(callback("&state=newer"))
    }

    @Test
    fun `a job gets no headers once another sign-in took the place of its own`() = runBlocking {
        val alice = assertNotNull(auth.currentLogin())
        assertEquals("Bearer alice-token", withContext(alice) { auth.authorizedHeaders() }?.get("Authorization"))

        switchTo(2)

        assertNull(withContext(alice) { auth.authorizedHeaders() })
        assertEquals("Bearer bob-token", auth.authorizedHeaders()?.get("Authorization"))
    }

    @Test
    fun `a device sign-in approved during a switch belongs to the profile that started it`() = runBlocking {
        if (!isDesktop) return@runBlocking
        auth.postRaw = { url, _ ->
            assertTrue(url.endsWith("/oauth/device/token"))
            switchTo(2)
            answer(200, CAROL_TOKEN)
        }
        auth.getText = { _, headers ->
            assertEquals("Bearer carol-token", headers["Authorization"])
            """{"user":{"username":"carol","ids":{"slug":"carol"}}}"""
        }

        waitForDevice(1, "code")

        assertEquals("bob", auth.uiState.value.username)
        assertEquals("bob-token", stored(2).accessToken)
        assertEquals("carol-token", stored(1).accessToken)
        assertEquals("carol", stored(1).userSlug)
        assertNull(stored(1).pendingDeviceCode)
    }

    @Test
    fun `a device sign-in goes on when its profile returns`() = runBlocking {
        if (!isDesktop) return@runBlocking
        auth.postRaw = { _, _ ->
            switchTo(2)
            answer(410)
        }
        waitForDevice(1, "code")
        assertEquals("code", stored(1).pendingDeviceCode)
        assertNull(auth.uiState.value.errorMessage)

        auth.postRaw = { _, _ -> answer(200, CAROL_TOKEN) }
        auth.getText = { _, _ -> "{}" }
        switchTo(1)
        assertNotNull(auth.deviceJob).join()
        assertEquals("carol-token", stored(1).accessToken)
    }

    @Test
    fun `a device sign-in approved after it was cancelled signs nobody in`() = runBlocking {
        if (!isDesktop) return@runBlocking
        auth.postRaw = { _, _ ->
            auth.onCancelAuthorization(1)
            answer(200, CAROL_TOKEN)
        }

        waitForDevice(1, "code")

        assertFalse(stored(1).isAuthenticated)
        assertFalse(auth.isAuthenticated.value)
    }

    @Test
    fun `a device code that arrives after a switch is not given to the other profile`() = runBlocking {
        if (!isDesktop) return@runBlocking
        payloads[1] = traktTestJson.encodeToString(TraktAuthState())
        switchTo(1)
        auth.postRaw = { url, _ ->
            assertTrue(url.endsWith("/oauth/device/code"))
            switchTo(2)
            answer(200, """{"device_code":"d","user_code":"u","expires_in":600,"interval":5}""")
        }

        auth.onConnectRequested(1)
        assertNotNull(auth.deviceJob).join()

        assertNull(stored(2).pendingDeviceCode)
        assertNull(stored(1).pendingDeviceCode)
        assertEquals("bob-token", stored(2).accessToken)
    }

    @Test
    fun `an approval that is on its way when its profile returns is kept`() = runBlocking {
        if (!isDesktop) return@runBlocking
        val asked = CompletableDeferred<Unit>()
        val approved = CompletableDeferred<Unit>()
        auth.postRaw = { _, _ ->
            // Trakt has given the sign-in away: whoever asks again is refused.
            if (asked.complete(Unit)) {
                approved.await()
                answer(200, CAROL_TOKEN)
            } else {
                answer(410)
            }
        }
        auth.getText = { _, _ -> "{}" }
        askForDevice(1, "code")
        val first = assertNotNull(auth.deviceJob)
        asked.await()

        switchTo(2)
        switchTo(1)
        val second = assertNotNull(auth.deviceJob)
        approved.complete(Unit)
        first.join()
        second.join()

        assertEquals("carol-token", stored(1).accessToken)
        assertTrue(auth.isAuthenticated.value)
        assertFalse(auth.uiState.value.isLoading)
        assertNull(auth.uiState.value.errorMessage)
    }

    @Test
    fun `an accepted device sign-in is busy and cannot be cancelled while its account is asked for`() = runBlocking {
        if (!isDesktop) return@runBlocking
        val asked = CompletableDeferred<Unit>()
        val answered = CompletableDeferred<Unit>()
        auth.postRaw = { _, _ -> answer(200, CAROL_TOKEN) }
        auth.getText = { _, _ ->
            asked.complete(Unit)
            answered.await()
            "{}"
        }
        askForDevice(1, "code")
        asked.await()
        assertTrue(auth.uiState.value.isLoading)

        auth.onCancelAuthorization(1)
        assertTrue(auth.uiState.value.isLoading)
        switchTo(2)
        assertFalse(auth.uiState.value.isLoading)
        switchTo(1)
        assertTrue(auth.uiState.value.isLoading)
        answered.complete(Unit)
        assertNotNull(auth.deviceJob).join()

        assertEquals("carol-token", stored(1).accessToken)
        assertFalse(auth.uiState.value.isLoading)
    }

    @Test
    fun `an old attempt's approval leaves a newer attempt busy`() = runBlocking {
        if (!isDesktop) return@runBlocking
        val asked = CompletableDeferred<Unit>()
        val approved = CompletableDeferred<Unit>()
        val codeAnswered = CompletableDeferred<Unit>()
        auth.postRaw = { url, _ ->
            if (url.endsWith("/oauth/device/code")) {
                codeAnswered.await()
                answer(500)
            } else {
                asked.complete(Unit)
                approved.await()
                answer(200, CAROL_TOKEN)
            }
        }
        askForDevice(1, "code")
        val old = assertNotNull(auth.deviceJob)
        asked.await()
        auth.onCancelAuthorization(1)
        auth.onConnectRequested(1)
        assertTrue(auth.uiState.value.isLoading)

        approved.complete(Unit)
        old.join()

        assertTrue(auth.uiState.value.isLoading)
        assertFalse(stored(1).isAuthenticated)
        codeAnswered.complete(Unit)
        assertNotNull(auth.deviceJob).join()
        assertFalse(auth.uiState.value.isLoading)
    }

    @Test
    fun `the answer to a sign-out does not cover what was shown after it`() = runBlocking {
        auth.postJson = { _, _ ->
            assertFalse(auth.uiState.value.isLoading)
            auth.onAuthLaunchFailed("newer")
            "{}"
        }

        auth.disconnect(1)

        assertFalse(stored(1).isAuthenticated)
        assertEquals("newer", auth.uiState.value.errorMessage)
    }

    @Test
    fun `a sign-in and a sign-out end without their texts`() = runBlocking {
        payloads[1] = traktTestJson.encodeToString(TraktAuthState(pendingAuthorizationState = "attempt"))
        switchTo(1)
        auth.localizedString = { error("no text") }
        auth.postJson = { _, _ ->
            """{"access_token":"carol-token","refresh_token":"r","token_type":"bearer","expires_in":86400,"created_at":4000000000}"""
        }
        auth.getText = { _, _ -> """{"user":{"username":"carol","ids":{"slug":"carol"}}}""" }

        auth.exchangeAuthorizationCode("code", 1, "attempt")

        assertEquals("carol", auth.uiState.value.username)
        assertFalse(auth.uiState.value.isLoading)
        switchTo(1)
        assertFalse(auth.uiState.value.isLoading)

        val revoked = mutableListOf<String>()
        auth.postJson = { url, _ -> revoked += url; "{}" }
        auth.disconnect(1)

        assertFalse(auth.isAuthenticated.value)
        assertFalse(auth.uiState.value.isLoading)
        assertTrue(revoked.single().endsWith("/oauth/revoke"))
    }

    @Test
    fun `a late read for the profile that was left does not bring it back`() = runBlocking {
        switchTo(2)

        assertNull(auth.authorizedHeaders(1))
        assertNull(auth.refreshUserSettings(1))

        assertEquals("bob", auth.uiState.value.username)
        assertEquals("Bearer bob-token", auth.authorizedHeaders()?.get("Authorization"))
    }

    @Test
    fun `a library refresh left over from one test gets no headers from the next one`() = runBlocking {
        tearDown()
        auth.loadPayload = { payloads[it] }
        auth.savePayload = { profileId, payload -> payloads[profileId] = payload }
        auth.credentialsConfigured = { true }
        switchTo(1)

        assertTrue(auth.isAuthenticated.value)
        // Not assertNull: its message would print the headers, with the app's Trakt key.
        assertTrue(TraktLibraryRepository.headers() == null)
    }

    /** Loads [profileId] with an unanswered device code and waits until its sign-in is over. */
    private suspend fun waitForDevice(profileId: Int, code: String) {
        askForDevice(profileId, code)
        assertNotNull(auth.deviceJob).join()
    }

    private fun askForDevice(profileId: Int, code: String) {
        payloads[profileId] = traktTestJson.encodeToString(
            TraktAuthState(
                pendingDeviceCode = code,
                pendingDeviceUserCode = "user",
                pendingDeviceVerificationUrl = "https://trakt.tv/activate",
                pendingDeviceExpiresAtMillis = Long.MAX_VALUE,
            ),
        )
        switchTo(profileId)
    }

    private fun answer(status: Int, body: String = "") = RawHttpResponse(status, "", "", body, emptyMap())

    private fun switchTo(profileId: Int) {
        auth.activeProfileId = { profileId }
        auth.onProfileChanged(profileId)
    }

    private fun stored(profileId: Int) = traktTestJson.decodeFromString<TraktAuthState>(payloads.getValue(profileId))

    /** As stored by a version that did not tell sign-ins apart: no login id. */
    private fun login(name: String) = traktTestJson.encodeToString(
        TraktAuthState(
            accessToken = "$name-token",
            refreshToken = "$name-refresh",
            createdAt = 4_000_000_000L,
            expiresIn = 86_400,
            username = name,
            userSlug = name,
        ),
    )

    private companion object {
        const val CAROL_TOKEN =
            """{"access_token":"carol-token","refresh_token":"r","token_type":"bearer","expires_in":86400,"created_at":4000000000}"""
    }
}
