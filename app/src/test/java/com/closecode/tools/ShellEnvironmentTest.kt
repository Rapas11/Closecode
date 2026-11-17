package com.closecode.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ShellEnvironmentTest {

    @Test
    fun androidRuntimeVariablesAreCopiedForPmAmAndContent() {
        val environment = linkedMapOf<String, String>()

        ShellEnvironment.applySystemEnvironment(
            environment,
            mapOf(
                "PATH" to "/system/bin:/vendor/bin",
                "ANDROID_ROOT" to "/system",
                "ANDROID_DATA" to "/data",
                "BOOTCLASSPATH" to "/apex/com.android.art/javalib/core-oj.jar",
            ),
        )

        assertEquals("/system/bin:/vendor/bin", environment["PATH"])
        assertEquals("/system", environment["ANDROID_ROOT"])
        assertEquals("/data", environment["ANDROID_DATA"])
        assertEquals("/apex/com.android.art/javalib/core-oj.jar", environment["BOOTCLASSPATH"])
    }

    @Test
    fun callerValuesWinOverTheInheritedProcess() {
        val environment = linkedMapOf("ANDROID_DATA" to "/custom/data")

        ShellEnvironment.applySystemEnvironment(
            environment,
            mapOf("ANDROID_DATA" to "/data"),
        )

        assertEquals("/custom/data", environment["ANDROID_DATA"])
    }

    @Test
    fun standardAndroidPathsAreAddedWhenTheProcessHasNone() {
        val environment = linkedMapOf<String, String>()

        ShellEnvironment.applySystemEnvironment(environment, emptyMap())

        assertEquals("/system", environment["ANDROID_ROOT"])
        assertEquals("/data", environment["ANDROID_DATA"])
        assertEquals("/apex/com.android.runtime", environment["ANDROID_RUNTIME_ROOT"])
        assertEquals("/storage", environment["ANDROID_STORAGE"])
        assertNull(environment["BOOTCLASSPATH"])
    }

    @Test
    fun aBlankInheritedValueFallsBackInsteadOfOverridingWithNothing() {
        val environment = linkedMapOf<String, String>()

        ShellEnvironment.applySystemEnvironment(
            environment,
            mapOf("ANDROID_ROOT" to "   "),
        )

        assertEquals("/system", environment["ANDROID_ROOT"])
    }

    @Test
    fun unrelatedProcessVariablesAreNotLeakedIntoTheShell() {
        val environment = linkedMapOf<String, String>()

        ShellEnvironment.applySystemEnvironment(
            environment,
            mapOf("SECRET_TOKEN" to "do-not-copy"),
        )

        assertFalse(environment.containsKey("SECRET_TOKEN"))
    }
}
