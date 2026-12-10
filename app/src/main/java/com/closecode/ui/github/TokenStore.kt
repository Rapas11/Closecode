package com.closecode.ui.github

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.closecode.debug.DebugLog

/**
 * Where the GitHub access token lives between launches.
 *
 * Keystore-backed encrypted preferences, and nothing else: the token is encrypted at rest, and
 * `android:allowBackup="false"` stops the directory being copied off the device by a backup.
 * The token is never written to a log, an exception message or a repository.
 *
 * The encrypted file has its own name. Older versions shared one file with the plaintext store,
 * which is exactly how a token could be lost or read back as ciphertext. On first read an old
 * encrypted token or an old plaintext token is moved into the new file; a plaintext token is
 * only adopted when it looks like a GitHub token, never when it is a decryption remnant.
 */
class TokenStore internal constructor(
    secure: TokenFile?,
    private val legacy: TokenFile,
    private val oldSecure: TokenFile? = null,
    private val secureFactory: (() -> TokenFile?)? = null,
) {

    // The encrypted store is created on first use, not in the constructor. A process can start
    // before the Keystore is ready; treating that one failure as permanent signed the user out
    // on every launch. Retrying here gives the Keystore another chance.
    private var cachedSecure = secure

    constructor(context: Context) : this(
        secure = null,
        legacy = LegacyTokenFile(context.applicationContext, LEGACY_FILENAME),
        oldSecure = runCatching {
            EncryptedTokenFile(context.applicationContext, LEGACY_FILENAME)
        }.getOrNull(),
        secureFactory = {
            EncryptedTokenFile(context.applicationContext, SECURE_FILENAME)
        },
    )

    private fun secureStore(): TokenFile? {
        cachedSecure?.let { return it }
        val factory = secureFactory ?: return null
        repeat(2) {
            runCatching { factory() }.getOrNull()?.let { store ->
                cachedSecure = store
                return store
            }
        }
        DebugLog.crumb("GITHUB", "secure storage unavailable")
        return null
    }

    /**
     * Reads the encrypted store, retrying once before treating the file as unavailable.
     *
     * [Value.token] is null only when the file was read successfully and holds no token. A
     * [Failed] read is different: it says the encrypted file could not be opened, not that the
     * user signed out. That distinction is what lets the session retry across process startup
     * instead of treating a not-yet-ready Keystore as a disconnected account.
     */
    private fun readSecure(store: TokenFile): SecureRead {
        repeat(2) { attempt ->
            val result = runCatching { store.read() }
            if (result.isSuccess) return SecureRead.Value(result.getOrNull())
            if (attempt == 0) DebugLog.crumb("GITHUB", "secure read failed · retrying")
        }
        // Do not delete the file here. If it is a transient Keystore failure, deleting it would
        // throw away the token; a real repair happens on the next write or sign-in.
        DebugLog.crumb("GITHUB", "secure read failed · kept for repair")
        return SecureRead.Failed
    }

    private fun adopt(store: TokenFile, token: String): Boolean {
        var kept = runCatching { store.write(token) }.getOrDefault(false)
        if (!kept) {
            kept = runCatching {
                store.reset()
                store.write(token)
            }.getOrDefault(false)
            if (kept) DebugLog.crumb("GITHUB", "secure storage repaired")
        }
        return kept
    }

    /**
     * The stored token, or null. A token an older version left behind is moved into the new
     * encrypted store on first read and wiped from the old file. A broken store still signs the
     * user out rather than keeping a plain copy.
     */
    fun read(): String? = when (val result = readResult()) {
        is TokenRead.Found -> result.token
        TokenRead.Missing, TokenRead.Unavailable -> null
    }

    /**
     * The stored token plus the reason it is absent. [TokenRead.Unavailable] means the encrypted
     * file exists but could not be opened yet; callers that can wait should retry instead of
     * showing the user as signed out.
     */
    fun readResult(): TokenRead {
        val secureStore = secureStore()
        if (secureStore == null) {
            runCatching { oldSecure?.clear() }
            if (legacy.read() != null) {
                legacy.clear()
                DebugLog.crumb("GITHUB", "plain token wiped · no secure storage")
            }
            return sessionToken?.let { TokenRead.Found(it) } ?: TokenRead.Unavailable
        }
        val secureRead = readSecure(secureStore)
        if (secureRead is SecureRead.Value) {
            secureRead.token?.let { return TokenRead.Found(it) }
        }

        // The old encrypted store used the same file name as the plaintext store. Read it first
        // so its ciphertext is never mistaken for a token.
        val old = runCatching { oldSecure?.read() }.getOrNull()
        if (old != null && adopt(secureStore, old)) {
            runCatching { oldSecure?.clear() }
            legacy.clear()
            DebugLog.crumb("GITHUB", "old encrypted token moved")
            return TokenRead.Found(old)
        }

        // An older version's plain token. Only a token-shaped value is adopted; anything else is
        // a decryption remnant from the shared file and is wiped.
        val leftover = legacy.read()
        if (leftover != null) {
            val adopted = looksLikeGitHubToken(leftover) && adopt(secureStore, leftover)
            legacy.clear()
            if (adopted) {
                DebugLog.crumb("GITHUB", "old plain token moved")
                return TokenRead.Found(leftover)
            }
            DebugLog.crumb("GITHUB", "old plain token wiped · not adopted")
        }
        sessionToken?.let { return TokenRead.Found(it) }
        return if (secureRead is SecureRead.Value) TokenRead.Missing else TokenRead.Unavailable
    }

    /** Retries [readResult] when the encrypted store is not ready yet. Never blocks on a miss. */
    fun readWithRetry(attempts: Int = 3, pauseMillis: (Int) -> Long = { 40L * (it + 1) }): TokenRead {
        var result = readResult()
        repeat((attempts - 1).coerceAtLeast(0)) { attempt ->
            if (result !is TokenRead.Unavailable) return result
            runCatching { Thread.sleep(pauseMillis(attempt)) }
            result = readResult()
        }
        return result
    }

    /**
     * Stores the token. False means this phone cannot store it securely: the sign-in is good for
     * this session, nothing is written in the clear, and the next launch will ask again.
     */
    fun write(token: String): Boolean {
        // The session copy is the source of truth for the running app. A phone whose Keystore
        // is broken still keeps the sign-in until the process dies, instead of telling every
        // other screen that GitHub is not connected while this one says it is.
        sessionToken = token
        val secureStore = secureStore()
        if (secureStore == null) {
            legacy.clear()
            runCatching { oldSecure?.clear() }
            DebugLog.crumb("GITHUB", "token not stored · no secure storage")
            return false
        }
        val kept = adopt(secureStore, token)
        legacy.clear()
        runCatching { oldSecure?.clear() }
        // A fact for the debug log's GITHUB area — the token itself never gets near it.
        DebugLog.crumb(
            "GITHUB",
            if (kept) "token saved (hidden)" else "token kept for this session only",
        )
        return kept
    }

    fun clear() {
        sessionToken = null
        val secureStore = secureStore()
        runCatching { secureStore?.clear() }
            .onFailure { runCatching { secureStore?.reset() } }
        runCatching { oldSecure?.clear() }
        legacy.clear()
        DebugLog.crumb("GITHUB", "token cleared")
    }
}

