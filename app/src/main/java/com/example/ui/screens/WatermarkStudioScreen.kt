package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddBox
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engine.inpaint.InpaintEngineMode
import com.example.engine.inpaint.LoadedMediaKind
import com.example.engine.inpaint.NormalizedBox
import com.example.ui.BoxCornerPreset
import com.example.ui.StudioUiState
import com.example.ui.components.InteractiveWatermarkCanvas
import kotlin.math.roundToInt

@Composable
fun WatermarkStudioScreen(
    state: StudioUiState,
    onLoadMediaUri: (Uri) -> Unit,
    onLoadDemoSample: () -> Unit,
    onSeekVideoFrame: (Long) -> Unit,
    onBoxUpdated: (NormalizedBox) -> Unit,
    onBoxSelected: (String) -> Unit,
    onApplyBoxPreset: (BoxCornerPreset) -> Unit,
    onAddBox: () -> Unit,
    onRemoveSelectedBox: () -> Unit,
    onResetToOriginal: () -> Unit,
    onSetEngineMode: (InpaintEngineMode) -> Unit,
    onSetFeatherPx: (Int) -> Unit,
    onToggleBeforeAfter: (Boolean) -> Unit,
    onRunPreview: () -> Unit,
    onExportMedia: () -> Unit,
    onCancelVideoExport: () -> Unit,
    onClearMedia: () -> Unit,
    modifier: Modifier = Modifier
) {
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let(onLoadMediaUri) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let(onLoadMediaUri) }

    val anyFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onLoadMediaUri) }

    if (state.mediaInfo.kind != LoadedMediaKind.NONE && state.originalBitmap != null) {
        BackHandler {
            onClearMedia()
        }
    }

    if (state.mediaInfo.kind == LoadedMediaKind.NONE || state.originalBitmap == null) {
        StudioEmptyLanding(
            onPickImage = {
                imagePicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onPickVideo = {
                videoPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                )
            },
            onPickAnyFile = {
                anyFilePicker.launch(arrayOf("image/*", "video/*"))
            },
            onTrySample = onLoadDemoSample,
            isLoading = state.isProcessingFrame,
            modifier = modifier
        )
    } else {
        StudioWorkspace(
            state = state,
            onSeekVideoFrame = onSeekVideoFrame,
            onBoxUpdated = onBoxUpdated,
            onBoxSelected = onBoxSelected,
            onApplyBoxPreset = onApplyBoxPreset,
            onAddBox = onAddBox,
            onRemoveSelectedBox = onRemoveSelectedBox,
            onResetToOriginal = onResetToOriginal,
            onSetEngineMode = onSetEngineMode,
            onSetFeatherPx = onSetFeatherPx,
            onToggleBeforeAfter = onToggleBeforeAfter,
            onRunPreview = onRunPreview,
            onExportMedia = onExportMedia,
            onCancelVideoExport = onCancelVideoExport,
            onClearMedia = onClearMedia,
            modifier = modifier
        )
    }
}

