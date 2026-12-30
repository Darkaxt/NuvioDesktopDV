package com.nuvio.app.features.addons

import com.nuvio.app.core.storage.LocalAccountDataCleaner
import com.nuvio.app.core.sync.AccountWrites
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

/** An add-on that tracks is added for the account that asked for it, not for the one that is there when it is accepted. */
class AddonConsentSignOutTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val address get() = "http://127.0.0.1:${server.address.port}/manifest.json"

    @Volatile
    private var beforeAnswer: () -> Unit = {}

    @BeforeTest
    fun setUp() {
        LocalAccountDataCleaner.wipe()
        server.createContext("/") { exchange ->
            beforeAnswer()
            val body = """{"id":"a","name":"A","description":"","version":"1.0.0","resources":["player"],"types":["movie"],"catalogs":[]}"""
                .toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.stop(0)
        LocalAccountDataCleaner.wipe()
    }

    @Test
    fun theQuestionOfAGoneAccountIsNotAsked() = runBlocking {
        beforeAnswer = LocalAccountDataCleaner::wipe
        val result = AddonRepository.addAddon(address)
        assertIs<AddAddonResult.TrackingConsentRequired>(result)
        AddonRepository.requestTrackingConsent(result.consent)
        assertNull(AddonRepository.pendingTrackingConsent.value)
        assertIs<AddAddonResult.Error>(AddonRepository.installWithTrackingConsent(result.consent))
        assertNothingAdded()
    }

    @Test
    fun theAnswerOfAGoneAccountAddsNothing() = runBlocking {
        val account = AccountWrites.ticket()
        val result = AddonRepository.addAddon(address)
        assertIs<AddAddonResult.TrackingConsentRequired>(result)
        assertEquals(account, result.consent.account)
        AddonRepository.requestTrackingConsent(result.consent)
        val shown = AddonRepository.pendingTrackingConsent.value
        assertEquals(result.consent, shown)
        LocalAccountDataCleaner.wipe()
        assertNull(AddonRepository.pendingTrackingConsent.value)
        assertIs<AddAddonResult.Error>(AddonRepository.installWithTrackingConsent(shown!!))
        assertNothingAdded()
    }

    @Test
    fun anAcceptedAddonIsAdded() = runBlocking {
        val result = AddonRepository.addAddon(address)
        assertIs<AddAddonResult.TrackingConsentRequired>(result)
        AddonRepository.requestTrackingConsent(result.consent)
        assertIs<AddAddonResult.Success>(AddonRepository.installWithTrackingConsent(result.consent))
        assertNull(AddonRepository.pendingTrackingConsent.value)
        assertEquals(listOf(address), AddonStorage.loadInstalledAddonUrls(1))
    }

    private fun assertNothingAdded() {
        assertEquals(emptyList(), AddonRepository.uiState.value.addons.map { it.manifestUrl })
        assertEquals(emptyList(), AddonStorage.loadInstalledAddonUrls(1))
    }
}
