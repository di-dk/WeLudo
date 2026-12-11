package com.dipesh.weludo

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Background music, synthesized once on first launch into a seamless 8-bar loop:
 * soft chord pad, bass, a bright pentatonic melody and a light madal-style beat.
 */
class Music(private val ctx: Context) {
    private var player: MediaPlayer? = null
    private var wanted = false
    var enabled = true
        set(v) { field = v; if (v) resume() else pause() }

    private val sr = 22050
    private val file get() = File(ctx.filesDir, "bgm_v1.wav")

    fun start() {
        wanted = true
        if (!enabled) return
        if (player != null) { resume(); return }
        Thread {
            try {
                if (!file.exists()) render(file)
                val mp = MediaPlayer()
                mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                mp.setDataSource(file.path)
                mp.isLooping = true
                mp.setVolume(0.32f, 0.32f)
                mp.prepare()
                synchronized(this) {
                    player = mp
                    if (wanted && enabled) mp.start()
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    @Synchronized fun resume() { wanted = true; if (enabled) player?.let { if (!it.isPlaying) it.start() } }
    @Synchronized fun pause() { player?.let { if (it.isPlaying) it.pause() } }
    @Synchronized fun stopForBackground() { wanted = false; pause() }
    @Synchronized fun release() { player?.release(); player = null }

    // ---------- composition ----------
    private fun midi(n: Int) = 440.0 * Math.pow(2.0, (n - 69) / 12.0)

    private fun render(out: File) {
        val bpm = 112.0
        val beat = 60.0 / bpm
        val bars = 8
        val total = (bars * 4 * beat * sr).toInt()
        val b = FloatArray(total)
        val rnd = Random(11)

        fun note(at: Double, dur: Double, f: Double, amp: Double, attack: Double, decay: Double, bright: Double) {
            val s0 = (at * sr).toInt(); val n = (dur * sr).toInt()
            var ph = 0.0
            for (i in 0 until n) {
                val idx = (s0 + i) % total          // wrap so the loop is seamless
                val t = i.toDouble() / sr
                ph += 2 * PI * f / sr
                val env = (t / attack).coerceAtMost(1.0) * exp(-decay * t) * (if (i > n - 400) (n - i) / 400.0 else 1.0)
                b[idx] += (amp * env * (sin(ph) + bright * sin(2 * ph) * 0.5 + bright * sin(3 * ph) * 0.2)).toFloat()
            }
        }

        fun drum(at: Double, f0: Double, amp: Double, noise: Double, len: Double) {
            val s0 = (at * sr).toInt(); val n = (len * sr).toInt()
            var ph = 0.0
            for (i in 0 until n) {
                val idx = (s0 + i) % total
                val t = i.toDouble() / sr
                val f = f0 * (1 + 1.5 * exp(-t * 40))
                ph += 2 * PI * f / sr
                val env = exp(-t * 18)
                b[idx] += (amp * env * (sin(ph) + noise * (rnd.nextDouble() * 2 - 1))).toFloat()
            }
        }

        // C – G – Am – F, twice
        val chords = arrayOf(intArrayOf(60, 64, 67), intArrayOf(55, 59, 62), intArrayOf(57, 60, 64), intArrayOf(53, 57, 60))
        val bass = intArrayOf(36, 43, 45, 41)
        for (bar in 0 until bars) {
            val c = chords[bar % 4]
            val t0 = bar * 4 * beat
            for (nn in c) note(t0, 4 * beat, midi(nn), 0.055, 0.25, 0.35, 0.15)       // pad
            for (k in 0 until 4) {
                note(t0 + k * beat, beat * 0.9, midi(bass[bar % 4]), 0.16, 0.01, 3.0, 0.4) // bass on each beat
                note(t0 + k * beat + beat / 2, beat * 0.4, midi(bass[bar % 4] + 12), 0.06, 0.01, 6.0, 0.3)
            }
            // madal-like beat: low "dhin" on 1 & 3, high "ta" on offbeats
            drum(t0, 90.0, 0.35, 0.05, 0.35); drum(t0 + 2 * beat, 90.0, 0.3, 0.05, 0.35)
            for (k in 0 until 8) if (k % 2 == 1) drum(t0 + k * beat / 2, 320.0, 0.12, 0.35, 0.09)
            drum(t0 + 3.5 * beat, 200.0, 0.14, 0.2, 0.15)
        }
        // cheerful pentatonic melody (C D E G A), two 4-bar phrases
        val mel = intArrayOf(
            76, 79, 81, 79, 76, 74, 72, 74,   76, 76, 74, 72, 74, 67, 69, 72,
            72, 74, 76, 79, 81, 79, 76, 74,   72, 74, 76, 74, 72, 69, 72, -1,
            79, 81, 84, 81, 79, 76, 74, 76,   79, 79, 76, 74, 76, 72, 74, 76,
            72, 76, 79, 76, 74, 72, 69, 72,   74, 72, 69, 67, 69, 72, 72, -1
        )
        for ((i, nn) in mel.withIndex()) {
            if (nn < 0) continue
            note(i * beat / 2, beat * 0.55, midi(nn), 0.09, 0.008, 5.5, 0.35)
            note(i * beat / 2 + 0.003, beat * 0.5, midi(nn + 12), 0.025, 0.008, 7.0, 0.0) // sparkle
        }

        var peak = 0.0001f
        for (v in b) peak = maxOf(peak, kotlin.math.abs(v))
        val gain = 0.8f / peak
        val bb = ByteBuffer.allocate(44 + total * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + total * 2); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(1); bb.putShort(1)
        bb.putInt(sr); bb.putInt(sr * 2); bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(total * 2)
        for (v in b) bb.putShort((v * gain * 32767).toInt().coerceIn(-32768, 32767).toShort())
        val tmp = File(out.path + ".tmp")
        FileOutputStream(tmp).use { it.write(bb.array()) }
        tmp.renameTo(out)
    }
}
