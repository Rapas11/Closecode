package com.closecode.ui.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultPackageNameTest {

    @Test
    fun aProjectNameBecomesAReadablePackage() {
        assertEquals("com.closecode.myfirstapp", defaultPackageName("My First App"))
        assertEquals("com.closecode.notes", defaultPackageName("notes"))
    }

    @Test
    fun theBrandIsNotSaidTwice() {
        assertEquals("com.closecode.myproject", defaultPackageName("Closecode"))
        assertEquals("com.closecode.notes", defaultPackageName("Closecode Notes"))
    }

    @Test
    fun aWordThatIsSaidTwiceIsSaidOnce() {
        assertEquals("com.closecode.notesapp", defaultPackageName("Notes App Notes App"))
    }

    @Test
    fun aPartMayNotStartWithADigit() {
        assertEquals("com.closecode.app2024", defaultPackageName("2024"))
        assertEquals("com.closecode.app2024app", defaultPackageName("2024 App"))
    }

    @Test
    fun camelCaseIsBrokenIntoWords() {
        assertEquals("com.closecode.myfirstapp", defaultPackageName("MyFirstApp"))
    }

    @Test
    fun anEmptyNameStillGivesAPackage() {
        assertEquals("com.closecode.myproject", defaultPackageName(""))
        assertEquals("com.closecode.myproject", defaultPackageName("!!!"))
    }

    @Test
    fun theResultIsAPackageNameTheAppAccepts() {
        val pattern = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
        listOf("My First App", "Closecode", "2024", "notes-2", "MyFirstApp").forEach { name ->
            assertTrue(name, pattern.matches(defaultPackageName(name)))
        }
    }
}
