package com.example.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.example.domain.CompanionMood
import com.example.domain.WorldMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Software-mixed procedural PCM audio engine:
 * - Warm ambient room tone (Main Room) vs hushed stillness (White Expanse)
 * - Gentle music-box bell lullaby when active
 * - Cute mood-modulated female synth voice chirps
 * - Soft typewriter text clicks
 *
 * Uses a single persistent streaming AudioTrack to avoid AudioFlinger track leaks.
 */
class ProceduralSynthAudioEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var renderJob: Job? = null
    private var audioTrack: AudioTrack? = null

    @Volatile var ambienceEnabled: Boolean = true
    @Volatile var chirpsEnabled: Boolean = true
    @Volatile var clicksEnabled: Boolean = true
    @Volatile var musicBoxPlaying: Boolean = false
    @Volatile var activeMap: WorldMap = WorldMap.MAIN_ROOM
    @Volatile private var paused: Boolean = false

    private class ActiveTone(
        val samples: FloatArray,
        var cursor: Int = 0
    )

    private val activeSfx = ConcurrentLinkedQueue<ActiveTone>()

    private var ambientPhase1 = 0.0
    private var ambientPhase2 = 0.0
    private var lfoPhase = 0.0
    private var noiseState = 1234567L

    private var musicStepTimer = 0
    private var musicStepIndex = 0
    private val musicBoxNotesHz = doubleArrayOf(
        659.25, 783.99, 1046.50, 987.77,
        783.99, 880.00, 659.25, 587.33,
        659.25, 783.99, 1046.50, 1174.66,
        1046.50, 880.00, 783.99, 523.25
    )

    fun start() {
        if (renderJob?.isActive == true) return
        paused = false
        renderJob = scope.launch {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2048)

            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (e: Exception) {
                Log.w(TAG, "AudioTrack init unavailable", e)
                return@launch
            }

            audioTrack = track
            try {
                track.play()
                val chunkFrames = 512
                val pcm = ShortArray(chunkFrames)
                val stepFrames = (SAMPLE_RATE * 0.42).toInt()

                while (isActive) {
                    if (paused) {
                        delay(60)
                        continue
                    }

                    for (i in 0 until chunkFrames) {
                        var mix = 0.0

                        // 1. Ambience layer
                        if (ambienceEnabled) {
                            lfoPhase += TWO_PI * 0.18 / SAMPLE_RATE
                            if (lfoPhase > TWO_PI) lfoPhase -= TWO_PI
                            val lfo = 0.75 + 0.25 * sin(lfoPhase)

                            noiseState = (noiseState * 1664525L + 1013904223L) and 0xFFFFFFFFL
                            val white = ((noiseState and 0xFFFF).toDouble() / 32768.0) - 1.0

                            if (activeMap == WorldMap.MAIN_ROOM) {
                                ambientPhase1 += TWO_PI * 174.61 / SAMPLE_RATE
                                ambientPhase2 += TWO_PI * 261.63 / SAMPLE_RATE
                                if (ambientPhase1 > TWO_PI) ambientPhase1 -= TWO_PI
                                if (ambientPhase2 > TWO_PI) ambientPhase2 -= TWO_PI
                                val hum = (sin(ambientPhase1) * 0.018 + sin(ambientPhase2) * 0.012) * lfo
                                mix += hum + white * 0.0025
                            } else {
                                // Empty flat white land: whisper-quiet stillness
                                mix += white * 0.0008 * lfo
                            }
                        }

                        // 2. Music box bell arpeggio when she winds/plays it
                        if (musicBoxPlaying && activeMap == WorldMap.MAIN_ROOM) {
                            if (musicStepTimer <= 0) {
                                val noteHz = musicBoxNotesHz[musicStepIndex % musicBoxNotesHz.size]
                                musicStepIndex++
                                musicStepTimer = stepFrames
                                enqueueMusicBell(noteHz)
                            } else {
                                musicStepTimer--
                            }
                        }

                        // 3. Active one-shot SFX (voice chirps, clicks, music bell plucks)
                        val it = activeSfx.iterator()
                        while (it.hasNext()) {
                            val tone = it.next()
                            if (tone.cursor < tone.samples.size) {
                                mix += tone.samples[tone.cursor]
                                tone.cursor++
                            } else {
                                it.remove()
                            }
                        }

                        val clamped = mix.coerceIn(-0.92, 0.92)
                        pcm[i] = (clamped * 32767.0).toInt().toShort()
                    }

                    track.write(pcm, 0, pcm.size)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Audio render loop stopped", e)
            } finally {
                runCatching { track.stop() }
                runCatching { track.release() }
                if (audioTrack === track) audioTrack = null
            }
        }
    }

    fun setPaused(isPaused: Boolean) {
        paused = isPaused
        runCatching {
            if (isPaused) audioTrack?.pause() else audioTrack?.play()
        }
    }

    fun release() {
        renderJob?.cancel()
        scope.cancel()
        activeSfx.clear()
    }

    fun playTextClick() {
        if (!clicksEnabled || paused) return
        if (activeSfx.size > 10) return
        val len = (SAMPLE_RATE * 0.014).toInt()
        val arr = FloatArray(len)
        var phase = 0.0
        for (i in 0 until len) {
            val t = i.toDouble() / len
            val freq = 1450.0 - t * 650.0
            phase += TWO_PI * freq / SAMPLE_RATE
            val env = exp(-t * 7.5) * sin(PI * minOf(t * 10.0, 1.0) * 0.5)
            arr[i] = (sin(phase) * env * 0.09).toFloat()
        }
        activeSfx.add(ActiveTone(arr))
    }

    fun playVoiceChirp(mood: CompanionMood, seedChar: Char) {
        if (!chirpsEnabled || paused) return
        if (activeSfx.size > 8) return
        val jitter = ((seedChar.code % 7) - 3) * 18.0
        val (baseFreq, glide, durSec, amp) = when (mood) {
            CompanionMood.HAPPY -> Quad(590.0 + jitter, 110.0, 0.068, 0.14)
            CompanionMood.EXCITED -> Quad(640.0 + jitter, 160.0, 0.065, 0.16)
            CompanionMood.CURIOUS -> Quad(520.0 + jitter, 145.0, 0.075, 0.13)
            CompanionMood.SHY -> Quad(610.0 + jitter, 35.0, 0.058, 0.10)
            CompanionMood.SLEEPY -> Quad(370.0 + jitter * 0.5, -55.0, 0.095, 0.10)
            CompanionMood.SAD -> Quad(420.0 + jitter * 0.5, -65.0, 0.085, 0.11)
            CompanionMood.CONFUSED -> Quad(470.0 + jitter, -35.0, 0.072, 0.12)
            CompanionMood.NEUTRAL -> Quad(530.0 + jitter, 45.0, 0.065, 0.12)
        }
        val len = (SAMPLE_RATE * durSec).toInt()
        val arr = FloatArray(len)
        var phase = 0.0
        for (i in 0 until len) {
            val t = i.toDouble() / len
            val freq = baseFreq + glide * t
            phase += TWO_PI * freq / SAMPLE_RATE
            // Smooth Hann-like syllable envelope
            val env = sin(PI * t)
            val voice = sin(phase) * 0.78 + sin(phase * 2.0) * 0.22
            arr[i] = (voice * env * amp).toFloat()
        }
        activeSfx.add(ActiveTone(arr))
    }

    fun playBellChime() {
        enqueueMusicBell(1046.50, durationSec = 0.65, amplitude = 0.15)
    }

    private fun enqueueMusicBell(
        freqHz: Double,
        durationSec: Double = 0.55,
        amplitude: Double = 0.10
    ) {
        if (activeSfx.size > 12) return
        val len = (SAMPLE_RATE * durationSec).toInt()
        val arr = FloatArray(len)
        var p1 = 0.0
        var p2 = 0.0
        for (i in 0 until len) {
            val t = i.toDouble() / len
            p1 += TWO_PI * freqHz / SAMPLE_RATE
            p2 += TWO_PI * (freqHz * 2.0) / SAMPLE_RATE
            val attack = minOf(1.0, t * 40.0)
            val decay = exp(-t * 5.2)
            val tone = sin(p1) * 0.8 + sin(p2) * 0.2
            arr[i] = (tone * attack * decay * amplitude).toFloat()
        }
        activeSfx.add(ActiveTone(arr))
    }

    private data class Quad(val a: Double, val b: Double, val c: Double, val d: Double)

    companion object {
        private const val TAG = "SynthAudio"
        private const val SAMPLE_RATE = 22050
        private const val TWO_PI = 2.0 * PI
    }
}
