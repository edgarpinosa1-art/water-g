package com.example.engine.music

enum class SynthInstrumentPreset(
    val displayName: String,
    val defaultBpm: Int,
    val defaultSwing: Float,
    val defaultReverb: Float
) {
    TRAP_808("Trap 808", defaultBpm = 140, defaultSwing = 0.08f, defaultReverb = 0.28f),
    LOFI_RHODES("Lo-Fi Chill", defaultBpm = 84, defaultSwing = 0.22f, defaultReverb = 0.42f),
    PINOY_RNB("R&B Groove", defaultBpm = 94, defaultSwing = 0.16f, defaultReverb = 0.36f),
    SYNTHWAVE("Synthwave", defaultBpm = 114, defaultSwing = 0.04f, defaultReverb = 0.48f),
    EDM_HOUSE("EDM House", defaultBpm = 126, defaultSwing = 0.05f, defaultReverb = 0.32f),
    PHONK_DRIFT("Phonk Drift", defaultBpm = 132, defaultSwing = 0.10f, defaultReverb = 0.26f)
}

enum class DrumTrack(val label: String) {
    KICK("Kick"),
    SNARE("Snare"),
    HIHAT("Hi-Hat"),
    CLAP("Clap/Perc")
}

data class ChordSlot(
    val symbol: String,
    val rootMidi: Int,
    val intervals: List<Int>
)

data class SongProject(
    val title: String = "Midnight Manila Groove",
    val genre: String = "Lo-Fi R&B",
    val musicalKey: String = "C Minor",
    val bpm: Int = 92,
    val swing: Float = 0.16f,
    val reverb: Float = 0.35f,
    val preset: SynthInstrumentPreset = SynthInstrumentPreset.LOFI_RHODES,
    val kickSteps: List<Boolean> = listOf(
        true, false, false, false, false, false, true, false,
        false, false, true, false, false, false, false, false
    ),
    val snareSteps: List<Boolean> = listOf(
        false, false, false, false, true, false, false, false,
        false, false, false, false, true, false, false, true
    ),
    val hihatSteps: List<Boolean> = listOf(
        true, false, true, true, true, false, true, false,
        true, true, true, false, true, false, true, true
    ),
    val clapSteps: List<Boolean> = listOf(
        false, false, false, false, true, false, false, false,
        false, false, false, false, true, false, false, false
    ),
    // 16 steps of MIDI notes (0 = rest)
    val bassMidi: List<Int> = listOf(
        36, 0, 0, 36, 0, 0, 44, 0,
        41, 0, 0, 41, 43, 0, 39, 0
    ),
    val leadMidi: List<Int> = listOf(
        72, 0, 75, 0, 79, 0, 75, 0,
        74, 0, 72, 0, 70, 0, 67, 0
    ),
    val chords: List<ChordSlot> = listOf(
        ChordSlot("Cm9", 48, listOf(0, 3, 7, 10, 14)),
        ChordSlot("Abmaj7", 44, listOf(0, 4, 7, 11)),
        ChordSlot("Fm7", 41, listOf(0, 3, 7, 10)),
        ChordSlot("G7sus4", 43, listOf(0, 5, 7, 10))
    ),
    val lyrics: String = """
        [Verse 1]
        Neon lights reflecting on the midnight rain
        Cruising down the boulevard to clear my brain
        808s hitting heavy underneath the sky
        Turn the volume up and let the worries fly

        [Chorus]
        We got the rhythm locked in stereo tonight
        Every chord is glowing in the city light
        From a spark on Android to a full studio sound
        Hands up in the air until the sun comes down
    """.trimIndent(),
    val drumVolume: Float = 0.92f,
    val bassVolume: Float = 0.85f,
    val chordVolume: Float = 0.68f,
    val leadVolume: Float = 0.72f,
    val drumMuted: Boolean = false,
    val bassMuted: Boolean = false,
    val chordsMuted: Boolean = false,
    val leadMuted: Boolean = false,
    val exportBars: Int = 8
)

