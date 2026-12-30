package com.nuvio.app.features.trakt

import co.touchlab.kermit.Logger
import com.nuvio.app.core.sync.AccountWrites
import com.nuvio.app.core.sync.checkAccountOfJob
import com.nuvio.app.features.addons.RawHttpResponse
import com.nuvio.app.features.addons.httpGetTextWithHeaders
import com.nuvio.app.features.addons.httpPostJsonWithHeaders
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.tracking.TrackingAuthProvider
import com.nuvio.app.features.tracking.TrackingCapability
import com.nuvio.app.features.tracking.TrackingProviderDescriptor
import com.nuvio.app.features.tracking.TrackingProviderId
import com.nuvio.app.features.tracking.TrackingProviderRegistry
import com.nuvio.app.isDesktop
import io.ktor.http.Parameters
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.StringResource
import kotlinx.coroutines.runBlocking

/**
 * One sign-in of one profile. As a coroutine context element it keeps every request of a job on this
 * sign-in: [TraktAuthRepository.authorizedHeaders] gives none once another one took its place.
 */
internal class TraktLogin(val profileId: Int, val id: String, val account: String?) : AbstractCoroutineContextElement(TraktLogin) {
    companion object Key : CoroutineContext.Key<TraktLogin>
}

object TraktAuthRepository : TrackingAuthProvider {
    private const val BASE_URL = "https://api.trakt.tv"
    private const val AUTHORIZE_URL = "https://trakt.tv/oauth/authorize"
    private const val DEVICE_ACTIVATE_URL = "https://trakt.tv/activate"
    private const val API_VERSION = "2"

    private val log = Logger.withTag("TraktAuth")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val refreshMutex = Mutex()
    /** Guards the active profile and its sign-in, so a late answer cannot land on another profile's. */
    private val stateLock = SynchronizedObject()
    /** Held while a device code is redeemed: Trakt approves it once, so nobody else asks or judges it meanwhile. */
    private val deviceRedeem = Mutex()
    internal var activeProfileId: () -> Int = { ProfileRepository.activeProfileId }
    internal var loadPayload: (Int) -> String? = { TraktAuthStorage.loadPayload(it) }
    internal var savePayload: (Int, String) -> Unit = { profileId, payload -> TraktAuthStorage.savePayload(profileId, payload) }
    internal var getText: suspend (String, Map<String, String>) -> String = { url, headers -> httpGetTextWithHeaders(url, headers) }
    internal var postJson: suspend (String, String) -> String = { url, body -> httpPostJsonWithHeaders(url, body, emptyMap()) }
    internal var postRaw: suspend (String, String) -> RawHttpResponse = { url, body ->
        httpRequestRaw(
            method = "POST",
            url = url,
            headers = mapOf("Accept" to "application/json", "Content-Type" to "application/json"),
            body = body,
        )
    }
    internal var devicePollWait: suspend (Long) -> Unit = { delay(it) }
    internal var credentialsConfigured: () -> Boolean = {
        TraktConfig.CLIENT_ID.isNotBlank() && TraktConfig.CLIENT_SECRET.isNotBlank()
    }
    internal var localizedString: (StringResource) -> String = { resource -> runBlocking { getString(resource) } }

    private val _uiState = MutableStateFlow(TraktAuthUiState())
    val uiState: StateFlow<TraktAuthUiState> = _uiState.asStateFlow()

    private val _isAuthenticated = MutableStateFlow(false)
    override val isAuthenticated: StateFlow<Boolean> = _isAuthenticated.asStateFlow()

    override val descriptor = TrackingProviderDescriptor(
        id = TrackingProviderId.TRAKT,
        displayName = "Trakt",
        capabilities = setOf(
            TrackingCapability.AUTHENTICATION,
            TrackingCapability.LIBRARY_READ,
            TrackingCapability.LIBRARY_WRITE,
            TrackingCapability.WATCHED_READ,
            TrackingCapability.WATCHED_WRITE,
            TrackingCapability.PROGRESS_READ,
            TrackingCapability.PROGRESS_WRITE,
            TrackingCapability.SCROBBLE,
            TrackingCapability.COMMENTS,
            TrackingCapability.RECOMMENDATIONS,
            TrackingCapability.RATINGS,
        ),
    )

    init {
        TrackingProviderRegistry.register(this)
    }

    private var hasLoaded = false
    private var currentProfileId: Int = 1
    private var authState = TraktAuthState()
    /** Accepted sign-ins whose account is still being asked for: their card stays busy, also after a reload. */
    private val unfinishedLogins = mutableSetOf<String>()
    /** Browser sign-ins an answer was taken for. A second delivery of the same link does nothing. */
    private val answeredAttempts = mutableSetOf<String>()
    /** The device sign-in of the active profile: asks for the code, then for its approval. Cancelled under [stateLock]. */
    internal var deviceJob: Job? = null
        private set

