package com.closecode.device.control

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeviceControlTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun capabilityNamesAreNormalised() {
        assertEquals("ui-automation", ConsentStore.normalize("ui"))
        assertEquals("files", ConsentStore.normalize("storage"))
        assertEquals("shell", ConsentStore.normalize("exec"))
        assertEquals("notifications", ConsentStore.normalize("notify"))
        assertEquals("secrets", ConsentStore.normalize("vault"))
        assertEquals(null, ConsentStore.normalize("root"))
    }

    @Test
    fun clipboardArgumentsAcceptSetAndBareText() {
        assertEquals("hello world", DeviceControl.clipboardText(listOf("set", "hello", "world")))
        assertEquals("hello", DeviceControl.clipboardText(listOf("hello")))
        assertEquals(null, DeviceControl.clipboardText(listOf("get")))
        assertEquals(null, DeviceControl.clipboardText(listOf("set")))
        assertEquals(null, DeviceControl.clipboardText(emptyList()))
    }

    @Test
    fun sensitivePackagesAreProtectedByDefault() {
        assertTrue(DeviceControl.isProtected("com.example.bank"))
        assertTrue(DeviceControl.isProtected("com.auth.authenticator"))
        assertTrue(DeviceControl.isProtected("com.example.passwordmanager"))
        assertFalse(DeviceControl.isProtected("com.closecode"))
    }

    @Test
    fun aPathInsideTheSharedFolderIsAccepted() {
        val root = tmp.newFolder("shared")
        val inside = File(root, "notes.txt").apply { writeText("hello") }

        val result = DeviceControl.resolveShared(root, "notes.txt")

        assertTrue(result is DeviceControl.SharedPath.Ok)
        assertEquals(inside.canonicalFile, (result as DeviceControl.SharedPath.Ok).file)
    }

    @Test
    fun aPathOutsideTheSharedFolderIsReportedByName() {
        val root = tmp.newFolder("shared")

        val result = DeviceControl.resolveShared(root, "../secret.txt")

        assertTrue(result is DeviceControl.SharedPath.Outside)
        val json = DeviceControl.sharedPathError(
            root,
            "usage: closecode files read <path>",
            result,
        )
        assertEquals("outside_root", json.get("code").asString)
        assertTrue(json.get("error").asString.contains("../secret.txt"))
        assertTrue(json.get("error").asString.contains(root.absolutePath))
        assertEquals(root.absolutePath, json.get("root").asString)
    }

    @Test
    fun uninstallDoesNotClaimSuccessWhileAndroidWaitsForTheUser() {
        val json = DeviceControl.uninstallNeedsUser("com.example.app")

        assertFalse(json.get("ok").asBoolean)
        assertEquals("needs_user", json.get("code").asString)
        assertTrue(json.get("needsUser").asBoolean)
        assertEquals("com.example.app", json.get("package").asString)
        assertTrue(json.get("error").asString.contains("uninstall confirmation"))
    }

    @Test
    fun aMissingArgumentIsUsageButAMissingFileIsNotFound() {
        val root = tmp.newFolder("shared")

        val missing = DeviceControl.resolveShared(root, null)
        assertEquals(DeviceControl.SharedPath.Missing, missing)
        assertEquals(
            "usage",
            DeviceControl.sharedPathError(root, "usage: closecode files read <path>", missing)
                .get("code").asString,
        )
        assertFalse(File(root, "gone.txt").exists())
    }
}
