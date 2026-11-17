package com.closecode.device

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TapReliabilityTest {

    @Test
    fun aTapLooksTheNodeUpAgainUntilItAppears() = runBlocking {
        var finds = 0

        val result = tapWithRetry(
            find = {
                finds++
                if (finds >= 2) "login" else null
            },
            tap = { true },
            retryDelayMs = 0,
        )

        assertTrue(result.tapped)
        assertEquals(2, result.attempts)
        assertEquals("login", result.value)
    }

    @Test
    fun aRefusedTapIsRetried() = runBlocking {
        var taps = 0

        val result = tapWithRetry(
            find = { "login" },
            tap = {
                taps++
                taps == 2
            },
            retryDelayMs = 0,
        )

        assertTrue(result.tapped)
        assertEquals(2, result.attempts)
    }

    @Test
    fun aTapThatNeverFindsItsNodeReportsEveryAttempt() = runBlocking {
        val result = tapWithRetry<String>(
            find = { null },
            tap = { true },
            retryDelayMs = 0,
        )

        assertFalse(result.tapped)
        assertEquals(3, result.attempts)
        assertNull(result.value)
    }

    @Test
    fun aSuccessfulTapStopsImmediately() = runBlocking {
        var finds = 0

        val result = tapWithRetry(
            find = {
                finds++
                "login"
            },
            tap = { true },
            retryDelayMs = 0,
        )

        assertTrue(result.tapped)
        assertEquals(1, result.attempts)
        assertEquals(1, finds)
    }

    @Test
    fun foregroundWaitReturnsAsSoonAsTheExpectedPackageArrives() {
        var now = 0L
        val seen = listOf("com.other", "com.other", "com.target")
        var index = 0

        val foreground = awaitForeground(
            timeoutMs = 500,
            expected = "com.target",
            pollMs = 100,
            now = { now },
            pause = { now += it },
            foreground = { seen.getOrNull(index++) },
        )

        assertEquals("com.target", foreground)
        assertEquals(200, now)
    }

    @Test
    fun foregroundWaitTimesOutAndReportsWhatWasThere() {
        var now = 0L

        val foreground = awaitForeground(
            timeoutMs = 250,
            expected = "com.target",
            pollMs = 100,
            now = { now },
            pause = { now += it },
            foreground = { "com.other" },
        )

        assertEquals("com.other", foreground)
        assertTrue(now >= 250)
    }

    @Test
    fun aBlankExpectedPackageOnlyWaitsForAnyForeground() {
        val seen = listOf(null, "com.example")
        var index = 0

        val foreground = awaitForeground(
            timeoutMs = 500,
            expected = " ",
            pollMs = 100,
            now = { 0L },
            pause = { },
            foreground = { seen.getOrNull(index++) },
        )

        assertEquals("com.example", foreground)
    }

    @Test
    fun aZeroTimeoutStillReportsTheFirstForegroundRead() {
        val foreground = awaitForeground(
            timeoutMs = 0,
            expected = "com.target",
            now = { 0L },
            pause = { error("must not wait") },
            foreground = { "com.other" },
        )

        assertEquals("com.other", foreground)
    }
}
