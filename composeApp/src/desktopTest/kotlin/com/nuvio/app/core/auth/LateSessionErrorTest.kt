package com.nuvio.app.core.auth

import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.core.storage.LocalAccountDataCleaner
import com.nuvio.app.core.sync.AccountWrites
import com.nuvio.app.core.sync.FakeAccountServer
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.user.UserSession
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll

/** An error of a request ends the session it was made with, and no other one. */
class LateSessionErrorTest {
    private val expired = IllegalStateException("JWT expired")
    private val deleted = IllegalStateException("User from sub claim in JWT does not exist")

    @Test
    fun aLateErrorOfAGoneAccountChangesNothing() = FakeAccountServer.run { server ->
        server.refuseRefresh()
        val old = AccountWrites.ticket()
        LocalAccountDataCleaner.wipe()
        signIn("next")
        val now = AccountWrites.ticket()

        assertFalse(AuthRepository.signOutIfSessionInvalid(expired, "Test", old))
        assertFalse(AuthRepository.signOutIfSessionInvalid(deleted, "Test", old))
        assertEquals(emptyList(), server.requests.map { it.name }, "the next account's session was refreshed")
        assertEquals("next", SupabaseProvider.client.auth.currentAccessTokenOrNull())
        assertTrue(AuthRepository.state.value is AuthState.Authenticated)
        assertTrue(AccountWrites.isCurrent(now), "a clean-up ran")
    }

    @Test
    fun aRefreshThatIsRefusedAfterTheSignOutChangesNothing() = FakeAccountServer.run { server ->
        signIn("old")
        val old = AccountWrites.ticket()
        server.refuseRefresh {
            LocalAccountDataCleaner.wipe()
            signIn("next")
        }
        assertFalse(AuthRepository.signOutIfSessionInvalid(expired, "Test", old))
        assertEquals(1, server.named("token").size)
        assertEquals("next", SupabaseProvider.client.auth.currentAccessTokenOrNull())
        assertTrue(AuthRepository.state.value is AuthState.Authenticated)
    }

    @Test
    fun aRefreshThatSucceedsAfterTheSignOutIsNotTheNextSession() = FakeAccountServer.run { server ->
        signIn("old")
        val old = AccountWrites.ticket()
        server.answer = {
            LocalAccountDataCleaner.wipe()
            kotlinx.coroutines.runBlocking { signIn("next") }
            FakeAccountServer.Answer(
                """{"access_token":"old-renewed","refresh_token":"r2","expires_in":3600,"token_type":"bearer"}""",
            )
        }
        assertFalse(AuthRepository.signOutIfSessionInvalid(expired, "Test", old))
        assertEquals("next", SupabaseProvider.client.auth.currentAccessTokenOrNull())
    }

    @Test
    fun aSessionThatIsOnlyOldIsRenewed() = FakeAccountServer.run { server ->
        signIn("old")
        val account = AccountWrites.ticket()
        server.answer = {
            FakeAccountServer.Answer(
                """{"access_token":"renewed","refresh_token":"r2","expires_in":3600,"token_type":"bearer"}""",
            )
        }
        assertFalse(AuthRepository.signOutIfSessionInvalid(expired, "Test", account))
        assertEquals("renewed", SupabaseProvider.client.auth.currentAccessTokenOrNull())
        assertTrue(AccountWrites.isCurrent(account))
        SupabaseProvider.client.auth.clearSession()
    }

    @Test
    fun aLostSessionIsCleanedUpOnceForAllWhoReportIt() = FakeAccountServer.run { server ->
        signIn("lost")
        val account = AccountWrites.ticket()
        val refused = CountDownLatch(1)
        server.refuseRefresh { refused.await(500, TimeUnit.MILLISECONDS) }
        val reports = List(6) { index ->
            async(Dispatchers.Default) {
                AuthRepository.signOutIfSessionInvalid(if (index % 2 == 0) expired else deleted, "Test", account)
            }
        }.awaitAll()

        assertEquals(1, reports.count { it }, "signed out by: $reports")
        assertEquals(AuthState.Unauthenticated, AuthRepository.state.value)
        assertNull(SupabaseProvider.client.auth.currentAccessTokenOrNull())
        assertNull(AccountWrites.write(account) { "saved" })
        assertNotNull(AccountWrites.write { "saved" }, "the clean-up is not over")
    }

    private fun FakeAccountServer.refuseRefresh(meanwhile: suspend () -> Unit = {}) {
        answer = {
            kotlinx.coroutines.runBlocking { meanwhile() }
            FakeAccountServer.Answer(
                """{"code":400,"error_code":"refresh_token_not_found","msg":"Invalid Refresh Token: Refresh Token Not Found"}""",
                status = 400,
            )
        }
    }

    private suspend fun signIn(token: String) = SupabaseProvider.client.auth.importSession(
        UserSession(accessToken = token, refreshToken = "refresh-$token", expiresIn = 3_600, tokenType = "bearer", user = null),
        autoRefresh = false,
    )
}
