package com.closecode.device.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutomationTargetsTest {

    @Test
    fun aSelectedTargetRoundTripsThroughItsStoredJson() {
        val target = AutomationTarget(
            packageName = "com.example.shop",
            label = "Shop",
            projectPackage = "com.example.shop",
            selectedAt = 1234L,
        )

        assertEquals(target, AutomationTargets.decodeTarget(AutomationTargets.encodeTarget(target)))
    }

    @Test
    fun aMissingOrEmptyProjectPackageDecodesAsUnset() {
        val raw = """{"package":"com.example.shop","label":"Shop","projectPackage":""}"""

        val target = AutomationTargets.decodeTarget(raw)

        assertEquals("com.example.shop", target?.packageName)
        assertEquals("Shop", target?.label)
        assertNull(target?.projectPackage)
        assertEquals(0L, target?.selectedAt)
    }

    @Test
    fun aStoredTargetWithoutAPackageIsIgnored() {
        assertNull(AutomationTargets.decodeTarget("""{"package":"","label":"Broken"}"""))
        assertNull(AutomationTargets.decodeTarget("""{"package":"   "}"""))
    }

    @Test
    fun malformedStoredJsonIsIgnoredInsteadOfCrashing() {
        assertNull(AutomationTargets.decodeTarget("not json"))
        assertNull(AutomationTargets.decodeTarget("[]"))
    }

    @Test
    fun aTargetLabelFallsBackToItsPackageName() {
        val target = AutomationTargets.decodeTarget("""{"package":"com.example.shop"}""")

        assertEquals("com.example.shop", target?.label)
    }

    @Test
    fun aPendingRequestRoundTripsAndFallsBackToItsProjectIdAsName() {
        val request = TargetRequest(
            projectId = "project-1",
            projectName = "My app",
            suggestedPackage = "com.example.shop",
        )

        assertEquals(
            request,
            AutomationTargets.decodeRequest(AutomationTargets.encodeRequest(request)),
        )
        assertEquals(
            "project-1",
            AutomationTargets.decodeRequest("""{"projectId":"project-1"}""")?.projectName,
        )
    }

    @Test
    fun aPendingRequestWithoutAProjectIdIsIgnored() {
        assertNull(AutomationTargets.decodeRequest("""{"projectName":"My app"}"""))
        assertNull(AutomationTargets.decodeRequest("{}"))
        assertNull(AutomationTargets.decodeRequest("not json"))
    }
}
