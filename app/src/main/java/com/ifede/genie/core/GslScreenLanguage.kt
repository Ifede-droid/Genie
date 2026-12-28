package com.ifede.genie.core

import kotlin.math.max
import kotlin.math.min

/**
 * GSL 1.0: compact, model-independent screen description.
 *
 * This first adapter describes evidence exposed by Android Accessibility. It never
 * fabricates visual/OCR evidence: unavailable visual properties are explicitly marked.
 */
object GslScreenLanguage {
    const val VERSION = "GSL/1.0"

    fun encode(snapshot: ScreenSnapshot, focusedElements: List<ScreenElement>): String {
        val width = snapshot.screenWidth.coerceAtLeast(1)
        val height = snapshot.screenHeight.coerceAtLeast(1)
        val objects = focusedElements.take(MAX_OBJECTS).map { element ->
            val bounds = element.bounds
            val normalized = bounds?.let {
                val left = (it.left.toFloat() / width).coerceIn(0f, 1f)
                val top = (it.top.toFloat() / height).coerceIn(0f, 1f)
                val right = (it.right.toFloat() / width).coerceIn(left, 1f)
                val bottom = (it.bottom.toFloat() / height).coerceIn(top, 1f)
                NormalizedBounds(left, top, right, bottom)
            }
            GslObject(
                id = element.id,
                role = element.role,
                label = element.label.take(MAX_LABEL_LENGTH),
                bounds = normalized,
                clickable = element.clickable,
                editable = element.editable,
                scrollable = element.scrollable,
                confidence = when {
                    element.label.isNotBlank() && (element.clickable || element.editable || element.scrollable) -> 0.98f
                    element.label.isNotBlank() -> 0.92f
                    normalized != null -> 0.55f
                    else -> 0.25f
                },
                evidence = if (element.label.isNotBlank()) "accessibility_label+node_state+geometry"
                    else "accessibility_node_state+geometry"
            )
        }
        return buildString {
            appendLine("$VERSION")
            appendLine("SCREEN app=${safe(snapshot.packageName ?: "unknown")} size=${width}x${height} observedAt=${snapshot.observedAtMillis}")
            appendLine("PERCEPTION accessibility=available ocr=not_available screenshot=not_available")
            appendLine("OBJECTS count=${objects.size}")
            objects.forEach { item ->
                append("O").append(item.id)
                    .append(" role=").append(item.role)
                    .append(" label=").append(quoted(item.label))
                    .append(" bounds=").append(item.bounds?.asText() ?: "unknown")
                    .append(" state=").append(
                        listOfNotNull(
                            if (item.clickable) "clickable" else null,
                            if (item.editable) "editable" else null,
                            if (item.scrollable) "scrollable" else null
                        ).joinToString(",").ifBlank { "static" }
                    )
                    .append(" confidence=").append("%.2f".format(java.util.Locale.US, item.confidence))
                    .append(" evidence=").append(item.evidence)
                    .appendLine()
            }
            appendLine("RELATIONS are inferred only from object bounds; no visual meaning is invented.")
            appendLine("COORDINATES normalized to [0,1], origin=top-left, x=right, y=down.")
        }
    }

    fun nearestObject(snapshot: ScreenSnapshot, x: Float, y: Float): ScreenElement? {
        if (snapshot.screenWidth <= 0 || snapshot.screenHeight <= 0) return null
        val px = x * snapshot.screenWidth
        val py = y * snapshot.screenHeight
        val focusedWindows = snapshot.observedWindows
            .filter { it.type == "APPLICATION" && it.packageName == snapshot.packageName }
            .map { it.windowId }.toSet()
        return snapshot.elements.asSequence()
            .filter {
                it.sourcePackage == snapshot.packageName &&
                    it.sourceWindowId != null && it.sourceWindowId in focusedWindows &&
                    it.bounds != null && (it.clickable || it.editable || it.scrollable)
            }
            .mapNotNull { element ->
                val b = element.bounds ?: return@mapNotNull null
                val dx = when {
                    px < b.left -> (b.left - px).toDouble()
                    px > b.right -> (px - b.right).toDouble()
                    else -> 0.0
                }
                val dy = when {
                    py < b.top -> (b.top - py).toDouble()
                    py > b.bottom -> (py - b.bottom).toDouble()
                    else -> 0.0
                }
                val distance = kotlin.math.sqrt(dx * dx + dy * dy)
                if (distance <= max(24.0, min(snapshot.screenWidth, snapshot.screenHeight) * 0.035)) {
                    element to distance
                } else null
            }
            .minByOrNull { it.second }?.first
    }

    private fun quoted(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", " ").replace("\r", " ") + "\""

    private fun safe(value: String): String = value.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private data class NormalizedBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun asText(): String = "[${fmt(left)},${fmt(top)},${fmt(right)},${fmt(bottom)}]"
        private fun fmt(value: Float) = "%.3f".format(java.util.Locale.US, value)
    }

    private data class GslObject(
        val id: Int, val role: String, val label: String, val bounds: NormalizedBounds?,
        val clickable: Boolean, val editable: Boolean, val scrollable: Boolean,
        val confidence: Float, val evidence: String
    )

    private const val MAX_OBJECTS = 180
    private const val MAX_LABEL_LENGTH = 120
}