    override fun ensureLoaded() {
        ensureLoaded(activeProfileId())
    }

    override fun onProfileChanged() {
        onProfileChanged(activeProfileId())
    }

    /** Does nothing for a profile that is not the active one: an old request must not bring it back. */
    fun ensureLoaded(profileId: Int): Unit = synchronized(stateLock) {
        if (profileId != activeProfileId() || (hasLoaded && currentProfileId == profileId)) return@synchronized
        loadFromDisk(profileId)
    }

    fun onProfileChanged(profileId: Int) {
        loadFromDisk(profileId)
    }

    override fun clearLocalState() = synchronized(stateLock) {
        deviceJob?.cancel()
        hasLoaded = false
        currentProfileId = 1
        authState = TraktAuthState()
        publish(isLoading = false)
    }

    override fun removeStoredProfile(profileId: Int) {
        synchronized(stateLock) { TraktAuthStorage.removeProfile(profileId) }
    }

    fun snapshot(profileId: Int = ProfileRepository.activeProfileId): TraktAuthUiState {
        ensureLoaded(profileId)
        return _uiState.value
    }

    internal fun currentLogin(): TraktLogin? = synchronized(stateLock) {
        val state = authState.takeIf { it.isAuthenticated } ?: return@synchronized null
        val account = state.userSlug?.takeIf(String::isNotBlank) ?: state.username?.takeIf(String::isNotBlank)
        state.loginId?.let { TraktLogin(currentProfileId, it, account) }
    }

    fun hasRequiredCredentials(): Boolean = credentialsConfigured()

    fun onConnectRequested(profileId: Int = ProfileRepository.activeProfileId): String? {
        ensureLoaded(profileId)
        if (!hasRequiredCredentials()) {
            val message = localizedString(Res.string.trakt_missing_credentials)
            publishFor(profileId, errorMessage = message)
            return null
        }

        if (isDesktop) return startDeviceAuthorization(profileId)

        val oauthState = generateOauthState()
        val waiting = localizedString(Res.string.trakt_complete_sign_in_browser)
        return synchronized(stateLock) {
            if (currentProfileId != profileId) return@synchronized null
            updateState(profileId) {
                it.copy(
                    pendingAuthorizationState = oauthState,
                    pendingAuthorizationStartedAtMillis = TraktPlatformClock.nowEpochMs(),
                )
            }
            publish(isLoading = false, statusMessage = waiting, errorMessage = null)
            buildAuthorizationUrl(oauthState)
        }
    }

    fun pendingAuthorizationUrl(profileId: Int = ProfileRepository.activeProfileId): String? {
        ensureLoaded(profileId)
        val state = synchronized(stateLock) { authState.takeIf { currentProfileId == profileId } } ?: return null
        if (isDesktop) {
            return state.pendingDeviceVerificationUrl?.takeUnless { isDeviceAuthorizationExpired(state) }
        }
        return state.pendingAuthorizationState?.let(::buildAuthorizationUrl)
    }

    /** Ends the sign-in [profileId] waits for. One that was accepted first stays: it is disconnected instead. */
    fun onCancelAuthorization(profileId: Int = ProfileRepository.activeProfileId): Unit = synchronized(stateLock) {
        ensureLoaded(profileId)
        val updated = updateState(profileId, belongs = { !it.isAuthenticated }) { it.withoutPendingAuthorization() }
        if (updated == StateUpdate.NONE) return@synchronized
        cancelDeviceJob(profileId)
        publishFor(profileId, isLoading = false, statusMessage = null, errorMessage = null)
    }

    fun onCancelDeviceFlow(profileId: Int = ProfileRepository.activeProfileId) {
        onCancelAuthorization(profileId)
    }

    fun onAuthLaunchFailed(reason: String) {
        publish(errorMessage = reason)
    }

    fun onAuthCallbackReceived(callbackUrl: String) {
        val profileId = activeProfileId()
        ensureLoaded(profileId)
        if (isDesktop) return
        val answer = answerToPending(callbackUrl, profileId) ?: return
        scope.launch {
            completeAuthorization(answer, profileId)
        }
    }

    /**
     * The parameters of [callbackUrl] when it answers the sign-in [profileId] is waiting for. One that
     * was cancelled, replaced or started by another profile is ignored and leaves the state as it is.
     */
    internal fun answerToPending(callbackUrl: String, profileId: Int): Parameters? {
        if (!callbackUrl.startsWith("${TraktConfig.REDIRECT_URI}?", ignoreCase = true)) return null
        val parameters = runCatching { Url(callbackUrl).parameters }
            .onFailure { log.w { "Invalid Trakt callback URL: ${it.message}" } }
            .getOrNull() ?: return null
        val attempt = parameters["state"]?.trim()?.takeIf(String::isNotEmpty)
        val isPending = attempt != null && synchronized(stateLock) {
            currentProfileId == profileId && authState.pendingAuthorizationState == attempt &&
                answeredAttempts.add(attempt)
        }
        if (!isPending) log.w { "Ignored a Trakt callback that answers no pending sign-in" }
        return parameters.takeIf { isPending }
    }

