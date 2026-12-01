package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CompareArrows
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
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
 * Responsive aspect-ratio-preserving canvas for any image/video resolution.
 * Supports smooth drag-to-move and 8-handle resize (4 corners + 4 edges) even into
 * the dark letterbox padding around narrow portrait videos or thin watermark strips.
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
    val outerReachPx = with(density) { 24.dp.toPx() }
    val minBoxFraction = 0.015f

    var splitFraction by remember { mutableFloatStateOf(0.5f) }
    var activeDragBoxId by remember { mutableStateOf<String?>(null) }
    var isPeekingOriginal by remember { mutableStateOf(false) }

    val latestBoxes by rememberUpdatedState(boxes)
    val latestSelectedId by rememberUpdatedState(selectedBoxId)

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

        val renderWdp = with(density) { renderW.toDp() }
        val renderHdp = with(density) { renderH.toDp() }

        if (showBeforeAfterSlider && processedImageBitmap != null) {
            // Centered Before / After Split Curtain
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
                        .pointerInput(renderW) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                splitFraction = (down.position.x / renderWF).coerceIn(0.03f, 0.97f)
                                drag(down.id) { change ->
                                    change.consume()
                                    splitFraction = (change.position.x / renderWF).coerceIn(0.03f, 0.97f)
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
            // Centered Media Layer (shows original while dragging or peeking, cleaned when previewed)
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
                    .pointerInput(renderW, renderH, mediaLeft, mediaTop) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val pos = down.position
                            val currentBoxes = latestBoxes

                            var targetBox: NormalizedBox? = null
                            var dragMode = DragTarget.NONE

                            val orderedBoxes = buildList {
                                currentBoxes.firstOrNull { it.id == latestSelectedId }?.let { add(it) }
                                currentBoxes.filter { it.id != latestSelectedId }.forEach { add(it) }
                            }

                            for (box in orderedBoxes) {
                                val boxRect = Rect(
                                    left = mediaLeft + box.left * renderWF,
                                    top = mediaTop + box.top * renderHF,
                                    right = mediaLeft + box.right * renderWF,
                                    bottom = mediaTop + box.bottom * renderHF
                                )
                                val detected = hitTestBoxInteraction(
                                    pos = pos,
                                    rect = boxRect,
                                    outerReach = outerReachPx,
                                    densityPx = density.density
                                )
                                if (detected != DragTarget.NONE) {
                                    targetBox = box
                                    dragMode = detected
                                    break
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
                                val dx = delta.x / renderWF
                                val dy = delta.y / renderHF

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
                // Only dim outside the active box while actively positioning before preview (never hide cleaned preview!)
                val showGuideScrim = processedImageBitmap == null || activeDragBoxId != null
                val focused = boxes.firstOrNull { it.id == selectedBoxId } ?: boxes.firstOrNull()
                if (showGuideScrim && focused != null) {
                    val fl = mediaLeft + focused.left * renderWF
                    val ft = mediaTop + focused.top * renderHF
                    val fr = mediaLeft + focused.right * renderWF
                    val fb = mediaTop + focused.bottom * renderHF
                    val scrim = Color.Black.copy(alpha = 0.28f)
                    drawRect(scrim, Offset(mediaLeft, mediaTop), Size(renderWF, ft - mediaTop))
                    drawRect(scrim, Offset(mediaLeft, fb), Size(renderWF, (mediaTop + renderHF) - fb))
                    drawRect(scrim, Offset(mediaLeft, ft), Size(fl - mediaLeft, fb - ft))
                    drawRect(scrim, Offset(fr, ft), Size((mediaLeft + renderWF) - fr, fb - ft))
                }

                boxes.forEach { box ->
                    val isSelected = box.id == selectedBoxId || boxes.size == 1
                    drawWatermarkBox(
                        box = box,
                        mediaLeft = mediaLeft,
                        mediaTop = mediaTop,
                        mediaWidth = renderWF,
                        mediaHeight = renderHF,
                        isSelected = isSelected,
                        isShowingCleanResult = processedImageBitmap != null && activeDragBoxId == null && !isPeekingOriginal,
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
                val boxCenterX = (mediaLeft + (activeBox.left + activeBox.right) * 0.5f * renderWF).roundToInt()
                val boxTopY = (mediaTop + activeBox.top * renderHF).roundToInt()
                val badgeY = if (boxTopY > 68) boxTopY - 58 else (mediaTop + activeBox.bottom * renderHF).roundToInt() + 14

                Surface(
                    color = Color(0xEE0F172A),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset {
                            IntOffset(
                                x = (boxCenterX - 65).coerceIn(8, (availW - 140f).roundToInt().coerceAtLeast(8)),
                                y = badgeY.coerceIn(8, (availH - 48f).roundToInt().coerceAtLeast(8))
                            )
                        }
                        .border(1.dp, primaryColor.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                ) {
                    Text(
                        text = "${pxW}×${pxH} px",
                        style = MaterialTheme.typography.labelSmall,
                        color = primaryColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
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
                                waitForUpOrCancellation()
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

/**
 * Outward-biased 8-handle hit tester:
 * - Interior core of the box is strictly reserved for MOVE_BOX so even thin/small boxes can be dragged.
 * - Corners and edges extend outward into `outerReach` (+ a modest inner lip) for effortless resizing.
 */
private fun hitTestBoxInteraction(
    pos: Offset,
    rect: Rect,
    outerReach: Float,
    densityPx: Float
): DragTarget {
    val w = rect.width
    val h = rect.height
    val innerX = min(10f * densityPx, w * 0.22f)
    val innerY = min(10f * densityPx, h * 0.22f)

    // 1. Check 4 corner handles (outward-biased so edges/core stay clear)
    val cornerInnerX = min(14f * densityPx, w * 0.28f)
    val cornerInnerY = min(14f * densityPx, h * 0.28f)
    val corners = listOf(
        Triple(rect.topLeft, DragTarget.HANDLE_TL, Pair(-outerReach..cornerInnerX, -outerReach..cornerInnerY)),
        Triple(rect.topRight, DragTarget.HANDLE_TR, Pair(-cornerInnerX..outerReach, -outerReach..cornerInnerY)),
        Triple(rect.bottomLeft, DragTarget.HANDLE_BL, Pair(-outerReach..cornerInnerX, -cornerInnerY..outerReach)),
        Triple(rect.bottomRight, DragTarget.HANDLE_BR, Pair(-cornerInnerX..outerReach, -cornerInnerY..outerReach))
    )

    var bestCorner = DragTarget.NONE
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
    if (bestCorner != DragTarget.NONE) return bestCorner

    // 2. Check safe interior core for MOVE_BOX
    val core = Rect(
        left = rect.left + innerX,
        top = rect.top + innerY,
        right = rect.right - innerX,
        bottom = rect.bottom - innerY
    )
    if (core.width > 0f && core.height > 0f && core.contains(pos)) {
        return DragTarget.MOVE_BOX
    }

    // 3. Check 4 edge bars (extending outward `outerReach`, inward `innerX`/`innerY`)
    var bestEdge = DragTarget.NONE
    var bestEdgeDist = Float.MAX_VALUE

    if (pos.x in (rect.left - outerReach * 0.35f)..(rect.right + outerReach * 0.35f)) {
        if (pos.y in (rect.top - outerReach)..(rect.top + innerY)) {
            val d = abs(pos.y - rect.top)
            if (d < bestEdgeDist) {
                bestEdgeDist = d
                bestEdge = DragTarget.HANDLE_TOP
            }
        }
        if (pos.y in (rect.bottom - innerY)..(rect.bottom + outerReach)) {
            val d = abs(pos.y - rect.bottom)
            if (d < bestEdgeDist) {
                bestEdgeDist = d
                bestEdge = DragTarget.HANDLE_BOTTOM
            }
        }
    }

    if (pos.y in (rect.top - outerReach * 0.35f)..(rect.bottom + outerReach * 0.35f)) {
        if (pos.x in (rect.left - outerReach)..(rect.left + innerX)) {
            val d = abs(pos.x - rect.left)
            if (d < bestEdgeDist) {
                bestEdgeDist = d
                bestEdge = DragTarget.HANDLE_LEFT
            }
        }
        if (pos.x in (rect.right - innerX)..(rect.right + outerReach)) {
            val d = abs(pos.x - rect.right)
            if (d < bestEdgeDist) {
                bestEdgeDist = d
                bestEdge = DragTarget.HANDLE_RIGHT
            }
        }
    }

    if (bestEdge != DragTarget.NONE) return bestEdge

    // 4. Fallback move grab for ultra-tiny boxes
    if (rect.inflate(4f * densityPx).contains(pos)) {
        return DragTarget.MOVE_BOX
    }

    return DragTarget.NONE
}

private fun DrawScope.drawWatermarkBox(
    box: NormalizedBox,
    mediaLeft: Float,
    mediaTop: Float,
    mediaWidth: Float,
    mediaHeight: Float,
    isSelected: Boolean,
    isShowingCleanResult: Boolean,
    primaryColor: Color,
    secondaryColor: Color
) {
    val l = mediaLeft + box.left * mediaWidth
    val t = mediaTop + box.top * mediaHeight
    val r = mediaLeft + box.right * mediaWidth
    val b = mediaTop + box.bottom * mediaHeight
    val w = r - l
    val h = b - t
    val accent = if (isSelected) primaryColor else secondaryColor.copy(alpha = 0.85f)

    // Keep box fill completely transparent once cleaned preview is displayed so user can inspect quality
    if (!isShowingCleanResult) {
        drawRect(
            color = accent.copy(alpha = if (isSelected) 0.12f else 0.06f),
            topLeft = Offset(l, t),
            size = Size(w, h)
        )
    }

    // Crisp dashed outline
    drawRect(
        color = Color.White.copy(alpha = if (isShowingCleanResult) 0.55f else 0.85f),
        topLeft = Offset(l, t),
        size = Size(w, h),
        style = Stroke(
            width = 1.4.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
        )
    )

    if (isSelected) {
        if (!isShowingCleanResult) {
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
        }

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

        // 4 corner knobs
        val cornerRadius = 6.5.dp.toPx()
        listOf(
            Offset(l, t),
            Offset(r, t),
            Offset(l, b),
            Offset(r, b)
        ).forEach { pt ->
            drawCircle(color = accent, radius = cornerRadius, center = pt)
            drawCircle(
                color = Color(0xFF0A0D14),
                radius = cornerRadius * 0.45f,
                center = pt
            )
        }

        // 4 edge resize pills
        val pillLong = min(16.dp.toPx(), w * 0.32f).coerceAtLeast(8.dp.toPx())
        val pillVert = min(16.dp.toPx(), h * 0.32f).coerceAtLeast(8.dp.toPx())
        val pillShort = 4.5.dp.toPx()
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
    }
}
