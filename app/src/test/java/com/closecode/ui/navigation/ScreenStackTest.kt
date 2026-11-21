package com.closecode.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenStackTest {

    private sealed interface Screen {
        data object Panel : Screen
        data object Category : Screen
        data class Page(val name: String) : Screen
    }

    @Test
    fun aNewStackIsEmpty() {
        val stack = ScreenStack<Screen>()
        assertTrue(stack.isEmpty)
        assertFalse(stack.isNotEmpty)
        assertNull(stack.current)
        assertEquals(0, stack.size)
    }

    @Test
    fun pushAndPopWalkTheStackInOrder() {
        val stack = ScreenStack<Screen>()
        stack.push(Screen.Category)
        stack.push(Screen.Page("native"))
        assertEquals(Screen.Page("native"), stack.current)
        assertEquals(2, stack.depth)
        assertEquals(Screen.Page("native"), stack.pop())
        assertEquals(Screen.Category, stack.current)
        assertEquals(Screen.Category, stack.pop())
        assertTrue(stack.isEmpty)
        assertNull(stack.pop())
    }

    @Test
    fun replaceTopSwapsWithoutGrowing() {
        val stack = ScreenStack<Screen>()
        stack.push(Screen.Page("native"))
        stack.replaceTop(Screen.Page("gradle"))
        assertEquals(1, stack.size)
        assertEquals(Screen.Page("gradle"), stack.current)
    }

    @Test
    fun replaceTopOnAnEmptyStackPushes() {
        val stack = ScreenStack<Screen>()
        stack.replaceTop(Screen.Panel)
        assertEquals(Screen.Panel, stack.current)
    }

    @Test
    fun containsAndSnapshotDescribeTheStack() {
        val stack = ScreenStack<Screen>()
        stack.push(Screen.Category)
        stack.push(Screen.Page("sdk"))
        assertTrue(stack.contains(Screen.Page("sdk")))
        assertFalse(stack.contains(Screen.Page("native")))
        assertEquals(listOf(Screen.Category, Screen.Page("sdk")), stack.snapshot())
        stack.clear()
        assertTrue(stack.isEmpty)
    }
}
