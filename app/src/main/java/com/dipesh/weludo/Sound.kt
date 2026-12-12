package com.dipesh.weludo

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** All game sounds are synthesized on first launch (no audio assets needed). */
class Sound(ctx: Context) {
    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(8)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        ).build()
    private val ids = java.util.concurrent.ConcurrentHashMap<String, Int>()
    var enabled = true

    // must be declared before init {} — Kotlin initialises properties in order
    private val sr = 44100
    private val rnd = Random(7)

    init {
        val dir = File(ctx.filesDir, "snd_v14").apply { mkdirs() }
        val gens: Map<String, () -> FloatArray> = mapOf(
            "dice" to ::dice, "step" to ::step, "enter" to ::enter, "capture" to ::capture,
            "home" to ::home, "six" to ::six, "win" to ::win, "bust" to ::bust,
            "click" to ::click, "turn" to ::turn, "land" to ::land, "boom" to ::boom,
            "fire" to ::fire, "power" to ::power, "freeze" to ::freeze, "rocket" to ::rocket, "shield" to ::shieldSnd,
            "collect" to ::collect, "whoosh" to ::whoosh, "fuse" to ::fuse, "start" to ::startJingle,
            "pop" to ::pop, "slash" to ::slash, "firework" to ::firework, "drop" to ::drop,
            "tick" to ::tick, "gong" to ::gong, "out" to ::out, "die" to ::die, "launch" to ::launch, "shatter" to ::shatter, "thunder" to ::thunder, "boing" to ::boing, "splash" to ::splash, "wind" to ::wind, "slip" to ::slip
        )
        Thread {   // synthesize off the UI thread so the first launch is not delayed
        try { ctx.filesDir.listFiles()?.forEach { if (it.isDirectory && it.name.startsWith("snd_v") && it.name != "snd_v14") it.deleteRecursively() } } catch (_: Exception) {}
        for ((name, gen) in gens) {
            val f = File(dir, "$name.wav")
            try {
                if (!f.exists() || f.length() < 1000) writeWav(f, gen())
                ids[name] = pool.load(f.path, 1)
            } catch (_: Exception) {
            }
        }
        }.start()
    }

    fun play(name: String, rate: Float = 1f, vol: Float = 1f) {
        if (!enabled) return
        val id = ids[name] ?: return
        pool.play(id, vol, vol, 1, 0, rate.coerceIn(0.5f, 2f))
    }

    fun release() = pool.release()

    // ---------- synthesis ----------

    private fun buf(sec: Double) = FloatArray((sec * sr).toInt())

    private fun addTone(b: FloatArray, at: Double, dur: Double, f0: Double, f1: Double, amp: Double, decay: Double, harm: Double = 0.0) {
        val s0 = (at * sr).toInt()
        val n = (dur * sr).toInt()
        var ph = 0.0
        var ph2 = 0.0   // a second voice a few cents sharp gives the tone some warmth
        for (i in 0 until n) {
            val idx = s0 + i
            if (idx >= b.size) break
            val t = i.toDouble() / sr
            val f = f0 + (f1 - f0) * (i.toDouble() / n)
            ph += 2 * PI * f / sr
            ph2 += 2 * PI * f * 1.004 / sr
            val attack = (i / (0.006 * sr)).coerceAtMost(1.0)
            val env = attack * exp(-decay * t)
            b[idx] += (amp * env * (0.78 * sin(ph) + 0.22 * sin(ph2) + harm * 0.8 * sin(2 * ph) + harm * 0.3 * sin(3 * ph))).toFloat()
        }
    }

    private fun addNoise(b: FloatArray, at: Double, dur: Double, amp: Double, decay: Double) {
        val s0 = (at * sr).toInt()
        val n = (dur * sr).toInt()
        var lp = 0.0
        for (i in 0 until n) {
            val idx = s0 + i
            if (idx >= b.size) break
            val t = i.toDouble() / sr
            lp = lp * 0.84 + (rnd.nextDouble() * 2 - 1) * 0.16   // softer, less hissy noise
            b[idx] += (amp * lp * exp(-decay * t)).toFloat()
        }
    }

    private fun dice(): FloatArray {
        val b = buf(0.5)
        var t = 0.01
        for (i in 0 until 10) {
            val a = 0.9 - i * 0.06
            addNoise(b, t, 0.03, a, 160.0)
            addTone(b, t, 0.03, 1700.0 + rnd.nextDouble() * 1500, 1500.0, a * 0.3, 140.0)
            addTone(b, t, 0.06, 380.0 + rnd.nextDouble() * 260, 300.0, a * 0.55, 60.0, 0.5)   // wooden knock
            t += 0.03 + rnd.nextDouble() * 0.025 + i * 0.003
        }
        return b
    }

    private fun step(): FloatArray {
        val b = buf(0.2)   // marimba-like tap
        addTone(b, 0.0, 0.18, 784.0, 784.0, 0.8, 26.0)
        addTone(b, 0.0, 0.08, 3136.0, 3136.0, 0.22, 70.0)
        addTone(b, 0.0, 0.12, 392.0, 392.0, 0.3, 30.0)
        addNoise(b, 0.0, 0.008, 0.3, 400.0)
        return b
    }

    private fun enter(): FloatArray {
        val b = buf(0.22)
        addTone(b, 0.0, 0.2, 320.0, 980.0, 0.8, 9.0, 0.2)
        return b
    }

    private fun capture(): FloatArray {
        val b = buf(0.55)
        addTone(b, 0.0, 0.5, 950.0, 110.0, 0.8, 4.5, 0.6)
        addNoise(b, 0.0, 0.12, 0.5, 30.0)
        addTone(b, 0.0, 0.25, 140.0, 60.0, 0.7, 9.0, 0.6)      // low thump under the sweep
        return echo(b, 0.09, 0.3, 2)
    }

    private fun home(): FloatArray {
        val b = buf(0.9)
        val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.5)
        notes.forEachIndexed { i, f -> addTone(b, i * 0.09, 0.6, f, f, 0.45, 6.0, 0.4) }
        addTone(b, 0.36, 0.5, 2093.0, 2093.0, 0.18, 7.0)
        return echo(b, 0.12, 0.38, 3)
    }

    private fun six(): FloatArray {
        val b = buf(0.4)
        addTone(b, 0.0, 0.3, 987.77, 987.77, 0.5, 10.0, 0.3)
        addTone(b, 0.08, 0.3, 1318.5, 1318.5, 0.5, 10.0, 0.3)
        return b
    }

    private fun win(): FloatArray {
        val b = buf(1.8)
        val n = doubleArrayOf(523.25, 523.25, 523.25, 659.25, 783.99, 1046.5)
        val at = doubleArrayOf(0.0, 0.12, 0.24, 0.36, 0.6, 0.84)
        val du = doubleArrayOf(0.12, 0.12, 0.12, 0.25, 0.25, 0.9)
        for (i in n.indices) {
            addTone(b, at[i], du[i] + 0.2, n[i], n[i], 0.4, 3.0, 0.5)
            addTone(b, at[i], du[i] + 0.2, n[i] * 1.5, n[i] * 1.5, 0.12, 4.0)
            addTone(b, at[i], du[i] + 0.2, n[i] * 0.5, n[i] * 0.5, 0.2, 3.0, 0.5)   // octave-down body
        }
        for (f in doubleArrayOf(523.25, 659.25, 783.99, 1046.5)) addTone(b, 0.84, 0.9, f, f, 0.16, 2.5, 0.3) // final chord
        return echo(b, 0.14, 0.4, 3)
    }

    private fun bust(): FloatArray {
        val b = buf(0.6)
        addTone(b, 0.0, 0.25, 330.0, 300.0, 0.5, 5.0, 0.7)
        addTone(b, 0.22, 0.35, 250.0, 180.0, 0.5, 5.0, 0.7)
        return b
    }

    private fun click(): FloatArray {
        val b = buf(0.07)
        addTone(b, 0.0, 0.06, 900.0, 1300.0, 0.5, 60.0, 0.3)
        addNoise(b, 0.0, 0.006, 0.2, 400.0)
        return b
    }

    private fun turn(): FloatArray {
        val b = buf(0.3)
        addTone(b, 0.0, 0.3, 1046.5, 1046.5, 0.35, 14.0, 0.2)
        return b
    }

    private fun land(): FloatArray {
        val b = buf(0.12)
        addNoise(b, 0.0, 0.05, 0.7, 90.0)
        addTone(b, 0.0, 0.1, 220.0, 140.0, 0.7, 40.0, 0.4)
        return b
    }

    private fun boom(): FloatArray {
        val b = buf(0.9)
        addNoise(b, 0.0, 0.85, 1.0, 5.0)
        addTone(b, 0.0, 0.7, 120.0, 40.0, 0.9, 5.0, 0.8)
        addTone(b, 0.0, 0.5, 60.0, 30.0, 0.9, 4.0)
        return echo(b, 0.11, 0.35, 3)
    }

    private fun fire(): FloatArray {
        val b = buf(0.8)
        addNoise(b, 0.0, 0.75, 0.7, 3.5)
        var t = 0.05
        while (t < 0.7) { addNoise(b, t, 0.02, 0.5, 200.0); t += 0.04 + rnd.nextDouble() * 0.06 }
        addTone(b, 0.0, 0.5, 300.0, 700.0, 0.3, 4.0)
        return b
    }

    private fun power(): FloatArray {
        val b = buf(0.7)
        val n = doubleArrayOf(784.0, 987.77, 1174.66, 1567.98)
        n.forEachIndexed { i, f -> addTone(b, i * 0.06, 0.4, f, f, 0.35, 8.0, 0.2) }
        addTone(b, 0.25, 0.4, 2349.3, 2349.3, 0.15, 9.0)
        return echo(b, 0.1, 0.35, 3)
    }

    private fun freeze(): FloatArray {
        val b = buf(0.8)
        for (i in 0 until 6) addTone(b, i * 0.05, 0.4, 2600.0 - i * 150, 2400.0 - i * 150, 0.2, 10.0)
        addNoise(b, 0.0, 0.3, 0.2, 10.0)
        return b
    }

    private fun rocket(): FloatArray {
        val b = buf(0.7)
        addNoise(b, 0.0, 0.65, 0.8, 3.0)
        addTone(b, 0.0, 0.6, 200.0, 1400.0, 0.5, 3.0, 0.3)
        return b
    }

    private fun shieldSnd(): FloatArray {
        val b = buf(0.6)
        addTone(b, 0.0, 0.55, 440.0, 880.0, 0.4, 4.0, 0.5)
        addTone(b, 0.05, 0.5, 660.0, 1320.0, 0.25, 4.0)
        return b
    }

    private fun collect(): FloatArray {
        val b = buf(0.35)
        addTone(b, 0.0, 0.15, 1318.5, 1318.5, 0.4, 14.0, 0.2)
        addTone(b, 0.07, 0.25, 1975.5, 1975.5, 0.4, 10.0, 0.2)
        return b
    }

    private fun whoosh(): FloatArray {
        val b = buf(0.5)
        val n = (0.45 * sr).toInt()
        var lp = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / n
            lp = lp * 0.8 + (rnd.nextDouble() * 2 - 1) * 0.2
            b[i] += (lp * 2.2 * Math.sin(Math.PI * t)).toFloat()
        }
        addTone(b, 0.0, 0.45, 300.0, 900.0, 0.15, 3.0)
        return b
    }

    private fun fuse(): FloatArray {
        val b = buf(0.45)
        var t = 0.0
        while (t < 0.42) { addNoise(b, t, 0.012, 0.6, 300.0); t += 0.012 + rnd.nextDouble() * 0.02 }
        return b
    }

    private fun startJingle(): FloatArray {
        val b = buf(1.1)
        val n = doubleArrayOf(392.0, 523.25, 659.25, 783.99, 1046.5)
        n.forEachIndexed { i, f -> addTone(b, i * 0.09, 0.6, f, f, 0.32, 5.0, 0.35) }
        addNoise(b, 0.0, 0.3, 0.15, 12.0)
        return b
    }

    /** Adds a few decaying echoes: makes short synth sounds feel bigger and more spacious. */
    private fun echo(b: FloatArray, delay: Double, gain: Double, taps: Int): FloatArray {
        val d = (delay * sr).toInt()
        val out = FloatArray(b.size + d * taps)
        for (i in b.indices) out[i] += b[i]
        var g = gain
        for (k in 1..taps) {
            for (i in b.indices) out[i + d * k] += (b[i] * g).toFloat()
            g *= gain
        }
        return out
    }

    private fun pop(): FloatArray {
        val b = buf(0.14)
        addTone(b, 0.0, 0.12, 380.0, 1250.0, 0.8, 22.0, 0.2)
        addNoise(b, 0.0, 0.01, 0.25, 300.0)
        return b
    }

    private fun slash(): FloatArray {
        val b = buf(0.3)
        val n = (0.22 * sr).toInt()
        var lp = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / n
            lp = lp * 0.35 + (rnd.nextDouble() * 2 - 1) * 0.65
            b[i] += (lp * 1.6 * Math.sin(Math.PI * t) * (1 - t)).toFloat()
        }
        addTone(b, 0.0, 0.2, 2600.0, 700.0, 0.35, 12.0, 0.2)
        addTone(b, 0.02, 0.12, 4200.0, 3800.0, 0.15, 30.0)
        return b
    }

    private fun firework(): FloatArray {
        val b = buf(1.0)
        addTone(b, 0.0, 0.16, 500.0, 1700.0, 0.25, 3.0)                 // whistle up
        addNoise(b, 0.16, 0.5, 1.0, 9.0)                                 // burst
        addTone(b, 0.16, 0.3, 160.0, 60.0, 0.8, 10.0, 0.6)
        var t = 0.26
        while (t < 0.9) { addNoise(b, t, 0.012, 0.45 * (1.0 - t), 350.0); t += 0.015 + rnd.nextDouble() * 0.045 }  // crackle
        return echo(b, 0.13, 0.3, 2)
    }

    private fun drop(): FloatArray {
        val b = buf(0.16)
        addTone(b, 0.0, 0.14, 260.0, 120.0, 0.9, 28.0, 0.5)
        addNoise(b, 0.0, 0.03, 0.5, 140.0)
        return b
    }

    private fun die(): FloatArray {
        val b = buf(0.6)
        addTone(b, 0.0, 0.5, 700.0, 140.0, 0.6, 5.0, 0.5)
        addTone(b, 0.03, 0.5, 1050.0, 210.0, 0.25, 6.0)
        addNoise(b, 0.0, 0.08, 0.5, 40.0)
        return b
    }

    private fun launch(): FloatArray {
        val b = buf(0.9)
        addNoise(b, 0.0, 0.12, 1.0, 22.0)                       // thump
        addTone(b, 0.0, 0.2, 150.0, 50.0, 0.9, 12.0, 0.6)
        addNoise(b, 0.08, 0.75, 0.7, 3.5)                       // roar
        addTone(b, 0.08, 0.7, 260.0, 1500.0, 0.35, 3.0, 0.3)    // rising whistle
        return b
    }

    private fun shatter(): FloatArray {
        val b = buf(0.6)
        var t = 0.0
        while (t < 0.3) { addTone(b, t, 0.2, 2200.0 + rnd.nextDouble() * 2600, 1800.0, 0.25, 22.0); addNoise(b, t, 0.015, 0.5, 300.0); t += 0.012 + rnd.nextDouble() * 0.03 }
        return b
    }

    private fun thunder(): FloatArray {
        val b = buf(1.6)
        addNoise(b, 0.0, 0.08, 1.0, 40.0)                       // crack
        addTone(b, 0.0, 0.1, 3000.0, 400.0, 0.5, 30.0)
        addNoise(b, 0.05, 1.4, 0.8, 2.6)                        // rolling rumble
        addTone(b, 0.05, 1.3, 70.0, 38.0, 0.9, 2.2, 0.7)
        var t = 0.2
        while (t < 1.1) { addNoise(b, t, 0.12, 0.4 * (1.2 - t), 14.0); t += 0.1 + rnd.nextDouble() * 0.15 }
        return b
    }

    private fun boing(): FloatArray {
        val b = buf(0.6)
        val n = (0.5 * sr).toInt()
        var ph = 0.0
        for (i in 0 until n) {   // a springy wobble that rises and settles
            val t = i.toDouble() / sr
            val f = 220.0 + 420.0 * t * 2 + 90.0 * Math.sin(2 * Math.PI * 14 * t) * Math.exp(-5 * t)
            ph += 2 * Math.PI * f / sr
            b[i] += (0.8 * Math.exp(-5.5 * t) * (Math.sin(ph) + 0.4 * Math.sin(2 * ph))).toFloat()
        }
        return b
    }

    private fun splash(): FloatArray {
        val b = buf(1.1)
        addNoise(b, 0.0, 0.25, 1.0, 9.0)
        addNoise(b, 0.1, 0.9, 0.6, 3.5)
        addTone(b, 0.0, 0.3, 180.0, 70.0, 0.6, 8.0, 0.4)
        var t = 0.15
        while (t < 0.9) { addTone(b, t, 0.06, 900.0 + rnd.nextDouble() * 1800, 600.0, 0.12 * (1.0 - t), 40.0); t += 0.03 + rnd.nextDouble() * 0.06 }   // droplets
        return b
    }

    private fun wind(): FloatArray {
        val b = buf(1.5)
        val n = (1.4 * sr).toInt()
        var lp = 0.0; var lp2 = 0.0
        for (i in 0 until n) {   // howling gust: filtered noise that swells, with a wavering whistle
            val t = i.toDouble() / n
            lp = lp * 0.93 + (rnd.nextDouble() * 2 - 1) * 0.07
            lp2 = lp2 * 0.6 + lp * 0.4
            val swell = Math.sin(Math.PI * t)
            b[i] += (lp2 * 6.0 * swell * (0.7 + 0.3 * Math.sin(2 * Math.PI * 5 * t))).toFloat()
        }
        addTone(b, 0.1, 1.2, 420.0, 760.0, 0.12, 1.2)
        return b
    }

    private fun slip(): FloatArray {
        val b = buf(0.7)
        addTone(b, 0.0, 0.55, 1500.0, 320.0, 0.6, 2.5, 0.2)   // cartoon slide whistle
        addNoise(b, 0.0, 0.5, 0.25, 5.0)
        return b
    }

    private fun tick(): FloatArray {
        val b = buf(0.09)
        addTone(b, 0.0, 0.08, 1568.0, 1568.0, 0.7, 50.0, 0.2)
        addNoise(b, 0.0, 0.006, 0.3, 500.0)
        return b
    }

    private fun gong(): FloatArray {
        val b = buf(2.2)
        for ((f, a) in listOf(98.0 to 0.9, 147.5 to 0.5, 196.0 to 0.6, 263.0 to 0.35, 331.0 to 0.25, 412.0 to 0.18, 587.0 to 0.1))
            addTone(b, 0.0, 2.1, f, f * 0.995, a, 1.6 + f / 400.0)
        addNoise(b, 0.0, 0.25, 0.4, 18.0)
        return b
    }

    private fun out(): FloatArray {
        val b = buf(1.0)
        val n = doubleArrayOf(523.25, 466.16, 392.0, 311.13, 261.63)
        n.forEachIndexed { i, f -> addTone(b, i * 0.13, 0.5, f, f * 0.97, 0.4, 6.0, 0.6) }
        addTone(b, 0.52, 0.45, 110.0, 55.0, 0.6, 6.0, 0.5)
        return b
    }

    /**
     * Mastering applied to every sound so they sit together: rumble and harsh highs are filtered off, a small room
     * reverb gives them space, peaks are rounded instead of clipped, the ends are faded so nothing clicks, and all
     * sounds are brought to a similar loudness.
     */
    private fun master(dry: FloatArray): FloatArray {
        val n0 = dry.size
        val short = n0 < sr * 0.3
        val x = FloatArray(n0 + if (short) (sr * 0.2).toInt() else (sr * 0.55).toInt())
        // tone: high-pass about 35 Hz, then two gentle low-passes about 7.5 kHz
        var pin = 0f; var hp = 0f; var l1 = 0f; var l2 = 0f
        for (i in 0 until n0) {
            val v = dry[i]
            hp = 0.995f * (hp + v - pin); pin = v
            l1 += 0.66f * (hp - l1); l2 += 0.66f * (l1 - l2)
            x[i] = l2
        }
        // room: four damped comb filters in parallel, then two all-pass filters
        val wet = FloatArray(x.size)
        val fb = if (short) 0.70f else 0.80f
        for (d in intArrayOf(1557, 1617, 1491, 1422)) {
            val line = FloatArray(d); var p = 0; var damp = 0f
            for (i in x.indices) {
                val o = line[p]
                damp = o * 0.7f + damp * 0.3f
                line[p] = x[i] + damp * fb
                p++; if (p == d) p = 0
                wet[i] += o * 0.25f
            }
        }
        for (d in intArrayOf(556, 441)) {
            val line = FloatArray(d); var p = 0
            for (i in wet.indices) {
                val o = line[p]; val inp = wet[i]
                line[p] = inp + o * 0.5f
                wet[i] = o - inp * 0.5f
                p++; if (p == d) p = 0
            }
        }
        val mix = if (short) 0.10f else 0.17f
        var peak = 0.0001f
        for (i in x.indices) { x[i] += wet[i] * mix; peak = maxOf(peak, abs(x[i])) }
        // round the peaks, then fade the ends
        val drive = 1.3f; val norm = kotlin.math.tanh(drive.toDouble()).toFloat()
        for (i in x.indices) x[i] = kotlin.math.tanh((x[i] / peak * drive).toDouble()).toFloat() / norm
        val fin = (sr * 0.002).toInt(); val fout = (sr * 0.03).toInt()
        for (i in 0 until minOf(fin, x.size)) x[i] *= i.toFloat() / fin
        for (i in 0 until minOf(fout, x.size)) x[x.size - 1 - i] *= i.toFloat() / fout
        // loudness: the loudest 50 ms of every sound ends up about equally strong
        val win = (sr * 0.05).toInt().coerceAtMost(x.size)
        var acc = 0.0; var best = 1e-9
        for (i in x.indices) {
            acc += x[i] * x[i]
            if (i >= win) acc -= x[i - win] * x[i - win]
            if (i >= win - 1) best = maxOf(best, acc / win)
        }
        val g = minOf(0.9f, (0.26 / kotlin.math.sqrt(best)).toFloat())
        for (i in x.indices) x[i] *= g
        return x
    }

    private fun writeWav(f: File, dry: FloatArray) {
        val data = master(dry)
        val gain = 1f
        val bb = ByteBuffer.allocate(44 + data.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + data.size * 2); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(1); bb.putShort(1)
        bb.putInt(sr); bb.putInt(sr * 2); bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(data.size * 2)
        for (v in data) bb.putShort((v * gain * 32767).toInt().coerceIn(-32768, 32767).toShort())
        val tmp = File(f.path + ".tmp")
        FileOutputStream(tmp).use { it.write(bb.array()) }
        tmp.renameTo(f)
    }
}