    override fun handleAuthCallback(url: String): Boolean {
        if (!isTraktAuthCallback(url)) return false
        onAuthCallbackReceived(url)
        return true
    }

    private fun isTraktAuthCallback(url: String): Boolean =
        url == TraktConfig.REDIRECT_URI || url.startsWith("${TraktConfig.REDIRECT_URI}?")

    suspend fun authorizedHeaders(profileId: Int = activeProfileId()): Map<String, String>? {
        checkAccountOfJob()
        currentCoroutineContext()[TraktLogin]?.let { return authorizedHeaders(it.profileId, it.id) }
        ensureLoaded(profileId)
        val login = currentLogin()?.takeIf { it.profileId == profileId } ?: return null
        return authorizedHeaders(profileId, login.id)
    }

    /** Null once [loginId] is no longer the active sign-in of [profileId], also after a wait here. */
    private suspend fun authorizedHeaders(profileId: Int, loginId: String): Map<String, String>? {
        if (!refreshTokenIfNeeded(profileId, loginId)) return null
        return activeState(profileId, loginId)?.accessToken?.let(::headersFor)
    }

    private fun headersFor(accessToken: String): Map<String, String>? =
        accessToken.trim().takeIf(String::isNotEmpty)?.let { token ->
            mapOf(
                "trakt-api-version" to API_VERSION,
                "trakt-api-key" to TraktConfig.CLIENT_ID,
                "Authorization" to "Bearer $token",
            )
        }

    suspend fun refreshUserSettings(profileId: Int = activeProfileId()): String? {
        ensureLoaded(profileId)
        val login = currentLogin()?.takeIf { it.profileId == profileId } ?: return null
        val headers = authorizedHeaders(profileId, login.id) ?: return null
        return refreshUserSettings(profileId, login.id, headers)
    }

    private suspend fun refreshUserSettings(profileId: Int, loginId: String, headers: Map<String, String>): String? {
        val response = runCatching {
            getText("$BASE_URL/users/settings", headers)
        }.onFailure { error ->
            if (error is CancellationException) throw error
            log.w { "Failed to fetch Trakt user settings: ${error.message}" }
        }.getOrNull() ?: return null

        val parsed = runCatching {
            json.decodeFromString<TraktUserSettingsResponse>(response)
        }.getOrNull() ?: return null

        return synchronized(stateLock) {
            val updated = updateState(profileId, belongs = { it.loginId == loginId }) {
                it.copy(
                    username = parsed.user?.username,
                    userSlug = parsed.user?.ids?.slug,
                )
            }
            if (updated == StateUpdate.NONE) return@synchronized null
            publishFor(profileId)
            parsed.user?.username
        }
    }

    fun onDisconnectRequested(profileId: Int = currentProfileId) {
        ensureLoaded(profileId)
        scope.launch {
            disconnect(profileId)
        }
    }

    private suspend fun completeAuthorization(answer: Parameters, profileId: Int) {
        val pending = answer["state"].orEmpty().trim()
        publishFor(
            profileId,
            isLoading = true,
            errorMessage = null,
            belongs = { it.pendingAuthorizationState == pending },
        )

        val errorCode = answer["error"]
        if (!errorCode.isNullOrBlank()) {
            val errorDescription = answer["error_description"]
                ?: localizedString(Res.string.trakt_authorization_denied)
            failAuthorization(profileId, pending, errorDescription)
            return
        }

        val code = answer["code"].orEmpty().trim()
        if (code.isBlank()) {
            failAuthorization(profileId, pending, localizedString(Res.string.trakt_missing_auth_code))
            return
        }

        exchangeAuthorizationCode(code, profileId, pending)
    }

    private fun failAuthorization(profileId: Int, pending: String, message: String) = synchronized(stateLock) {
        val updated = updateState(profileId, belongs = { it.pendingAuthorizationState == pending }) {
            it.withoutPendingAuthorization()
        }
        if (updated != StateUpdate.NONE) publishFor(profileId, isLoading = false, statusMessage = null, errorMessage = message)
    }

