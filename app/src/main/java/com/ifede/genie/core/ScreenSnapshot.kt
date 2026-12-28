package com.ifede.genie.core

data class ScreenBounds(
    val left: Int, val top: Int, val right: Int, val bottom: Int
) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

data class ScreenElement(
    val id: Int, val role: String, val label: String,
    val clickable: Boolean, val editable: Boolean, val scrollable: Boolean,
    val sourcePackage: String? = null, val sourceWindowId: String? = null,
    val bounds: ScreenBounds? = null
)

data class ObservedWindow(
    val windowId: String, val type: String, val packageName: String?, val elementCount: Int
)

data class ScreenSnapshot(
    val observationId: Long, val packageName: String?, val observedAtMillis: Long,
    val elements: List<ScreenElement>, val observedWindows: List<ObservedWindow> = emptyList(),
    val screenWidth: Int = 0, val screenHeight: Int = 0
)
