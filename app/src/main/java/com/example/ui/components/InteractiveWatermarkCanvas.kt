package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Visibility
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
import androidx.compose.ui.geometry.CornerRadius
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
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.engine.inpaint.NormalizedBox
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class BoxDragTarget {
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

internal object BoxGestureMath {
    const val MIN_BOX_FRACTION = 0.012f

    fun moveGripRectForBox(
        boxRect: Rect,
        availW: Float,
        availH: Float,
        densityPx: Float
    ): Rect {
        val gripW = 48f * densityPx
        val gripH = 26f * densityPx
        val gap = 24f * densityPx
        val cx = boxRect.center.x.coerceIn(
            gripW * 0.5f + 6f * densityPx,
            (availW - gripW * 0.5f - 6f * densityPx).coerceAtLeast(gripW * 0.5f)
        )
        val belowTop = boxRect.bottom + gap
        val top = if (belowTop + gripH <= availH - 6f * densityPx) {
            belowTop
        } else {
            (boxRect.top - gap - gripH).coerceAtLeast(6f * densityPx)
        }
        return Rect(
            left = cx - gripW * 0.5f,
            top = top,
            right = cx + gripW * 0.5f,
            bottom = top + gripH
        )
    }

    /**
     * Precision hit tester designed for small watermark boxes on mobile touchscreens:
     * 1. Dedicated external Move Grip Pill always moves the box without covering the watermark.
     * 2. Box interior center always moves the box (never stolen by corners on small boxes).
     * 3. Outward-biased 4 corner knobs + 4 edge resize bars cleanly handle manual resizing.
     */
    fun hitTestBoxInteraction(
        pos: Offset,
        rect: Rect,
        moveGripRect: Rect?,
        outerReach: Float,
        densityPx: Float
    ): BoxDragTarget {
        if (moveGripRect != null && moveGripRect.inflate(4f * densityPx).contains(pos)) {
            return BoxDragTarget.MOVE_BOX
        }

        val w = rect.width
        val h = rect.height

        // Interior safe core: prioritize MOVE_BOX cleanly even on tight watermark boxes
        val safeInsetX = min(7f * densityPx, w * 0.16f)
        val safeInsetY = min(7f * densityPx, h * 0.16f)
        val safeCore = Rect(
            left = rect.left + safeInsetX,
            top = rect.top + safeInsetY,
            right = rect.right - safeInsetX,
            bottom = rect.bottom - safeInsetY
        )
        if (safeCore.width > 0f && safeCore.height > 0f && safeCore.contains(pos)) {
            return BoxDragTarget.MOVE_BOX
        }

        // Outward-biased corner handles (little inward intrusion so interior stays draggable)
        val cornerInwardX = min(9f * densityPx, w * 0.20f)
        val cornerInwardY = min(9f * densityPx, h * 0.20f)
        val corners = listOf(
            Triple(rect.topLeft, BoxDragTarget.HANDLE_TL, Pair(-outerReach..cornerInwardX, -outerReach..cornerInwardY)),
            Triple(rect.topRight, BoxDragTarget.HANDLE_TR, Pair(-cornerInwardX..outerReach, -outerReach..cornerInwardY)),
            Triple(rect.bottomLeft, BoxDragTarget.HANDLE_BL, Pair(-outerReach..cornerInwardX, -cornerInwardY..outerReach)),
            Triple(rect.bottomRight, BoxDragTarget.HANDLE_BR, Pair(-cornerInwardX..outerReach, -cornerInwardY..outerReach))
        )

        var bestCorner = BoxDragTarget.NONE
        var bestCornerDist = Float.MAX_VALUE
        for ((pt, target, ranges) in corners) {
            val dx = pos.x - pt.x
            val dy = pos.y - pt.y
            if (dx in ranges.first && dy in ranges.second) {
                val d = hypot(dx, dy)
                if (d < bestCornerDist) {
                    bestCornerDist = d
                    bestCorner = target
                }
            }
        }
        if (bestCorner != BoxDragTarget.NONE) return bestCorner

        // Outward-biased edge resize bars
        val edgeInwardX = min(8f * densityPx, w * 0.18f)
        val edgeInwardY = min(8f * densityPx, h * 0.18f)
        var bestEdge = BoxDragTarget.NONE
        var bestEdgeDist = Float.MAX_VALUE

        if (pos.x in (rect.left - outerReach * 0.25f)..(rect.right + outerReach * 0.25f)) {
            if (pos.y in (rect.top - outerReach)..(rect.top + edgeInwardY)) {
                val d = abs(pos.y - rect.top)
                if (d < bestEdgeDist) {
                    bestEdgeDist = d
                    bestEdge = BoxDragTarget.HANDLE_TOP
                }
            }
            if (pos.y in (rect.bottom - edgeInwardY)..(rect.bottom + outerReach)) {
                val d = abs(pos.y - rect.bottom)
                if (d < bestEdgeDist) {
                    bestEdgeDist = d
                    bestEdge = BoxDragTarget.HANDLE_BOTTOM
                }
            }
        }

        if (pos.y in (rect.top - outerReach * 0.25f)..(rect.bottom + outerReach * 0.25f)) {
            if (pos.x in (rect.left - outerReach)..(rect.left + edgeInwardX)) {
                val d = abs(pos.x - rect.left)
                if (d < bestEdgeDist) {
                    bestEdgeDist = d
                    bestEdge = BoxDragTarget.HANDLE_LEFT
                }
            }
            if (pos.x in (rect.right - edgeInwardX)..(rect.right + outerReach)) {
                val d = abs(pos.x - rect.right)
                if (d < bestEdgeDist) {
                    bestEdgeDist = d
                    bestEdge = BoxDragTarget.HANDLE_RIGHT
                }
            }
        }

        if (bestEdge != BoxDragTarget.NONE) return bestEdge

        if (rect.inflate(6f * densityPx).contains(pos)) {
            return BoxDragTarget.MOVE_BOX
        }
        return BoxDragTarget.NONE
    }

    fun applySinglePointerDrag(
        box: NormalizedBox,
        target: BoxDragTarget,
        dxNorm: Float,
        dyNorm: Float,
        minFraction: Float = MIN_BOX_FRACTION
    ): NormalizedBox {
        return when (target) {
            BoxDragTarget.MOVE_BOX -> {
                val bw = box.width
                val bh = box.height
                val newL = (box.left + dxNorm).coerceIn(0f, 1f - bw)
                val newT = (box.top + dyNorm).coerceIn(0f, 1f - bh)
                box.copy(left = newL, top = newT, right = newL + bw, bottom = newT + bh)
            }
            BoxDragTarget.HANDLE_TL -> box.copy(
                left = (box.left + dxNorm).coerceIn(0f, box.right - minFraction),
                top = (box.top + dyNorm).coerceIn(0f, box.bottom - minFraction)
            )
            BoxDragTarget.HANDLE_TR -> box.copy(
                right = (box.right + dxNorm).coerceIn(box.left + minFraction, 1f),
                top = (box.top + dyNorm).coerceIn(0f, box.bottom - minFraction)
            )
            BoxDragTarget.HANDLE_BL -> box.copy(
                left = (box.left + dxNorm).coerceIn(0f, box.right - minFraction),
                bottom = (box.bottom + dyNorm).coerceIn(box.top + minFraction, 1f)
            )
            BoxDragTarget.HANDLE_BR -> box.copy(
                right = (box.right + dxNorm).coerceIn(box.left + minFraction, 1f),
                bottom = (box.bottom + dyNorm).coerceIn(box.top + minFraction, 1f)
            )
            BoxDragTarget.HANDLE_TOP -> box.copy(
                top = (box.top + dyNorm).coerceIn(0f, box.bottom - minFraction)
            )
            BoxDragTarget.HANDLE_BOTTOM -> box.copy(
                bottom = (box.bottom + dyNorm).coerceIn(box.top + minFraction, 1f)
            )
            BoxDragTarget.HANDLE_LEFT -> box.copy(
                left = (box.left + dxNorm).coerceIn(0f, box.right - minFraction)
            )
            BoxDragTarget.HANDLE_RIGHT -> box.copy(
                right = (box.right + dxNorm).coerceIn(box.left + minFraction, 1f)
            )
            BoxDragTarget.NONE -> box
        }
    }

    /**
     * Applies 2-finger pinch & pan deltas to independently resize width/height and pan center.
     */
    fun applyTwoFingerPinch(
        box: NormalizedBox,
        panDxNorm: Float,
        panDyNorm: Float,
        spanDeltaXNorm: Float,
        spanDeltaYNorm: Float,
        minFraction: Float = MIN_BOX_FRACTION
    ): NormalizedBox {
        val newW = (box.width + spanDeltaXNorm).coerceIn(minFraction, 1f)
        val newH = (box.height + spanDeltaYNorm).coerceIn(minFraction, 1f)
        val cx = ((box.left + box.right) * 0.5f + panDxNorm).coerceIn(newW * 0.5f, 1f - newW * 0.5f)
        val cy = ((box.top + box.bottom) * 0.5f + panDyNorm).coerceIn(newH * 0.5f, 1f - newH * 0.5f)
        return box.copy(
            left = cx - newW * 0.5f,
            top = cy - newH * 0.5f,
            right = cx + newW * 0.5f,
            bottom = cy + newH * 0.5f
        )
    }
}

/**
 * Responsive aspect-ratio-preserving canvas for any image/video resolution.
 * Supports:
 * - Zero-lag drag-to-move from box interior OR dedicated external Move Grip Pill
 * - 8-handle resize (4 corner knobs + 4 edge bars) with outward reach into letterbox padding
 * - Two-finger pinch-to-resize & pan anywhere on the canvas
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
    val outerReachPx = with(density) { 28.dp.toPx() }

    var splitFraction by remember { mutableFloatStateOf(0.5f) }
    var activeDragBoxId by remember { mutableStateOf<String?>(null) }
    var activeDragTarget by remember { mutableStateOf(BoxDragTarget.NONE) }
    var isPeekingOriginal by remember { mutableStateOf(false) }

    val latestBoxes by rememberUpdatedState(boxes)
    val latestSelectedId by rememberUpdatedState(selectedBoxId)
    val latestOnBoxUpdated by rememberUpdatedState(onBoxUpdated)
    val latestOnBoxSelected by rememberUpdatedState(onBoxSelected)

    val originalImageBitmap = remember(originalBitmap) { originalBitmap.asImageBitmap() }
    val processedImageBitmap = remember(processedBitmap) { processedBitmap?.asImageBitmap() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF07090E))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center
    ) {
        val availW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val availH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val imgW = originalBitmap.width.toFloat().coerceAtLeast(1f)
        val imgH = originalBitmap.height.toFloat().coerceAtLeast(1f)

        val scale = min(availW / imgW, availH / imgH)
        val renderW = (imgW * scale).roundToInt().coerceAtLeast(1)
        val renderH = (imgH * scale).roundToInt().coerceAtLeast(1)
        val renderWF = renderW.toFloat()
        val renderHF = renderH.toFloat()
        val mediaLeft = (availW - renderWF) * 0.5f
        val mediaTop = (availH - renderHF) * 0.5f

        val latestRenderW by rememberUpdatedState(renderWF)
        val latestRenderH by rememberUpdatedState(renderHF)
        val latestMediaLeft by rememberUpdatedState(mediaLeft)
        val latestMediaTop by rememberUpdatedState(mediaTop)
        val latestAvailW by rememberUpdatedState(availW)
        val latestAvailH by rememberUpdatedState(availH)

        val renderWdp = with(density) { renderW.toDp() }
        val renderHdp = with(density) { renderH.toDp() }

        if (showBeforeAfterSlider && processedImageBitmap != null) {
            Box(
                modifier = Modifier
                    .size(width = renderWdp, height = renderHdp)
                    .clipToBounds()
                    .testTag("watermark_media_canvas")
            ) {
                Image(
                    bitmap = processedImageBitmap,
                    contentDescription = "Cleaned media preview",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize()
                )
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                splitFraction = (down.position.x / latestRenderW).coerceIn(0.03f, 0.97f)
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                        ?: break
                                    if (!change.pressed) break
                                    change.consume()
                                    splitFraction = (change.position.x / latestRenderW).coerceIn(0.03f, 0.97f)
                                }
                            }
                        }
                ) {
                    val splitX = size.width * splitFraction
                    clipRect(left = 0f, top = 0f, right = splitX, bottom = size.height) {
                        drawImage(
                            image = originalImageBitmap,
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
                        )
                    }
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
            }
        } else {
            val displayedBitmap = if (processedImageBitmap != null && !isPeekingOriginal && activeDragBoxId == null) {
                processedImageBitmap
            } else {
                originalImageBitmap
            }

            Box(
                modifier = Modifier
                    .size(width = renderWdp, height = renderHdp)
                    .clipToBounds()
                    .testTag("watermark_media_canvas")
            ) {
                Image(
                    bitmap = displayedBitmap,
                    contentDescription = "Media workspace",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Full-container Interactive Overlay Canvas: handles reach cleanly into letterbox margins!
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("watermark_box_overlay")
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val currentBoxes = latestBoxes
                            if (currentBoxes.isEmpty()) return@awaitEachGesture

                            val rW = latestRenderW
                            val rH = latestRenderH
                            val mL = latestMediaLeft
                            val mT = latestMediaTop

                            val orderedBoxes = buildList {
                                currentBoxes.firstOrNull { it.id == latestSelectedId }?.let { add(it) }
                                currentBoxes.filter { it.id != latestSelectedId }.forEach { add(it) }
                            }

                            var targetBox: NormalizedBox? = null
                            var dragMode = BoxDragTarget.NONE

                            for (box in orderedBoxes) {
                                val boxRect = Rect(
                                    left = mL + box.left * rW,
                                    top = mT + box.top * rH,
                                    right = mL + box.right * rW,
                                    bottom = mT + box.bottom * rH
                                )
                                val isSel = box.id == latestSelectedId || currentBoxes.size == 1
                                val gripRect = if (isSel) {
                                    BoxGestureMath.moveGripRectForBox(
                                        boxRect = boxRect,
                                        availW = latestAvailW,
                                        availH = latestAvailH,
                                        densityPx = density.density
                                    )
                                } else {
                                    null
                                }
                                val detected = BoxGestureMath.hitTestBoxInteraction(
                                    pos = down.position,
                                    rect = boxRect,
                                    moveGripRect = gripRect,
                                    outerReach = outerReachPx,
                                    densityPx = density.density
                                )
                                if (detected != BoxDragTarget.NONE) {
                                    targetBox = box
                                    dragMode = detected
                                    break
                                }
                            }

                            // Allow two-finger pinch even if initial single finger missed the box
                            var working: NormalizedBox = targetBox
                                ?: orderedBoxes.first()
                            var primaryPointerId: PointerId = down.id
                            var wasPinching = false

                            if (targetBox != null) {
                                down.consume()
                                activeDragBoxId = working.id
                                activeDragTarget = dragMode
                                latestOnBoxSelected(working.id)
                            }

                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break

                                val curRW = latestRenderW
                                val curRH = latestRenderH

                                if (pressed.size >= 2) {
                                    // Two-finger pinch-to-resize & pan anywhere on canvas
                                    if (!wasPinching) {
                                        wasPinching = true
                                        working = latestBoxes.firstOrNull { it.id == (latestSelectedId ?: working.id) } ?: working
                                        activeDragBoxId = working.id
                                        activeDragTarget = BoxDragTarget.MOVE_BOX
                                        latestOnBoxSelected(working.id)
                                    }
                                    val p0 = pressed[0]
                                    val p1 = pressed[1]
                                    val prevSpanX = abs(p0.previousPosition.x - p1.previousPosition.x)
                                    val prevSpanY = abs(p0.previousPosition.y - p1.previousPosition.y)
                                    val currSpanX = abs(p0.position.x - p1.position.x)
                                    val currSpanY = abs(p0.position.y - p1.position.y)
                                    val prevMid = (p0.previousPosition + p1.previousPosition) * 0.5f
                                    val currMid = (p0.position + p1.position) * 0.5f

                                    val dSpanX = (currSpanX - prevSpanX) / curRW
                                    val dSpanY = (currSpanY - prevSpanY) / curRH
                                    val dPanX = (currMid.x - prevMid.x) / curRW
                                    val dPanY = (currMid.y - prevMid.y) / curRH

                                    if (dSpanX != 0f || dSpanY != 0f || dPanX != 0f || dPanY != 0f) {
                                        pressed.forEach { it.consume() }
                                        working = BoxGestureMath.applyTwoFingerPinch(
                                            box = working,
                                            panDxNorm = dPanX,
                                            panDyNorm = dPanY,
                                            spanDeltaXNorm = dSpanX,
                                            spanDeltaYNorm = dSpanY
                                        )
                                        latestOnBoxUpdated(working)
                                    }
                                } else {
                                    if (targetBox == null && !wasPinching) {
                                        // Still waiting in case a second finger lands for pinch
                                        continue
                                    }
                                    if (wasPinching) {
                                        // Lifted one finger after pinch; cleanly stop or track remaining finger as move
                                        wasPinching = false
                                        dragMode = BoxDragTarget.MOVE_BOX
                                        primaryPointerId = pressed.first().id
                                        continue
                                    }
                                    val change = pressed.firstOrNull { it.id == primaryPointerId }
                                        ?: pressed.first().also { primaryPointerId = it.id }
                                    val delta = change.positionChange()
                                    if (delta != Offset.Zero) {
                                        change.consume()
                                        working = BoxGestureMath.applySinglePointerDrag(
                                            box = working,
                                            target = dragMode,
                                            dxNorm = delta.x / curRW,
                                            dyNorm = delta.y / curRH
                                        )
                                        latestOnBoxUpdated(working)
                                    }
                                }
                            }

                            activeDragBoxId = null
                            activeDragTarget = BoxDragTarget.NONE
                        }
                    }
            ) {
                val showGuideScrim = processedImageBitmap == null || activeDragBoxId != null
                val focused = boxes.firstOrNull { it.id == selectedBoxId } ?: boxes.firstOrNull()
                if (showGuideScrim && focused != null) {
                    val fl = mediaLeft + focused.left * renderWF
                    val ft = mediaTop + focused.top * renderHF
                    val fr = mediaLeft + focused.right * renderWF
                    val fb = mediaTop + focused.bottom * renderHF
                    val scrim = Color.Black.copy(alpha = 0.24f)
                    drawRect(scrim, Offset(mediaLeft, mediaTop), Size(renderWF, (ft - mediaTop).coerceAtLeast(0f)))
                    drawRect(scrim, Offset(mediaLeft, fb), Size(renderWF, ((mediaTop + renderHF) - fb).coerceAtLeast(0f)))
                    drawRect(scrim, Offset(mediaLeft, ft), Size((fl - mediaLeft).coerceAtLeast(0f), (fb - ft).coerceAtLeast(0f)))
                    drawRect(scrim, Offset(fr, ft), Size(((mediaLeft + renderWF) - fr).coerceAtLeast(0f), (fb - ft).coerceAtLeast(0f)))

                    // Precision edge alignment guide lines while actively dragging/resizing
                    if (activeDragBoxId != null && activeDragTarget != BoxDragTarget.NONE) {
                        val guideColor = primaryColor.copy(alpha = 0.55f)
                        val guideDash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                        drawLine(guideColor, Offset(fl, mediaTop), Offset(fl, mediaTop + renderHF), strokeWidth = 1.dp.toPx(), pathEffect = guideDash)
                        drawLine(guideColor, Offset(fr, mediaTop), Offset(fr, mediaTop + renderHF), strokeWidth = 1.dp.toPx(), pathEffect = guideDash)
                        drawLine(guideColor, Offset(mediaLeft, ft), Offset(mediaLeft + renderWF, ft), strokeWidth = 1.dp.toPx(), pathEffect = guideDash)
                        drawLine(guideColor, Offset(mediaLeft, fb), Offset(mediaLeft + renderWF, fb), strokeWidth = 1.dp.toPx(), pathEffect = guideDash)
                    }
                }

                boxes.forEach { box ->
                    val isSelected = box.id == selectedBoxId || boxes.size == 1
                    drawWatermarkBox(
                        box = box,
                        mediaLeft = mediaLeft,
                        mediaTop = mediaTop,
                        mediaWidth = renderWF,
                        mediaHeight = renderHF,
                        availWidth = availW,
                        availHeight = availH,
                        isSelected = isSelected,
                        isDraggingThis = box.id == activeDragBoxId,
                        isShowingCleanResult = processedImageBitmap != null && activeDragBoxId == null && !isPeekingOriginal,
                        primaryColor = primaryColor,
                        secondaryColor = secondaryColor,
                        densityPx = density.density
                    )
                }
            }

            // Fixed top-left live pixel size badge (never covers the box or fights finger gestures!)
            val activeBox = boxes.firstOrNull { it.id == (activeDragBoxId ?: selectedBoxId) } ?: boxes.firstOrNull()
            if (activeBox != null) {
                val pxW = (activeBox.width * originalBitmap.width).roundToInt()
                val pxH = (activeBox.height * originalBitmap.height).roundToInt()
                Surface(
                    color = Color(0xCC0F172A),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .border(1.dp, primaryColor.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenWith,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = "${pxW}×${pxH} px",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryColor
                        )
                    }
                }
            }

            // Press-and-hold pill to peek at Before image without leaving Edit mode
            if (processedImageBitmap != null) {
                Surface(
                    color = if (isPeekingOriginal) Color(0xEE0F172A) else secondaryColor.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .testTag("hold_original_pill")
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                isPeekingOriginal = true
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.changes.none { it.pressed }) break
                                }
                                isPeekingOriginal = false
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Visibility,
                            contentDescription = "Hold to see original",
                            tint = if (isPeekingOriginal) Color.White else Color(0xFF00281B),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (isPeekingOriginal) "ORIGINAL" else "HOLD: BEFORE",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (isPeekingOriginal) Color.White else Color(0xFF00281B)
                        )
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawWatermarkBox(
    box: NormalizedBox,
    mediaLeft: Float,
    mediaTop: Float,
    mediaWidth: Float,
    mediaHeight: Float,
    availWidth: Float,
    availHeight: Float,
    isSelected: Boolean,
    isDraggingThis: Boolean,
    isShowingCleanResult: Boolean,
    primaryColor: Color,
    secondaryColor: Color,
    densityPx: Float
) {
    val l = mediaLeft + box.left * mediaWidth
    val t = mediaTop + box.top * mediaHeight
    val r = mediaLeft + box.right * mediaWidth
    val b = mediaTop + box.bottom * mediaHeight
    val w = r - l
    val h = b - t
    val accent = if (isSelected) primaryColor else secondaryColor.copy(alpha = 0.85f)

    if (!isShowingCleanResult) {
        drawRect(
            color = accent.copy(alpha = if (isDraggingThis) 0.16f else if (isSelected) 0.08f else 0.05f),
            topLeft = Offset(l, t),
            size = Size(w, h)
        )
    }

    drawRect(
        color = Color.White.copy(alpha = if (isShowingCleanResult) 0.6f else 0.9f),
        topLeft = Offset(l, t),
        size = Size(w, h),
        style = Stroke(
            width = 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
        )
    )

    if (isSelected) {
        // Precision L-corner brackets
        val bracket = min(16.dp.toPx(), min(w, h) * 0.35f)
        val strokeW = 3.dp.toPx()
        val cornersPath = Path().apply {
            moveTo(l, t + bracket); lineTo(l, t); lineTo(l + bracket, t)
            moveTo(r - bracket, t); lineTo(r, t); lineTo(r, t + bracket)
            moveTo(l, b - bracket); lineTo(l, b); lineTo(l + bracket, b)
            moveTo(r - bracket, b); lineTo(r, b); lineTo(r, b - bracket)
        }
        drawPath(
            path = cornersPath,
            color = accent,
            style = Stroke(width = strokeW, cap = StrokeCap.Round)
        )

        // 4 crisp corner knobs
        val cornerRadius = 7.dp.toPx()
        listOf(
            Offset(l, t),
            Offset(r, t),
            Offset(l, b),
            Offset(r, b)
        ).forEach { pt ->
            drawCircle(color = Color.White, radius = cornerRadius + 1.5.dp.toPx(), center = pt)
            drawCircle(color = accent, radius = cornerRadius, center = pt)
            drawCircle(color = Color(0xFF0A0D14), radius = cornerRadius * 0.4f, center = pt)
        }

        // 4 edge resize pills
        val pillLong = min(18.dp.toPx(), w * 0.32f).coerceAtLeast(8.dp.toPx())
        val pillVert = min(18.dp.toPx(), h * 0.32f).coerceAtLeast(8.dp.toPx())
        val pillShort = 5.dp.toPx()
        drawRoundRect(
            color = Color.White,
            topLeft = Offset((l + r) / 2f - pillLong / 2f, t - pillShort / 2f),
            size = Size(pillLong, pillShort),
            cornerRadius = CornerRadius(pillShort)
        )
        drawRoundRect(
            color = Color.White,
            topLeft = Offset((l + r) / 2f - pillLong / 2f, b - pillShort / 2f),
            size = Size(pillLong, pillShort),
            cornerRadius = CornerRadius(pillShort)
        )
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(l - pillShort / 2f, (t + b) / 2f - pillVert / 2f),
            size = Size(pillShort, pillVert),
            cornerRadius = CornerRadius(pillShort)
        )
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(r - pillShort / 2f, (t + b) / 2f - pillVert / 2f),
            size = Size(pillShort, pillVert),
            cornerRadius = CornerRadius(pillShort)
        )

        // Dedicated external Move Grip Pill anchored cleanly outside the box (never blocks watermark!)
        val boxRect = Rect(l, t, r, b)
        val gripRect = BoxGestureMath.moveGripRectForBox(boxRect, availWidth, availHeight, densityPx)
        val stemStartY = if (gripRect.top >= b) b else t
        val stemEndY = if (gripRect.top >= b) gripRect.top else gripRect.bottom
        drawLine(
            color = accent.copy(alpha = 0.85f),
            start = Offset(gripRect.center.x, stemStartY),
            end = Offset(gripRect.center.x, stemEndY),
            strokeWidth = 1.6.dp.toPx()
        )
        drawRoundRect(
            color = Color(0xF00F172A),
            topLeft = gripRect.topLeft,
            size = gripRect.size,
            cornerRadius = CornerRadius(gripRect.height * 0.5f)
        )
        drawRoundRect(
            color = accent,
            topLeft = gripRect.topLeft,
            size = gripRect.size,
            cornerRadius = CornerRadius(gripRect.height * 0.5f),
            style = Stroke(width = 1.6.dp.toPx())
        )
        // 4-way move arrows icon inside the grip pill
        val gCx = gripRect.center.x
        val gCy = gripRect.center.y
        val arm = 5.5.dp.toPx()
        val tip = 2.2.dp.toPx()
        val arrowPath = Path().apply {
            moveTo(gCx - arm, gCy); lineTo(gCx + arm, gCy)
            moveTo(gCx, gCy - arm); lineTo(gCx, gCy + arm)
            moveTo(gCx - arm + tip, gCy - tip); lineTo(gCx - arm, gCy); lineTo(gCx - arm + tip, gCy + tip)
            moveTo(gCx + arm - tip, gCy - tip); lineTo(gCx + arm, gCy); lineTo(gCx + arm - tip, gCy + tip)
            moveTo(gCx - tip, gCy - arm + tip); lineTo(gCx, gCy - arm); lineTo(gCx + tip, gCy - arm + tip)
            moveTo(gCx - tip, gCy + arm - tip); lineTo(gCx, gCy + arm); lineTo(gCx + tip, gCy + arm - tip)
        }
        drawPath(
            path = arrowPath,
            color = Color.White,
            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}
