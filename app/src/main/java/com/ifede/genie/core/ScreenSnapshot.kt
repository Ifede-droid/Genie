package com.ifede.genie.core

data class ScreenElement(
    val id: Int,
    val role: String,
    val label: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val sourcePackage: String? = null,
    val sourceWindowId: String? = null,
    val bounds: ScreenBounds? = null,
    val visible: Boolean = true,
    val enabled: Boolean = true,
    val sensitive: Boolean = false,
    val parentId: Int? = null
)

data class ObservedWindow(
    val windowId: String,
    val type: String,
    val packageName: String?,
    val elementCount: Int
)

data class ScreenSnapshot(
    val observationId: Long,
    val packageName: String?,
    val observedAtMillis: Long,
    val elements: List<ScreenElement>,
    val observedWindows: List<ObservedWindow> = emptyList(),
    val screenWidthPx: Int = 0,
    val screenHeightPx: Int = 0,
    val changeSummary: String? = null,
    val visualFrameAvailable: Boolean = false
)
