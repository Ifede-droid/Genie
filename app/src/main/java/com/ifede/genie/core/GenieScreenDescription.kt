package com.ifede.genie.core

data class ScreenBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

/** Compact model-readable screen format. Coordinates are normalized to 0..1000. */
object GenieScreenDescription {
    const val VERSION = 2
    private const val MAX_COORD = 1000

    fun describe(snapshot: ScreenSnapshot, limit: Int = 100): String = buildString {
        append("GSDL_VERSION: ").append(VERSION)
        append("\nAPP: ").append(snapshot.packageName ?: "unknown")
        append("\nSCREEN: ").append(snapshot.screenWidthPx).append('x').append(snapshot.screenHeightPx)
        append("\nOBSERVATION: ").append(snapshot.observationId)
        append("\nVISUAL_FRAME: ").append(if (snapshot.visualFrameAvailable) "AVAILABLE" else "UNAVAILABLE")
        append("\nWINDOWS: ").append(snapshot.observedWindows.size)
        append("\nSTATE: ").append(inferState(snapshot))
        snapshot.changeSummary?.takeIf { it.isNotBlank() }?.let {
            append("\nCHANGES_SINCE_LAST_OBSERVATION: ").append(it)
        }
        val allFocusedElements = focusedElements(snapshot)
        // Keep the most useful actionable controls in the compact model context.
        // Preserve original IDs; sorting changes presentation order only.
        val prioritized = allFocusedElements.sortedWith(
            compareByDescending<ScreenElement> { it.visible && it.enabled }
                .thenByDescending { it.clickable || it.editable || it.scrollable }
                .thenBy { it.bounds?.top ?: Int.MAX_VALUE }
                .thenBy { it.id }
        )
        val elements = prioritized.take(limit)
        val includedIds = elements.map { it.id }.toSet()
        append("\nELEMENTS: ").append(elements.size)
        elements.forEach { element ->
            append("\nE").append(element.id)
                .append(" TYPE=").append(normalizeRole(element.role))
                .append(" TEXT=\"").append(safe(element.label)).append('"')
            element.bounds?.let { bounds ->
                val b = normalize(bounds, snapshot.screenWidthPx, snapshot.screenHeightPx)
                append(" B=").append(b.left).append(',').append(b.top).append(',').append(b.right).append(',').append(b.bottom)
                append(" C=").append((b.left + b.right) / 2).append(',').append((b.top + b.bottom) / 2)
                append(" POS=").append(position(b))
            }
            append(" ACTIONS=").append(actions(element))
                .append(" ORIGIN=ACCESSIBILITY")
                .append(" CONFIDENCE=").append(confidence(element))
            element.parentId?.takeIf { it in includedIds }?.let { append(" PARENT=E").append(it) }
            if (!element.visible) append(" VISIBLE=NO")
            if (!element.enabled) append(" ENABLED=NO")
        }
        if (allFocusedElements.size > limit) append("\nTRUNCATED: ").append(allFocusedElements.size - limit)
    }

    fun diff(previous: ScreenSnapshot?, current: ScreenSnapshot, limit: Int = 18): String {
        if (previous == null) return "INITIAL_SCREEN " + (current.packageName ?: "unknown")
        if (previous.packageName != current.packageName) {
            return "APP_CHANGED " + (previous.packageName ?: "unknown") + " -> " + (current.packageName ?: "unknown")
        }
        val oldElements = focusedElements(previous)
        val freshElements = focusedElements(current)
        val old = oldElements.associateBy { signature(it) }
        val fresh = freshElements.associateBy { signature(it) }
        val added = fresh.keys - old.keys
        val removed = old.keys - fresh.keys
        val changes = mutableListOf<String>()
        added.take(limit).forEach { key -> fresh[key]?.let { changes += "ADDED " + shortElement(it) } }
        removed.take((limit - changes.size).coerceAtLeast(0)).forEach { key ->
            old[key]?.let { changes += "REMOVED " + shortElement(it) }
        }
        return if (changes.isEmpty()) "NO_RELEVANT_ELEMENT_CHANGE" else changes.joinToString("; ")
    }

    private fun focusedElements(snapshot: ScreenSnapshot): List<ScreenElement> {
        val app = snapshot.packageName ?: return emptyList()
        val appWindows = snapshot.observedWindows
            .filter { it.type == "APPLICATION" && it.packageName == app }
            .map { it.windowId }.toSet()
        return if (appWindows.isEmpty()) emptyList()
            else snapshot.elements.filter { it.sourceWindowId in appWindows }
    }

    private fun normalize(b: ScreenBounds, width: Int, height: Int): ScreenBounds {
        if (width <= 0 || height <= 0) return b
        fun x(value: Int) = ((value.toLong() * MAX_COORD) / width).toInt().coerceIn(0, MAX_COORD)
        fun y(value: Int) = ((value.toLong() * MAX_COORD) / height).toInt().coerceIn(0, MAX_COORD)
        return ScreenBounds(x(b.left), y(b.top), x(b.right), y(b.bottom))
    }

    private fun position(b: ScreenBounds): String {
        val x = (b.left + b.right) / 2
        val y = (b.top + b.bottom) / 2
        val vertical = when { y < 333 -> "TOP"; y > 666 -> "BOTTOM"; else -> "MIDDLE" }
        val horizontal = when { x < 333 -> "LEFT"; x > 666 -> "RIGHT"; else -> "CENTER" }
        return vertical + "_" + horizontal
    }

    private fun inferState(snapshot: ScreenSnapshot): String {
        val text = focusedElements(snapshot).joinToString(" ") { it.label }.lowercase()
        return when {
            text.contains("search results") -> "SEARCH_RESULTS"
            focusedElements(snapshot).any { it.role == "input" && it.label.isBlank() } -> "INPUT_READY"
            focusedElements(snapshot).any { it.role == "scrollable" } -> "CONTENT"
            else -> "VISIBLE_UI"
        }
    }

    private fun normalizeRole(role: String): String = when (role.lowercase()) {
        "input", "edittext" -> "INPUT"
        "scrollable", "scroll_area" -> "SCROLL_AREA"
        "checkable", "checkbox", "switch" -> "CONTROL"
        "button" -> "BUTTON"
        "image", "icon" -> role.uppercase()
        else -> "TEXT"
    }

    private fun confidence(element: ScreenElement): String = when {
        !element.visible || !element.enabled -> "LOW"
        element.label.isBlank() || element.bounds == null -> "MEDIUM"
        else -> "HIGH"
    }

    private fun actions(element: ScreenElement): String = buildList {
        if (element.clickable) add("TAP")
        if (element.editable) add("TYPE")
        if (element.scrollable) add("SCROLL")
    }.joinToString(",").ifBlank { "NONE" }

    private fun safe(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ").take(120)

    private fun signature(element: ScreenElement): String =
        listOf(element.role, element.label, element.bounds?.toString().orEmpty(),
            element.clickable.toString(), element.editable.toString(), element.scrollable.toString(),
            element.visible.toString(), element.enabled.toString(), element.sensitive.toString(),
            element.parentId?.toString().orEmpty()).joinToString("|")

    private fun shortElement(element: ScreenElement): String =
        normalizeRole(element.role) + "#" + element.id + ":" + safe(element.label).ifBlank { "unlabelled" }
}
