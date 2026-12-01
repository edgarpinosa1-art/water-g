package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.engine.music.DrumTrack
import com.example.engine.music.SynthInstrumentPreset
import com.example.ui.MusicStudioUiState
import kotlin.math.roundToInt

@Composable
fun MusicStudioScreen(
    state: MusicStudioUiState,
    onPromptChange: (String) -> Unit,
    onComposeWithAi: () -> Unit,
    onTogglePlayback: () -> Unit,
    onApplyPreset: (SynthInstrumentPreset) -> Unit,
    onUpdateBpm: (Int) -> Unit,
    onUpdateSwing: (Float) -> Unit,
    onUpdateReverb: (Float) -> Unit,
    onUpdateExportBars: (Int) -> Unit,
    onToggleDrumStep: (DrumTrack, Int) -> Unit,
    onCycleBassNote: (Int) -> Unit,
    onCycleLeadNote: (Int) -> Unit,
    onCycleChordSlot: (Int) -> Unit,
    onToggleTrackMute: (drum: Boolean?, bass: Boolean?, chords: Boolean?, lead: Boolean?) -> Unit,
    onUpdateTrackVolume: (drum: Float?, bass: Float?, chords: Float?, lead: Float?) -> Unit,
    onUpdateLyrics: (String) -> Unit,
    onToggleSpeakLyrics: () -> Unit,
    onExportTrack: (asM4a: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedSubTab by rememberSaveable { mutableIntStateOf(0) }
    val project = state.project

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header + Transport + Live Spectrum Scope
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                    MaterialTheme.shapes.large
                )
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = project.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${project.genre} • ${project.musicalKey} • Bar ${state.currentBar + 1}/4",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    Button(
                        onClick = onTogglePlayback,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isPlaying) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.secondary
                            },
                            contentColor = if (state.isPlaying) {
                                MaterialTheme.colorScheme.onError
                            } else {
                                MaterialTheme.colorScheme.onSecondary
                            }
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("music_play_button")
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = if (state.isPlaying) "Stop" else "Play"
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.isPlaying) "Stop" else "Play")
                    }
                }

                // Real-time Spectrum Scope Visualizer
                SpectrumScopeCanvas(
                    bars = state.spectrumBars,
                    isPlaying = state.isPlaying,
                    activeStep = state.currentStep,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(MaterialTheme.shapes.small)
                )

                // BPM + Bars + Export Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onUpdateBpm(project.bpm - 2) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Rounded.Remove, contentDescription = "Decrease BPM", modifier = Modifier.size(18.dp))
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "${project.bpm} BPM",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        IconButton(
                            onClick = { onUpdateBpm(project.bpm + 2) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Increase BPM", modifier = Modifier.size(18.dp))
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(4, 8, 16).forEach { bars ->
                            FilterChip(
                                selected = project.exportBars == bars,
                                onClick = { onUpdateExportBars(bars) },
                                label = { Text("${bars}B", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.height(30.dp)
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = state.exportProgress != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val pct = ((state.exportProgress ?: 0f) * 100f).roundToInt()
                        Text(
                            text = "Rendering 44.1kHz Stereo Master ($pct%)...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        LinearProgressIndicator(
                            progress = { state.exportProgress ?: 0f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { onExportTrack(true) },
                        enabled = state.exportProgress == null,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .testTag("music_export_m4a_button")
                    ) {
                        Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export M4A")
                    }
                    OutlinedButton(
                        onClick = { onExportTrack(false) },
                        enabled = state.exportProgress == null,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .testTag("music_export_wav_button")
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Master WAV")
                    }
                }
            }
        }

        // AI Songwriter & Preset Bar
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
                Text(
                    text = "AI SONG ARCHITECT + OFFLINE SYNTH",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SynthInstrumentPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = project.preset == preset,
                            onClick = { onApplyPreset(preset) },
                            label = { Text(preset.displayName, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier.height(32.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = state.promptInput,
                        onValueChange = onPromptChange,
                        placeholder = {
                            Text(
                                "e.g. Tagalog chill R&B hugot, 92 BPM...",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("music_prompt_input")
                    )
                    Button(
                        onClick = onComposeWithAi,
                        enabled = !state.isComposingAi,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("music_ai_compose_button")
                    ) {
                        if (state.isComposingAi) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Compose")
                        }
                    }
                }
            }
        }

        // Studio Sub-Tabs
        TabRow(
            selectedTabIndex = selectedSubTab,
            containerColor = MaterialTheme.colorScheme.surface,
            modifier = Modifier.clip(MaterialTheme.shapes.small)
        ) {
            Tab(
                selected = selectedSubTab == 0,
                onClick = { selectedSubTab = 0 },
                icon = { Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp)) },
                text = { Text("Beat Grid", maxLines = 1) }
            )
            Tab(
                selected = selectedSubTab == 1,
                onClick = { selectedSubTab = 1 },
                icon = { Icon(Icons.Rounded.Piano, contentDescription = null, modifier = Modifier.size(18.dp)) },
                text = { Text("Chords & Notes", maxLines = 1) }
            )
            Tab(
                selected = selectedSubTab == 2,
                onClick = { selectedSubTab = 2 },
                icon = { Icon(Icons.Rounded.Lyrics, contentDescription = null, modifier = Modifier.size(18.dp)) },
                text = { Text("Lyrics", maxLines = 1) }
            )
        }

        when (selectedSubTab) {
            0 -> BeatGridPanel(
                state = state,
                onToggleDrumStep = onToggleDrumStep,
                onUpdateSwing = onUpdateSwing,
                onUpdateReverb = onUpdateReverb,
                onToggleTrackMute = onToggleTrackMute,
                onUpdateTrackVolume = onUpdateTrackVolume
            )
            1 -> ChordsAndMelodyPanel(
                state = state,
                onCycleChordSlot = onCycleChordSlot,
                onCycleBassNote = onCycleBassNote,
                onCycleLeadNote = onCycleLeadNote
            )
            else -> LyricsAndVocalPanel(
                lyrics = project.lyrics,
                isSpeaking = state.isSpeakingLyrics,
                onUpdateLyrics = onUpdateLyrics,
                onToggleSpeakLyrics = onToggleSpeakLyrics
            )
        }
    }
}

@Composable
private fun SpectrumScopeCanvas(
    bars: FloatArray,
    isPlaying: Boolean,
    activeStep: Int,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val surfaceBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)

    Canvas(modifier = modifier.background(surfaceBg)) {
        val count = bars.size
        val gap = 4.dp.toPx()
        val barWidth = ((size.width - gap * (count + 1)) / count).coerceAtLeast(3f)

        // Subtle 16-step beat ticks at top
        val stepWidth = size.width / 16f
        for (s in 0 until 16) {
            val isCur = isPlaying && s == activeStep
            drawRect(
                color = if (isCur) secondary else primary.copy(alpha = 0.16f),
                topLeft = Offset(s * stepWidth + 2f, 2f),
                size = Size((stepWidth - 4f).coerceAtLeast(2f), if (isCur) 4.dp.toPx() else 2.dp.toPx())
            )
        }

        val maxBarH = size.height - 12.dp.toPx()
        for (i in 0 until count) {
            val norm = if (isPlaying) bars[i].coerceIn(0.08f, 1f) else 0.12f
            val h = maxBarH * norm
            val x = gap + i * (barWidth + gap)
            val y = size.height - h - 2.dp.toPx()
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(secondary, primary)),
                topLeft = Offset(x, y),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            )
        }
    }
}