object MusicPresets {
    fun buildPreset(preset: SynthInstrumentPreset): SongProject {
        return when (preset) {
            SynthInstrumentPreset.TRAP_808 -> SongProject(
                title = "808 Obsidian Bounce",
                genre = "Dark Trap",
                musicalKey = "F Minor",
                bpm = preset.defaultBpm,
                swing = preset.defaultSwing,
                reverb = preset.defaultReverb,
                preset = preset,
                kickSteps = listOf(true, false, false, true, false, false, false, false, true, false, true, false, false, false, false, false),
                snareSteps = listOf(false, false, false, false, false, false, false, false, true, false, false, false, false, false, false, false),
                hihatSteps = listOf(true, true, true, true, true, false, true, true, true, true, true, true, true, true, true, true),
                clapSteps = listOf(false, false, false, false, false, false, false, false, true, false, false, false, false, false, true, false),
                bassMidi = listOf(41, 0, 0, 41, 0, 0, 0, 44, 41, 0, 48, 0, 39, 0, 37, 0),
                leadMidi = listOf(77, 0, 80, 77, 0, 75, 0, 72, 77, 0, 84, 0, 80, 79, 77, 0),
                chords = listOf(
                    ChordSlot("Fm", 41, listOf(0, 3, 7, 12)),
                    ChordSlot("Dbmaj7", 37, listOf(0, 4, 7, 11)),
                    ChordSlot("Eb", 39, listOf(0, 4, 7, 12)),
                    ChordSlot("C7", 36, listOf(0, 4, 7, 10))
                )
            )
            SynthInstrumentPreset.LOFI_RHODES -> SongProject(preset = preset)
            SynthInstrumentPreset.PINOY_RNB -> SongProject(
                title = "Manila Sunset Silk",
                genre = "Smooth Pinoy R&B",
                musicalKey = "G Major",
                bpm = preset.defaultBpm,
                swing = preset.defaultSwing,
                reverb = preset.defaultReverb,
                preset = preset,
                kickSteps = listOf(true, false, false, true, false, false, true, false, false, false, true, false, false, true, false, false),
                snareSteps = listOf(false, false, false, false, true, false, false, false, false, false, false, false, true, false, false, false),
                hihatSteps = listOf(true, false, true, true, true, false, true, true, true, false, true, true, true, false, true, false),
                clapSteps = listOf(false, false, false, false, true, false, false, true, false, false, false, false, true, false, false, false),
                bassMidi = listOf(43, 0, 0, 43, 0, 47, 0, 0, 40, 0, 0, 40, 45, 0, 38, 0),
                leadMidi = listOf(79, 0, 78, 76, 74, 0, 71, 0, 74, 0, 76, 79, 78, 0, 74, 0),
                chords = listOf(
                    ChordSlot("Gmaj9", 43, listOf(0, 4, 7, 11, 14)),
                    ChordSlot("Em9", 40, listOf(0, 3, 7, 10, 14)),
                    ChordSlot("Am9", 45, listOf(0, 3, 7, 10, 14)),
                    ChordSlot("D13", 38, listOf(0, 4, 7, 10, 14))
                )
            )
            SynthInstrumentPreset.SYNTHWAVE -> SongProject(
                title = "Neon Skyline 1986",
                genre = "Retro Synthwave",
                musicalKey = "A Minor",
                bpm = preset.defaultBpm,
                swing = preset.defaultSwing,
                reverb = preset.defaultReverb,
                preset = preset,
                kickSteps = listOf(true, false, false, false, true, false, false, false, true, false, false, false, true, false, false, false),
                snareSteps = listOf(false, false, false, false, true, false, false, false, false, false, false, false, true, false, false, false),
                hihatSteps = listOf(false, false, true, false, false, false, true, false, false, false, true, false, false, false, true, true),
                clapSteps = listOf(false, false, false, false, true, false, false, false, false, false, false, false, true, false, false, false),
                bassMidi = listOf(45, 45, 45, 45, 41, 41, 41, 41, 36, 36, 36, 36, 43, 43, 43, 43),
                leadMidi = listOf(81, 0, 79, 76, 81, 0, 84, 0, 79, 0, 76, 72, 74, 0, 76, 0),
                chords = listOf(
                    ChordSlot("Am", 45, listOf(0, 3, 7, 12)),
                    ChordSlot("Fmaj7", 41, listOf(0, 4, 7, 11)),
                    ChordSlot("C", 48, listOf(0, 4, 7, 12)),
                    ChordSlot("G", 43, listOf(0, 4, 7, 12))
                )
            )
            SynthInstrumentPreset.EDM_HOUSE -> SongProject(
                title = "Festival Pulse",
                genre = "EDM Progressive House",
                musicalKey = "D Minor",
                bpm = preset.defaultBpm,
                swing = preset.defaultSwing,
                reverb = preset.defaultReverb,
                preset = preset,
                kickSteps = listOf(true, false, false, false, true, false, false, false, true, false, false, false, true, false, false, false),
                snareSteps = listOf(false, false, false, false, true, false, false, false, false, false, false, false, true, false, false, true),
                hihatSteps = listOf(false, false, true, false, false, false, true, false, false, false, true, false, false, false, true, false),
                clapSteps = listOf(false, false, false, false, true, false, false, false, false, false, false, false, true, false, false, false),
                bassMidi = listOf(38, 0, 38, 50, 0, 38, 50, 0, 46, 0, 46, 58, 48, 0, 48, 0),
                leadMidi = listOf(74, 0, 77, 0, 81, 0, 86, 0, 84, 0, 81, 0, 79, 0, 77, 0),
                chords = listOf(
                    ChordSlot("Dm7", 38, listOf(0, 3, 7, 10)),
                    ChordSlot("Bbmaj7", 46, listOf(0, 4, 7, 11)),
                    ChordSlot("F", 41, listOf(0, 4, 7, 12)),
                    ChordSlot("C", 48, listOf(0, 4, 7, 12))
                )
            )
            SynthInstrumentPreset.PHONK_DRIFT -> SongProject(
                title = "Tokyo Drift 808",
                genre = "Memphis Phonk",
                musicalKey = "E Minor",
                bpm = preset.defaultBpm,
                swing = preset.defaultSwing,
                reverb = preset.defaultReverb,
                preset = preset,
                kickSteps = listOf(true, false, false, true, false, false, true, false, true, false, false, true, false, false, true, false),
                snareSteps = listOf(false, false, false, false, true, false, false, false, false, false, false, false, true, false, false, true),
                hihatSteps = listOf(true, true, true, true, true, true, true, true, true, true, true, true, true, true, true, true),
                clapSteps = listOf(false, false, false, false, true, false, false, false, false, false, false, false, true, false, false, false),
                bassMidi = listOf(40, 0, 0, 40, 0, 0, 40, 0, 48, 0, 47, 0, 43, 0, 40, 0),
                leadMidi = listOf(76, 0, 79, 0, 83, 0, 79, 76, 84, 0, 83, 0, 79, 0, 76, 0),
                chords = listOf(
                    ChordSlot("Em", 40, listOf(0, 3, 7, 12)),
                    ChordSlot("Cmaj7", 48, listOf(0, 4, 7, 11)),
                    ChordSlot("Bm", 47, listOf(0, 3, 7, 12)),
                    ChordSlot("Em", 40, listOf(0, 3, 7, 12))
                )
            )
        }
    }
}
