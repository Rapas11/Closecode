package com.closecode.ui.github

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The restart path: a token that is still saved must not become "Sign in" because the Keystore
 * was slow, the network was down, or the username lookup failed.
 */
class GitHubSessionTest {

    @Before
    fun resetSessionToken() {
        resetTokenSessionForTest()
    }

    private class FakeFile(
        var token: String? = null,
        var readFailures: Int = 0,
    ) : TokenFile {
        override fun read(): String? {
            if (readFailures > 0) {
                readFailures--
                error("corrupt")
            }
            return token
        }

        override fun write(token: String): Boolean {
            this.token = token
            return true
        }

        override fun clear() {
            token = null
        }

        override fun reset() = Unit
    }

    private class MemoryAccount(var name: String? = null) : GitHubAccountStore {
        override fun login(): String? = name
        override fun save(login: String) {
            name = login
        }

        override fun clear() {
            name = null
        }
    }

    private fun store(token: String? = TOKEN, failures: Int = 0): TokenStore =
        TokenStore(
            secure = FakeFile(token, failures),
            legacy = FakeFile(),
        )

    private fun user(login: String = "octocat") = GitHubUser(login, null, null)

    @Test
    fun aNetworkFailureKeepsTheSavedSignIn() = runBlocking {
        val accounts = MemoryAccount("octocat")
        val session = GitHubSession(
            tokenStore = store(),
            accounts = accounts,
            verify = { Result.failure(IOException("offline")) },
            sleeper = {},
        )

        session.ensure()

        val state = session.state.value
        assertTrue(state.signedIn)
        assertEquals(TOKEN, state.token)
        assertEquals("octocat", state.login)
        assertFalse(state.checking)
        assertFalse(state.authExpired)
    }

    @Test
    fun aSlowKeystoreIsRetriedInsteadOfSigningOut() = runBlocking {
        val waits = mutableListOf<Long>()
        val session = GitHubSession(
            tokenStore = store(failures = 2),
            accounts = MemoryAccount(),
            verify = { Result.success(user()) },
            sleeper = { waits += it },
        )

        session.ensure()

        assertTrue(session.state.value.signedIn)
        assertEquals("octocat", session.state.value.login)
        assertTrue("the unavailable read was retried", waits.isNotEmpty())
    }

    @Test
    fun aDefinitelyMissingTokenSignsOutAndClearsTheCachedName() = runBlocking {
        val accounts = MemoryAccount("octocat")
        val session = GitHubSession(
            tokenStore = store(token = null),
            accounts = accounts,
            verify = { Result.success(user()) },
            sleeper = {},
        )

        session.ensure()

        assertFalse(session.state.value.signedIn)
        assertNull(session.state.value.login)
        assertNull(accounts.login())
    }

    @Test
    fun onlyA401ClearsTheToken() = runBlocking {
        val secure = FakeFile(TOKEN)
        val accounts = MemoryAccount("octocat")
        val session = GitHubSession(
            tokenStore = TokenStore(secure = secure, legacy = FakeFile()),
            accounts = accounts,
            verify = { Result.failure(GitHubException("expired", 401)) },
            sleeper = {},
        )

        session.ensure()

        assertFalse(session.state.value.signedIn)
        assertTrue(session.state.value.authExpired)
        assertNull(secure.token)
        assertNull(accounts.login())
    }

    @Test
    fun signInStoresTheTokenAndTheNameSurvivesARestart() = runBlocking {
        val secure = FakeFile()
        val accounts = MemoryAccount()
        val session = GitHubSession(
            tokenStore = TokenStore(secure = secure, legacy = FakeFile()),
            accounts = accounts,
            verify = { Result.success(user()) },
            sleeper = {},
        )

        assertTrue(session.signIn(TOKEN))
        assertEquals(TOKEN, secure.token)
        assertEquals("octocat", accounts.login())

        val restarted = GitHubSession(
            tokenStore = TokenStore(secure = secure, legacy = FakeFile()),
            accounts = accounts,
            verify = { Result.failure(IOException("offline")) },
            sleeper = {},
        )
        restarted.ensure()

        assertTrue(restarted.state.value.signedIn)
        assertEquals("octocat", restarted.state.value.login)
    }

    @Test
    fun anUnavailableStoreIsReportedInsteadOfFakedAsSignedOut() = runBlocking {
        val accounts = MemoryAccount("octocat")
        val session = GitHubSession(
            tokenStore = store(failures = 20),
            accounts = accounts,
            verify = { Result.success(user()) },
            sleeper = {},
        )

        session.ensure()

        val state = session.state.value
        assertFalse(state.signedIn)
        assertFalse(state.checking)
        assertTrue(state.storageUnavailable)
        assertEquals("octocat", state.login)
    }

    private companion object {
        const val TOKEN = "ghp_1234567890abcdefghijklmnopqrstuvwxyz"
    }
}