@Composable
private fun BeatGridPanel(
    state: MusicStudioUiState,
    onToggleDrumStep: (DrumTrack, Int) -> Unit,
    onUpdateSwing: (Float) -> Unit,
    onUpdateReverb: (Float) -> Unit,
    onToggleTrackMute: (drum: Boolean?, bass: Boolean?, chords: Boolean?, lead: Boolean?) -> Unit,
    onUpdateTrackVolume: (drum: Float?, bass: Float?, chords: Float?, lead: Float?) -> Unit
) {
    val project = state.project
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), MaterialTheme.shapes.medium)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "16-STEP DRUM SEQUENCER",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            DrumStepRow(
                label = DrumTrack.KICK.label,
                steps = project.kickSteps,
                activeStep = state.currentStep,
                isPlaying = state.isPlaying,
                onToggle = { onToggleDrumStep(DrumTrack.KICK, it) }
            )
            DrumStepRow(
                label = DrumTrack.SNARE.label,
                steps = project.snareSteps,
                activeStep = state.currentStep,
                isPlaying = state.isPlaying,
                onToggle = { onToggleDrumStep(DrumTrack.SNARE, it) }
            )
            DrumStepRow(
                label = DrumTrack.HIHAT.label,
                steps = project.hihatSteps,
                activeStep = state.currentStep,
                isPlaying = state.isPlaying,
                onToggle = { onToggleDrumStep(DrumTrack.HIHAT, it) }
            )
            DrumStepRow(
                label = DrumTrack.CLAP.label,
                steps = project.clapSteps,
                activeStep = state.currentStep,
                isPlaying = state.isPlaying,
                onToggle = { onToggleDrumStep(DrumTrack.CLAP, it) }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Swing ${(project.swing * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = project.swing,
                        onValueChange = onUpdateSwing,
                        valueRange = 0f..0.55f,
                        modifier = Modifier.height(32.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Reverb ${(project.reverb * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = project.reverb,
                        onValueChange = onUpdateReverb,
                        valueRange = 0f..0.85f,
                        modifier = Modifier.height(32.dp)
                    )
                }
            }

            Text(
                text = "STEM MIXER (MUTE / LEVEL)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            TrackMixerSlider(
                name = "Drums",
                muted = project.drumMuted,
                volume = project.drumVolume,
                onToggleMute = { onToggleTrackMute(!project.drumMuted, null, null, null) },
                onVolumeChange = { onUpdateTrackVolume(it, null, null, null) }
            )
            TrackMixerSlider(
                name = "Bass",
                muted = project.bassMuted,
                volume = project.bassVolume,
                onToggleMute = { onToggleTrackMute(null, !project.bassMuted, null, null) },
                onVolumeChange = { onUpdateTrackVolume(null, it, null, null) }
            )
            TrackMixerSlider(
                name = "Chords",
                muted = project.chordsMuted,
                volume = project.chordVolume,
                onToggleMute = { onToggleTrackMute(null, null, !project.chordsMuted, null) },
                onVolumeChange = { onUpdateTrackVolume(null, null, it, null) }
            )
            TrackMixerSlider(
                name = "Lead",
                muted = project.leadMuted,
                volume = project.leadVolume,
                onToggleMute = { onToggleTrackMute(null, null, null, !project.leadMuted) },
                onVolumeChange = { onUpdateTrackVolume(null, null, null, it) }
            )
        }
    }
}

