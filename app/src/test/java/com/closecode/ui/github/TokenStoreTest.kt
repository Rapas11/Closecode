package com.closecode.ui.github

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The storage policy the user asked for: the Keystore or nothing.
 *
 * These run against fake files because the real ones are Android's — the point pinned here is
 * what the store does when the encrypted side is missing or when the old shared file still
 * holds a token.
 */
class TokenStoreTest {

    @Before
    fun resetSession() {
        resetTokenSessionForTest()
    }

    /** In-memory stand-in for one preferences file, counting what happened to it. */
    private class FakeFile(
        var token: String? = null,
        var writeSucceeds: Boolean = true,
        var readFailures: Int = 0,
        var resetFixesWrite: Boolean = true,
    ) : TokenFile {
        var writes = 0
        var clears = 0
        var resets = 0

        override fun read(): String? {
            if (readFailures > 0) {
                readFailures--
                error("corrupt")
            }
            return token
        }

        override fun write(token: String): Boolean {
            writes++
            if (!writeSucceeds) return false
            this.token = token
            return true
        }

        override fun clear() {
            token = null
            clears++
        }

        override fun reset() {
            token = null
            readFailures = 0
            if (resetFixesWrite) writeSucceeds = true
            resets++
        }
    }

    @Test
    fun aBrokenStoreSignsOutAndWipesTheOldPlainToken() {
        val legacy = FakeFile(VALID_TOKEN)
        val store = TokenStore(secure = null, legacy = legacy)

        assertNull("no secure store means signed out", store.read())
        assertNull("the plain copy is wiped, not adopted", legacy.token)
    }

    @Test
    fun aBrokenStoreNeverWritesPlainText() {
        val legacy = FakeFile()
        val store = TokenStore(secure = null, legacy = legacy)

        assertFalse(store.write(VALID_TOKEN))
        assertNull("nothing lands in the clear", legacy.token)
        assertEquals(0, legacy.writes)
    }

    @Test
    fun aBrokenStoreKeepsTheSignInForThisProcess() {
        val store = TokenStore(secure = null, legacy = FakeFile())

        assertFalse(store.write(VALID_TOKEN))
        assertEquals(VALID_TOKEN, store.read())
        assertEquals(
            "every screen shares the session",
            VALID_TOKEN,
            TokenStore(secure = null, legacy = FakeFile()).read(),
        )
        store.clear()
        assertNull(store.read())
    }

    @Test
    fun aKeystoreThatIsNotReadyIsRetriedOnFirstUse() {
        val secure = FakeFile(VALID_TOKEN)
        var attempts = 0
        val store = TokenStore(
            secure = null,
            legacy = FakeFile(),
            secureFactory = {
                attempts++
                if (attempts == 1) error("Keystore is not ready")
                secure
            },
        )

        assertEquals(VALID_TOKEN, store.read())
        assertEquals(2, attempts)
    }

    @Test
    fun aWorkingStoreKeepsTheTokenEncryptedOnly() {
        val secure = FakeFile()
        val legacy = FakeFile()
        val store = TokenStore(secure = secure, legacy = legacy)

        assertTrue(store.write(VALID_TOKEN))
        assertEquals(VALID_TOKEN, secure.token)
        assertNull(legacy.token)
        assertEquals(VALID_TOKEN, store.read())
    }

    @Test
    fun aFailedSecureWriteLeavesOnlyTheSessionCopy() {
        val secure = FakeFile(writeSucceeds = false, resetFixesWrite = false)
        val legacy = FakeFile(VALID_TOKEN)
        val store = TokenStore(secure = secure, legacy = legacy)

        assertFalse(store.write(VALID_TOKEN))
        assertEquals(VALID_TOKEN, store.read())
        assertNull("the old plain copy is still wiped", legacy.token)
        assertNull("nothing was written to the encrypted file", secure.token)
    }

    @Test
    fun aTransientSecureReadFailureIsRetriedWithoutLosingTheToken() {
        val secure = FakeFile(VALID_TOKEN, readFailures = 1)
        val legacy = FakeFile()
        val store = TokenStore(secure = secure, legacy = legacy)

        assertEquals(VALID_TOKEN, store.read())
        assertEquals(0, secure.resets)
        assertEquals(VALID_TOKEN, secure.token)
    }

