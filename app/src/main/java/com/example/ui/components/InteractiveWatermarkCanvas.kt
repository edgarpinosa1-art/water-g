package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.engine.inpaint.NormalizedBox
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private enum class DragTarget {
    NONE,
    MOVE_BOX,
    HANDLE_TL,
    HANDLE_TR,
    HANDLE_BL,
    HANDLE_BR,
    HANDLE_TOP,
    HANDLE_BOTTOM,
    HANDLE_LEFT,
    HANDLE_RIGHT
}

/**
 * Fully responsive, aspect-ratio-preserving canvas for ANY image/video resolution.
 * Supports smooth dragging, 8-handle resizing (corners + edges), multiple boxes,
 * and Before/After split comparison slider.
 */
@Composable
fun InteractiveWatermarkCanvas(
    originalBitmap: android.graphics.Bitmap,
    processedBitmap: android.graphics.Bitmap?,
    boxes: List<NormalizedBox>,
    selectedBoxId: String?,
    showBeforeAfterSlider: Boolean,
    onBoxUpdated: (NormalizedBox) -> Unit,
    onBoxSelected: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val density = LocalDensity.current
    val handleHitRadiusPx = with(density) { 24.dp.toPx() }
    val minBoxFraction = 0.04f

    var splitFraction by remember { mutableFloatStateOf(0.5f) }
    var activeDragBoxId by remember { mutableStateOf<String?>(null) }

    val latestBoxes by rememberUpdatedState(boxes)
    val latestSelectedId by rememberUpdatedState(selectedBoxId)

    val originalImageBitmap = remember(originalBitmap) { originalBitmap.asImageBitmap() }
    val processedImageBitmap = remember(processedBitmap) { processedBitmap?.asImageBitmap() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF07090E))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(18.dp)),
        contentAlignment = Alignment.Center
    ) {
        val availW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val availH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val imgW = originalBitmap.width.toFloat().coerceAtLeast(1f)
        val imgH = originalBitmap.height.toFloat().coerceAtLeast(1f)

        val scale = min(availW / imgW, availH / imgH)
        val renderW = (imgW * scale).roundToInt().coerceAtLeast(1)
        val renderH = (imgH * scale).roundToInt().coerceAtLeast(1)
        val renderWdp = with(density) { renderW.toDp() }
        val renderHdp = with(density) { renderH.toDp() }

        Box(
            modifier = Modifier
                .size(width = renderWdp, height = renderHdp)
                .clipToBounds()
                .testTag("watermark_media_canvas")
        ) {
            // Base layer: Original (or Before/After Split)
            if (showBeforeAfterSlider && processedImageBitmap != null) {
                // Full "After" image underneath
                Image(
                    bitmap = processedImageBitmap,
                    contentDescription = "Cleaned media preview",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize()
                )
                // Clipped "Before" image on the left of splitFraction
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(renderW) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                splitFraction = (down.position.x / renderW.toFloat()).coerceIn(0.03f, 0.97f)
                                drag(down.id) { change ->
                                    change.consume()
                                    splitFraction = (change.position.x / renderW.toFloat()).coerceIn(0.03f, 0.97f)
                                }
                            }
                        }
                ) {
                    val splitX = size.width * splitFraction
                    clipRect(left = 0f, top = 0f, right = splitX, bottom = size.height) {
                        drawImage(
                            image = originalImageBitmap,
                            dstSize = androidx.compose.ui.unit.IntSize(
                                size.width.roundToInt(),
                                size.height.roundToInt()
                            )
                        )
                    }
                    // Crisp split curtain line
                    drawLine(
                        color = Color.White,
                        start = Offset(splitX, 0f),
                        end = Offset(splitX, size.height),
                        strokeWidth = 3.dp.toPx()
                    )
                    drawCircle(
                        color = primaryColor,
                        radius = 18.dp.toPx(),
                        center = Offset(splitX, size.height * 0.5f)
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 18.dp.toPx(),
                        center = Offset(splitX, size.height * 0.5f),
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                }

                // Before / After floating tags
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = "BEFORE",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Surface(
                        color = secondaryColor.copy(alpha = 0.9f),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CompareArrows,
                                contentDescription = "Drag to compare",
                                tint = Color(0xFF00281B),
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "AFTER",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF00281B)
                            )
                        }
                    }
                }
            } else {
                // Standard Editing View: Original (or processed preview if user toggled) + Interactive Drag/Resize Boxes
                Image(
                    bitmap = processedImageBitmap ?: originalImageBitmap,
                    contentDescription = "Media workspace",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize()
                )

                // Stationary Gesture & Overlay Canvas — zero coordinate feedback jitter!
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("watermark_box_overlay")
                        .pointerInput(renderW, renderH) {
                            val wF = renderW.toFloat()
                            val hF = renderH.toFloat()

                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val pos = down.position
                                val currentBoxes = latestBoxes

                                var targetBox: NormalizedBox? = null
                                var dragMode = DragTarget.NONE

                                // Priority 1: Check 8 resize handles on selected box (or any box)
                                val orderedForHandles = buildList {
                                    currentBoxes.firstOrNull { it.id == latestSelectedId }?.let { add(it) }
                                    currentBoxes.filter { it.id != latestSelectedId }.forEach { add(it) }
                                }

                                for (box in orderedForHandles) {
                                    val rect = Rect(
                                        box.left * wF,
                                        box.top * hF,
                                        box.right * wF,
                                        box.bottom * hF
                                    )
                                    val detected = hitTestHandles(pos, rect, handleHitRadiusPx)
                                    if (detected != DragTarget.NONE) {
                                        targetBox = box
                                        dragMode = detected
                                        break
                                    }
                                }

                                // Priority 2: Check inside box body for moving
                                if (targetBox == null) {
                                    for (box in currentBoxes.asReversed()) {
                                        val rect = Rect(
                                            box.left * wF,
                                            box.top * hF,
                                            box.right * wF,
                                            box.bottom * hF
                                        )
                                        if (rect.inflate(8f).contains(pos)) {
                                            targetBox = box
                                            dragMode = DragTarget.MOVE_BOX
                                            break
                                        }
                                    }
                                }

                                val resolvedTarget = targetBox ?: return@awaitEachGesture

                                down.consume()
                                var working: NormalizedBox = resolvedTarget
                                activeDragBoxId = working.id
                                onBoxSelected(working.id)

                                drag(down.id) { change ->
                                    change.consume()
                                    val delta = change.positionChange()
                                    val dx = delta.x / wF
                                    val dy = delta.y / hF

                                    working = when (dragMode) {
                                        DragTarget.MOVE_BOX -> {
                                            val bw = working.width
                                            val bh = working.height
                                            val newL = (working.left + dx).coerceIn(0f, 1f - bw)
                                            val newT = (working.top + dy).coerceIn(0f, 1f - bh)
                                            working.copy(
                                                left = newL,
                                                top = newT,
                                                right = newL + bw,
                                                bottom = newT + bh
                                            )
                                        }
                                        DragTarget.HANDLE_TL -> working.copy(
                                            left = (working.left + dx).coerceIn(0f, working.right - minBoxFraction),
                                            top = (working.top + dy).coerceIn(0f, working.bottom - minBoxFraction)
                                        )
                                        DragTarget.HANDLE_TR -> working.copy(
                                            right = (working.right + dx).coerceIn(working.left + minBoxFraction, 1f),
                                            top = (working.top + dy).coerceIn(0f, working.bottom - minBoxFraction)
                                        )
                                        DragTarget.HANDLE_BL -> working.copy(
                                            left = (working.left + dx).coerceIn(0f, working.right - minBoxFraction),
                                            bottom = (working.bottom + dy).coerceIn(working.top + minBoxFraction, 1f)
                                        )
                                        DragTarget.HANDLE_BR -> working.copy(
                                            right = (working.right + dx).coerceIn(working.left + minBoxFraction, 1f),
                                            bottom = (working.bottom + dy).coerceIn(working.top + minBoxFraction, 1f)
                                        )
                                        DragTarget.HANDLE_TOP -> working.copy(
                                            top = (working.top + dy).coerceIn(0f, working.bottom - minBoxFraction)
                                        )
                                        DragTarget.HANDLE_BOTTOM -> working.copy(
                                            bottom = (working.bottom + dy).coerceIn(working.top + minBoxFraction, 1f)
                                        )
                                        DragTarget.HANDLE_LEFT -> working.copy(
                                            left = (working.left + dx).coerceIn(0f, working.right - minBoxFraction)
                                        )
                                        DragTarget.HANDLE_RIGHT -> working.copy(
                                            right = (working.right + dx).coerceIn(working.left + minBoxFraction, 1f)
                                        )
                                        DragTarget.NONE -> working
                                    }
                                    onBoxUpdated(working)
                                }
                                activeDragBoxId = null
                            }
                        }
                ) {
                    // Draw subtle scrim outside the active/selected box to highlight target area
                    val focused = boxes.firstOrNull { it.id == selectedBoxId } ?: boxes.firstOrNull()
                    if (focused != null) {
                        val fl = focused.left * size.width
                        val ft = focused.top * size.height
                        val fr = focused.right * size.width
                        val fb = focused.bottom * size.height
                        val scrim = Color.Black.copy(alpha = 0.34f)
                        drawRect(scrim, Offset.Zero, Size(size.width, ft))
                        drawRect(scrim, Offset(0f, fb), Size(size.width, size.height - fb))
                        drawRect(scrim, Offset(0f, ft), Size(fl, fb - ft))
                        drawRect(scrim, Offset(fr, ft), Size(size.width - fr, fb - ft))
                    }

                    boxes.forEach { box ->
                        val isSelected = box.id == selectedBoxId || boxes.size == 1
                        drawWatermarkBox(
                            box = box,
                            isSelected = isSelected,
                            primaryColor = primaryColor,
                            secondaryColor = secondaryColor
                        )
                    }
                }

                // Live pixel size badge above active/selected box
                val activeBox = boxes.firstOrNull { it.id == (activeDragBoxId ?: selectedBoxId) } ?: boxes.firstOrNull()
                if (activeBox != null) {
                    val pxW = (activeBox.width * originalBitmap.width).roundToInt()
                    val pxH = (activeBox.height * originalBitmap.height).roundToInt()
                    val boxCenterX = ((activeBox.left + activeBox.right) * 0.5f * renderW).roundToInt()
                    val boxTopY = (activeBox.top * renderH).roundToInt()
                    val badgeY = if (boxTopY > 70) boxTopY - 62 else (activeBox.bottom * renderH).roundToInt() + 14

                    Surface(
                        color = Color(0xEE0F172A),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = (boxCenterX - 95).coerceIn(8, (renderW - 190).coerceAtLeast(8)),
                                    y = badgeY.coerceIn(8, (renderH - 52).coerceAtLeast(8))
                                )
                            }
                            .border(1.dp, primaryColor.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    ) {
                        Text(
                            text = "${pxW}×${pxH} px",
                            style = MaterialTheme.typography.labelMedium,
                            color = primaryColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun hitTestHandles(pos: Offset, rect: Rect, radius: Float): DragTarget {
    val corners = listOf(
        rect.topLeft to DragTarget.HANDLE_TL,
        rect.topRight to DragTarget.HANDLE_TR,
        rect.bottomLeft to DragTarget.HANDLE_BL,
        rect.bottomRight to DragTarget.HANDLE_BR
    )
    var bestTarget = DragTarget.NONE
    var bestDist = radius
    for ((pt, target) in corners) {
        val d = hypot(pos.x - pt.x, pos.y - pt.y)
        if (d < bestDist) {
            bestDist = d
            bestTarget = target
        }
    }
    if (bestTarget != DragTarget.NONE) return bestTarget

    val edges = listOf(
        Offset(rect.center.x, rect.top) to DragTarget.HANDLE_TOP,
        Offset(rect.center.x, rect.bottom) to DragTarget.HANDLE_BOTTOM,
        Offset(rect.left, rect.center.y) to DragTarget.HANDLE_LEFT,
        Offset(rect.right, rect.center.y) to DragTarget.HANDLE_RIGHT
    )
    for ((pt, target) in edges) {
        val d = hypot(pos.x - pt.x, pos.y - pt.y)
        if (d < radius) return target
    }
    // Also allow grabbing near any edge segment directly for effortless resizing
    if (pos.y in (rect.top - radius * 0.5f)..(rect.bottom + radius * 0.5f)) {
        if (abs(pos.x - rect.left) < radius * 0.55f) return DragTarget.HANDLE_LEFT
        if (abs(pos.x - rect.right) < radius * 0.55f) return DragTarget.HANDLE_RIGHT
    }
    if (pos.x in (rect.left - radius * 0.5f)..(rect.right + radius * 0.5f)) {
        if (abs(pos.y - rect.top) < radius * 0.55f) return DragTarget.HANDLE_TOP
        if (abs(pos.y - rect.bottom) < radius * 0.55f) return DragTarget.HANDLE_BOTTOM
    }
    return DragTarget.NONE
}

private fun DrawScope.drawWatermarkBox(
    box: NormalizedBox,
    isSelected: Boolean,
    primaryColor: Color,
    secondaryColor: Color
) {
    val l = box.left * size.width
    val t = box.top * size.height
    val r = box.right * size.width
    val b = box.bottom * size.height
    val w = r - l
    val h = b - t
    val accent = if (isSelected) primaryColor else secondaryColor.copy(alpha = 0.85f)

    // Subtle tint inside selection
    drawRect(
        color = accent.copy(alpha = if (isSelected) 0.14f else 0.08f),
        topLeft = Offset(l, t),
        size = Size(w, h)
    )

    // Dashed inner outline
    drawRect(
        color = Color.White.copy(alpha = 0.85f),
        topLeft = Offset(l, t),
        size = Size(w, h),
        style = Stroke(
            width = 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
        )
    )

    if (isSelected) {
        // Rule-of-thirds faint crosshair inside box
        drawLine(
            color = accent.copy(alpha = 0.25f),
            start = Offset(l + w / 2f, t),
            end = Offset(l + w / 2f, b),
            strokeWidth = 1.dp.toPx()
        )
        drawLine(
            color = accent.copy(alpha = 0.25f),
            start = Offset(l, t + h / 2f),
            end = Offset(r, t + h / 2f),
            strokeWidth = 1.dp.toPx()
        )

        // Precision L-corner brackets
        val bracket = min(18.dp.toPx(), min(w, h) * 0.35f)
        val strokeW = 3.2.dp.toPx()
        val cornersPath = Path().apply {
            // Top-left
            moveTo(l, t + bracket); lineTo(l, t); lineTo(l + bracket, t)
            // Top-right
            moveTo(r - bracket, t); lineTo(r, t); lineTo(r, t + bracket)
            // Bottom-left
            moveTo(l, b - bracket); lineTo(l, b); lineTo(l + bracket, b)
            // Bottom-right
            moveTo(r - bracket, b); lineTo(r, b); lineTo(r, b - bracket)
        }
        drawPath(
            path = cornersPath,
            color = accent,
            style = Stroke(width = strokeW, cap = StrokeCap.Round)
        )

        // 4 corner circular knobs + 4 edge pill knobs
        val cornerRadius = 6.dp.toPx()
        listOf(
            Offset(l, t),
            Offset(r, t),
            Offset(l, b),
            Offset(r, b)
        ).forEach { pt ->
            drawCircle(color = accent, radius = cornerRadius, center = pt)
            drawCircle(
                color = Color(0xFF0A0D14),
                radius = cornerRadius * 0.5f,
                center = pt
            )
        }

        // Edge midpoints (width & height resize pills)
        val pillLong = 14.dp.toPx()
        val pillShort = 4.5.dp.toPx()
        drawRoundRect(
            color = Color.White,
            topLeft = Offset((l + r) / 2f - pillLong / 2f, t - pillShort / 2f),
            size = Size(pillLong, pillShort),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(pillShort)
        )
        drawRoundRect(
            color = Color.White,
            topLeft = Offset((l + r) / 2f - pillLong / 2f, b - pillShort / 2f),
            size = Size(pillLong, pillShort),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(pillShort)
        )
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(l - pillShort / 2f, (t + b) / 2f - pillLong / 2f),
            size = Size(pillShort, pillLong),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(pillShort)
        )
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(r - pillShort / 2f, (t + b) / 2f - pillLong / 2f),
            size = Size(pillShort, pillLong),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(pillShort)
        )
    }
}