/**
 * The token for this process. Every TokenStore shares it, so signing in on one screen is visible
 * on the next even when the Keystore cannot persist it. It dies with the process and is never
 * written anywhere except the encrypted store.
 */
@Volatile
private var sessionToken: String? = null

/** Test hook: the session normally lives as long as the process. */
internal fun resetTokenSessionForTest() {
    sessionToken = null
}

/**
 * GitHub's token prefixes, plus the classic 40-character hex token. This keeps a ciphertext
 * remnant in the old shared preferences file from being adopted as a real sign-in.
 */
internal fun looksLikeGitHubToken(token: String): Boolean =
    GITHUB_TOKEN.matches(token)

private val GITHUB_TOKEN = Regex(
    "^(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|[0-9a-fA-F]{40})$",
)

/** Why a token read ended: found, definitely absent, or the encrypted file was not ready. */
sealed interface TokenRead {
    data class Found(val token: String) : TokenRead
    object Missing : TokenRead
    object Unavailable : TokenRead
}

private sealed interface SecureRead {
    data class Value(val token: String?) : SecureRead
    object Failed : SecureRead
}

/** One file a token can sit in. [TokenStore]'s secure side is null when the Keystore is broken. */
internal interface TokenFile {
    fun read(): String?
    fun write(token: String): Boolean
    fun clear()
    fun reset()
}

/** EncryptedSharedPreferences, keyed by the Android Keystore. Construction throws when it broke. */
internal class EncryptedTokenFile(
    private val context: Context,
    private val filename: String,
) : TokenFile {

    private var prefs: SharedPreferences = createPrefs()

    private fun createPrefs(): SharedPreferences = EncryptedSharedPreferences.create(
        context,
        filename,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    override fun read(): String? = prefs.getString(KEY, null)?.takeIf { it.isNotEmpty() }

    override fun write(token: String): Boolean =
        prefs.edit().putString(KEY, token).commit()

    override fun clear() {
        prefs.edit().remove(KEY).commit()
    }

    override fun reset() {
        runCatching { context.deleteSharedPreferences(filename) }
        prefs = createPrefs()
    }
}

/** The plain preferences of an older version, under its own file name: adopted once, or wiped. */
internal class LegacyTokenFile(
    private val context: Context,
    private val filename: String,
) : TokenFile {

    private val prefs = context.getSharedPreferences(filename, Context.MODE_PRIVATE)

    override fun read(): String? = prefs.getString(KEY, null)?.takeIf { it.isNotEmpty() }

    override fun write(token: String): Boolean =
        prefs.edit().putString(KEY, token).commit()

    override fun clear() {
        prefs.edit().remove(KEY).commit()
    }

    override fun reset() {
        clear()
    }
}

private const val SECURE_FILENAME = "closecode_github_secure"
private const val LEGACY_FILENAME = "closecode_github"
private const val KEY = "access_token"
