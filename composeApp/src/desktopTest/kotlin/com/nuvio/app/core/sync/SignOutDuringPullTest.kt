package com.nuvio.app.core.sync

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.network.ServerCapabilities
import com.nuvio.app.core.network.ServerConfiguration
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.LocalAccountDataCleaner
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.collection.CollectionSyncService
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.home.HomeCatalogSettingsSyncService
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.servers.ServerRepository
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.TmdbSettingsStorage
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** A server on this machine keeps back what the old account asked for until its clean-up is over. */
class SignOutDuringPullTest {
    @Test
    fun settingsOfTheOldAccountAreNotSaved() = pullAcrossTheCleanUp(
        rpc = "sync_pull_profile_settings_blob",
        answer = """[{"profile_id":1,"settings_json":{"features":{"card_depth_style_settings_payload":"{\"note\":\"$MARK\"}"}}}]""",
        pull = { ProfileSettingsSync.pull(1) },
        find = ::savedFiles,
    )

    @Test
    fun keysOfTheOldAccountAreNotSaved() = pullAcrossTheCleanUp(
        rpc = "sync_pull_provider_credentials",
        answer = """[{"provider":"tmdb","credential_json":{"api_key":"$MARK"}}]""",
        pull = { ProviderCredentialSync.syncFromRemote(1) },
        find = {
            listOfNotNull(
                TmdbSettingsStorage.loadApiKey()?.takeIf { it == MARK },
                TmdbSettingsRepository.uiState.value.apiKey.takeIf { it == MARK },
            )
        },
    )

    @Test
    fun mediaServersOfTheOldAccountAreNotSaved() = pullAcrossTheCleanUp(
        rpc = "sync_pull_media_servers",
        answer = """[{"servers_json":[{"id":"s","provider_id":"jellyfin","name":"$MARK","address":"http://127.0.0.1:1",
            "remote_server_id":"r","remote_user_id":"u","user_name":"n","token":"made-up"}]}]""",
        pull = { MediaServerSync.syncFromRemote(1) },
        // A screen that shows the servers reads them again right after the clean-up.
        afterCleanUp = ServerRepository::ensureLoaded,
        find = { savedFiles() + ServerRepository.uiState.value.connections.map { it.name }.filter { it == MARK } },
    )

    @Test
    fun collectionsOfTheOldAccountAreNotSaved() = pullAcrossTheCleanUp(
        rpc = "sync_pull_collections",
        answer = """[{"profile_id":1,"collections_json":[{"id":"c","title":"$MARK"}]}]""",
        pull = { CollectionSyncService.pullFromServer(1) },
        find = { savedFiles() + CollectionRepository.collections.value.map { it.title }.filter { it == MARK } },
    )

    @Test
    fun theHomeOfTheOldAccountIsNotSaved() = pullAcrossTheCleanUp(
        rpc = "sync_pull_home_catalog_settings",
        answer = """[{"profile_id":1,"settings_json":{"items":[{"addon_id":"a","type":"movie","catalog_id":"c",
            "custom_title":"$MARK"}]}}]""",
        pull = { HomeCatalogSettingsSyncService.pullFromServer(1) },
        find = {
            savedFiles() + HomeCatalogSettingsRepository.exportToSyncPayload().items
                .map { it.customTitle }.filter { it == MARK }
        },
    )

    @Test
    fun profilesOfTheOldAccountAreNotSaved() = pullAcrossTheCleanUp(
        rpc = "sync_pull_profiles",
        answer = """[{"profile_index":1,"name":"$MARK"},{"profile_index":2,"name":"$MARK"}]""",
        pull = { ProfileRepository.pullProfiles() },
        find = { savedFiles() + ProfileRepository.state.value.profiles.map { it.name }.filter { it == MARK } },
    )

    private fun pullAcrossTheCleanUp(
        rpc: String,
        answer: String,
        pull: suspend () -> Unit,
        afterCleanUp: () -> Unit = {},
        find: () -> List<String>,
    ) = withAccountServer(rpc, answer) { server ->
        LocalAccountDataCleaner.wipe()
        pull()
        assertNotEquals(emptyList(), find(), "without a sign-out the answer is saved")
        LocalAccountDataCleaner.wipe()
        assertEquals(emptyList(), find(), "after the clean-up")

        val asked = CountDownLatch(1)
        val answered = CountDownLatch(1)
        server.beforeAnswer = {
            asked.countDown()
            answered.await(30, TimeUnit.SECONDS)
        }
        val held = launch(Dispatchers.Default) { runCatching { pull() } }
        assertTrue(asked.await(30, TimeUnit.SECONDS), "the pull did not ask")
        LocalAccountDataCleaner.wipe()
        afterCleanUp()
        answered.countDown()
        withTimeout(30_000) { held.join() }
        assertEquals(emptyList(), find(), "an answer that came after the clean-up")
    }

    private fun savedFiles(): List<String> = Files.walk(DesktopStorage.rootDir).use { paths ->
        paths.toList().filter { it.isRegularFile() && MARK in it.readText(Charsets.ISO_8859_1) }.map { it.fileName.toString() }
    }

    private class AccountServer {
        @Volatile
        var beforeAnswer: () -> Unit = {}
    }

    private fun withAccountServer(
        rpc: String,
        answer: String,
        test: suspend kotlinx.coroutines.CoroutineScope.(AccountServer) -> Unit,
    ) {
        val state = AccountServer()
        val threads = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = threads
        server.createContext("/") { exchange ->
            val known = exchange.requestURI.path == "/rest/v1/rpc/$rpc"
            if (known) state.beforeAnswer()
            val body = (if (known) answer else """{"message":"Unexpected test request"}""").toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (known) 200 else 404, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val configuration = flowOf<ServerConfiguration>(ServerConfigurationRepository, "_active")
        val authState = flowOf<AuthState>(AuthRepository, "_state")
        val before = configuration.value to authState.value
        try {
            runBlocking {
                configuration.value = ServerConfiguration(
                    backendUrl = "http://127.0.0.1:${server.address.port}",
                    publishableKey = "test-publishable-key",
                    capabilities = ServerCapabilities(emailPasswordAuth = true, tvLogin = false),
                    isCustom = true,
                )
                SupabaseProvider.reset()
                // As during the clean-up of a sign-out, which ends the session first and says so last.
                authState.value = AuthState.Authenticated(userId = "old-account", email = null, isAnonymous = false)
                test(state)
            }
        } finally {
            configuration.value = before.first
            authState.value = before.second
            runBlocking { SupabaseProvider.reset() }
            server.stop(0)
            threads.shutdownNow()
            LocalAccountDataCleaner.wipe()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> flowOf(owner: Any, name: String): MutableStateFlow<T> =
        owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner) as MutableStateFlow<T>

    private companion object {
        const val MARK = "mark-of-the-old-account"
    }
}