    internal suspend fun exchangeAuthorizationCode(code: String, profileId: Int, pending: String) {
        val body = json.encodeToString(
            TraktAuthorizationCodeRequest(
                code = code,
                clientId = TraktConfig.CLIENT_ID,
                clientSecret = TraktConfig.CLIENT_SECRET,
                redirectUri = TraktConfig.REDIRECT_URI,
            ),
        )

        val response = runCatching {
            postJson("$BASE_URL/oauth/token", body)
        }.onFailure { error ->
            if (error is CancellationException) throw error
            log.w { "Failed to exchange Trakt auth code: ${error.message}" }
        }.getOrNull()

        if (response == null) {
            failAuthorization(profileId, pending, localizedString(Res.string.trakt_sign_in_complete_failed))
            return
        }

        val parsed = runCatching {
            json.decodeFromString<TraktTokenResponse>(response)
        }.getOrNull()

        if (parsed == null) {
            failAuthorization(profileId, pending, localizedString(Res.string.trakt_invalid_token_response))
            return
        }

        acceptSignIn(parsed, profileId) { it.pendingAuthorizationState == pending }
            ?.let { loginId -> finishSignIn(parsed, profileId, loginId) }
    }

    /**
     * Stores the sign-in of [profileId] and returns its id. The card is busy from here until [finishSignIn].
     * Null when the attempt it answers no longer [belongs] to that profile; what is shown is then another
     * attempt's and stays as it is.
     */
    private fun acceptSignIn(
        parsed: TraktTokenResponse,
        profileId: Int,
        belongs: (TraktAuthState) -> Boolean,
    ): String? = synchronized(stateLock) {
        val loginId = generateOauthState()
        val updated = updateState(profileId, belongs) {
            TraktAuthState(
                accessToken = parsed.accessToken,
                refreshToken = parsed.refreshToken,
                tokenType = parsed.tokenType,
                createdAt = parsed.createdAt,
                expiresIn = parsed.expiresIn,
                loginId = loginId,
            )
        }
        if (updated != StateUpdate.NONE) unfinishedLogins += loginId
        // Nobody is told of the new account before the old one's data is gone.
        if (updated == StateUpdate.ACTIVE) _uiState.value = _uiState.value.copy(isLoading = true)
        loginId.takeIf { updated != StateUpdate.NONE }
    }

    private suspend fun finishSignIn(parsed: TraktTokenResponse, profileId: Int, loginId: String) {
        try {
            TraktSyncRepository.clearProfile(profileId)
            TraktLibraryRepository.clearProfile(profileId)
            headersFor(parsed.accessToken)?.let { refreshUserSettings(profileId, loginId, it) }
        } finally {
            synchronized(stateLock) {
                unfinishedLogins -= loginId
                publishFor(
                    profileId,
                    isLoading = false,
                    statusMessage = null,
                    errorMessage = null,
                    belongs = { it.loginId == loginId },
                )
            }
        }
    }

    private fun startDeviceAuthorization(profileId: Int): String? {
        val waiting = localizedString(Res.string.trakt_device_authorization_waiting)
        val starting = localizedString(Res.string.trakt_device_authorization_starting)
        return synchronized(stateLock) { startDeviceAuthorization(profileId, waiting, starting) }
    }

    private fun startDeviceAuthorization(profileId: Int, waiting: String, starting: String): String? {
        if (currentProfileId != profileId || authState.isAuthenticated) return null
        val pendingUrl = authState.pendingDeviceVerificationUrl
            ?.takeIf { authState.hasPendingDeviceAuthorization && !isDeviceAuthorizationExpired(authState) }
        if (pendingUrl != null) {
            publish(isLoading = false, statusMessage = waiting, errorMessage = null)
            resumeDeviceAuthorization(profileId)
            return pendingUrl
        }

        deviceJob?.cancel()
        updateState(profileId) { it.withoutPendingAuthorization() }
        publish(isLoading = true, statusMessage = starting, errorMessage = null)
        deviceJob = scope.launch { requestDeviceAuthorization(profileId) }
        return null
    }

    /** Goes on asking for the approval of the code [profileId] was given before a switch or a restart. */
    private fun resumeDeviceAuthorization(profileId: Int) = synchronized(stateLock) {
        if (!isDesktop || currentProfileId != profileId || authState.isAuthenticated) return@synchronized
        val deviceCode = authState.pendingDeviceCode?.takeIf { authState.hasPendingDeviceAuthorization }
            ?: return@synchronized
        if (deviceJob?.isActive == true) return@synchronized
        deviceJob = scope.launch { pollDeviceAuthorization(deviceCode, profileId) }
    }

    private fun cancelDeviceJob(profileId: Int) = synchronized(stateLock) {
        if (currentProfileId == profileId) deviceJob?.cancel()
    }