@Composable
private fun StudioEmptyLanding(
    onPickImage: () -> Unit,
    onPickVideo: () -> Unit,
    onPickAnyFile: () -> Unit,
    onTrySample: () -> Unit,
    isLoading: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Header + Offline Privacy Badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.studio_title),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.studio_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Offline Privacy Pill
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.border(
                1.dp,
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f),
                RoundedCornerShape(999.dp)
            )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = "Offline private processing",
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "100% OFFLINE INPAINTING • ZERO UPLOADS",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }

        // Hero Preview Card with Try Sample CTA
        ElevatedCard(
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                    MaterialTheme.shapes.large
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_demo_sample_photo),
                    contentDescription = "Sample coastal scene",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.12f),
                                    Color(0xFF0A0D14).copy(alpha = 0.92f)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Drag & Resize Precision Box",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White
                    )
                    Text(
                        text = "Multi-scale Telea FMM + Exemplar Patch AI removes logos, dates & watermarks cleanly in milliseconds.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFCBD5E1)
                    )
                    Button(
                        onClick = onTrySample,
                        enabled = !isLoading,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .testTag("try_sample_button")
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AutoFixHigh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(stringResource(R.string.try_sample))
                    }
                }
            }
        }

        // Media Format Pickers
        Text(
            text = "OPEN FROM DEVICE",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MediaPickerTile(
                title = stringResource(R.string.pick_image),
                subtitle = "JPG, PNG, WebP, HEIC",
                icon = Icons.Rounded.Image,
                accent = MaterialTheme.colorScheme.primary,
                onClick = onPickImage,
                modifier = Modifier
                    .weight(1f)
                    .testTag("pick_image_button")
            )
            MediaPickerTile(
                title = stringResource(R.string.pick_video),
                subtitle = "MP4, MKV, MOV, WebM",
                icon = Icons.Rounded.Movie,
                accent = MaterialTheme.colorScheme.secondary,
                onClick = onPickVideo,
                modifier = Modifier
                    .weight(1f)
                    .testTag("pick_video_button")
            )
        }

        OutlinedButton(
            onClick = onPickAnyFile,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("pick_any_file_button"),
            shape = MaterialTheme.shapes.medium
        ) {
            Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text("Browse Any Image or Video File (Files / Drive)")
        }

        // Engine specs summary
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            ),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "On-Device Open-Source Algorithms",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "• LaMa-Style Hybrid AI: Multi-scale pyramid + exemplar texture synthesis\n" +
                        "• Fast Telea FMM: Instant gradient marching for text & timestamps\n" +
                        "• GPU Video Shader: Frame-by-frame OpenGL ES 2.0 inpainting with audio preserved",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun MediaPickerTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier
            .border(
                1.dp,
                accent.copy(alpha = 0.35f),
                MaterialTheme.shapes.medium
            )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                color = accent.copy(alpha = 0.14f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = accent,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun StudioWorkspace(
    state: StudioUiState,
    onSeekVideoFrame: (Long) -> Unit,
    onBoxUpdated: (NormalizedBox) -> Unit,
    onBoxSelected: (String) -> Unit,
    onApplyBoxPreset: (BoxCornerPreset) -> Unit,
    onAddBox: () -> Unit,
    onRemoveSelectedBox: () -> Unit,
    onResetToOriginal: () -> Unit,
    onSetEngineMode: (InpaintEngineMode) -> Unit,
    onSetFeatherPx: (Int) -> Unit,
    onToggleBeforeAfter: (Boolean) -> Unit,
    onRunPreview: () -> Unit,
    onExportMedia: () -> Unit,
    onCancelVideoExport: () -> Unit,
    onClearMedia: () -> Unit,
    modifier: Modifier = Modifier
) {
    val info = state.mediaInfo
    val bitmap = state.originalBitmap ?: return

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        val isWide = maxWidth >= 680.dp

        if (isWide) {
            // Canonical Tablet / Foldable Side-by-Side Workspace
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1.45f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    WorkspaceTopHeader(
                        fileName = info.fileName,
                        dims = "${info.width}×${info.height}",
                        isVideo = info.kind == LoadedMediaKind.VIDEO,
                        lastProcessMs = state.lastProcessMs,
                        onClose = onClearMedia
                    )
                    InteractiveWatermarkCanvas(
                        originalBitmap = bitmap,
                        processedBitmap = state.processedBitmap,
                        boxes = state.boxes,
                        selectedBoxId = state.selectedBoxId,
                        showBeforeAfterSlider = state.showBeforeAfterSlider,
                        onBoxUpdated = onBoxUpdated,
                        onBoxSelected = onBoxSelected,
                        modifier = Modifier.weight(1f)
                    )
                    if (info.kind == LoadedMediaKind.VIDEO && info.durationMs > 0L) {
                        VideoScrubberBar(
                            positionMs = state.videoPositionMs,
                            durationMs = info.durationMs,
                            onSeek = onSeekVideoFrame
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    WorkspaceControlsPanel(
                        state = state,
                        onApplyBoxPreset = onApplyBoxPreset,
                        onAddBox = onAddBox,
                        onRemoveSelectedBox = onRemoveSelectedBox,
                        onResetToOriginal = onResetToOriginal,
                        onSetEngineMode = onSetEngineMode,
                        onSetFeatherPx = onSetFeatherPx,
                        onToggleBeforeAfter = onToggleBeforeAfter,
                        onRunPreview = onRunPreview,
                        onExportMedia = onExportMedia,
                        onCancelVideoExport = onCancelVideoExport
                    )
                }
            }
        } else {
            // Mobile Portrait Layout: Canvas on top, Controls cleanly docked below
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                WorkspaceTopHeader(
                    fileName = info.fileName,
                    dims = "${info.width}×${info.height}",
                    isVideo = info.kind == LoadedMediaKind.VIDEO,
                    lastProcessMs = state.lastProcessMs,
                    onClose = onClearMedia
                )

                InteractiveWatermarkCanvas(
                    originalBitmap = bitmap,
                    processedBitmap = state.processedBitmap,
                    boxes = state.boxes,
                    selectedBoxId = state.selectedBoxId,
                    showBeforeAfterSlider = state.showBeforeAfterSlider,
                    onBoxUpdated = onBoxUpdated,
                    onBoxSelected = onBoxSelected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )

                if (info.kind == LoadedMediaKind.VIDEO && info.durationMs > 0L) {
                    VideoScrubberBar(
                        positionMs = state.videoPositionMs,
                        durationMs = info.durationMs,
                        onSeek = onSeekVideoFrame
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    WorkspaceControlsPanel(
                        state = state,
                        onApplyBoxPreset = onApplyBoxPreset,
                        onAddBox = onAddBox,
                        onRemoveSelectedBox = onRemoveSelectedBox,
                        onResetToOriginal = onResetToOriginal,
                        onSetEngineMode = onSetEngineMode,
                        onSetFeatherPx = onSetFeatherPx,
                        onToggleBeforeAfter = onToggleBeforeAfter,
                        onRunPreview = onRunPreview,
                        onExportMedia = onExportMedia,
                        onCancelVideoExport = onCancelVideoExport
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkspaceTopHeader(
    fileName: String,
    dims: String,
    isVideo: Boolean,
    lastProcessMs: Long?,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (isVideo) Icons.Rounded.VideoFile else Icons.Rounded.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = dims,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (lastProcessMs != null) {
                        Text(
                            text = "• ${lastProcessMs} ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }
        }

        IconButton(
            onClick = onClose,
            modifier = Modifier.testTag("close_media_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Close media"
            )
        }
    }
}

@Composable
private fun VideoScrubberBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = formatDurationMs(positionMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Slider(
                value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                onValueChange = { onSeek(it.toLong()) },
                valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                modifier = Modifier.weight(1f)
            )
            Text(
                text = formatDurationMs(durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun WorkspaceControlsPanel(
    state: StudioUiState,
    onApplyBoxPreset: (BoxCornerPreset) -> Unit,
    onAddBox: () -> Unit,
    onRemoveSelectedBox: () -> Unit,
    onResetToOriginal: () -> Unit,
    onSetEngineMode: (InpaintEngineMode) -> Unit,
    onSetFeatherPx: (Int) -> Unit,
    onToggleBeforeAfter: (Boolean) -> Unit,
    onRunPreview: () -> Unit,
    onExportMedia: () -> Unit,
    onCancelVideoExport: () -> Unit
) {
    val isVideo = state.mediaInfo.kind == LoadedMediaKind.VIDEO

    // Box management toolbar
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilledTonalButton(
            onClick = onAddBox,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.testTag("add_box_button")
        ) {
            Icon(Icons.Rounded.AddBox, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add Box (${state.boxes.size}/4)")
        }

        if (state.boxes.size > 1) {
            OutlinedButton(
                onClick = onRemoveSelectedBox,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.testTag("remove_box_button")
            ) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Remove Box")
            }
        }

        if (state.processedBitmap != null) {
            FilterChip(
                selected = state.showBeforeAfterSlider,
                onClick = { onToggleBeforeAfter(!state.showBeforeAfterSlider) },
                label = { Text("Compare") },
                leadingIcon = {
                    Icon(Icons.Rounded.Compare, contentDescription = null, modifier = Modifier.size(16.dp))
                },
                modifier = Modifier.testTag("compare_toggle_chip")
            )

            TextButton(onClick = onResetToOriginal) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Edit Box")
            }
        }
    }

    // Quick snap corner presets (drag/resize freely anytime after)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Snap:",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        BoxCornerPreset.entries.forEach { preset ->
            FilterChip(
                selected = false,
                onClick = { onApplyBoxPreset(preset) },
                label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) }
            )
        }
    }

    // AI Engine Selector
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                MaterialTheme.shapes.medium
            )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isVideo) "OFFLINE GPU SHADER + FRAME AI" else "OPEN-SOURCE INPAINTING ENGINE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Feather ${state.config.featherPx}px",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (!isVideo) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    InpaintEngineMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.config.mode == mode,
                            onClick = { onSetEngineMode(mode) },
                            label = { Text(mode.shortLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                }
                Text(
                    text = state.config.mode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Edge Blend",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = state.config.featherPx.toFloat(),
                    onValueChange = { onSetFeatherPx(it.roundToInt()) },
                    valueRange = 0f..14f,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    // Video Export Progress Card
    AnimatedVisibility(visible = state.videoExportState.isExporting) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = state.videoExportState.statusText,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "${(state.videoExportState.progress * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                LinearProgressIndicator(
                    progress = { state.videoExportState.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onCancelVideoExport) {
                        Text("Cancel Export", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    // Primary Action Buttons
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        FilledTonalButton(
            onClick = onRunPreview,
            enabled = !state.isProcessingFrame && !state.videoExportState.isExporting,
            modifier = Modifier
                .weight(1f)
                .height(50.dp)
                .testTag("remove_watermark_button"),
            shape = MaterialTheme.shapes.medium
        ) {
            if (state.isProcessingFrame) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(8.dp))
                Text("Cleaning...")
            } else {
                Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (isVideo) "Preview Frame" else "Remove Now")
            }
        }

        Button(
            onClick = onExportMedia,
            enabled = !state.isProcessingFrame && !state.videoExportState.isExporting,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary
            ),
            modifier = Modifier
                .weight(1f)
                .height(50.dp)
                .testTag("export_media_button"),
            shape = MaterialTheme.shapes.medium
        ) {
            Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (isVideo) "Export Video" else "Save Clean")
        }
    }
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "%02d:%02d".format(mins, secs)
}
