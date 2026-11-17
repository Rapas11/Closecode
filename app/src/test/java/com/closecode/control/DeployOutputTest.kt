package com.closecode.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeployOutputTest {
    @Test
    fun theTailIsKeptAndOldOutputIsDropped() {
        val output = BoundedDeployOutput(limit = 10)
        output.append("0123456789")

        assertEquals("123456789\n", output.snapshot())
        assertTrue(output.truncated)
    }

    @Test
    fun shortOutputIsNotMarkedTruncated() {
        val output = BoundedDeployOutput(limit = 100)
        output.append("sending incremental file list")
        output.append("done")

        assertEquals("sending incremental file list\ndone\n", output.snapshot())
        assertFalse(output.truncated)
    }
}
