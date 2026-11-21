package com.closecode.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember

/**
 * A typed stack of screens for one route.
 *
 * The route's root is whatever it renders when the stack is empty; every [push] adds a screen
 * above it and every [pop] returns to the one below. Back is therefore always the same action
 * no matter how deep the user is: pop, or let the route itself handle it when the stack is
 * empty. A screen never needs its own "open" boolean, and there is no early return that can
 * skip the route's Back handler — the two things that made Back leave Settings for the editor.
 *
 * The list is a snapshot state list, so reads inside composition recompose when it changes.
 */
class ScreenStack<T> {
    private val entries = mutableStateListOf<T>()

    val size: Int get() = entries.size
    val isEmpty: Boolean get() = entries.isEmpty()
    val isNotEmpty: Boolean get() = entries.isNotEmpty()
    val current: T? get() = entries.lastOrNull()
    val depth: Int get() = entries.size

    fun push(screen: T) {
        entries.add(screen)
    }

    /** Replaces the top screen, or pushes it when the stack is empty. */
    fun replaceTop(screen: T) {
        if (entries.isEmpty()) entries.add(screen) else entries[entries.lastIndex] = screen
    }

    /** Removes and returns the top screen, or null when the stack is already empty. */
    fun pop(): T? = if (entries.isEmpty()) null else entries.removeAt(entries.lastIndex)

    fun clear() {
        entries.clear()
    }

    fun contains(screen: T): Boolean = entries.contains(screen)

    fun snapshot(): List<T> = entries.toList()
}

@Composable
fun <T> rememberScreenStack(): ScreenStack<T> = remember { ScreenStack() }