    private suspend fun requestDeviceAuthorization(profileId: Int) {
        val owner = currentCoroutineContext().job
        val response = runCatching {
            postRaw("$BASE_URL/oauth/device/code", json.encodeToString(TraktDeviceCodeRequest(TraktConfig.CLIENT_ID)))
        }.onFailure { error ->
            if (error is CancellationException) throw error
            log.w { "Failed to start Trakt device authorization: ${error.message}" }
        }.getOrNull()

        val parsed = response?.takeIf { it.status in 200..299 }?.let { decodeOrNull<TraktDeviceCodeResponse>(it.body) }
        val deviceCode = parsed?.deviceCode?.takeIf { it.isNotBlank() }
        val userCode = parsed?.userCode?.takeIf { it.isNotBlank() }
        if (deviceCode == null || userCode == null) {
            publishWhileActive(owner, errorMessage = localizedString(Res.string.trakt_device_authorization_failed))
            return
        }

        val now = TraktPlatformClock.nowEpochMs()
        val updated = updateState(profileId, belongs = { owner.isActive }) {
            it.copy(
                pendingAuthorizationState = null,
                pendingAuthorizationStartedAtMillis = now,
                pendingDeviceCode = deviceCode,
                pendingDeviceUserCode = userCode,
                pendingDeviceVerificationUrl = parsed.verificationUrl?.takeIf(String::isNotBlank)
                    ?: parsed.verificationUri?.takeIf(String::isNotBlank)
                    ?: DEVICE_ACTIVATE_URL,
                pendingDeviceIntervalSeconds = parsed.interval?.coerceAtLeast(1) ?: 5,
                pendingDeviceExpiresAtMillis = now + (parsed.expiresIn?.coerceAtLeast(1) ?: 600) * 1_000L,
            )
        }
        if (updated == StateUpdate.NONE) return
        publishWhileActive(owner, statusMessage = localizedString(Res.string.trakt_device_authorization_waiting))
        pollDeviceAuthorization(deviceCode, profileId)
    }

    private suspend fun pollDeviceAuthorization(deviceCode: String, profileId: Int) {
        val owner = currentCoroutineContext().job
        val belongs = { state: TraktAuthState -> state.pendingDeviceCode == deviceCode && !state.isAuthenticated }
        val pending = { synchronized(stateLock) { authState.takeIf { owner.isActive && belongs(it) } } }
        var addedSeconds = 0
        while (true) {
            // A switch away and back leaves the earlier job's redeem running: its answer comes first.
            val state = deviceRedeem.withLock { pending() } ?: return
            if (isDeviceAuthorizationExpired(state)) {
                val message = localizedString(Res.string.trakt_device_authorization_expired)
                endDeviceAuthorization(owner, profileId, belongs, message)
                return
            }
            val intervalSeconds = state.pendingDeviceIntervalSeconds?.coerceAtLeast(1) ?: 5
            devicePollWait((intervalSeconds + addedSeconds) * 1_000L)

            // Trakt gives the approved sign-in only once, so its answer is not dropped by a profile switch.
            val result = withContext(NonCancellable) {
                var loginId: String? = null
                val answer = deviceRedeem.withLock {
                    if (pending() == null) return@withContext null
                    redeemDeviceAuthorization(deviceCode).also {
                        if (it is TraktDeviceTokenResult.Authorized) loginId = acceptSignIn(it.token, profileId, belongs)
                    }
                }
                if (answer is TraktDeviceTokenResult.Authorized) {
                    loginId?.let { finishSignIn(answer.token, profileId, it) }
                    return@withContext null
                }
                answer
            } ?: return
            if (result == TraktDeviceTokenResult.SlowDown) addedSeconds += intervalSeconds
            val failure = when (result) {
                TraktDeviceTokenResult.Expired -> localizedString(Res.string.trakt_device_authorization_expired)
                TraktDeviceTokenResult.Denied -> localizedString(Res.string.trakt_authorization_denied)
                is TraktDeviceTokenResult.Failed ->
                    result.message ?: localizedString(Res.string.trakt_sign_in_complete_failed)
                else -> null
            }
            if (failure != null) {
                endDeviceAuthorization(owner, profileId, belongs, failure)
                return
            }
            publishWhileActive(owner, statusMessage = localizedString(Res.string.trakt_device_authorization_waiting))
        }
    }

    private suspend fun redeemDeviceAuthorization(deviceCode: String): TraktDeviceTokenResult {
        val body = json.encodeToString(
            TraktDeviceTokenRequest(
                code = deviceCode,
                clientId = TraktConfig.CLIENT_ID,
                clientSecret = TraktConfig.CLIENT_SECRET,
            ),
        )
        val response = runCatching { postRaw("$BASE_URL/oauth/device/token", body) }.onFailure { error ->
            if (error is CancellationException) throw error
            log.w { "Failed to poll Trakt device authorization: ${error.message}" }
        }.getOrNull() ?: return TraktDeviceTokenResult.Failed(null)
        if (response.status in 200..299) {
            decodeOrNull<TraktTokenResponse>(response.body)?.let { return TraktDeviceTokenResult.Authorized(it) }
        }
        return when (response.status) {
            400 -> TraktDeviceTokenResult.Pending
            410 -> TraktDeviceTokenResult.Expired
            418 -> TraktDeviceTokenResult.Denied
            429 -> TraktDeviceTokenResult.SlowDown
            else -> {
                val error = decodeOrNull<TraktOAuthErrorResponse>(response.body)
                TraktDeviceTokenResult.Failed(
                    error?.errorDescription?.takeIf(String::isNotBlank) ?: error?.error?.takeIf(String::isNotBlank),
                )
            }
        }
    }

