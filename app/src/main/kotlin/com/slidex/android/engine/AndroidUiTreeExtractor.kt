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
    private const val MAX_DEPTH = 28

    private val SENSITIVE_FIELD_REGEX = Regex(
        "(password|passwd|passcode|cvv|cvc|card[_\\s-]?num|upi[_\\s-]?pin|\\botp\\b|verification[_\\s-]?code|security[_\\s-]?code|\\bssn\\b|aadhaar|api[_\\s-]?key|secret[_\\s-]?key|seed[_\\s-]?phrase|recovery[_\\s-]?phrase|private[_\\s-]?key)",
        RegexOption.IGNORE_CASE
    )

    fun capture(
        rootNode: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int,
        ownPackage: String,
        maskSensitiveFields: Boolean = true
    ): ScreenSnapshot? {
        if (rootNode == null) return null
        val nodes = mutableListOf<ScreenNode>()
        val activePkg = try { rootNode.packageName?.toString().orEmpty() } catch (_: Exception) { "" }
        var nextId = 1
        var hasSensitiveInput = false

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > MAX_DEPTH || nodes.size >= MAX_NODES) return
            val pkg = try { node.packageName?.toString().orEmpty() } catch (_: Exception) { return }
            // Ignore our own overlay windows so agent doesn't tap its own overlay accidentally
            if (pkg == ownPackage) return

            val rect = Rect()
            try {
                node.getBoundsInScreen(rect)
            } catch (_: Exception) {
                return
            }

            val isVisibleToUser = try { node.isVisibleToUser } catch (_: Exception) { false }
            val visible = isVisibleToUser &&
                rect.width() > 2 &&
                rect.height() > 2 &&
                rect.bottom > 0 &&
                rect.right > 0 &&
                rect.top < screenHeight &&
                rect.left < screenWidth

            val rawText = try { node.text?.toString().orEmpty().trim() } catch (_: Exception) { "" }
            val desc = try { node.contentDescription?.toString().orEmpty().trim() } catch (_: Exception) { "" }
            val hint = try { node.hintText?.toString().orEmpty().trim() } catch (_: Exception) { "" }
            val viewId = try { node.viewIdResourceName.orEmpty().substringAfterLast('/') } catch (_: Exception) { "" }
            val isPassword = try { node.isPassword } catch (_: Exception) { false }
            val clickable = try { node.isClickable } catch (_: Exception) { false }
            val editable = try { node.isEditable } catch (_: Exception) { false }
            val scrollable = try { node.isScrollable } catch (_: Exception) { false }
            val focused = try { node.isFocused } catch (_: Exception) { false }

            val sensitiveMeta = isPassword ||
                (editable && (SENSITIVE_FIELD_REGEX.containsMatchIn(viewId) ||
                    SENSITIVE_FIELD_REGEX.containsMatchIn(hint) ||
                    SENSITIVE_FIELD_REGEX.containsMatchIn(desc)))
            if (visible && sensitiveMeta) {
                hasSensitiveInput = true
            }

            val safeText = if (sensitiveMeta && maskSensitiveFields && rawText.isNotEmpty() && rawText != hint) {
                "[redacted]"
            } else {
                rawText
            }

            val safeHint = if (sensitiveMeta && maskSensitiveFields) "" else hint.take(48)
            if (visible && (safeText.isNotEmpty() || desc.isNotEmpty() || safeHint.isNotEmpty() || clickable || editable || scrollable || focused)) {
                nodes.add(
                    ScreenNode(
                        id = nextId++,
                        text = safeText.take(80),
                        contentDesc = desc.take(80),
                        viewId = viewId,
                        className = try { node.className?.toString().orEmpty().substringAfterLast('.') } catch (_: Exception) { "" },
                        packageName = pkg,
                        bounds = RectBounds(rect.left, rect.top, rect.right, rect.bottom),
                        clickable = clickable,
                        editable = editable,
                        scrollable = scrollable,
                        focused = focused,
                        isSensitive = sensitiveMeta,
                        hint = safeHint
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
            isTreeSparse = isSparse,
            hasSensitiveInput = hasSensitiveInput
        )
    }

    fun findFocusedOrEditableNode(
        root: AccessibilityNodeInfo?,
        preferredX: Int? = null,
        preferredY: Int? = null
    ): AccessibilityNodeInfo? {
        if (root == null) return null

        val candidates = mutableListOf<AccessibilityNodeInfo>()
        fun collect(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > MAX_DEPTH || candidates.size >= 40) return
            val cls = try { node.className?.toString().orEmpty() } catch (_: Exception) { "" }
            val isEditableClass = cls.endsWith("EditText") ||
                cls.endsWith("AutoCompleteTextView") ||
                cls.endsWith("MultiAutoCompleteTextView")
            val isEditableNode = try {
                node.isEditable || (isEditableClass && node.isEnabled)
            } catch (_: Exception) {
                false
            }
            val visible = try { node.isVisibleToUser } catch (_: Exception) { false }
            if (isEditableNode && visible) {
                val rect = Rect()
                try { node.getBoundsInScreen(rect) } catch (_: Exception) {}
                if (rect.width() > 16 && rect.height() > 12) {
                    candidates.add(node)
                }
            }
            val count = try { node.childCount } catch (_: Exception) { 0 }
            for (i in 0 until count) {
                collect(try { node.getChild(i) } catch (_: Exception) { null }, depth + 1)
            }
        }

        // If explicit coordinates were given, prefer an editable node containing (or nearest to) them
        if (preferredX != null && preferredY != null) {
            collect(root, 0)
            val padded = 28
            val containing = candidates.firstOrNull { node ->
                val r = Rect()
                try { node.getBoundsInScreen(r) } catch (_: Exception) { return@firstOrNull false }
                preferredX in (r.left - padded)..(r.right + padded) &&
                    preferredY in (r.top - padded)..(r.bottom + padded)
            }
            if (containing != null) return containing
        }

        val direct = try { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (_: Exception) { null }
        val directReady = direct != null && try {
            direct.isVisibleToUser && direct.isEditable
        } catch (_: Exception) {
            false
        }
        if (directReady) return direct

        if (candidates.isEmpty()) {
            collect(root, 0)
        }
        if (candidates.isEmpty()) return null

        // Prefer focused editable node, then bottom-most editable (typical chat composer over search bar),
        // or nearest if preferred coordinates were provided.
        if (preferredX != null && preferredY != null) {
            return candidates.minByOrNull { node ->
                val r = Rect()
                try { node.getBoundsInScreen(r) } catch (_: Exception) { return@minByOrNull Int.MAX_VALUE }
                val dx = r.centerX() - preferredX
                val dy = r.centerY() - preferredY
                dx * dx + dy * dy
            }
        }
        return candidates.firstOrNull { try { it.isFocused } catch (_: Exception) { false } }
            ?: candidates.maxByOrNull { node ->
                val r = Rect()
                try {
                    node.getBoundsInScreen(r)
                    r.bottom
                } catch (_: Exception) {
                    Int.MIN_VALUE
                }
            }
    }
}
