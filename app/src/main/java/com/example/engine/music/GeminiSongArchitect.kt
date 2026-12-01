package com.example.engine.music

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val TAG = "GeminiSongArchitect"

class GeminiSongArchitect {

    private val songSchema = Schema.obj(
        properties = mapOf(
            "title" to Schema.string("Catchy creative song title"),
            "genre" to Schema.string("Specific music genre description"),
            "musicalKey" to Schema.string("Musical key e.g. C Minor or G Major"),
            "bpm" to Schema.integer("Tempo in beats per minute between 70 and 160"),
            "preset" to Schema.enumeration(
                values = SynthInstrumentPreset.entries.map { it.name },
                description = "Closest synth engine preset"
            ),
            "kickSteps" to Schema.array(
                items = Schema.integer("1 for hit, 0 for rest"),
                description = "Exactly 16 steps for Kick drum"
            ),
            "snareSteps" to Schema.array(
                items = Schema.integer("1 for hit, 0 for rest"),
                description = "Exactly 16 steps for Snare drum"
            ),
            "hihatSteps" to Schema.array(
                items = Schema.integer("1 for hit, 0 for rest"),
                description = "Exactly 16 steps for Hi-Hat"
            ),
            "clapSteps" to Schema.array(
                items = Schema.integer("1 for hit, 0 for rest"),
                description = "Exactly 16 steps for Clap/Percussion"
            ),
            "bassMidi" to Schema.array(
                items = Schema.integer("MIDI note 33..55, or 0 for rest"),
                description = "Exactly 16 steps for Bassline"
            ),
            "leadMidi" to Schema.array(
                items = Schema.integer("MIDI note 60..86, or 0 for rest"),
                description = "Exactly 16 steps for catchy Lead Melody"
            ),
            "chords" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "symbol" to Schema.string("Chord symbol e.g. Cm9, Fmaj7"),
                        "rootMidi" to Schema.integer("Root MIDI note between 36 and 52"),
                        "intervals" to Schema.array(
                            items = Schema.integer("Semitone offsets from root e.g. 0,3,7,10")
                        )
                    )
                ),
                description = "4-chord harmonic progression"
            ),
            "lyrics" to Schema.string("Full structured song lyrics with [Verse 1], [Chorus], [Verse 2], [Bridge] matching the prompt")
        )
    )

    private val model by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = songSchema
            }
        )
    }

    suspend fun composeSong(
        userPrompt: String,
        preferredPreset: SynthInstrumentPreset,
        existingProject: SongProject
    ): SongProject = withContext(Dispatchers.IO) {
        val cleanPrompt = userPrompt.trim().ifBlank {
            "Create a catchy ${preferredPreset.displayName} beat and song"
        }

        val instruction = """
            You are an expert music producer and songwriter.
            Compose a complete, musically cohesive 16-step beat groove, bassline, lead melody, 4-chord progression, and full lyrics based on:
            "$cleanPrompt"
            Preferred vibe preset: ${preferredPreset.name} (${preferredPreset.displayName}, typical ${preferredPreset.defaultBpm} BPM).
            Rules:
            - kickSteps, snareSteps, hihatSteps, clapSteps MUST each have exactly 16 integers (0 or 1).
            - bassMidi MUST have 16 integers (MIDI 33..55 matching the chord roots, or 0 for rest).
            - leadMidi MUST have 16 integers (MIDI 60..86 forming a catchy in-key melody, or 0 for rest).
            - chords MUST have 4 rich chords matching the key and style.
            - lyrics should match the language and mood requested by the user (Tagalog, English, or Taglish if requested).
        """.trimIndent()

        try {
            val rawJson = withTimeout(60_000L) {
                val response = model.generateContent(instruction)
                response.text ?: throw IllegalStateException("Gemini returned empty song composition.")
            }
            parseSongProjectJson(rawJson, existingProject, preferredPreset)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Song composition timed out", e)
            throw IllegalStateException("AI songwriter timed out after 60 seconds. Please try again.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Song composition failed", e)
            throw IllegalStateException(e.localizedMessage ?: "AI song composition failed.")
        }
    }

    companion object {
        @Suppress("UNCHECKED_CAST")
        internal fun parseSongProjectJson(
            rawJson: String,
            fallback: SongProject,
            preferredPreset: SynthInstrumentPreset
        ): SongProject {
            val root = (PureJsonParser(rawJson).parseValue() as? Map<String, Any?>)
                ?: throw IllegalStateException("Invalid JSON object returned by AI.")

            val presetName = (root["preset"] as? String).orEmpty().ifBlank { preferredPreset.name }
            val resolvedPreset = SynthInstrumentPreset.entries.firstOrNull {
                it.name.equals(presetName, ignoreCase = true)
            } ?: preferredPreset

            fun readStepBooleans(key: String, def: List<Boolean>): List<Boolean> {
                val arr = root[key] as? List<Any?> ?: return def
                return List(16) { idx ->
                    val num = (arr.getOrNull(idx) as? Number)?.toInt()
                    if (num != null) num > 0 else def.getOrElse(idx) { false }
                }
            }

            fun readStepMidi(key: String, minVal: Int, maxVal: Int, def: List<Int>): List<Int> {
                val arr = root[key] as? List<Any?> ?: return def
                return List(16) { idx ->
                    val v = (arr.getOrNull(idx) as? Number)?.toInt()
                    when {
                        v == null -> def.getOrElse(idx) { 0 }
                        v <= 0 -> 0
                        else -> v.coerceIn(minVal, maxVal)
                    }
                }
            }

            val chordsArr = root["chords"] as? List<Any?>
            val parsedChords = if (!chordsArr.isNullOrEmpty()) {
                List(4) { i ->
                    val obj = chordsArr[i % chordsArr.size] as? Map<String, Any?>
                    if (obj != null) {
                        val ivArr = obj["intervals"] as? List<Any?>
                        val intervals = if (!ivArr.isNullOrEmpty()) {
                            ivArr.mapNotNull { (it as? Number)?.toInt()?.coerceIn(0, 24) }
                                .ifEmpty { listOf(0, 3, 7, 10) }
                        } else {
                            listOf(0, 3, 7, 10)
                        }
                        ChordSlot(
                            symbol = (obj["symbol"] as? String).orEmpty().ifBlank { "Cm7" },
                            rootMidi = ((obj["rootMidi"] as? Number)?.toInt() ?: 48).coerceIn(36, 55),
                            intervals = intervals
                        )
                    } else {
                        fallback.chords[i % fallback.chords.size]
                    }
                }
            } else {
                fallback.chords
            }

            return fallback.copy(
                title = (root["title"] as? String).orEmpty().ifBlank { fallback.title },
                genre = (root["genre"] as? String).orEmpty().ifBlank { resolvedPreset.displayName },
                musicalKey = (root["musicalKey"] as? String).orEmpty().ifBlank { fallback.musicalKey },
                bpm = ((root["bpm"] as? Number)?.toInt() ?: resolvedPreset.defaultBpm).coerceIn(68, 168),
                swing = resolvedPreset.defaultSwing,
                reverb = resolvedPreset.defaultReverb,
                preset = resolvedPreset,
                kickSteps = readStepBooleans("kickSteps", fallback.kickSteps),
                snareSteps = readStepBooleans("snareSteps", fallback.snareSteps),
                hihatSteps = readStepBooleans("hihatSteps", fallback.hihatSteps),
                clapSteps = readStepBooleans("clapSteps", fallback.clapSteps),
                bassMidi = readStepMidi("bassMidi", 30, 58, fallback.bassMidi),
                leadMidi = readStepMidi("leadMidi", 56, 88, fallback.leadMidi),
                chords = parsedChords,
                lyrics = (root["lyrics"] as? String).orEmpty().ifBlank { fallback.lyrics }
            )
        }
    }

    private class PureJsonParser(private val src: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) return null
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (pos < src.length) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                if (pos < src.length && src[pos] == ':') pos++
                map[key] = parseValue()
                skipWhitespace()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else {
                    if (pos < src.length && src[pos] == '}') pos++
                    break
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (pos < src.length) {
                list.add(parseValue())
                skipWhitespace()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else {
                    if (pos < src.length && src[pos] == ']') pos++
                    break
                }
            }
            return list
        }

        private fun parseString(): String {
            if (pos >= src.length || src[pos] != '"') return ""
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> if (pos < src.length) {
                        when (val esc = src[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> if (pos + 4 <= src.length) {
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun parseNumber(): Number {
            val start = pos
            while (pos < src.length && src[pos] in "-0123456789.eE+") pos++
            val token = src.substring(start, pos)
            return token.toLongOrNull() ?: token.toDoubleOrNull() ?: 0L
        }

        private fun parseLiteral(lit: String, value: Any?): Any? {
            if (src.startsWith(lit, pos)) pos += lit.length
            return value
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }
}