    /** Gives the code up, unless [owner] was cancelled: the code is then asked about again when the profile returns. */
    private fun endDeviceAuthorization(
        owner: Job,
        profileId: Int,
        belongs: (TraktAuthState) -> Boolean,
        message: String,
    ) = synchronized(stateLock) {
        val updated = updateState(profileId, belongs = { owner.isActive && belongs(it) }) {
            it.withoutPendingAuthorization()
        }
        if (updated != StateUpdate.NONE) publish(isLoading = false, statusMessage = null, errorMessage = message)
    }

    /** For a device sign-in: shows nothing once a switch, a cancel or a newer attempt has cancelled [owner]. */
    private fun publishWhileActive(owner: Job, statusMessage: String? = null, errorMessage: String? = null) =
        synchronized(stateLock) {
            if (owner.isActive) publish(isLoading = false, statusMessage = statusMessage, errorMessage = errorMessage)
        }

    private inline fun <reified T> decodeOrNull(body: String): T? =
        runCatching { json.decodeFromString<T>(body) }.getOrNull()

    /** Signs [profileId] out here first. Trakt's answer to the revocation changes nothing here. */
    internal suspend fun disconnect(profileId: Int) {
        cancelDeviceJob(profileId)
        var token: String? = null
        val updated = updateState(profileId) {
            token = it.accessToken?.takeIf(String::isNotBlank)
            TraktAuthState()
        }
        if (updated == StateUpdate.NONE) return
        TraktSyncRepository.clearProfile(profileId)
        TraktLibraryRepository.clearProfile(profileId)
        // Without its text the sign-out still ends here and is still sent to Trakt.
        val disconnected = runCatching { localizedString(Res.string.trakt_disconnected_status) }.getOrNull()
        publishFor(profileId, isLoading = false, statusMessage = disconnected, errorMessage = null, belongs = ::isSignedOut)

        val revoked = token
        if (revoked != null && hasRequiredCredentials()) {
            val body = json.encodeToString(
                TraktRevokeRequest(
                    token = revoked,
                    clientId = TraktConfig.CLIENT_ID,
                    clientSecret = TraktConfig.CLIENT_SECRET,
                ),
            )
            runCatching {
                postJson("$BASE_URL/oauth/revoke", body)
            }.onFailure { error ->
                if (error is CancellationException) throw error
                log.w { "Failed to revoke Trakt token: ${error.message}" }
            }
        }
    }

    /** Whether [loginId] of [profileId] is active and holds a token that has not expired. */
    private suspend fun refreshTokenIfNeeded(profileId: Int, loginId: String): Boolean = refreshMutex.withLock {
        if (!hasRequiredCredentials()) return@withLock false
        val state = activeState(profileId, loginId) ?: return@withLock false
        val refreshToken = state.refreshToken?.takeIf { it.isNotBlank() }
            ?: return@withLock false

        if (!isTokenExpiredOrExpiring(state)) {
            return@withLock true
        }

        val body = json.encodeToString(
            TraktRefreshTokenRequest(
                refreshToken = refreshToken,
                clientId = TraktConfig.CLIENT_ID,
                clientSecret = TraktConfig.CLIENT_SECRET,
                redirectUri = TraktConfig.REDIRECT_URI,
            ),
        )

        val response = runCatching {
            postRaw("$BASE_URL/oauth/token", body)
        }.onFailure { error ->
            if (error is CancellationException) throw error
            log.w { "Trakt token refresh transport failure: ${error.message}" }
        }.getOrNull() ?: return@withLock false

        // Trakt replaced the token for good: it is kept even when the profile was switched meanwhile.
        val sameToken = { current: TraktAuthState -> current.loginId == loginId && current.refreshToken == refreshToken }

        when (traktTokenRefreshResponseAction(response.status)) {
            TraktTokenRefreshResponseAction.INVALIDATE -> {
                log.w { "Trakt rejected the refresh token with HTTP 400; clearing local credentials" }
                if (updateState(profileId, belongs = sameToken) { TraktAuthState() } != StateUpdate.NONE) {
                    publishFor(
                        profileId,
                        isLoading = false,
                        statusMessage = null,
                        errorMessage = localizedString(Res.string.trakt_authorization_expired_reconnect),
                        belongs = ::isSignedOut,
                    )
                }
                return@withLock false
            }

            TraktTokenRefreshResponseAction.TRANSIENT_FAILURE -> {
                log.w { "Trakt token refresh failed with HTTP ${response.status}" }
                return@withLock false
            }

            TraktTokenRefreshResponseAction.ACCEPT -> Unit
        }

        val parsed = runCatching {
            json.decodeFromString<TraktTokenResponse>(response.body)
        }.getOrNull() ?: return@withLock false

        synchronized(stateLock) {
            val updated = updateState(profileId, belongs = sameToken) {
                it.copy(
                    accessToken = parsed.accessToken,
                    refreshToken = parsed.refreshToken,
                    tokenType = parsed.tokenType,
                    createdAt = parsed.createdAt,
                    expiresIn = parsed.expiresIn,
                )
            }
            if (updated == StateUpdate.ACTIVE) publish()
            updated == StateUpdate.ACTIVE
        }
    }

