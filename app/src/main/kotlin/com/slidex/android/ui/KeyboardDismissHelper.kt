package com.slidex.android.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * Tracks window bounds and focus state of text fields in the active Compose tree so tapping
 * anywhere outside an input immediately clears focus and closes the soft keyboard, while taps
 * inside any visible input (including cursor positioning or eye toggle icons) stay active.
 */
class TextInputBoundsRegistry {
    private val boundsByKey = LinkedHashMap<Any, Rect>()
    private val focusedKeys = HashSet<Any>()

    fun updateBounds(key: Any, rect: Rect) {
        boundsByKey[key] = rect
    }

    fun updateFocus(key: Any, hasFocus: Boolean) {
        if (hasFocus) {
            focusedKeys.add(key)
        } else {
            focusedKeys.remove(key)
        }
    }

    fun remove(key: Any) {
        boundsByKey.remove(key)
        focusedKeys.remove(key)
    }

    fun hasAnyFocus(): Boolean = focusedKeys.isNotEmpty()

    fun containsWindowPoint(windowPoint: Offset): Boolean {
        for (rect in boundsByKey.values) {
            if (!rect.isEmpty && rect.contains(windowPoint)) {
                return true
            }
        }
        return false
    }
}

val LocalTextInputBoundsRegistry = compositionLocalOf<TextInputBoundsRegistry?> { null }

fun Modifier.registerTextInputBounds(): Modifier = composed {
    val registry = LocalTextInputBoundsRegistry.current ?: return@composed this
    val token = remember { Any() }
    DisposableEffect(registry, token) {
        onDispose { registry.remove(token) }
    }
    this
        .onFocusChanged { state ->
            registry.updateFocus(token, state.hasFocus)
        }
        .onGloballyPositioned { coords ->
            if (coords.isAttached) {
                registry.updateBounds(token, coords.boundsInWindow())
            } else {
                registry.remove(token)
            }
        }
}