@Composable
private fun DrumStepRow(
    label: String,
    steps: List<Boolean>,
    activeStep: Int,
    isPlaying: Boolean,
    onToggle: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for (i in 0 until 16) {
                val on = steps.getOrElse(i) { false }
                val isPlayhead = isPlaying && activeStep == i
                val isBeatStart = i % 4 == 0
                val bg = when {
                    on -> MaterialTheme.colorScheme.primary
                    isBeatStart -> MaterialTheme.colorScheme.surfaceVariant
                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                }
                Box(
                    modifier = Modifier
                        .size(width = 30.dp, height = 38.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(bg)
                        .border(
                            width = if (isPlayhead) 2.dp else 0.dp,
                            color = if (isPlayhead) MaterialTheme.colorScheme.secondary else bg,
                            shape = RoundedCornerShape(6.dp)
                        )
                        .clickable { onToggle(i) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${i + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun TrackMixerSlider(
    name: String,
    muted: Boolean,
    volume: Float,
    onToggleMute: () -> Unit,
    onVolumeChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IconButton(onClick = onToggleMute, modifier = Modifier.size(36.dp)) {
            Icon(
                imageVector = if (muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                contentDescription = "Mute $name",
                tint = if (muted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = name,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.width(54.dp)
        )
        Slider(
            value = volume,
            onValueChange = onVolumeChange,
            valueRange = 0f..1.2f,
            modifier = Modifier
                .weight(1f)
                .height(30.dp)
        )
    }
}

@Composable
private fun ChordsAndMelodyPanel(
    state: MusicStudioUiState,
    onCycleChordSlot: (Int) -> Unit,
    onCycleBassNote: (Int) -> Unit,
    onCycleLeadNote: (Int) -> Unit
) {
    val project = state.project
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), MaterialTheme.shapes.medium)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "4-BAR CHORD PROGRESSION (TAP TO CHANGE)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                project.chords.forEachIndexed { idx, chord ->
                    val isActiveBar = state.isPlaying && (state.currentBar % project.chords.size) == idx
                    Surface(
                        onClick = { onCycleChordSlot(idx) },
                        color = if (isActiveBar) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .border(
                                1.dp,
                                if (isActiveBar) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                MaterialTheme.shapes.small
                            )
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = chord.symbol,
                                style = MaterialTheme.typography.titleMedium,
                                color = if (isActiveBar) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Bar ${idx + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            MidiNoteStepRow(
                title = "BASSLINE NOTES (TAP STEP TO CYCLE)",
                notes = project.bassMidi,
                activeStep = state.currentStep,
                isPlaying = state.isPlaying,
                onTapStep = onCycleBassNote
            )

            MidiNoteStepRow(
                title = "LEAD MELODY NOTES (TAP STEP TO CYCLE)",
                notes = project.leadMidi,
                activeStep = state.currentStep,
                isPlaying = state.isPlaying,
                onTapStep = onCycleLeadNote
            )
        }
    }
}

@Composable
private fun MidiNoteStepRow(
    title: String,
    notes: List<Int>,
    activeStep: Int,
    isPlaying: Boolean,
    onTapStep: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for (i in 0 until 16) {
                val midi = notes.getOrElse(i) { 0 }
                val isCur = isPlaying && activeStep == i
                val bg = when {
                    midi > 0 -> MaterialTheme.colorScheme.secondaryContainer
                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                }
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 42.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(bg)
                        .border(
                            width = if (isCur) 2.dp else 0.dp,
                            color = if (isCur) MaterialTheme.colorScheme.primary else bg,
                            shape = RoundedCornerShape(6.dp)
                        )
                        .clickable { onTapStep(i) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (midi > 0) midiToName(midi) else "•",
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center,
                        color = if (midi > 0) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricsAndVocalPanel(
    lyrics: String,
    isSpeaking: Boolean,
    onUpdateLyrics: (String) -> Unit,
    onToggleSpeakLyrics: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), MaterialTheme.shapes.medium)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "LYRICS & VOCAL GUIDE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { clipboard.setText(AnnotatedString(lyrics)) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy", style = MaterialTheme.typography.labelSmall)
                    }
                    FilledTonalButton(
                        onClick = onToggleSpeakLyrics,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isSpeaking) "Stop Voice" else "Vocal Guide", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            OutlinedTextField(
                value = lyrics,
                onValueChange = onUpdateLyrics,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp),
                textStyle = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

private fun midiToName(midi: Int): String {
    val names = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    val note = names[midi % 12]
    val octave = (midi / 12) - 1
    return "$note$octave"
}