    /** No sign-in and no attempt at one, so nothing else owns what is shown. */
    private fun isSignedOut(state: TraktAuthState): Boolean =
        !state.isAuthenticated && state.pendingAuthorizationState == null && deviceJob?.isActive != true

    private enum class StateUpdate { ACTIVE, STORED, NONE }

    /**
     * Changes the sign-in state of [profileId] and stores it: the active one, or after a profile switch
     * only the stored one. Nothing changes when the state found there no longer [belongs] to the caller,
     * or the profile has none stored any more.
     */
    private inline fun updateState(
        profileId: Int,
        belongs: (TraktAuthState) -> Boolean = { true },
        change: (TraktAuthState) -> TraktAuthState,
    ): StateUpdate = synchronized(stateLock) {
        val isActive = hasLoaded && currentProfileId == profileId
        val current = if (isActive) authState else storedState(profileId)
        if (current == null || !belongs(current)) return@synchronized StateUpdate.NONE
        val changed = change(current)
        // The clean-up of a sign-out removes the files before this repository forgets its login.
        AccountWrites.write { savePayload(profileId, json.encodeToString(changed)) } ?: return@synchronized StateUpdate.NONE
        if (isActive) authState = changed
        if (isActive) StateUpdate.ACTIVE else StateUpdate.STORED
    }

    private fun activeState(profileId: Int, loginId: String): TraktAuthState? = synchronized(stateLock) {
        authState.takeIf { currentProfileId == profileId && it.isAuthenticated && it.loginId == loginId }
    }

    private fun storedState(profileId: Int): TraktAuthState? =
        loadPayload(profileId)?.trim()?.takeIf(String::isNotEmpty)?.let { payload ->
            runCatching { json.decodeFromString<TraktAuthState>(payload) }
                .onFailure { log.w { "Failed to parse Trakt auth payload: ${it.message}" } }
                .getOrNull()
        }

    /** Shows a result only while its profile is active and the state still [belongs] to it. */
    private fun publishFor(
        profileId: Int,
        isLoading: Boolean = _uiState.value.isLoading,
        statusMessage: String? = _uiState.value.statusMessage,
        errorMessage: String? = _uiState.value.errorMessage,
        belongs: (TraktAuthState) -> Boolean = { true },
    ) = synchronized(stateLock) {
        if (currentProfileId == profileId && belongs(authState)) publish(isLoading, statusMessage, errorMessage)
    }

    private fun loadFromDisk(profileId: Int) = synchronized(stateLock) {
        deviceJob?.cancel()
        currentProfileId = profileId
        hasLoaded = true
        val stored = storedState(profileId) ?: TraktAuthState()
        authState = stored
        if (stored.isAuthenticated && stored.loginId == null) {
            // Signed in before sign-ins were told apart.
            updateState(profileId) { it.copy(loginId = generateOauthState()) }
        }
        val isUnfinished = authState.loginId?.let(unfinishedLogins::contains) == true
        publish(isLoading = isUnfinished, statusMessage = null, errorMessage = null)
        resumeDeviceAuthorization(profileId)
    }

    private fun TraktAuthState.withoutPendingAuthorization() = copy(
        pendingAuthorizationState = null,
        pendingAuthorizationStartedAtMillis = null,
        pendingDeviceCode = null,
        pendingDeviceUserCode = null,
        pendingDeviceVerificationUrl = null,
        pendingDeviceIntervalSeconds = null,
        pendingDeviceExpiresAtMillis = null,
    )

    private fun publish(
        isLoading: Boolean = _uiState.value.isLoading,
        statusMessage: String? = _uiState.value.statusMessage,
        errorMessage: String? = _uiState.value.errorMessage,
    ) {
        val tokenExpiresAtMillis = authState.createdAt
            ?.let { createdAtSeconds ->
                authState.expiresIn?.let { expiresInSeconds ->
                    (createdAtSeconds + expiresInSeconds) * 1_000L
                }
            }

        val mode = when {
            authState.isAuthenticated -> TraktConnectionMode.CONNECTED
            !authState.pendingAuthorizationState.isNullOrBlank() ||
                (authState.hasPendingDeviceAuthorization && !isDeviceAuthorizationExpired(authState)) ->
                TraktConnectionMode.AWAITING_APPROVAL
            else -> TraktConnectionMode.DISCONNECTED
        }

        _isAuthenticated.value = authState.isAuthenticated
        _uiState.value = TraktAuthUiState(
            mode = mode,
            credentialsConfigured = hasRequiredCredentials(),
            isLoading = isLoading,
            username = authState.username,
            tokenExpiresAtMillis = tokenExpiresAtMillis,
            pendingAuthorizationStartedAtMillis = authState.pendingAuthorizationStartedAtMillis,
            usesDeviceCodeFlow = isDesktop,
            pendingDeviceUserCode = authState.pendingDeviceUserCode,
            pendingDeviceVerificationUrl = authState.pendingDeviceVerificationUrl,
            pendingDeviceExpiresAtMillis = authState.pendingDeviceExpiresAtMillis,
            statusMessage = statusMessage,
            errorMessage = errorMessage,
        )
    }

