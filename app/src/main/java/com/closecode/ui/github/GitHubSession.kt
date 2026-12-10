package com.closecode.ui.github

import android.content.Context
import com.closecode.debug.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What every GitHub surface shows. [checking] is true until the encrypted store has answered or
 * the account has been verified; it lets the UI say "Checking" instead of "Sign in" during the
 * short window where the Keystore is not ready yet.
 */
data class GitHubSessionState(
    val checking: Boolean = true,
    val token: String? = null,
    val login: String? = null,
    val authExpired: Boolean = false,
    val storageUnavailable: Boolean = false,
) {
    val signedIn: Boolean get() = token != null
}

/** The last GitHub login, kept outside the encrypted token so it can label an offline session. */
internal interface GitHubAccountStore {
    fun login(): String?
    fun save(login: String)
    fun clear()
}

internal class PrefsGitHubAccountStore(context: Context) : GitHubAccountStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun login(): String? =
        prefs.getString(KEY_LOGIN, null)?.takeIf { it.isNotBlank() }

    override fun save(login: String) {
        if (login.isBlank()) return
        prefs.edit().putString(KEY_LOGIN, login).commit()
    }

    override fun clear() {
        prefs.edit().remove(KEY_LOGIN).commit()
    }

    private companion object {
        const val PREFS_NAME = "closecode_github_account"
        const val KEY_LOGIN = "login"
    }
}

/**
 * One shared answer to "is GitHub connected?".
 *
 * The token store can be temporarily unavailable while Android is still unlocking the Keystore.
 * This session retries that read, and it keeps a valid token through a network failure. Only a
 * definite missing token or GitHub's own 401 signs the user out. The account name is cached so an
 * offline launch still says which account is connected.
 */
class GitHubSession internal constructor(
    private val tokenStore: TokenStore,
    private val accounts: GitHubAccountStore,
    private val verify: (String) -> Result<GitHubUser>,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val retries: Int = 3,
) {
    private val _state = MutableStateFlow(GitHubSessionState())
    val state: StateFlow<GitHubSessionState> = _state.asStateFlow()

    private val gate = Mutex()
    private var loaded = false
    private var generation = 0

    /** Loads once per process; [force] re-checks the token and account on demand. */
    suspend fun ensure(force: Boolean = false) {
        val mine = gate.withLock {
            if (!force && loaded) return@withLock null
            loaded = true
            ++generation
        } ?: return
        load(mine)
    }

    /** Called after the Device Flow hands a token to the app. */
    suspend fun signIn(token: String): Boolean {
        val mine = gate.withLock {
            loaded = true
            ++generation
        }
        val cached = withContext(Dispatchers.IO) { accounts.login() }
        val stored = withContext(Dispatchers.IO) { tokenStore.write(token) }
        _state.value = GitHubSessionState(checking = true, token = token, login = cached)
        val verified = withContext(Dispatchers.IO) { verify(token) }
        applyVerification(mine, token, cached, verified)
        return stored
    }

    /** An explicit sign-out from any screen. */
    suspend fun signOut() {
        gate.withLock {
            loaded = true
            ++generation
        }
        withContext(Dispatchers.IO) {
            tokenStore.clear()
            accounts.clear()
        }
        _state.value = GitHubSessionState(checking = false)
        DebugLog.crumb("GITHUB", "session signed out")
    }

    private suspend fun load(mine: Int) {
        val cached = withContext(Dispatchers.IO) { accounts.login() }
        var result = withContext(Dispatchers.IO) { tokenStore.readResult() }
        var wait = FIRST_RETRY_MS
        var attempt = 0
        while (result is TokenRead.Unavailable && attempt < retries) {
            DebugLog.crumb("GITHUB", "session waiting for secure storage")
            sleeper(wait)
            wait = (wait * 2).coerceAtMost(MAX_RETRY_MS)
            result = withContext(Dispatchers.IO) { tokenStore.readResult() }
            attempt++
        }
        if (mine != generation) return

        when (result) {
            TokenRead.Missing -> {
                if (cached != null) withContext(Dispatchers.IO) { accounts.clear() }
                _state.value = GitHubSessionState(checking = false)
            }

            TokenRead.Unavailable -> {
                _state.value = GitHubSessionState(
                    checking = false,
                    login = cached,
                    storageUnavailable = true,
                )
                DebugLog.crumb("GITHUB", "session signed out · secure storage unavailable")
            }

            is TokenRead.Found -> {
                _state.value = GitHubSessionState(checking = true, token = result.token, login = cached)
                val verified = withContext(Dispatchers.IO) { verify(result.token) }
                applyVerification(mine, result.token, cached, verified)
            }
        }
    }

    private suspend fun applyVerification(
        mine: Int,
        token: String,
        cached: String?,
        verified: Result<GitHubUser>,
    ) {
        if (mine != generation) return
        verified.fold(
            onSuccess = { user ->
                withContext(Dispatchers.IO) { accounts.save(user.login) }
                if (mine == generation) {
                    _state.value = GitHubSessionState(
                        checking = false,
                        token = token,
                        login = user.login,
                    )
                }
            },
            onFailure = { error ->
                if ((error as? GitHubException)?.code == 401) {
                    withContext(Dispatchers.IO) {
                        tokenStore.clear()
                        accounts.clear()
                    }
                    if (mine == generation) {
                        _state.value = GitHubSessionState(
                            checking = false,
                            authExpired = true,
                        )
                    }
                    DebugLog.crumb("GITHUB", "session signed out · token rejected")
                } else {
                    if (mine == generation) {
                        _state.value = GitHubSessionState(
                            checking = false,
                            token = token,
                            login = cached,
                        )
                    }
                    DebugLog.crumb("GITHUB", "account check failed · keeping token")
                }
            },
        )
    }

    private companion object {
        const val FIRST_RETRY_MS = 70L
        const val MAX_RETRY_MS = 600L
    }
}

/** The process-wide session every screen shares. */
object GitHubSessionProvider {
    @Volatile
    private var shared: GitHubSession? = null

    fun of(context: Context): GitHubSession {
        shared?.let { return it }
        return synchronized(this) {
            shared ?: GitHubSession(
                tokenStore = TokenStore(context.applicationContext),
                accounts = PrefsGitHubAccountStore(context.applicationContext),
                verify = { token -> GitHubClient().currentUser(token) },
            ).also { shared = it }
        }
    }

    internal fun resetForTest() {
        synchronized(this) { shared = null }
    }
}
