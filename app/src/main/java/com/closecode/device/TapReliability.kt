package com.closecode.device

import kotlinx.coroutines.delay

internal data class TapResult<T>(
    val tapped: Boolean,
    val attempts: Int,
    val value: T?,
)

/**
 * A tap can land while an activity is still replacing the previous window. Look the node up
 * again on each attempt, and report how many attempts it took so a failure is diagnosable.
 */
internal suspend fun <T> tapWithRetry(
    find: () -> T?,
    tap: suspend (T) -> Boolean,
    maxAttempts: Int = 3,
    retryDelayMs: Long = 150L,
): TapResult<T> {
    val attempts = maxAttempts.coerceAtLeast(1)
    var last: T? = null
    for (attempt in 1..attempts) {
        val found = find()
        if (found != null) {
            last = found
            if (tap(found)) return TapResult(tapped = true, attempts = attempt, value = found)
        }
        if (attempt < attempts) delay(retryDelayMs.coerceAtLeast(0))
    }
    return TapResult(tapped = false, attempts = attempts, value = last)
}

/**
 * Waits until the foreground package is known, or until it is [expected]. A null [expected]
 * means "any package is fine"; the caller can still report what it saw.
 */
internal fun awaitForeground(
    timeoutMs: Long,
    expected: String? = null,
    pollMs: Long = 100L,
    now: () -> Long = System::currentTimeMillis,
    pause: (Long) -> Unit = { Thread.sleep(it) },
    foreground: () -> String?,
): String? {
    val wanted = expected?.takeIf { it.isNotBlank() }
    val deadline = now() + timeoutMs.coerceAtLeast(0)
    var current = foreground()
    while (!foregroundMatches(current, wanted)) {
        if (now() >= deadline) break
        pause(pollMs.coerceAtLeast(1))
        current = foreground()
    }
    return current
}

private fun foregroundMatches(current: String?, expected: String?): Boolean =
    !current.isNullOrBlank() && (expected == null || current == expected)