    private fun buildAuthorizationUrl(state: String): String {
        val responseType = "code"
        val encodedClientId = TraktConfig.CLIENT_ID.encodeURLParameter()
        val encodedRedirectUri = TraktConfig.REDIRECT_URI.encodeURLParameter()
        val encodedState = state.encodeURLParameter()
        return "$AUTHORIZE_URL?response_type=$responseType&client_id=$encodedClientId&redirect_uri=$encodedRedirectUri&state=$encodedState"
    }

    private fun generateOauthState(): String {
        val nowPart = TraktPlatformClock.nowEpochMs().toString(16)
        val randomPart = Random.nextLong().toULong().toString(16)
        return "$nowPart$randomPart"
    }

    private fun isTokenExpiredOrExpiring(state: TraktAuthState): Boolean {
        val createdAt = state.createdAt ?: return true
        val expiresIn = state.expiresIn ?: return true
        val expiresAtSeconds = createdAt + expiresIn
        val nowSeconds = TraktPlatformClock.nowEpochMs() / 1_000L
        return nowSeconds >= (expiresAtSeconds - 60)
    }

    private fun isDeviceAuthorizationExpired(state: TraktAuthState): Boolean =
        state.pendingDeviceExpiresAtMillis?.let { TraktPlatformClock.nowEpochMs() >= it } == true
}

internal enum class TraktTokenRefreshResponseAction {
    ACCEPT,
    INVALIDATE,
    TRANSIENT_FAILURE,
}

internal fun traktTokenRefreshResponseAction(status: Int): TraktTokenRefreshResponseAction = when {
    status == 400 -> TraktTokenRefreshResponseAction.INVALIDATE
    status in 200..299 -> TraktTokenRefreshResponseAction.ACCEPT
    else -> TraktTokenRefreshResponseAction.TRANSIENT_FAILURE
}

private sealed interface TraktDeviceTokenResult {
    data class Authorized(val token: TraktTokenResponse) : TraktDeviceTokenResult
    data object Pending : TraktDeviceTokenResult
    data object SlowDown : TraktDeviceTokenResult
    data object Expired : TraktDeviceTokenResult
    data object Denied : TraktDeviceTokenResult
    data class Failed(val message: String?) : TraktDeviceTokenResult
}

@Serializable
private data class TraktAuthorizationCodeRequest(
    @SerialName("code") val code: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("client_secret") val clientSecret: String,
    @SerialName("redirect_uri") val redirectUri: String,
    @SerialName("grant_type") val grantType: String = "authorization_code",
)

@Serializable
private data class TraktDeviceCodeRequest(
    @SerialName("client_id") val clientId: String,
)

@Serializable
private data class TraktDeviceCodeResponse(
    @SerialName("device_code") val deviceCode: String? = null,
    @SerialName("user_code") val userCode: String? = null,
    @SerialName("verification_url") val verificationUrl: String? = null,
    @SerialName("verification_uri") val verificationUri: String? = null,
    @SerialName("expires_in") val expiresIn: Int? = null,
    val interval: Int? = null,
)

@Serializable
private data class TraktDeviceTokenRequest(
    val code: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("client_secret") val clientSecret: String,
)

@Serializable
private data class TraktOAuthErrorResponse(
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
)

@Serializable
private data class TraktRefreshTokenRequest(
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("client_secret") val clientSecret: String,
    @SerialName("redirect_uri") val redirectUri: String,
    @SerialName("grant_type") val grantType: String = "refresh_token",
)

@Serializable
private data class TraktRevokeRequest(
    @SerialName("token") val token: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("client_secret") val clientSecret: String,
)

@Serializable
private data class TraktTokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("token_type") val tokenType: String,
    @SerialName("expires_in") val expiresIn: Int,
    @SerialName("created_at") val createdAt: Long,
)

@Serializable
private data class TraktUserSettingsResponse(
    val user: TraktUserDto? = null,
)

@Serializable
private data class TraktUserDto(
    val username: String? = null,
    val ids: TraktUserIdsDto? = null,
)

@Serializable
private data class TraktUserIdsDto(
    val slug: String? = null,
)
