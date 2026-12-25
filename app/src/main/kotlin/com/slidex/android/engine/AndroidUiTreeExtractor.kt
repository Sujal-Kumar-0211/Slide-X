package com.slidex.android.engine

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.slidex.core.model.RectBounds
import com.slidex.core.model.ScreenNode
import com.slidex.core.model.ScreenSnapshot

/**
 * Extracts a compact, sanitized UI tree from the active window with safe traversal caps.
 */
object AndroidUiTreeExtractor {

    private const val MAX_NODES = 120
    private const val MAX_DEPTH = 18

    fun capture(
        rootNode: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int,
        ownPackage: String
    ): ScreenSnapshot? {
        if (rootNode == null) return null
        val nodes = mutableListOf<ScreenNode>()
        val activePkg = rootNode.packageName?.toString().orEmpty()
        var nextId = 1

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > MAX_DEPTH || nodes.size >= MAX_NODES) return
            val pkg = node.packageName?.toString().orEmpty()
            // Ignore our own overlay windows so agent doesn't tap its own bubble accidentally
            if (pkg == ownPackage) return

            val rect = Rect()
            try {
                node.getBoundsInScreen(rect)
            } catch (_: Exception) {
                return
            }

            val visible = node.isVisibleToUser &&
                rect.width() > 2 &&
                rect.height() > 2 &&
                rect.bottom > 0 &&
                rect.right > 0 &&
                rect.top < screenHeight &&
                rect.left < screenWidth

            val text = try { node.text?.toString().orEmpty().trim() } catch (_: Exception) { "" }
            val desc = try { node.contentDescription?.toString().orEmpty().trim() } catch (_: Exception) { "" }
            val clickable = try { node.isClickable } catch (_: Exception) { false }
            val editable = try { node.isEditable } catch (_: Exception) { false }
            val scrollable = try { node.isScrollable } catch (_: Exception) { false }
            val focused = try { node.isFocused } catch (_: Exception) { false }

            if (visible && (text.isNotEmpty() || desc.isNotEmpty() || clickable || editable || scrollable || focused)) {
                nodes.add(
                    ScreenNode(
                        id = nextId++,
                        text = text.take(80),
                        contentDesc = desc.take(80),
                        viewId = try { node.viewIdResourceName.orEmpty().substringAfterLast('/') } catch (_: Exception) { "" },
                        className = try { node.className?.toString().orEmpty().substringAfterLast('.') } catch (_: Exception) { "" },
                        packageName = pkg,
                        bounds = RectBounds(rect.left, rect.top, rect.right, rect.bottom),
                        clickable = clickable,
                        editable = editable,
                        scrollable = scrollable,
                        focused = focused
                    )
                )
            }

            val count = try { node.childCount } catch (_: Exception) { 0 }
            for (i in 0 until count) {
                if (nodes.size >= MAX_NODES) break
                val child = try { node.getChild(i) } catch (_: Exception) { null }
                if (child != null) {
                    walk(child, depth + 1)
                }
            }
        }

        walk(rootNode, 0)

        val labeledCount = nodes.count { it.bestLabel.isNotBlank() }
        val isSparse = labeledCount < 4

        return ScreenSnapshot(
            packageName = activePkg,
            activityName = "",
            screenWidth = screenWidth.coerceAtLeast(1),
            screenHeight = screenHeight.coerceAtLeast(1),
            nodes = nodes,
            isTreeSparse = isSparse
        )
    }

    fun findFocusedOrEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        val direct = try { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (_: Exception) { null }
        if (direct != null && direct.isEditable) return direct

        fun search(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > MAX_DEPTH) return null
            if (node.isEditable && node.isVisibleToUser) return node
            val count = try { node.childCount } catch (_: Exception) { 0 }
            for (i in 0 until count) {
                val res = search(try { node.getChild(i) } catch (_: Exception) { null }, depth + 1)
                if (res != null) return res
            }
            return null
        }
        return search(root, 0)
    }
}