    @Test
    fun aPermanentlyUnreadableStoreIsNotDeletedOnRead() {
        val secure = FakeFile(VALID_TOKEN, readFailures = 2)
        val store = TokenStore(secure = secure, legacy = FakeFile())

        assertNull(store.read())
        assertEquals("the token is kept for the next launch", 0, secure.resets)
        assertEquals(VALID_TOKEN, secure.token)
    }

    @Test
    fun anOldTokenRepairsAPermanentlyUnreadableStore() {
        val secure = FakeFile(VALID_TOKEN, readFailures = 2)
        val legacy = FakeFile(VALID_TOKEN)
        val store = TokenStore(secure = secure, legacy = legacy)

        assertEquals(VALID_TOKEN, store.read())
        assertEquals(0, secure.resets)
        assertEquals(VALID_TOKEN, secure.token)
        assertNull(legacy.token)
    }

    @Test
    fun aFailedSecureWriteIsRetriedAfterReset() {
        val secure = FakeFile(writeSucceeds = false)
        val store = TokenStore(secure = secure, legacy = FakeFile())

        assertTrue(store.write(VALID_TOKEN))
        assertEquals(1, secure.resets)
        assertEquals(VALID_TOKEN, secure.token)
    }

    @Test
    fun anOldPlainTokenIsAdoptedOnceThenWiped() {
        val secure = FakeFile()
        val legacy = FakeFile(VALID_TOKEN)
        val store = TokenStore(secure = secure, legacy = legacy)

        assertEquals(VALID_TOKEN, store.read())
        assertEquals("the encrypted store now holds it", VALID_TOKEN, secure.token)
        assertNull("the plain copy is gone", legacy.token)
    }

    @Test
    fun anOldPlainValueThatIsNotATokenIsWipedNotAdopted() {
        val secure = FakeFile()
        val legacy = FakeFile("Q2lwaGVydGV4dEZyb21UaGVPbGRGaWxl")
        val store = TokenStore(secure = secure, legacy = legacy)

        assertNull(store.read())
        assertNull("the encrypted store stays empty", secure.token)
        assertNull("the remnant is wiped", legacy.token)
    }

    @Test
    fun anOldEncryptedTokenIsMovedToTheNewFile() {
        val secure = FakeFile()
        val oldSecure = FakeFile(VALID_TOKEN)
        val legacy = FakeFile("Q2lwaGVydGV4dEZyb21UaGVPbGRGaWxl")
        val store = TokenStore(secure = secure, legacy = legacy, oldSecure = oldSecure)

        assertEquals(VALID_TOKEN, store.read())
        assertEquals(VALID_TOKEN, secure.token)
        assertNull(oldSecure.token)
        assertNull("the old plaintext remnant is wiped", legacy.token)
    }

    @Test
    fun clearingTakesTheTokenOutOfEveryFile() {
        val secure = FakeFile(VALID_TOKEN)
        val oldSecure = FakeFile(VALID_TOKEN)
        val legacy = FakeFile(VALID_TOKEN)
        val store = TokenStore(secure = secure, legacy = legacy, oldSecure = oldSecure)

        store.clear()
        assertNull(secure.token)
        assertNull(oldSecure.token)
        assertNull(legacy.token)
        assertNull(store.read())
    }

    @Test
    fun tokenShapeRejectsCiphertextAndAcceptsGitHubTokens() {
        assertTrue(looksLikeGitHubToken(VALID_TOKEN))
        assertTrue(looksLikeGitHubToken("gho_1234567890abcdefghijklmnopqrstuvwxyz"))
        assertTrue(looksLikeGitHubToken("github_pat_11ABCDEFG0123456789_abcdefghijklmnop"))
        assertTrue(looksLikeGitHubToken("a".repeat(40)))
        assertFalse(looksLikeGitHubToken("Q2lwaGVydGV4dEZyb21UaGVPbGRGaWxl"))
        assertFalse(looksLikeGitHubToken(""))
    }

    private companion object {
        const val VALID_TOKEN = "ghp_1234567890abcdefghijklmnopqrstuvwxyz"
    }
}
