package com.nuvio.app.core.sync

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.network.ServerCapabilities
import com.nuvio.app.core.network.ServerConfiguration
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.core.storage.LocalAccountDataCleaner
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

/** An account server on this machine that notes what it is asked and by whom. */
internal class FakeAccountServer {
    class Request(val name: String, val token: String?)

    class Answer(val body: String, val status: Int = 200)

    val requests = CopyOnWriteArrayList<Request>()

    /** Runs before the answer goes out, so it can hold it back or sign out meanwhile. */
    @Volatile
    var answer: (Request) -> Answer = { Answer("[]") }

    fun named(name: String): List<Request> = requests.filter { it.name == name }

    companion object {
        fun run(test: suspend CoroutineScope.(FakeAccountServer) -> Unit) {
            val fake = FakeAccountServer()
            val threads = Executors.newCachedThreadPool()
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.executor = threads
            server.createContext("/") { exchange ->
                exchange.requestBody.use { it.readBytes() }
                val request = Request(
                    name = exchange.requestURI.path.substringAfterLast('/'),
                    token = exchange.requestHeaders.getFirst("Authorization")?.removePrefix("Bearer "),
                )
                fake.requests += request
                val answer = fake.answer(request)
                val body = answer.body.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(answer.status, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
            val configuration = flowOf<ServerConfiguration>(ServerConfigurationRepository, "_active")
            val authState = flowOf<AuthState>(AuthRepository, "_state")
            val before = configuration.value to authState.value
            try {
                LocalAccountDataCleaner.wipe()
                runBlocking {
                    configuration.value = ServerConfiguration(
                        backendUrl = "http://127.0.0.1:${server.address.port}",
                        publishableKey = "test-publishable-key",
                        capabilities = ServerCapabilities(emailPasswordAuth = true, tvLogin = false),
                        isCustom = true,
                    )
                    SupabaseProvider.reset()
                    authState.value = AuthState.Authenticated(userId = "account", email = null, isAnonymous = false)
                    test(fake)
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
    }
}
