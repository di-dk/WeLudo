package com.dipesh.weludo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import java.security.SecureRandom
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Player colours: any custom colour per corner. */
object Palette {
    /** Player-chosen names; null means "use the colour name". */
    val custom = arrayOfNulls<String>(10)
    val DEFAULT = intArrayOf(0xFFF0443A.toInt(), 0xFF22C230.toInt(), 0xFFFFD02E.toInt(), 0xFF1E9BF0.toInt(), 0xFF9C4DF4.toInt(),
        0xFFFF8A1F.toInt(), 0xFFFF4FA3.toInt(), 0xFF14C8B4.toInt(), 0xFF8D6E63.toInt(), 0xFF607D8B.toInt())
    val PRESETS = intArrayOf(
        0xFFF0443A.toInt(), 0xFFFF8A1F.toInt(), 0xFFFFD02E.toInt(), 0xFF9BD32A.toInt(), 0xFF22C230.toInt(), 0xFF14C8B4.toInt(), 0xFF22C7F0.toInt(),
        0xFF1E9BF0.toInt(), 0xFF5C6BF2.toInt(), 0xFF9C4DF4.toInt(), 0xFFFF4FA3.toInt(), 0xFF8D6E63.toInt(), 0xFF607D8B.toInt(), 0xFF37474F.toInt()
    )

    fun parse(s: String?): IntArray {
        val v = s?.split(",")?.mapNotNull { it.trim().toLongOrNull()?.toInt() } ?: return DEFAULT.copyOf()
        val out = DEFAULT.copyOf()
        if (v.size in 4..10) for (i in v.indices) out[i] = v[i] or 0xFF000000.toInt()
        return out
    }

    fun encode(): String = PCOLORS.joinToString(",")

    /** True for bright colours (yellow etc.) that need dark text and darker pips. */
    fun isLight(p: Int): Boolean {
        val c = PCOLORS[p]
        return (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) > 170
    }

    fun nameOf(c: Int): String {
        val f = FloatArray(3); Color.colorToHSV(c, f)
        val h = f[0]; val s = f[1]; val v = f[2]
        return when {
            v < 0.28f -> "Black"
            s < 0.18f -> if (v > 0.85f) "White" else "Grey"
            s < 0.45f && h in 180f..230f && v < 0.7f -> "Slate"
            h in 12f..45f && v < 0.68f -> "Brown"
            h < 14f || h >= 338f -> "Red"
            h < 40f -> "Orange"
            h < 68f -> "Yellow"
            h < 95f -> "Lime"
            h < 165f -> "Green"
            h < 185f -> "Teal"
            h < 200f -> "Cyan"
            h < 245f -> "Blue"
            h < 290f -> "Purple"
            else -> "Pink"
        }
    }

    fun apply(c: IntArray) {
        val used = HashMap<String, Int>()
        for (i in 0 until minOf(c.size, 10)) {
            val col = c[i] or 0xFF000000.toInt()
            PCOLORS[i] = col; PLIGHT[i] = lighten(col, 0.45f); PDARK[i] = darken(col, 0.32f)
            val base = nameOf(col)
            val k = (used[base] ?: 0) + 1; used[base] = k
            PNAMES[i] = custom[i]?.takeIf { it.isNotBlank() } ?: if (k == 1) base else "$base $k"
        }
        Art.clearCaches()
    }
}

val PCOLORS = Palette.DEFAULT.copyOf()
val PLIGHT = IntArray(10) { lighten(Palette.DEFAULT[it], 0.45f) }
val PDARK = IntArray(10) { darken(Palette.DEFAULT[it], 0.32f) }
val PNAMES = arrayOf("Red", "Green", "Yellow", "Blue", "Purple", "Orange", "Pink", "Teal", "Brown", "Slate")

fun ordinal(n: Int) = when (n) { 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "${n}th" }

fun lighten(color: Int, amt: Float): Int {
    val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
    return Color.argb(Color.alpha(color), r + ((255 - r) * amt).toInt(), g + ((255 - g) * amt).toInt(), b + ((255 - b) * amt).toInt())
}

fun darken(color: Int, amt: Float): Int {
    val k = 1f - amt
    return Color.argb(Color.alpha(color), (Color.red(color) * k).toInt(), (Color.green(color) * k).toInt(), (Color.blue(color) * k).toInt())
}

fun withAlpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

interface GameHost {
    fun onPauseRequested()
    fun onGameOver(g: Game)
    fun onSave(g: Game?)
    fun onRoll(face: Int)
}

@SuppressLint("ViewConstructor")
class BoardView(
    ctx: Context,
    val game: Game,
    private val host: GameHost,
    private val sound: Sound,
    private val speed: Float,
    private val autoMove: Boolean,
    private val instantRoll: Boolean,
    private val lowFx: Boolean = false,
    private val emotes: Boolean = true,
    private val turnToast: Boolean = false,
    /** How often power-ups appear: 0 very rare .. 4 very often. */
    private val pwFreq: Int = 2,
    /** Performance mode: draw 30 frames a second instead of every screen refresh. */
    private val perf: Boolean = false
) : View(ctx) {

    enum class Phase { ROLL, ROLLING, CHOOSE, MOVING, BUSY, TARGET, FLOOD, OVER }

    var phase = Phase.BUSY
        private set

    /** The only source of dice values and tile placement: cryptographically secure and unbiased. */
    private val rng = SecureRandom()
    private val vis = java.util.Random()

    private val handler = Handler(Looper.getMainLooper())
    private var gen = 0
    private val pending = ArrayList<() -> Unit>()
    var paused = false
        set(v) {
            field = v
            if (!v) {
                val l = ArrayList(pending); pending.clear(); l.forEach { it() }
                invalidate()
            }
        }

    private fun spd(ms: Long) = max(1L, (ms * speed).toLong())
    private fun after(ms: Long, f: () -> Unit) {
        val g = gen
        handler.postDelayed({ if (g == gen) { if (paused) pending += f else f() } }, spd(ms))
    }

    fun dispose() { gen++; handler.removeCallbacksAndMessages(null); pending.clear() }

    // ---------- layout ----------
    private var bx = 0f; private var by = 0f; private var bs = 0f; private var cs = 0f
    private var vw = 0f; private var vh = 0f
    private var B = 0f
    private val boxR = Array(10) { RectF() }
    private val magicR = Array(10) { RectF() }
    private val np = game.n
    /** 5+ seats: star board laid out with angles instead of the square grid. */
    private val polar = np > 4
    private val ux = FloatArray(10); private val uy = FloatArray(10)   // arm directions (outward)
    private val yx = FloatArray(10); private val yy = FloatArray(10)   // yard centres
    private var R0 = 0f; private var pcx = 0f; private var pcy = 0f; private var yardRad = 0f
    private val pauseR = RectF()
    private val pickR = Array(6) { RectF() }
    private var cache: Bitmap? = null
    private var bgShader: Shader? = null
    private val YARD = arrayOf(intArrayOf(0, 0), intArrayOf(9, 0), intArrayOf(9, 9), intArrayOf(0, 9))

    // ---------- turn state ----------
    private var moves: List<Int> = emptyList()
    private var sel = 0
    private var usingKeys = false
    private var picking = false
    private var pickSel = 5

    // ---------- 3D dice state ----------
    private var diceRot = M3.mul(M3.tilt(), M3.ry(0.0))
    private var diceFinal = diceRot
    private var spinAxis = floatArrayOf(1f, 0f, 0f)
    private var spinTotal = 0.0
    private var rollStart = 0L
    private var rollDur = 1L
    private var landTime = 0L
    private var showFace = 0
    private var rollPlayer = 0
    private var showStart = 0L


    // ---------- animation objects ----------
    private class Hop(val p: Int, val t: Int, val pts: List<PointF>, val start: Long, val stepMs: Long, val rocket: Boolean, val flat: Boolean = false, val horse: Boolean = false) { var landed = 0 }
    private class Bridge(val a: PointF, val b: PointF, val start: Long, val dur: Long)
    private val bridges = ArrayList<Bridge>()
    private var hop: Hop? = null

    private class Fly(val p: Int, val t: Int, val from: PointF, val to: PointF, val start: Long, val dur: Long)
    private val flies = ArrayList<Fly>()

    private enum class PK { SPARK, CONF, SMOKE, FLAME, SHARD }
    private class Particle(
        var x: Float, var y: Float, var vx: Float, var vy: Float, val color: Int,
        var rot: Float, val vr: Float, var life: Float, val maxLife: Float, var size: Float, val kind: PK
    )
    private val parts = ArrayList<Particle>()

    private class Ring(val x: Float, val y: Float, val start: Long, val dur: Long, val color: Int, val maxR: Float)
    private val rings = ArrayList<Ring>()

    private class Popup(val x: Float, val y: Float, val start: Long, val text: String, val color: Int)
    private val popups = ArrayList<Popup>()

    private class Flash(val color: Int, val start: Long, val dur: Long, val maxA: Int)
    private val flashes = ArrayList<Flash>()
    private class Rays(val x: Float, val y: Float, val color: Int, val start: Long, val dur: Long, val radius: Float)
    private val rays = ArrayList<Rays>()
    private class Proj(val from: PointF, val to: PointF, val start: Long, val dur: Long, val color: Int, val fire: Boolean = true)
    private val projs = ArrayList<Proj>()
    private class IconFly(val icon: String, val from: PointF, val to: PointF, val start: Long, val dur: Long, val grow: Boolean, val pw: Int = -1)
    private val icons = ArrayList<IconFly>()

    private fun fx(n: Int) = if (lowFx) max(1, n / 2) else n

    private class Emote(val icon: String, val start: Long)
    private val emoteOf = arrayOfNulls<Emote>(10)
    private var lastEmoteSound = 0L
    private class Slash(val x: Float, val y: Float, val start: Long, val color: Int)
    private val slashes = ArrayList<Slash>()
    private var introStart = 0L
    private var introLanded = 0L
    private var shineStart = 0L
    private class Aura(val p: Int, val t: Int, val kind: Int, val start: Long, val dur: Long)   // 0 fire, 1 gold swirl, 2 shield rising
    private val auras = ArrayList<Aura>()
    private class Decal(val x: Float, val y: Float, val start: Long, val dur: Long, val radius: Float, val color: Int)
    private val decals = ArrayList<Decal>()
    private val fxPath = Path()
    private class LineBurst(val x: Float, val y: Float, val start: Long, val color: Int, val radius: Float)
    private val lineBursts = ArrayList<LineBurst>()
    private val powerCols = intArrayOf(0xFFFF9800.toInt(), 0xFF4DD0E1.toInt(), 0xFFFFD54F.toInt(), 0xFFFF5722.toInt(), 0xFFFF7043.toInt(), 0xFFFF1744.toInt(), 0xFF81D4FA.toInt(), 0xFFFF5252.toInt(),
        0xFFFFD54F.toInt(), 0xFFFFF176.toInt(), 0xFF81D4FA.toInt(), 0xFFFF5C8D.toInt(), 0xFFFF5252.toInt(), 0xFF69F0AE.toInt(),
        0xFF29B6F6.toInt(), 0xFFFFA726.toInt(), 0xFFEF5350.toInt(), 0xFFB0BEC5.toInt(), 0xFFFFEB3B.toInt(),
        0xFF66BB6A.toInt(), 0xFF9CCC65.toInt(), 0xFFBCAAA4.toInt())
    private fun burstLines(at: PointF, color: Int, radius: Float, delay: Long = 0) { lineBursts += LineBurst(at.x, at.y, now() + delay, color, radius) }
    private val flameCols = intArrayOf(0xFFE64A19.toInt(), 0xFFFF9800.toInt(), 0xFFFFEB3B.toInt(), 0xFFFFFFFF.toInt())

    private fun star(c: Canvas, x: Float, y: Float, sz: Float, color: Int) {
        fill.shader = null; fill.color = color
        c.drawRect(x - sz, y - sz * 0.16f, x + sz, y + sz * 0.16f, fill)
        c.drawRect(x - sz * 0.16f, y - sz, x + sz * 0.16f, y + sz, fill)
    }

    /** A flickering layered flame standing on baseY (w = half width). */
    private fun drawFlame(c: Canvas, x: Float, baseY: Float, w: Float, h: Float, n: Long, seed: Int) {
        val fr = Art.flames()
        val idx = ((n / 60 + abs(seed) * 5) % fr.size).toInt()
        spr(c, Art.fxSprite(1), x, baseY - h * 0.4f, h * 0.8f, 120, true)   // warm light around the flame
        tmpR.set(x - w * 1.55f, baseY - h * 1.12f, x + w * 1.55f, baseY + h * 0.06f)
        c.drawBitmap(fr[idx], null, tmpR, sprPaint)
        addPaint.alpha = 110
        c.drawBitmap(fr[idx], null, tmpR, addPaint)   // second pass adds glow so the core burns bright
        addPaint.alpha = 255
    }

    /** An animated 3D power object whose base rests near (x, y); s is its height. */
    /** An animated power object whose base rests near (x, y); s is its height. Uses the artwork images. */
    private fun drawPowerObj(c: Canvas, ty: Int, x: Float, y: Float, s: Float, n: Long, seed: Int) {
        fill.shader = null
        val t = n / 1000.0 + seed * 0.7
        // each object moves the way the thing it shows would: rot in degrees, kx/ky stretch, dx/dy offset, foot = pivot at its base
        var rot = 0f; var kx = 1f; var ky = 1f; var dx = 0f; var dy = 0f; var foot = false
        fun sn(v: Double) = sin(v).toFloat()
        val ph = ((t % 1.6) / 1.6).toFloat()   // a 0..1 cycle for timed actions
        when (ty) {
            Pw.ROCKET -> { val th = max(0f, sn(t * 2.4)); dy = -th * th * s * 0.16f; dx = sn(t * 37.0) * s * 0.012f * (0.4f + th); rot = sn(t * 2.4) * 4f }   // engine rumble and thrust
            Pw.SHIELD -> { val k = 1f + 0.06f * sn(t * 2.2); kx = k; ky = k; rot = sn(t * 1.1) * 4f }                                      // steady pulse
            Pw.MAGIC -> { dy = -abs(sn(t * 2.6)) * s * 0.14f; val u = ((t * 0.5) % 1.0).toFloat(); rot = u * u * (3f - 2f * u) * 360f }      // a dice that hops and rolls over
            Pw.FIRE -> { foot = true; ky = 1f + 0.10f * sn(t * 9.0) + 0.05f * sn(t * 17.0); kx = 1f - 0.06f * sn(t * 9.0); rot = sn(t * 5.0) * 3f }   // flickering flame
            Pw.TNT -> { foot = true; val sw = ph * ph; val k = 1f + 0.12f * sw; kx = k; ky = k; dx = sn(t * 45.0) * s * 0.02f * sw }       // swells and trembles, then snaps back
            Pw.MINE -> { foot = true; val bp = max(0f, sn(t * 5.0)); ky = 1f - 0.05f * bp; kx = 1f + 0.04f * bp }                          // ticking
            Pw.ICE -> { dx = sn(t * 40.0) * s * 0.008f; rot = sn(t * 1.4) * 5f; val k = 1f + 0.03f * sn(t * 3.0); kx = k; ky = k }         // shivering
            Pw.LAUNCHER -> { val k = if (ph < 0.12f) ph / 0.12f else max(0f, 1f - (ph - 0.12f) / 0.5f); dx = -k * s * 0.14f; rot = -k * 9f }   // recoil
            Pw.WARP -> { rot = ((t * 140.0) % 360.0).toFloat(); val k = 1f + 0.07f * sn(t * 3.0); kx = k; ky = k }                         // swirling portal
            Pw.LIGHTNING -> { val z = ((n / 70) % 9).toInt(); if (z == 0 || z == 2) { kx = 1.14f; ky = 1.14f; dx = s * 0.03f }; rot = sn(t * 2.5) * 5f }   // crackle
            Pw.BLIZZARD -> { rot = ((t * 50.0) % 360.0).toFloat(); dx = sn(t * 1.3) * s * 0.06f; dy = sn(t * 2.1) * s * 0.03f }            // drifting, turning snowflake
            Pw.HEART -> { val k = 1f + 0.10f * abs(sn(t * 4.0)); kx = k; ky = k }                                                          // heartbeat
            Pw.BONUS -> { foot = true; val hop = abs(sn(t * 3.2)); dy = -hop * s * 0.16f; val q = (1f - hop) * (1f - hop); ky = 1f - 0.10f * q; kx = 1f + 0.08f * q }   // bouncing
            Pw.SWAP -> { val cyc = (t * 0.6) % 1.0; val u = min(1.0, cyc / 0.45); val e = u * u * (3.0 - 2.0 * u); rot = ((((t * 0.6).toLong() % 2) + e) * 180.0).toFloat() }   // half turns
            Pw.FLOOD -> { dx = sn(t * 2.0) * s * 0.08f; dy = cos(t * 2.0).toFloat() * s * 0.04f; rot = cos(t * 2.0).toFloat() * 7f }       // rolling wave
            Pw.TRAMPOLINE -> { foot = true; val bn = sn(t * 6.0); ky = 1f - 0.12f * bn; kx = 1f + 0.08f * bn }                             // springing
            Pw.PUSH -> { val k = if (ph < 0.1f) ph / 0.1f else max(0f, 1f - (ph - 0.1f) / 0.35f); dx = k * s * 0.18f; kx = 1f + 0.08f * k }   // punching
            Pw.TORNADO -> { foot = true; rot = sn(t * 3.0) * 8f; kx = 1f + 0.12f * sn(t * 14.0); dx = sn(t * 1.5) * s * 0.05f }            // whirling funnel
            Pw.BANANA -> { foot = true; rot = sn(t * 3.4) * 16f; dx = sn(t * 3.4) * s * 0.06f }                                           // rocking
            Pw.PLANT -> { foot = true; val snap = if (ph > 0.8f) (ph - 0.8f) / 0.2f else 0f; ky = 1f + 0.14f * sn(snap * 3.1416); kx = 1f - 0.08f * sn(snap * 3.1416); rot = sn(t * 2.0) * 6f }   // sways, then snaps
            Pw.BRIDGE -> { foot = true; ky = 1f + 0.07f * sn(t * 2.4); rot = sn(t * 1.7) * 7f }                                            // a vine reaching up
            Pw.HORSE -> { foot = true; rot = sn(t * 7.0) * 6f; dy = -abs(sn(t * 7.0)) * s * 0.08f }                                        // galloping
            else -> dy = sn(t * 2.5) * s * 0.04f
        }
        // light the object gives off
        when (ty) {
            Pw.FIRE -> spr(c, Art.fxSprite(1), x, y - s * 0.4f, s * 0.8f, (120 + 70 * sin(n / 150.0)).toInt(), true)
            Pw.ICE, Pw.BLIZZARD -> spr(c, Art.fxSprite(3), x, y - s * 0.35f, s * 0.75f, 90, true)
            Pw.MAGIC, Pw.WARP, Pw.LIGHTNING -> spr(c, Art.fxSprite(0), x, y - s * 0.35f, s * 0.7f, (60 + 40 * sin(n / 200.0)).toInt(), true)
        }
        c.save()
        val pivY = if (foot) y + s * 0.12f else y - s * 0.35f
        c.translate(dx, dy)
        c.rotate(rot, x, pivY)
        c.scale(kx, ky, x, pivY)
        tmpR.set(x - s * 0.5f, y - s * 0.85f, x + s * 0.5f, y + s * 0.15f)
        c.drawBitmap(Art.powerSprite(ty, (s * 1.1f).toInt()), null, tmpR, bmpPaint)
        c.restore()
        if (ty == Pw.SHIELD || ty == Pw.ICE || ty == Pw.MAGIC || ty == Pw.WARP) {   // a glint circling it
            val a = t * 2.6
            star(c, x + (cos(a) * s * 0.5f).toFloat(), y - s * 0.4f + (sin(a) * s * 0.3f).toFloat(), s * 0.09f, Color.WHITE)
        }
    }

    private fun debris(at: PointF, n: Int) {
        repeat(fx(n)) {
            val a = vis.nextFloat() * 6.283f
            val v = cs * (4f + vis.nextFloat() * 8f)
            val life = 0.7f + vis.nextFloat() * 0.6f
            parts += Particle(at.x, at.y, cos(a) * v, sin(a) * v - cs * 5f, if (vis.nextBoolean()) 0xFF4E342E.toInt() else 0xFF212121.toInt(),
                vis.nextFloat() * 360f, (vis.nextFloat() - 0.5f) * 900f, life, life, cs * (0.1f + vis.nextFloat() * 0.1f), PK.SHARD)
        }
    }

    /** A comic impact burst that pops and fades where something was hit. */
    private fun impact(at: PointF) { icons += IconFly("", PointF(at.x, at.y - cs * 0.5f), PointF(at.x, at.y - cs * 0.7f), now(), 480, true, Art.IMPACT) }

    private fun powerPop(type: Int, at: PointF) { icons += IconFly("", at, PointF(at.x, at.y - cs * 1.6f), now(), 900, true, type) }
    private var punchStart = 0L
    private var punchAmt = 0f
    private var punchX = 0f
    private var punchY = 0f
    private var timeUp = false
    private var raysPath: Path? = null
    private val bgShaders = arrayOfNulls<Shader>(10)
    private var bgCur = game.current
    private var bgPrev = game.current
    private var bgT = 0L

    /** Quick camera zoom-in on an impact. */
    private fun punch(at: PointF, amt: Float) {
        if (lowFx) return
        punchStart = now(); punchAmt = amt; punchX = at.x; punchY = at.y
    }

    private fun finishByTime() {
        if (phase == Phase.OVER) return
        gen++; pending.clear()
        picking = false
        game.finalizeRanking()
        game.over = true
        phase = Phase.OVER
        host.onSave(null)
        message("⏰ Time's up!", Color.WHITE)
        sound.play("gong"); sound.play("win"); confetti(); fireworks(if (lowFx) 3 else 7)
        game.ranking.firstOrNull()?.let { emote(it, pick("🏆", "🥳", "👑")) }
        after(2800) { host.onGameOver(game) }
        invalidate()
    }

    private fun pick(vararg e: String) = e[vis.nextInt(e.size)]

    /** A player's automatic emoji reaction (speech bubble by their box). */
    private fun emote(p: Int, icon: String, delay: Long = 0) {
        if (!emotes || p !in 0 until np || !game.active(p)) return
        emoteOf[p] = Emote(icon, now() + delay)
        val n = now()
        if (n - lastEmoteSound > 250) { lastEmoteSound = n; sound.play("pop", 0.9f + vis.nextFloat() * 0.3f, 0.5f) }
    }

    private fun emoteOthers(p: Int, icon: () -> String) {
        for (q in 0 until np) if (q != p && game.active(q) && !game.done(q)) emote(q, icon(), 250L + vis.nextInt(400))
    }

    private fun boxCenter(p: Int) = PointF(boxR[p].centerX(), boxR[p].centerY())
    private fun boardCenter() = PointF(bx + bs / 2, by + bs / 2)

    private fun fireworks(count: Int) {
        for (i in 0 until count) after(i * 260L) {
            val at = PointF(bx + bs * (0.15f + vis.nextFloat() * 0.7f), by + bs * (0.12f + vis.nextFloat() * 0.5f))
            val col = PCOLORS[vis.nextInt(np)]
            burst(at, col, 46); sparkle(at, Color.WHITE, 14)
            rings += Ring(at.x, at.y, now(), 600, col, cs * 3.2f)
            sound.play("firework", 0.85f + vis.nextFloat() * 0.4f, 0.8f)
        }
    }

    private fun bounceOut(t: Float): Float {
        var x = t.coerceIn(0f, 1f)
        return when {
            x < 1 / 2.75f -> 7.5625f * x * x
            x < 2 / 2.75f -> { x -= 1.5f / 2.75f; 7.5625f * x * x + 0.75f }
            x < 2.5f / 2.75f -> { x -= 2.25f / 2.75f; 7.5625f * x * x + 0.9375f }
            else -> { x -= 2.625f / 2.75f; 7.5625f * x * x + 0.984375f }
        }
    }

    private var shakeStart = 0L
    private var shakeAmp = 0f
    private var lastFrame = 0L

    private var msg: String? = null
    private var msgColor = Color.WHITE
    private var msgStart = 0L

    private val drawn = arrayOfNulls<PointF>(40)

    // ---------- paints ----------
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val emoji = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val sprPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val addPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }   // glowing light
    private val tmpR = RectF()
    private val pieceR = RectF()
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    /** Draws one artwork piece centred on x,y; white pieces can be tinted to a colour (their shading is kept). False when the image is missing. */
    private fun piece(c: Canvas, k: Int, x: Float, y: Float, half: Float, tint: Int = 0, rot: Float = 0f, alpha: Int = 255): Boolean {
        val b = Art.piece(k) ?: return false
        tintPaint.colorFilter = if (tint == 0) null else android.graphics.PorterDuffColorFilter(tint, PorterDuff.Mode.MULTIPLY)
        tintPaint.alpha = alpha.coerceIn(0, 255)
        pieceR.set(x - half, y - half, x + half, y + half)
        if (rot != 0f) { c.save(); c.rotate(rot, x, y) }
        c.drawBitmap(b, null, pieceR, tintPaint)
        if (rot != 0f) c.restore()
        return true
    }

    /** Draw a soft effect sprite centred on (x, y); additive sprites brighten what is underneath, like real light. */
    private fun spr(c: Canvas, b: Bitmap, x: Float, y: Float, r: Float, alpha: Int, add: Boolean) {
        if (r <= 0f || alpha <= 0) return
        tmpR.set(x - r, y - r, x + r, y + r)
        val pt = if (add) addPaint else sprPaint
        pt.alpha = alpha.coerceIn(0, 255)
        c.drawBitmap(b, null, tmpR, pt)
        pt.alpha = 255
    }

    private class Blast(val x: Float, val y: Float, val start: Long, val power: Float)
    private class Bolt(val x: Float, val y: Float, val start: Long)
    private class Twister(val pts: List<PointF>, val start: Long, val dur: Long)
    private val twisters = ArrayList<Twister>()
    private val bolts = ArrayList<Bolt>()
    private val blasts = ArrayList<Blast>()
    private class Zone(val x: Float, val y: Float, val start: Long, val dur: Long, val safe: Boolean)
    private val zones = ArrayList<Zone>()
    private class Missile(val from: PointF, val to: PointF, val start: Long, val dur: Long)
    private val missiles = ArrayList<Missile>()
    private var launchP = 0
    private var launchT = 0
    private var launchAcc: Acc? = null
    private var launchTargets: List<IntArray> = emptyList()
    private var tsel = 0
    private var toastStart = 0L
    private var toastP = 0

    private val floodR = Array(2) { RectF() }
    private var fsel = 1

    /** Flood: every token on the track slides one square the chosen way, carried by a wave. */
    private fun doFlood(dir: Int) {
        if (phase != Phase.FLOOD && phase != Phase.BUSY) return
        val acc = launchAcc ?: return
        launchAcc = null
        phase = Phase.BUSY
        val p = launchP; val t = launchT
        val before = Array(np) { q -> Array(4) { u -> posOf(q, game.pos[q][u], u) } }
        val moved = game.flood(dir)
        showChain(800)
        sound.play("splash"); flash(0xFF29B6F6.toInt(), 600, 110)
        val mid = boardCenter()
        for (i in 0..2) rings += Ring(mid.x, mid.y, now() + i * 160L, 900, 0xFF81D4FA.toInt(), bs * 0.6f)
        for (i in 0..2) {   // waves roll across the board in the direction of the push
            val wy = by + bs * (0.25f + 0.25f * i)
            val x0 = if (dir > 0) bx else bx + bs; val x1 = if (dir > 0) bx + bs else bx
            icons += IconFly("", PointF(x0, wy), PointF(x1, wy), now() + i * 120L, spd(900), false, Pw.FLOOD)
        }
        repeat(fx(70)) {   // spray thrown up across the board
            val life = 0.8f + vis.nextFloat() * 0.7f
            parts += Particle(bx + vis.nextFloat() * bs, by + vis.nextFloat() * bs, (vis.nextFloat() - 0.5f) * cs * 5f, -cs * (2f + vis.nextFloat() * 5f),
                if (vis.nextBoolean()) 0xFF4FC3F7.toInt() else Color.WHITE, 0f, 0f, life, life, cs * (0.07f + vis.nextFloat() * 0.07f), PK.SPARK)
        }
        moved.forEachIndexed { i, v ->
            val from = before[v[0]][v[1]]; val to = posOf(v[0], v[3], v[1])
            flies += Fly(v[0], v[1], from, to, now() + i * 40L, spd(600))
            rings += Ring(from.x, from.y, now() + i * 40L, 450, 0xFF29B6F6.toInt(), cs * 1.2f)
        }
        message(if (moved.isEmpty()) "🌊 Flood — nobody on the track" else "🌊 Flood! Everyone ${if (dir > 0) "forward" else "back"} 1", 0xFF29B6F6.toInt())
        emote(p, pick("😈", "😎", "🌊")); emoteOthers(p) { pick("😫", "😤", "🥴", "😮") }
        after(1300) { conclude(p, t, MoveResult(), acc, 300) }
        invalidate()
    }

    private fun drawFloodPicker(c: Canvas, pulse: Float) {
        fill.shader = null
        fill.color = 0x99000000.toInt()
        c.drawRect(0f, 0f, vw, vh, fill)
        val pw = bs * 0.92f; val ph = bs * 0.36f
        val l = bx + (bs - pw) / 2; val tp = by + (bs - ph) / 2
        fill.color = Color.WHITE
        fill.shader = LinearGradient(0f, tp, 0f, tp + ph, 0xFF4FC3F7.toInt(), 0xFF01579B.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(l, tp, l + pw, tp + ph, cs * 0.6f, cs * 0.6f, fill)
        fill.shader = null
        stroke.color = Color.WHITE; stroke.strokeWidth = cs * 0.12f
        c.drawRoundRect(l, tp, l + pw, tp + ph, cs * 0.6f, cs * 0.6f, stroke)
        text.textSize = cs * 0.62f; text.color = Color.WHITE
        c.drawText("🌊 Flood — push every token 1 square", l + pw / 2, tp + ph * 0.24f, text)
        val bw = pw * 0.42f; val bh = ph * 0.36f
        val labels = arrayOf("◀  Back", "Forward  ▶")
        for (i in 0..1) {
            val x0 = l + pw * 0.05f + i * (bw + pw * 0.06f); val y0 = tp + ph * 0.38f
            floodR[i].set(x0, y0, x0 + bw, y0 + bh)
            val selected = usingKeys && fsel == i
            fill.color = if (selected) Color.WHITE else 0xFFE1F5FE.toInt()
            c.drawRoundRect(floodR[i], bh * 0.3f, bh * 0.3f, fill)
            stroke.color = if (selected) 0xFFFFC107.toInt() else 0xFF01579B.toInt(); stroke.strokeWidth = cs * (if (selected) 0.14f + 0.05f * pulse else 0.07f)
            c.drawRoundRect(floodR[i], bh * 0.3f, bh * 0.3f, stroke)
            text.textSize = bh * 0.42f; text.color = 0xFF01579B.toInt()
            c.drawText(labels[i], floodR[i].centerX(), floodR[i].centerY() + bh * 0.15f, text)
        }
        text.textSize = cs * 0.4f; text.color = 0xDDFFFFFF.toInt()
        c.drawText("Tokens on stars, in yards and in home columns do not move", l + pw / 2, tp + ph * 0.92f, text)
        text.color = Color.WHITE
    }

    /** Rocket launcher: the missile arcs to the chosen token, which is blown home; the shooter recoils 2 squares. */
    private fun fireLauncher(v: IntArray) {
        if (phase != Phase.TARGET && phase != Phase.BUSY) return
        val acc = launchAcc ?: return
        launchAcc = null
        phase = Phase.BUSY
        val p = launchP; val t = launchT
        val old = game.pos[p][t]
        val from = posOf(p, old, t)
        val target = posOf(v[0], v[2], v[1])
        val newPos = game.launch(p, t, v[0], v[1])
        showChain(700)
        val flight = spd(560)
        missiles += Missile(from, target, now(), flight)
        flyHome(v[0], v[1], target, flight)
        sound.play("launch"); shake(cs * 0.2f); flash(0xFFFFAB40.toInt(), 200, 70)
        puff(from, 10); burstLines(from, 0xFFFFAB40.toInt(), cs * 2f)
        message("🎯 ${PNAMES[p]} fires at ${PNAMES[v[0]]}!", PCOLORS[p])
        if (newPos != old && old >= 0) {   // recoil
            val pts = ArrayList<PointF>()
            for (r in old downTo newPos) pts += posOf(p, r, t)
            hop = Hop(p, t, pts, now(), spd(130), false)
            after(130L * (pts.size - 1) + 60) {
                hop = null
                val np0 = posOf(p, newPos, t)
                popups += Popup(np0.x, np0.y - cs, now(), "↩ recoil", Color.WHITE); puff(np0, 6)
            }
        }
        after(560) {
            explosion(target, 1.5f); sound.play("boom"); shake(cs * 0.4f); flash(Color.WHITE, 300, 140); debris(target, 22)
            decals += Decal(target.x, target.y, now(), 4500, cs * 1.1f, 0xFF3E2723.toInt())
            popups += Popup(target.x, target.y - cs, now(), "🎯 +1", PCOLORS[p])
            emote(p, pick("😎", "😈", "🎯")); emote(v[0], pick("😱", "😭", "🤬"), 300)
        }
        val res = MoveResult()
        res.blasted += v
        after(1500) { conclude(p, t, res, acc, 300) }
        invalidate()
    }

    private fun drawTurnToast(c: Canvas, n: Long) {
        if (toastStart == 0L) return
        val el = n - toastStart
        val dur = 1400L
        if (el > dur) { toastStart = 0L; return }
        val inF = min(1f, el / 240f)
        val outF = if (el > dur - 240) (dur - el) / 240f else 1f
        val e = (1f - (1f - inF) * (1f - inF)) * outF
        text.textSize = cs * 0.62f
        val label = "${PNAMES[toastP]}'s turn"
        val w = text.measureText(label) / 2 + cs * 0.9f; val h = cs * 0.58f
        val cx = bx + bs / 2
        val cy = by + cs * 1.1f - (1f - e) * cs * 2.6f
        fill.shader = null
        fill.color = withAlpha(Color.BLACK, (90 * e).toInt())
        c.drawRoundRect(cx - w, cy - h + cs * 0.1f, cx + w, cy + h + cs * 0.1f, h, h, fill)
        fill.color = withAlpha(PCOLORS[toastP], (255 * e).toInt())
        c.drawRoundRect(cx - w, cy - h, cx + w, cy + h, h, h, fill)
        stroke.color = withAlpha(Color.WHITE, (255 * e).toInt()); stroke.strokeWidth = cs * 0.07f
        c.drawRoundRect(cx - w, cy - h, cx + w, cy + h, h, h, stroke)
        text.color = withAlpha(if (Palette.isLight(toastP)) 0xFF3A2A00.toInt() else Color.WHITE, (255 * e).toInt())
        c.drawText(label, cx, cy + text.textSize * 0.35f, text)
        text.color = Color.WHITE
    }
    private val mtx = Matrix()
    private val v3 = FloatArray(3)

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    private fun now() = SystemClock.uptimeMillis()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        vw = w.toFloat(); vh = h.toFloat()
        val W = vw; val H = vh
        val landscape = W > H * 1.1f
        val m = min(W, H) * 0.02f
        val fit = 15f / 15.5f   // leave room for the thin frame around the board
        if (polar) {
            layoutPolar(W, H, landscape, m, fit)
        } else if (landscape) {
            bs = min(H * fit, W * 0.64f)
            bx = (W - bs) / 2; by = (H - bs) / 2
            B = min(bs * 0.17f, bx * 0.42f)
            boxR[0].set(bx - m - B, by + bs * 0.06f, bx - m, by + bs * 0.06f + B)
            boxR[3].set(bx - m - B, by + bs * 0.94f - B, bx - m, by + bs * 0.94f)
            boxR[1].set(bx + bs + m, by + bs * 0.06f, bx + bs + m + B, by + bs * 0.06f + B)
            boxR[2].set(bx + bs + m, by + bs * 0.94f - B, bx + bs + m + B, by + bs * 0.94f)
            val ps = B * 0.44f
            pauseR.set(W - m - ps, m, W - m, m + ps)   // tucked into the top-right corner
        } else {
            bs = min(W * fit, H * 0.72f)
            bx = (W - bs) / 2; by = (H - bs) / 2
            B = min(bs * 0.17f, by - 2 * m)
            val inset = bs * 0.2f
            boxR[0].set(bx + inset, by - m - B, bx + inset + B, by - m)
            boxR[1].set(bx + bs - inset - B, by - m - B, bx + bs - inset, by - m)
            boxR[3].set(bx + inset, by + bs + m, bx + inset + B, by + bs + m + B)
            boxR[2].set(bx + bs - inset - B, by + bs + m, bx + bs - inset, by + bs + m + B)
            val ps = B * 0.44f
            pauseR.set(W - m - ps, m, W - m, m + ps)   // tucked into the top-right corner
        }
        if (!polar) cs = bs / 15f
        for (p in 0 until np) {
            val r = boxR[p]; val s = B * 0.36f
            magicR[p].set(r.right - s * 0.7f, r.top - s * 0.3f, r.right + s * 0.3f, r.top + s * 0.7f)
        }
        bgShader = RadialGradient(W / 2, H * 0.45f, max(W, H) * 0.8f,
            intArrayOf(0xFF7C6BFF.toInt(), 0xFF4B3FD6.toInt(), 0xFF24127A.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        raysPath = null
        for (p in 0 until np) bgShaders[p] = RadialGradient(W / 2, H * 0.45f, max(W, H) * 0.8f,
            intArrayOf(darken(PCOLORS[p], 0.22f), darken(PCOLORS[p], 0.52f), darken(PCOLORS[p], 0.8f)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        buildCache()
    }

    // ---------- geometry ----------
    private fun cellCenter(c: IntArray) = PointF(bx + (c[0] + 0.5f) * cs, by + (c[1] + 0.5f) * cs)
    private fun layoutPolar(W: Float, H: Float, landscape: Boolean, m: Float, fit: Float) {
        val first = (np + 1) / 2
        if (landscape) {   // player chips in a column each side of the board
            bs = min(H * fit, W * 0.64f)
            bx = (W - bs) / 2; by = (H - bs) / 2
            B = min(bx * 0.5f, H / (first * 1.6f))
            for (p in 0 until np) {
                val leftCol = p < first
                val idx = if (leftCol) p else p - first
                val cnt = if (leftCol) first else np - first
                val cy = H / cnt * (idx + 0.5f) - B * 0.22f
                val cx = if (leftCol) bx / 2 else W - bx / 2
                boxR[p].set(cx - B / 2, cy - B / 2, cx + B / 2, cy + B / 2)
            }
        } else {           // player chips in a row above and a row below the board
            bs = min(W * fit, H * 0.7f)
            bx = (W - bs) / 2; by = (H - bs) / 2
            B = min(W / 6.4f, (by - 3 * m) / 1.5f)
            for (p in 0 until np) {
                val top = p < first
                val idx = if (top) p else p - first
                val cnt = if (top) first else np - first
                val cx = W / cnt * (idx + 0.5f)
                val topY = if (top) by - m - B * 1.5f else by + bs + m
                boxR[p].set(cx - B / 2, topY, cx + B / 2, topY + B)
            }
        }
        val ps = B * 0.44f
        pauseR.set(W - m - ps, m, W - m, m + ps)
        val k = (1.5 / tan(PI / np)).toFloat()      // centre polygon apothem, in cells
        cs = bs / (2.1f * (k + 6f))
        R0 = k * cs; pcx = bx + bs / 2; pcy = by + bs / 2
        val sv = sin(PI / np).toFloat()
        val dY = (R0 + 7.5f * cs) / (1f + sv)
        yardRad = (dY * sv - 1.5f * cs) * 0.93f
        for (q in 0 until np) {
            val a = PI + 2 * PI * q / np
            ux[q] = cos(a).toFloat(); uy[q] = sin(a).toFloat()
            val b = a + PI / np
            yx[q] = pcx + (cos(b) * dY).toFloat(); yy[q] = pcy + (sin(b) * dY).toFloat()
        }
    }

    /** Cell on arm q of the star board: i = 0 (outer end) .. 5 (next to the centre); j = lane (-1 outward, 0 home, 1 inward). */
    private fun armPt(q: Int, i: Int, j: Int): PointF {
        val d = R0 + (5.5f - i) * cs
        return PointF(pcx + ux[q] * d - uy[q] * j * cs, pcy + uy[q] * d + ux[q] * j * cs)
    }

    private fun homePt(p: Int, k: Int): PointF = if (polar) armPt(p, k, 0) else cellCenter(Board.homeCell(p, k))

    private fun yardSlot(p: Int, t: Int): PointF {
        if (polar) {
            val off = yardRad * 0.42f
            return PointF(yx[p] + ((t % 2) - 0.5f) * 2f * off, yy[p] + ((t / 2) - 0.5f) * 2f * off)
        }
        val o = YARD[p]
        return PointF(bx + (o[0] + 2.2f + (t % 2) * 1.6f) * cs, by + (o[1] + 2.2f + (t / 2) * 1.6f) * cs)
    }
    private fun finishSpot(p: Int): PointF = if (polar) PointF(pcx + ux[p] * R0 * 0.55f, pcy + uy[p] * R0 * 0.55f) else when (p) {
        0 -> PointF(bx + 6.6f * cs, by + 7.5f * cs)
        1 -> PointF(bx + 7.5f * cs, by + 6.6f * cs)
        2 -> PointF(bx + 8.4f * cs, by + 7.5f * cs)
        else -> PointF(bx + 7.5f * cs, by + 8.4f * cs)
    }
    private fun posOf(p: Int, rel: Int, t: Int): PointF = when {
        rel < 0 -> yardSlot(p, t)
        rel >= game.finish -> finishSpot(p)
        rel <= game.last -> trackPt(game.tix(p, rel))
        else -> homePt(p, rel - game.last)
    }
    private fun trackPt(ti: Int): PointF {
        if (!polar) return cellCenter(Board.TRACK[ti])
        val seg = ti / 13; val o = ti % 13; val nxt = (seg + 1) % np
        return when {
            o <= 4 -> armPt(seg, o + 1, 1)        // inward lane of the owner's arm
            o <= 10 -> armPt(nxt, 10 - o, -1)     // outward lane of the next arm
            o == 11 -> armPt(nxt, 0, 0)           // outer middle square: entry to that arm's home column
            else -> armPt(nxt, 0, 1)
        }
    }
    private fun yardRect(p: Int): RectF {
        if (polar) return RectF(yx[p] - yardRad, yy[p] - yardRad, yx[p] + yardRad, yy[p] + yardRad)
        val o = YARD[p]; return RectF(bx + o[0] * cs, by + o[1] * cs, bx + (o[0] + 6) * cs, by + (o[1] + 6) * cs) }

    // ---------- turn flow ----------
    fun start() {
        if (game.over) return
        sound.play("start")
        if (game.pos.all { r -> r.all { it == -1 } }) {
            introStart = now(); introLanded = 0L
            message("Let's play!", Color.WHITE)
        }
        if (game.powerMode && game.tiles.isEmpty() && game.pos.all { r -> r.all { it == -1 } }) {
            repeat(max(1, intArrayOf(1, 2, 4, 6, 8, 12, 17, 24)[pwFreq.coerceIn(0, 7)] * np / 4)) { game.spawnTile(rng) }
        }
        startTurn(false)
    }

    private fun isHumanTurn() = game.types[game.current] == PType.HUMAN

    private fun startTurn(newTurn: Boolean) {
        val p = game.current
        if (newTurn) {
            val wasFrozen = game.frozen[p].copyOf()
            game.beginTurn(p)
            for (ft in 0..3) if (wasFrozen[ft] > 0 && game.frozen[p][ft] == 0 && game.pos[p][ft] >= 0) {   // the ice breaks
                val tp = posOf(p, game.pos[p][ft], ft)
                shards(tp, 24); burstLines(tp, 0xFFB3E5FC.toInt(), cs * 1.6f); sound.play("shatter", 1f, 0.7f)
            }
            if (turnToast) { toastStart = now(); toastP = p }
            val fq = pwFreq.coerceIn(0, 7)   // the top levels also drop several tiles a turn
            if (game.powerMode) repeat(intArrayOf(1, 1, 1, 1, 1, 2, 3, 4)[fq]) { if (game.tiles.size < max(1, intArrayOf(2, 3, 5, 7, 10, 14, 20, 28)[fq] * np / 4) && rng.nextInt(100) < intArrayOf(25, 40, 60, 80, 100, 100, 100, 100)[fq]) {
                val before = game.tiles.keys.toSet()
                if (game.spawnTile(rng)) {
                    game.tiles.keys.firstOrNull { it !in before }?.let { ti ->
                        val pt = trackPt(ti)
                        rings += Ring(pt.x, pt.y, now(), 600, Color.WHITE, cs * 1.4f)
                        sparkle(pt, Color.WHITE, 10)
                    }
                }
            } }
        }
        phase = Phase.ROLL
        picking = false
        host.onSave(game)
        if (!isHumanTurn()) after(550) { botTurn() } else sound.play("turn", 1f, 0.45f)
        invalidate()
    }

    private fun botTurn() {
        if (phase != Phase.ROLL) return
        val p = game.current
        if (game.powerMode && game.magic[p] > 0) {
            val f = Bot.magicFace(game, p)
            if (f > 0) {
                game.magic[p]--
                message("🎲 Magic Dice → $f", PCOLORS[p])
                sound.play("power")
                roll(f)
                return
            }
        }
        roll(null)
    }

    fun shakeRoll() { if (isHumanTurn() && phase == Phase.ROLL && !paused && !picking) roll(null) }

    private fun roll(forced: Int?) {
        if (phase != Phase.ROLL || paused) return
        phase = Phase.ROLLING
        picking = false
        rollPlayer = game.current
        val d = forced ?: (rng.nextInt(6) + 1)
        val ms = if (instantRoll) 180L else 950L
        diceFinal = M3.mul(M3.tilt(), M3.align(d))
        val ax = floatArrayOf(vis.nextFloat() - 0.5f, vis.nextFloat() - 0.5f, vis.nextFloat() - 0.5f)
        val len = sqrt(ax[0] * ax[0] + ax[1] * ax[1] + ax[2] * ax[2]).coerceAtLeast(0.01f)
        spinAxis = floatArrayOf(ax[0] / len, ax[1] / len, ax[2] / len)
        spinTotal = (if (instantRoll) 1.0 else 2.5 + vis.nextDouble() * 1.5) * 2 * PI
        rollStart = now(); rollDur = spd(ms)
        sound.play("dice", if (instantRoll) 1.6f else 1f)
        after(ms) { onRolled(d) }
        invalidate()
    }

    private fun onRolled(d: Int) {
        val p = game.current
        game.dice = d
        diceRot = diceFinal
        landTime = now()
        showFace = d; showStart = landTime
        sound.play("land", 1f, 0.8f)
        host.onRoll(d)
        if (d == 6) {
            game.sixRun++
            sound.play("six", 1f, 0.7f)
            sparkle(PointF(boxR[p].centerX(), boxR[p].centerY()), Color.WHITE, 16)
            emote(p, pick("🤩", "😎", "🔥", "💪"), 500)
        } else if (d == 1 && vis.nextInt(3) == 0) emote(p, pick("😒", "🙄", "😑"), 500)
        if (game.threeSixes && game.sixRun >= 3) {
            game.sixRun = 0
            message("Three 6s! Turn lost", 0xFFFF7043.toInt())
            emote(p, pick("🤦", "😩", "😭"), 300); emoteOthers(p) { pick("😂", "🤭", "😏") }
            sound.play("bust")
            phase = Phase.BUSY
            after(1200) { endTurn(false) }
            return
        }
        val legal = game.legalMoves(p, d)
        if (legal.isEmpty()) {
            phase = Phase.BUSY
            val anyFrozen = game.frozen[p].any { it > 0 }
            if (vis.nextInt(3) == 0 || anyFrozen) emote(p, if (anyFrozen) "🥶" else pick("😴", "😐", "🫤"), 400)
            if (isHumanTurn() || anyFrozen) message(if (anyFrozen) "🧊 Frozen — no moves" else "No moves", Color.WHITE)
            after(if (isHumanTurn()) 900 else 550) { endTurn(d == 6) }
            return
        }
        moves = legal.distinctBy { game.pos[p][it] }.sortedByDescending { game.pos[p][it] }
        if (!isHumanTurn()) {
            phase = Phase.BUSY
            after(450) { move(Bot.choose(game, p, d, moves)) }
            return
        }
        if (moves.size == 1 && autoMove) {
            phase = Phase.BUSY
            after(320) { move(moves[0]) }
            return
        }
        sel = 0
        phase = Phase.CHOOSE
        invalidate()
    }

    private class Acc { var hit = false; var home = false }

    private fun move(t: Int) {
        if (phase != Phase.CHOOSE && phase != Phase.BUSY) return
        phase = Phase.MOVING
        val p = game.current
        val d = game.dice
        val from = game.pos[p][t]
        val pts = ArrayList<PointF>()
        val step: Long
        if (from == -1) {
            pts += yardSlot(p, t); pts += posOf(p, 0, t); step = 340
            sound.play("enter")
        } else {
            pts += posOf(p, from, t)
            for (r in from + 1..from + d) pts += posOf(p, r, t)
            step = 155
        }
        hop = Hop(p, t, pts, now(), spd(step), false)
        after(step * (pts.size - 1) + 40) { finishMove(p, t, d, Acc()) }
        invalidate()
    }

    /** A token is knocked off the board: soul burst, ghost, shock lines, then it tumbles away. */
    private fun flyHome(q: Int, u: Int, from: PointF, delay: Long = 0) {
        flies += Fly(q, u, from, yardSlot(q, u), now() + delay, spd(650))
        val t0 = now() + delay
        icons += IconFly(if (game.mode == Mode.DEATH) "💀" else "👻", from, PointF(from.x, from.y - cs * 2.4f), t0, 1200, true, if (game.mode == Mode.DEATH) Art.SKULL else -1)
        lineBursts += LineBurst(from.x, from.y, t0, PCOLORS[q], cs * 2.2f)
        lineBursts += LineBurst(from.x, from.y, t0 + 130, Color.WHITE, cs * 1.4f)
        rings += Ring(from.x, from.y, t0, 520, PCOLORS[q], cs * 1.9f)
        rings += Ring(from.x, from.y, t0 + 140, 520, Color.WHITE, cs * 1.2f)
        val fxNow = {
            burst(from, PCOLORS[q], 26); sparkle(from, Color.WHITE, 12); puff(from, 8)
            sound.play("die", 0.9f + vis.nextFloat() * 0.3f, 0.7f)
        }
        if (delay <= 0L) fxNow() else handler.postDelayed({ if (!paused) fxNow() }, delay)
    }

    /** Shows what happened when tokens thrown about by a power landed on traps or pick-ups. */
    private fun showChain(delay: Long) {
        if (game.lastChain.isEmpty()) return
        val list = ArrayList(game.lastChain); game.lastChain.clear()
        list.forEachIndexed { i, sub ->
            val q = sub.owner; val u = sub.token
            val at = posOf(q, sub.at, u)
            val dl = delay + i * 350L
            for (v in sub.blasted + sub.captured + sub.selfStruck) flyHome(v[0], v[1], posOf(v[0], v[2], v[1]), spd(dl + 250))
            if (sub.selfHit) flyHome(q, u, posOf(q, sub.selfFrom, u), spd(dl + 250))
            after(dl) {
                try {
                    icons += IconFly("", at, PointF(at.x, at.y - cs * 1.4f), now(), 900, true, sub.tile)
                    val blast = sub.tile == Pw.MINE || sub.tile == Pw.TNT
                    sound.play(if (blast) "boom" else if (sub.tile == Pw.ICE || sub.tile == Pw.BLIZZARD) "freeze" else "power")
                    if (blast) { explosion(at, 0.8f); shake(cs * 0.3f) }
                    message("${Pw.ICON[sub.tile]} ${PNAMES[q]} landed on ${Pw.NAME[sub.tile]}!", PCOLORS[q])
                    if (sub.bonus) popups += Popup(at.x, at.y - cs, now(), "🎁 bonus roll", 0xFFFFF176.toInt())
                } catch (e: Exception) { Crash.save("chain", e) }
            }
        }
    }

    private var lastRes: MoveResult? = null
    /** Runs a move's effects; if any effect fails the move still counts and the game carries on. */
    private fun finishMove(p: Int, t: Int, steps: Int, acc: Acc) {
        lastRes = null
        try { finishMoveFx(p, t, steps, acc) }
        catch (e: Exception) {
            Crash.save("move", e)
            val r = lastRes
            try { if (r != null) conclude(p, t, r, acc, 600) else { phase = Phase.BUSY; after(300) { endTurn(false) } } }
            catch (e2: Exception) { Crash.save("conclude", e2); phase = Phase.BUSY; after(300) { endTurn(false) } }
        }
    }

    private fun finishMoveFx(p: Int, t: Int, steps: Int, acc: Acc) {
        val landPt = posOf(p, game.target(p, t, steps), t)
        val res = game.apply(p, t, steps)
        lastRes = res
        showChain(900)
        hop = null
        var wait = 220L
        puff(landPt, 4)

        if (res.captured.isNotEmpty()) {
            for (v in res.captured) flyHome(v[0], v[1], posOf(v[0], v[2], v[1]))
            icons += IconFly("", PointF(landPt.x, landPt.y - cs * 0.3f), PointF(landPt.x, landPt.y - cs * 1.3f), now(), 800, true, Art.SWORDS)
            val victim = res.captured[0][0]
            sound.play("capture")
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            message("${PNAMES[p]} cut ${PNAMES[victim]}!", PCOLORS[p])
            burst(landPt, PCOLORS[victim], 30)
            rings += Ring(landPt.x, landPt.y, now(), 500, PCOLORS[p], cs * 2.2f)
            popups += Popup(landPt.x, landPt.y - cs, now(), "⚔️ +${res.captured.size}", PCOLORS[p])
            slashes += Slash(landPt.x, landPt.y, now(), Color.WHITE)
            impact(landPt)
            punch(landPt, 0.06f)
            sound.play("slash")
            flash(PCOLORS[p], 220, 55)
            emote(p, pick("😈", "😎", "💪", "😂", "🤣"))
            for (v in res.captured) emote(v[0], pick("😭", "😡", "😱", "💀", "🤬"), 350)
            shake(cs * 0.15f)
            wait = 800
        }

        if (res.tile >= 0) { powerPop(res.tile, landPt); sound.play("collect", 1f, 0.7f); burstLines(landPt, powerCols[res.tile], cs * 2.8f); burstLines(landPt, Color.WHITE, cs * 1.8f, 120) }
        when (res.tile) {
            Pw.ROCKET, Pw.WARP, Pw.TRAMPOLINE, Pw.BRIDGE, Pw.HORSE -> if (res.rocketSteps > 0 && game.pos[p][t] in 0 until game.finish) {
                val cur = game.pos[p][t]
                val tramp = res.tile == Pw.TRAMPOLINE
                val bridge = res.tile == Pw.BRIDGE
                val horse = res.tile == Pw.HORSE
                val quiet = tramp || bridge || horse
                sound.play(if (tramp) "boing" else if (bridge) "wind" else if (horse) "whoosh" else "rocket")
                if (!quiet) debris(landPt, 12)
                sunRays(landPt, if (bridge) 0xFF9CCC65.toInt() else 0xFFFF9800.toInt(), 700, cs * 2.4f)
                message(when (res.tile) { Pw.WARP -> "🌟 Star Warp! +${res.rocketSteps}"; Pw.TRAMPOLINE -> "🤸 Trampoline! +${res.rocketSteps}"; Pw.BRIDGE -> "🌿 Vine Bridge! +${res.rocketSteps}"
                    Pw.HORSE -> if (res.blasted.isEmpty()) "🐎 Horse ride! +${res.rocketSteps}" else "🐎 Trampled ${res.blasted.size}!"; else -> "🚀 Rocket! +${res.rocketSteps}" }, PCOLORS[p])
                emote(p, pick("🤩", "😆", "🥳"))
                rings += Ring(landPt.x, landPt.y, now(), 450, if (bridge) 0xFF9CCC65.toInt() else 0xFFFFAB40.toInt(), cs * 2f)
                if (!bridge) flash(0xFFFF9800.toInt(), 250, 60)
                if (!quiet) explosion(landPt, 0.5f)
                if (horse) res.blasted.forEachIndexed { i, v ->   // everyone in the way is run down as the horse passes
                    val vp = posOf(v[0], v[2], v[1])
                    flyHome(v[0], v[1], vp, spd(450L + i * 110L))
                    after(450L + i * 110L) { impact(vp); puff(vp, 8); shake(cs * 0.15f) }
                    emote(v[0], pick("😵", "😱", "😭"), 600)
                }
                acc.hit = acc.hit || res.captured.isNotEmpty() || res.blasted.isNotEmpty()
                val pts = ArrayList<PointF>()
                pts += posOf(p, cur, t)
                for (r in cur + 1..cur + res.rocketSteps) pts += posOf(p, r, t)
                val delay = if (res.captured.isNotEmpty()) 650L else if (bridge) 550L else 350L
                if (bridge) bridges += Bridge(pts.first(), pts.last(), now(), spd(delay) + 300)   // the vine grows across first
                after(delay) {
                    phase = Phase.MOVING
                    // a trampoline is one high bounce straight to the landing square; the others travel square by square
                    val path: List<PointF> = if (tramp || bridge) listOf(pts.first(), pts.last()) else pts
                    val stepMs = if (tramp) 750L else if (bridge) 1000L else if (horse) 120L else 75L
                    if (bridge) bridges += Bridge(pts.first(), pts.last(), now() - 250, spd(1000) + 900)
                    hop = Hop(p, t, path, now(), spd(stepMs), res.tile == Pw.ROCKET, bridge, horse)
                    after(stepMs * (path.size - 1) + 60) {
                        val end = pts.last(); rings += Ring(end.x, end.y, now(), 400, Color.WHITE, cs * 1.5f); puff(end, 8)
                        finishMove(p, t, res.rocketSteps, acc)
                    }
                }
                return
            }
            Pw.PLANT -> {
                if (res.blasted.isEmpty()) message("🌺 Snap Plant — nobody close enough", 0xFFA5D6A7.toInt())
                for (v in res.blasted) {   // the plant lunges across to its prey and swallows it
                    val vp = posOf(v[0], v[2], v[1])
                    icons += IconFly("", landPt, vp, now() + 150, spd(450), false, Art.BITE)
                    after(600) { sound.play("slash", 0.8f, 0.9f); impact(vp); burst(vp, 0xFF66BB6A.toInt(), 24); shake(cs * 0.2f) }
                    flyHome(v[0], v[1], vp, spd(650))
                    emote(v[0], pick("😱", "😭", "😵"), 700)
                    message("🌺 The plant ate ${PNAMES[v[0]]}'s token!", 0xFF66BB6A.toInt())
                    emote(p, pick("😈", "😋", "😎"))
                    wait = max(wait, 1500)
                }
            }
            Pw.SHIELD -> {
                sound.play("shield"); message("🛡️ Shield for 3 turns", 0xFF4DD0E1.toInt())
                emote(p, pick("😇", "😌", "😎"))
                sunRays(landPt, 0xFF4DD0E1.toInt(), 900, cs * 2.4f); auras += Aura(p, t, 2, now(), 1300)
                rings += Ring(landPt.x, landPt.y - cs * 0.3f, now(), 600, 0xFF4DD0E1.toInt(), cs * 1.6f)
                rings += Ring(landPt.x, landPt.y - cs * 0.3f, now() + 200, 600, Color.WHITE, cs * 2.2f)
                flash(0xFF00E5FF.toInt(), 300, 50)
                sparkle(landPt, 0xFF80DEEA.toInt(), 22); wait = max(wait, 800)
            }
            Pw.MAGIC -> {
                sound.play("power"); message("🎲 Magic Dice saved", 0xFFFFD54F.toInt())
                emote(p, pick("😏", "🤑", "🤩"))
                sunRays(landPt, 0xFFFFD54F.toInt(), 1000, cs * 2.8f); auras += Aura(p, t, 1, now(), 1600)
                sparkle(landPt, 0xFFFFD54F.toInt(), 26)
                iconFly("🎲", landPt, PointF(magicR[p].centerX(), magicR[p].centerY()), 300)
                flash(0xFFFFD54F.toInt(), 300, 45)
                wait = max(wait, 1000)
            }
            Pw.FIRE -> {
                sound.play("fire"); sound.play("whoosh", 0.8f, 0.7f)
                flames(landPt, 30); auras += Aura(p, t, 0, now(), 1700)
                rings += Ring(landPt.x, landPt.y, now(), 500, 0xFFFF5722.toInt(), cs * 2.2f)
                flash(0xFFFF5722.toInt(), 320, 80)
                res.ignited.forEachIndexed { i, tk ->   // the trail lights up square by square
                    after(80L + i * 90L) {
                        val fp = trackPt(tk)
                        flames(fp, 16); rings += Ring(fp.x, fp.y, now(), 350, 0xFFFF9800.toInt(), cs * 1.0f)
                        burstLines(fp, 0xFFFFC107.toInt(), cs * 1.1f)
                    }
                }
                for (v in res.blasted) {
                    val vp = posOf(v[0], v[2], v[1])
                    flyHome(v[0], v[1], vp, 520)
                    after(420) {
                        flames(vp, 45); explosion(vp, 0.6f); sound.play("boom", 1.3f, 0.6f); shake(cs * 0.18f); debris(vp, 10)
                        decals += Decal(vp.x, vp.y, now(), 3500, cs * 0.6f, 0xFF3E2723.toInt())
                        popups += Popup(vp.x, vp.y - cs, now(), "🔥 +1", 0xFFFF7043.toInt())
                    }
                    emote(v[0], pick("🥵", "😱", "😭"), 600)
                }
                emote(p, pick("😈", "🔥", "😎"))
                message(if (res.blasted.isEmpty()) "🔥 Fire trail for 3 rounds!" else "🔥 ${PNAMES[p]} burned ${res.blasted.size}!", 0xFFFF7043.toInt())
                wait = max(wait, 1300)
            }
            Pw.TNT -> {
                // the pawn throws a stick of dynamite onto each of the 2 squares either side; it is never hurt itself
                sound.play("fuse")
                message("🧨 TNT! It blasts everyone near, you too", 0xFFFF7043.toInt())
                val ti0 = game.tix(p, (if (res.selfHit) res.selfFrom else game.pos[p][t]).coerceIn(0, game.last))
                zones += Zone(landPt.x, landPt.y, now(), spd(560), false)
                if (res.selfHit) flyHome(p, t, landPt, spd(560))
                else popups += Popup(landPt.x, landPt.y - cs * 1.7f, now(), "BLOCKED", 0xFF4DD0E1.toInt())
                after(560) {   // the stick left on the pawn's own square
                    explosion(landPt, 1.2f); sound.play("boom"); shake(cs * 0.35f); debris(landPt, 14)
                    decals += Decal(landPt.x, landPt.y, now(), 4500, cs * 0.9f, 0xFF3E2723.toInt())
                }
                val offs = intArrayOf(-1, 1, -2, 2)
                for (i in 0..3) {
                    val tk = (ti0 + offs[i] + game.L) % game.L
                    val zp = trackPt(tk)
                    val safe = game.isSafe(tk)
                    val dl = 150L + i * 120L
                    zones += Zone(zp.x, zp.y, now(), spd(dl + 430), safe)
                    if (safe) continue
                    icons += IconFly("", landPt, zp, now() + spd(dl), spd(400), false, Pw.TNT)
                    after(dl + 400) {
                        explosion(zp, 0.95f); sound.play("boom", 0.9f + vis.nextFloat() * 0.3f, 0.85f); shake(cs * 0.28f)
                        decals += Decal(zp.x, zp.y, now(), 4500, cs * 0.7f, 0xFF3E2723.toInt()); debris(zp, 10)
                    }
                }
                for (v in res.blasted) {
                    var d = (game.tix(v[0], v[2]) - ti0 + game.L) % game.L
                    if (d > game.L / 2) d -= game.L
                    val order = when (d) { -1 -> 0; 1 -> 1; -2 -> 2; else -> 3 }
                    flyHome(v[0], v[1], posOf(v[0], v[2], v[1]), spd(150L + order * 120L + 400L))
                    emote(v[0], pick("😵", "🤯", "😭"), 900)
                }
                emote(p, if (res.selfHit) pick("😵", "🤯", "😭") else pick("😌", "😎"), 700)
                after(1050) {
                    flash(Color.WHITE, 250, 90)
                    if (res.blasted.isNotEmpty()) {
                        message("🧨 TNT blasted ${res.blasted.size}!", 0xFFFF7043.toInt())
                        popups += Popup(landPt.x, landPt.y - cs, now(), "💥 +${res.blasted.size}", PCOLORS[p])
                    } else message("🧨 Nobody was in the blast", 0xFFB0BEC5.toInt())
                }
                wait = max(wait, 1800)
            }
            Pw.FLOOD -> {
                acc.hit = acc.hit || res.captured.isNotEmpty()
                launchP = p; launchT = t; launchAcc = acc; fsel = 1
                sound.play("power")
                if (isHumanTurn()) {
                    phase = Phase.FLOOD
                } else {   // the bot pushes forward when it has more tokens on the track than its rivals, otherwise back
                    var mine = 0; var theirs = 0
                    for (q in 0 until np) for (u in 0..3) {
                        val r = game.pos[q][u]
                        if (r in 0..game.last && !game.isSafe(game.tix(q, r))) { if (q == p) mine += 2 else theirs++ }
                    }
                    phase = Phase.BUSY
                    after(700) { doFlood(if (mine > theirs) 1 else -1) }
                }
                invalidate()
                return
            }
            Pw.TORNADO -> {
                sound.play("wind")
                val path = ArrayList<PointF>(); path += landPt
                for (tk in res.swept) path += trackPt(tk)
                val dur = spd(1200)
                twisters += Twister(path, now(), dur)
                for (v in res.pushed) {   // each token is thrown as the funnel reaches its square
                    val from = posOf(v[0], v[2], v[1]); val to = posOf(v[0], v[3], v[1])
                    val k = res.swept.indexOf(game.tix(v[0], v[2])) + 1
                    val dl = dur * k / max(1, res.swept.size)
                    flies += Fly(v[0], v[1], from, to, now() + dl, spd(750))
                    popups += Popup(from.x, from.y - cs, now() + dl, if (v[3] > v[2]) "🌪️ +${v[3] - v[2]}" else "🌪️ ${v[3] - v[2]}", 0xFFB0BEC5.toInt())
                    emote(v[0], pick("😵‍💫", "😱", "🤢"), 700)
                }
                message(if (res.pushed.isEmpty()) "🌪️ Tornado — nobody in its path" else "🌪️ Tornado tossed ${res.pushed.size}!", 0xFFB0BEC5.toInt())
                emote(p, pick("😎", "😈", "🌪️"))
                wait = max(wait, 1900)
            }
            Pw.BANANA -> {
                sound.play("slip")
                message("🍌 Banana peel! Sliding…", 0xFFFFEB3B.toInt())
                emote(p, pick("😱", "😵‍💫", "😬"))
                val pts = ArrayList<PointF>()
                for (r in res.slideFrom..res.slideFrom + max(0, res.slideSteps)) pts += posOf(p, r, t)
                val endPt = pts.last()
                val slideMs = 70L * (pts.size - 1)
                if (pts.size > 1) hop = Hop(p, t, pts, now(), spd(70), false, true)
                else hop = Hop(p, t, listOf(endPt, endPt), now(), spd(120), false, true)   // holds the pawn in place until the crash
                for (v in res.blasted) flyHome(v[0], v[1], posOf(v[0], v[2], v[1]), spd(slideMs + 40))
                after(slideMs + 40) {
                    hop = null
                    if (res.blasted.isNotEmpty()) {
                        sound.play("capture"); sound.play("slash"); shake(cs * 0.25f); punch(endPt, 0.06f)
                        slashes += Slash(endPt.x, endPt.y, now(), Color.WHITE)
                        impact(endPt)
                        burst(endPt, 0xFFFFEB3B.toInt(), 26); rings += Ring(endPt.x, endPt.y, now(), 500, 0xFFFFEB3B.toInt(), cs * 2f)
                        popups += Popup(endPt.x, endPt.y - cs, now(), "🍌 +${res.blasted.size}", 0xFFFFEB3B.toInt())
                        message("🍌 ${PNAMES[p]} slid into ${PNAMES[res.blasted[0][0]]}!", 0xFFFFEB3B.toInt())
                        emote(p, pick("😂", "😎", "🤣")); for (v in res.blasted) emote(v[0], pick("😭", "😡", "😱"), 300)
                    } else if (res.selfHit) {
                        sound.play("boom", 1.4f, 0.7f); sound.play("land"); shake(cs * 0.35f); punch(endPt, 0.07f)
                        burstLines(endPt, Color.WHITE, cs * 2.4f); debris(endPt, 14); puff(endPt, 10)
                        popups += Popup(endPt.x, endPt.y - cs, now(), "💥 CRASH", 0xFFFF5252.toInt())
                        impact(endPt)
                        flyHome(p, t, endPt, 0)
                        message("🍌 ${PNAMES[p]} crashed at the corner!", 0xFFFF5252.toInt())
                        emote(p, pick("😵", "🤕", "😭")); emoteOthers(p) { pick("😂", "🤣", "🤭") }
                    } else {
                        burstLines(endPt, 0xFF4DD0E1.toInt(), cs * 2.2f)
                        popups += Popup(endPt.x, endPt.y - cs * 1.6f, now(), "BLOCKED", 0xFF4DD0E1.toInt())
                        message("🛡️ Shield saved you from the crash", 0xFF4DD0E1.toInt())
                    }
                }
                wait = max(wait, slideMs + 1300)
            }
            Pw.PUSH -> {
                if (res.pushed.isEmpty() && res.blasted.isNotEmpty()) {   // caught off a star: knocked clean out
                    val v = res.blasted[0]
                    val from = posOf(v[0], v[2], v[1])
                    sound.play("capture"); sound.play("land", 0.7f)
                    icons += IconFly("", landPt, from, now(), spd(260), false, Pw.PUSH)
                    flyHome(v[0], v[1], from, spd(280))
                    after(260) {
                        shake(cs * 0.35f); burstLines(from, 0xFFEF5350.toInt(), cs * 2.6f); punch(from, 0.05f); impact(from)
                        rings += Ring(from.x, from.y, now(), 450, 0xFFEF5350.toInt(), cs * 2f)
                        popups += Popup(from.x, from.y - cs, now(), "👊 KO!", 0xFFEF5350.toInt())
                    }
                    message("👊 Knockout! ${PNAMES[v[0]]}'s token is sent home", 0xFFEF5350.toInt())
                    emote(p, pick("😎", "💪", "😈")); emote(v[0], pick("😵", "😭", "😡"), 500)
                    wait = max(wait, 1300)
                }
                else if (res.pushed.isEmpty()) { message("👊 Push — nobody ahead of you", 0xFFB0BEC5.toInt()); emote(p, pick("😅", "🙃")) }
                else {
                    val v = res.pushed[0]
                    val from = posOf(v[0], v[2], v[1]); val to = posOf(v[0], v[3], v[1])
                    sound.play("capture"); sound.play("land", 0.7f)
                    icons += IconFly("", landPt, from, now(), spd(260), false, Pw.PUSH)   // the glove flies at its target
                    flies += Fly(v[0], v[1], from, to, now() + spd(260), spd(600))
                    after(260) {
                        shake(cs * 0.25f); burstLines(from, 0xFFEF5350.toInt(), cs * 2.2f); punch(from, 0.05f); impact(from)
                        rings += Ring(from.x, from.y, now(), 450, 0xFFEF5350.toInt(), cs * 1.8f)
                        popups += Popup(from.x, from.y - cs, now(), "👊 -${v[2] - v[3]}", 0xFFEF5350.toInt())
                    }
                    message("👊 Rolled ${res.pushRoll}: ${PNAMES[v[0]]} shoved back ${v[2] - v[3]}", 0xFFEF5350.toInt())
                    emote(p, pick("😎", "💪", "😈")); emote(v[0], pick("😤", "😡", "😵"), 500)
                    wait = max(wait, 1200)
                }
            }
            Pw.LIGHTNING -> {
                sound.play("thunder"); flash(Color.WHITE, 260, 150)
                val struck = res.blasted + res.selfStruck
                if (struck.isEmpty()) message("⚡ Lightning — nobody to strike", 0xFFB0BEC5.toInt())
                struck.forEachIndexed { i, v ->   // the bolts come down one after another
                    val vp = posOf(v[0], v[2], v[1])
                    val dl = i * 280L
                    bolts += Bolt(vp.x, vp.y, now() + spd(dl) + 80)
                    flyHome(v[0], v[1], vp, spd(dl + 330))
                    after(dl + 250) {
                        try {
                            if (i > 0) { sound.play("thunder", 1.1f, 0.8f); flash(Color.WHITE, 220, 120) }
                            explosion(vp, 0.9f); shake(cs * 0.35f); flash(0xFFFFF59D.toInt(), 300, 120); debris(vp, 12)
                            decals += Decal(vp.x, vp.y, now(), 4000, cs * 0.8f, 0xFF3E2723.toInt())
                            burstLines(vp, 0xFFFFF59D.toInt(), cs * 2.6f)
                            popups += Popup(vp.x, vp.y - cs, now(), "⚡ +1", 0xFFFFF176.toInt())
                        } catch (e: Exception) { Crash.save("lightning", e) }
                    }
                    emote(v[0], pick("😵", "🤯", "😱"), 500 + dl)
                }
                if (struck.size == 1) message(if (struck[0][0] == p) "⚡ ${PNAMES[p]} was struck by their own lightning!" else "⚡ Lightning struck ${PNAMES[struck[0][0]]}!", 0xFFFFF176.toInt())
                else if (struck.size > 1) message("⚡ ${struck.size} lightning strikes!", 0xFFFFF176.toInt())
                emote(p, pick("😈", "⚡", "😎"))
                wait = max(wait, 1300L + struck.size * 280L)
            }
            Pw.BLIZZARD -> {
                sound.play("freeze"); sound.play("whoosh", 0.7f, 0.8f); flash(0xFF81D4FA.toInt(), 600, 120)
                repeat(fx(80)) {   // snow sweeps across the whole board
                    val life = 1.2f + vis.nextFloat() * 1.0f
                    parts += Particle(bx + vis.nextFloat() * bs, by + vis.nextFloat() * bs * 0.7f - cs, cs * (1f + vis.nextFloat() * 2f),
                        cs * (1.5f + vis.nextFloat() * 2f), Color.WHITE, 0f, 0f, life, life, cs * (0.06f + vis.nextFloat() * 0.07f), PK.SMOKE)
                }
                res.frozenList.forEachIndexed { i, v ->
                    val vp = posOf(v[0], v[2], v[1])
                    auras += Aura(v[0], v[1], 3, now() + i * 60L, 520)
                    after(i * 60L) { shards(vp, 10); rings += Ring(vp.x, vp.y, now(), 450, 0xFF81D4FA.toInt(), cs * 1.4f) }
                }
                for (q in res.frozenList.map { it[0] }.distinct()) emote(q, "🥶", 400)
                message(if (res.frozenList.isEmpty()) "❄️ Blizzard — nobody on the track" else "❄️ Blizzard! ${res.frozenList.size} frozen", 0xFF81D4FA.toInt())
                emote(p, pick("😈", "😎", "❄️"))
                wait = max(wait, 1300)
            }
            Pw.HEART -> {
                sound.play("power")
                if (res.rescued >= 0) {
                    val sp = posOf(p, 0, res.rescued)
                    flies += Fly(p, res.rescued, yardSlot(p, res.rescued), sp, now(), spd(650))
                    after(650) { rings += Ring(sp.x, sp.y, now(), 500, 0xFFFF5C8D.toInt(), cs * 1.8f); sparkle(sp, 0xFFFF8A80.toInt(), 18); sound.play("enter") }
                    sunRays(landPt, 0xFFFF5C8D.toInt(), 900, cs * 2.6f); sparkle(landPt, 0xFFFF8A80.toInt(), 20)
                    message("❤️ Rescue! A token joins the track", 0xFFFF5C8D.toInt())
                    emote(p, pick("🥰", "😍", "🙌"))
                    wait = max(wait, 1100)
                } else message("❤️ Nobody to rescue — roll again", 0xFFFF5C8D.toInt())
            }
            Pw.BONUS -> {
                sound.play("power"); sunRays(landPt, 0xFFFFD54F.toInt(), 900, cs * 2.6f); sparkle(landPt, 0xFFFFD54F.toInt(), 24)
                message("🎁 Extra roll!", 0xFFFFD54F.toInt()); emote(p, pick("🤩", "😁", "🥳"))
                wait = max(wait, 800)
            }
            Pw.SWAP -> {
                val sw = res.swapped
                if (sw == null) { message("🔄 Swap — nobody ahead of you", 0xFFB0BEC5.toInt()); emote(p, pick("😅", "🙃")) }
                else {
                    val theirOld = posOf(sw[0], sw[2], sw[1])
                    sound.play("whoosh"); sound.play("power", 1.2f, 0.7f); flash(0xFF69F0AE.toInt(), 300, 70)
                    flies += Fly(p, t, landPt, theirOld, now(), spd(650))
                    flies += Fly(sw[0], sw[1], theirOld, landPt, now(), spd(650))
                    rings += Ring(landPt.x, landPt.y, now(), 600, 0xFF69F0AE.toInt(), cs * 2f)
                    rings += Ring(theirOld.x, theirOld.y, now(), 600, 0xFF69F0AE.toInt(), cs * 2f)
                    burstLines(theirOld, 0xFF69F0AE.toInt(), cs * 2.2f)
                    projs += Proj(landPt, theirOld, now(), 400, 0xFF69F0AE.toInt(), false)
                    projs += Proj(theirOld, landPt, now(), 400, 0xFF69F0AE.toInt(), false)
                    message("🔄 ${PNAMES[p]} swapped with ${PNAMES[sw[0]]}!", 0xFF69F0AE.toInt())
                    emote(p, pick("😏", "😎", "🤭")); emote(sw[0], pick("😤", "😡", "😮"), 400)
                    wait = max(wait, 1200)
                }
            }
            Pw.LAUNCHER -> {
                val targets = game.launchTargets(p)
                if (targets.isEmpty()) {
                    message("🎯 Rocket Launcher — no targets", 0xFFB0BEC5.toInt()); emote(p, pick("😅", "🙃")); wait = max(wait, 900)
                } else {
                    acc.hit = acc.hit || res.captured.isNotEmpty()
                    launchP = p; launchT = t; launchAcc = acc; launchTargets = targets; tsel = 0
                    sound.play("power")
                    if (isHumanTurn()) {
                        phase = Phase.TARGET
                        message("🎯 Tap an enemy to fire!", 0xFFFF5252.toInt())
                    } else {
                        phase = Phase.BUSY
                        after(800) { fireLauncher(Bot.launchPick(targets)) }
                    }
                    invalidate()
                    return
                }
            }
            Pw.MINE -> {
                if (res.selfHit) {   // two warning beeps, then it goes off under the pawn
                    sound.play("tick"); after(150) { sound.play("tick", 1.3f) }
                    zones += Zone(landPt.x, landPt.y, now(), spd(330), false)
                    message("💣 Landmine!", 0xFFFF5252.toInt())
                    flyHome(p, t, landPt, spd(330))
                    after(330) {
                        sound.play("boom"); shake(cs * 0.45f); explosion(landPt, 1.6f); flash(0xFFFF1744.toInt(), 400, 130)
                        decals += Decal(landPt.x, landPt.y, now(), 4500, cs * 0.95f, 0xFF3E2723.toInt()); debris(landPt, 20)
                        rings += Ring(landPt.x, landPt.y, now() + 100, 600, 0xFFFF1744.toInt(), cs * 3.5f)
                        message("💣 Blown back home!", 0xFFFF5252.toInt())
                    }
                    emote(p, pick("😵", "😭", "🤬"), 400); emoteOthers(p) { pick("😂", "🤣", "😏", "🤭") }
                } else {
                    sound.play("boom"); shake(cs * 0.15f); explosion(landPt, 0.7f)
                    rings += Ring(landPt.x, landPt.y, now(), 600, 0xFF4DD0E1.toInt(), cs * 2f)
                    burstLines(landPt, 0xFF4DD0E1.toInt(), cs * 2.2f)
                    popups += Popup(landPt.x, landPt.y - cs * 1.6f, now(), "BLOCKED", 0xFF4DD0E1.toInt())
                    message("🛡️ Shield blocked the mine", 0xFF4DD0E1.toInt())
                    emote(p, pick("😌", "😎", "😮‍💨"))
                }
                wait = max(wait, 1300)
            }
            Pw.ICE -> {
                sound.play("freeze")
                shards(landPt, 30); snow(landPt, 40); sunRays(landPt, 0xFFB3E5FC.toInt(), 800, cs * 2.6f)
                if (res.frozen) auras += Aura(p, t, 3, now(), 520)
                else { burstLines(landPt, 0xFF4DD0E1.toInt(), cs * 2.2f); popups += Popup(landPt.x, landPt.y - cs * 1.6f, now(), "BLOCKED", 0xFF4DD0E1.toInt()) }
                decals += Decal(landPt.x, landPt.y, now(), 4000, cs * 1.1f, 0xFFB3E5FC.toInt())
                rings += Ring(landPt.x, landPt.y, now(), 500, 0xFF81D4FA.toInt(), cs * 1.8f)
                flash(0xFF81D4FA.toInt(), 500, 90)
                rings += Ring(landPt.x, landPt.y, now() + 120, 700, Color.WHITE, cs * 2.6f)
                message(if (res.frozen) "🧊 Frozen for a turn" else "🛡️ Shield blocked the ice", 0xFF81D4FA.toInt())
                emote(p, if (res.frozen) "🥶" else pick("😌", "😎"))
                wait = max(wait, 1000)
            }
        }

        if (res.burned) {   // stepped onto a burning square
            sound.play("fire"); sound.play("boom", 1.3f, 0.5f)
            flames(landPt, 50); explosion(landPt, 0.7f); shake(cs * 0.2f); flash(0xFFFF5722.toInt(), 300, 90)
            flyHome(p, t, landPt, 250)
            message("🔥 ${PNAMES[p]} walked into the fire!", 0xFFFF7043.toInt())
            emote(p, pick("🥵", "😱", "😭"))
            if (res.burnOwner >= 0) emote(res.burnOwner, pick("😈", "🔥", "😎"), 300)
            wait = max(wait, 1200)
        }
        conclude(p, t, res, acc, wait)
    }

    /** Everything after a move's own effects: home, finishing, knock-outs, game over, bonus roll, next turn. */
    private fun conclude(p: Int, t: Int, res: MoveResult, acc: Acc, waitIn: Long) {
        var wait = waitIn
        acc.hit = acc.hit || res.captured.isNotEmpty() || res.blasted.isNotEmpty() || res.bonus
        acc.home = acc.home || res.reachedHome
        if (res.reachedHome) {
            sound.play("home")
            val fp = finishSpot(p)
            burst(fp, PCOLORS[p], 34); rings += Ring(fp.x, fp.y, now(), 700, PCOLORS[p], cs * 2.5f)
            sunRays(fp, PCOLORS[p], 900, cs * 3f)
            if (!res.playerFinished) emote(p, pick("🥳", "🙌", "😁"))
            wait = max(wait, 500)
        }
        if (res.playerFinished) {
            message("${PNAMES[p]} finished ${ordinal(game.ranking.size)}!", PCOLORS[p])
            sound.play("win"); confetti(); fireworks(if (lowFx) 3 else 6); wait = 1500
            icons += IconFly("", boardCenter(), PointF(bx + bs / 2, by + bs / 2 - cs * 1.6f), now(), 1500, true, Art.TROPHY); flash(PCOLORS[p], 500, 90)
            icons += IconFly("", boardCenter(), boardCenter(), now(), 1300, true, Art.CONFETTI)
            icons += IconFly("", boardCenter(), PointF(bx + bs / 2, by + bs / 2 - cs * 1.2f), now() + 250, 1600, true, Art.FIREWORKS)
            if (game.ranking.size == 1) icons += IconFly("", boardCenter(), PointF(bx + bs / 2, by + bs / 2 - cs * 2.6f), now() + 500, 1500, true, Art.CROWN)
            emote(p, pick("🏆", "🥳", "👑")); emoteOthers(p) { pick("👏", "😮", "😤", "🙌") }
        }
        if (game.mode == Mode.DEATH) for (v in res.captured + res.blasted) if (game.done(v[0])) {
            message("☠️ ${PNAMES[v[0]]} is out!", PCOLORS[v[0]]); emote(v[0], "💀", 400); sound.play("out"); wait = max(wait, 1300)
        }
        val rem = game.remaining()
        if (game.isOver()) {
            game.finalizeRanking()
            game.over = true
            phase = Phase.OVER
            host.onSave(null)
            if (!res.playerFinished) { sound.play("win"); confetti() }
            fireworks(if (lowFx) 3 else 7)
            for (r in rem) emote(r, pick("😢", "😭", "🫠"), 500)
            after(2200) { host.onGameOver(game) }
            invalidate()
            return
        }
        val extra = !res.playerFinished && (game.dice == 6 || acc.hit || acc.home)
        if (extra && game.dice != 6 && !acc.hit && acc.home) popups += Popup(finishSpot(p).x, finishSpot(p).y - cs, now(), "+1 roll", Color.WHITE)
        phase = Phase.BUSY
        after(wait) { endTurn(extra) }
        invalidate()
    }

    private fun endTurn(extraIn: Boolean) {
        if (timeUp && !game.over) { finishByTime(); return }
        var want = extraIn
        if (!want && !game.over && game.bonusNext[game.current] > 0 && !game.done(game.current)) {   // a bonus roll earned off-turn
            game.bonusNext[game.current]--; want = true
            message("🎁 ${PNAMES[game.current]} uses a bonus roll", PCOLORS[game.current])
        }
        val extra = want && !game.done(game.current)
        if (!extra) {
            val prev = game.current
            game.sixRun = 0; game.nextPlayer()
            if (game.current != prev) {
                projs += Proj(boxCenter(prev), boxCenter(game.current), now(), 320, PCOLORS[game.current], false)
                sound.play("whoosh", 1.5f, 0.25f)
            }
            startTurn(true)
        } else {
            if (game.dice != 6) game.sixRun = 0
            startTurn(false)
        }
    }

    // ---------- magic dice picker ----------
    private fun openPicker() {
        if (!game.powerMode || phase != Phase.ROLL || !isHumanTurn() || game.magic[game.current] <= 0) return
        picking = true; pickSel = 5; sound.play("power", 1.2f, 0.6f); invalidate()
    }

    private fun choosePick(face: Int) {
        if (!picking) return
        picking = false
        game.magic[game.current]--
        message("🎲 Magic Dice → $face", PCOLORS[game.current])
        roll(face)
    }

    // ---------- effects ----------
    private fun flash(color: Int, dur: Long, a: Int) { flashes += Flash(color, now(), dur, if (lowFx) a / 2 else a) }
    private fun sunRays(at: PointF, color: Int, dur: Long, radius: Float) { rays += Rays(at.x, at.y, color, now(), dur, radius) }
    private fun iconPop(icon: String, at: PointF) { icons += IconFly(icon, at, PointF(at.x, at.y - cs * 1.6f), now(), 900, true) }
    private fun iconFly(icon: String, from: PointF, to: PointF, delay: Long) { icons += IconFly(icon, from, to, now() + delay, 700, false) }

    private fun snow(at: PointF, n: Int) {
        repeat(fx(n)) {
            val life = 1.2f + vis.nextFloat() * 0.8f
            parts += Particle(at.x + (vis.nextFloat() - 0.5f) * cs * 5f, at.y - cs * (1f + vis.nextFloat() * 3f), (vis.nextFloat() - 0.5f) * cs,
                cs * (0.8f + vis.nextFloat()), Color.WHITE, 0f, 0f, life, life, cs * (0.06f + vis.nextFloat() * 0.07f), PK.SMOKE)
        }
    }

    private fun drawFx(c: Canvas, n: Long) {
        // explosions: white-hot core, rolling fire lobes that cool from yellow to red, then dark smoke
        blasts.removeAll { n > it.start + 750 }
        for (bl in blasts) {
            val t = (n - bl.start) / 750f
            if (t < 0f) continue
            val e = 1f - (1f - t) * (1f - t) * (1f - t)
            val base = cs * bl.power
            val kind = if (t < 0.3f) 0 else if (t < 0.6f) 1 else 2
            for (i in 0 until 7) {
                val ang = i * 0.898 + bl.x
                val dist = base * 1.15f * e * (0.45f + 0.55f * ((i * 37) % 10) / 10f)
                val rr = base * (0.75f + 0.35f * ((i * 53) % 10) / 10f) * (0.45f + 0.75f * e)
                val lx = bl.x + (cos(ang) * dist).toFloat(); val ly = bl.y + (sin(ang) * dist * 0.8f).toFloat() - base * 0.5f * e
                if (t > 0.45f) spr(c, Art.fxSprite(5), lx, ly - base * 0.3f * (t - 0.45f), rr * 1.1f, (200 * (1f - t)).toInt(), false)
                spr(c, Art.fxSprite(kind), lx, ly, rr, (255 * (1f - t) * (1f - t)).toInt(), true)
            }
            Art.explosionArt()?.let { ex ->   // the painted fireball swells and fades with the blast
                val rr = base * (0.9f + 1.5f * e); val cy0 = bl.y - base * 0.3f * e
                tmpR.set(bl.x - rr, cy0 - rr, bl.x + rr, cy0 + rr)
                sprPaint.alpha = (255 * (1f - t) * (1f - t * 0.3f)).toInt().coerceIn(0, 255)
                c.drawBitmap(ex, null, tmpR, sprPaint)
                sprPaint.alpha = 255
            }
            if (t < 0.4f) spr(c, Art.fxSprite(0), bl.x, bl.y, base * 3.2f * (0.3f + t / 0.4f), (255 * (1f - t / 0.4f)).toInt(), true)
        }
        // lightning bolts: a jagged streak from the sky that re-forks a few times, with a bright strike point
        bolts.removeAll { n > it.start + 450 }
        for (bo in bolts) {
            val el = n - bo.start
            if (el < 0) continue
            val f = el / 450f
            val boltArt = Art.piece(Art.P_BOLT)
            if (boltArt != null) {   // a storm cloud above the victim, the bolt from it, and a burst where it lands
                val hgt = max(cs * 2.5f, min(cs * 4.4f, bo.y - cs * 0.8f))
                val top = bo.y - hgt
                if ((el / 45) % 3 != 2L) {
                    pieceR.set(bo.x - 0.35f * hgt, top, bo.x + 0.65f * hgt, bo.y + hgt * 0.02f)
                    tintPaint.colorFilter = null; tintPaint.alpha = (255 * (1f - f * f)).toInt().coerceIn(0, 255)
                    c.drawBitmap(boltArt, null, pieceR, tintPaint)
                }
                piece(c, Art.P_CLOUD, bo.x + 0.29f * hgt, top, cs * 1.5f, 0, 0f, (255 * min(1f, el / 80f) * min(1f, (450 - el) / 150f)).toInt())
                piece(c, Art.P_ZAP, bo.x, bo.y, cs * (0.8f + f * 0.9f), 0, 0f, (255 * (1f - f)).toInt())
                spr(c, Art.fxSprite(0), bo.x, bo.y, cs * 2.4f * (1f - f * 0.5f), (255 * (1f - f)).toInt(), true)
                continue
            }
            if ((el / 45) % 3 == 2L) continue   // flicker
            val jr = java.util.Random(bo.start + el / 90)
            val y0 = by - cs
            fxPath.reset(); fxPath.moveTo(bo.x + (jr.nextFloat() - 0.5f) * cs * 3f, y0)
            val segs = 9
            for (i in 1..segs) {
                val jx = if (i == segs) 0f else (jr.nextFloat() - 0.5f) * cs * 1.8f
                fxPath.lineTo(bo.x + jx, y0 + (bo.y - y0) * i / segs)
            }
            stroke.color = withAlpha(0xFFFFF59D.toInt(), (230 * (1f - f)).toInt()); stroke.strokeWidth = cs * 0.34f
            c.drawPath(fxPath, stroke)
            stroke.color = withAlpha(Color.WHITE, (255 * (1f - f * 0.5f)).toInt()); stroke.strokeWidth = cs * 0.12f
            c.drawPath(fxPath, stroke)
            spr(c, Art.fxSprite(0), bo.x, bo.y, cs * 2.4f * (1f - f * 0.5f), (255 * (1f - f)).toInt(), true)
        }
        // tornado: a wobbling funnel that travels along the squares it sweeps, throwing up dust
        twisters.removeAll { n > it.start + it.dur }
        for (tw in twisters) {
            val f = ((n - tw.start).toFloat() / tw.dur).coerceIn(0f, 1f)
            val pos = f * (tw.pts.size - 1)
            val i0 = min(pos.toInt(), tw.pts.size - 2); val fr = pos - i0
            val x = tw.pts[i0].x + (tw.pts[i0 + 1].x - tw.pts[i0].x) * fr
            val y = tw.pts[i0].y + (tw.pts[i0 + 1].y - tw.pts[i0].y) * fr
            fill.shader = null
            fill.color = 0x44000000; c.drawOval(x - cs * 0.6f, y + cs * 0.1f, x + cs * 0.6f, y + cs * 0.4f, fill)
            // the tornado artwork, swaying and squashing as it spins
            val ts = cs * 2.3f
            val sway = sin(n / 90.0).toFloat()
            c.save()
            c.rotate(sway * 9f, x, y + cs * 0.3f)
            c.scale(1f + 0.12f * sin(n / 55.0).toFloat(), 1f, x, y)
            tmpR.set(x - ts / 2, y + cs * 0.35f - ts, x + ts / 2, y + cs * 0.35f)
            c.drawBitmap(Art.powerSprite(Pw.TORNADO, ts.toInt()), null, tmpR, bmpPaint)
            c.restore()
            parts += Particle(x + (vis.nextFloat() - 0.5f) * cs, y + cs * 0.2f, (vis.nextFloat() - 0.5f) * cs * 6f, -cs * (1f + vis.nextFloat() * 4f),
                if (vis.nextBoolean()) 0xFF8D6E63.toInt() else 0xFFCFD8DC.toInt(), vis.nextFloat() * 360f, 600f, 0.6f, 0.6f, cs * 0.08f, PK.SHARD)
            if (!lowFx) parts += Particle(x, y + cs * 0.2f, (vis.nextFloat() - 0.5f) * cs * 2f, -cs * 0.4f, 0xFFEEEEEE.toInt(), 0f, 0f, 0.7f, 0.7f, cs * 0.14f, PK.SMOKE)
        }
        // launcher missiles
        missiles.removeAll { n > it.start + it.dur }
        for (ms in missiles) {
            val f = ((n - ms.start).toFloat() / ms.dur).coerceIn(0f, 1f)
            val e = f * f
            val u = 1f - e
            val kx = (ms.from.x + ms.to.x) / 2; val ky = min(ms.from.y, ms.to.y) - cs * 3.5f
            val x = u * u * ms.from.x + 2 * u * e * kx + e * e * ms.to.x
            val y = u * u * ms.from.y + 2 * u * e * ky + e * e * ms.to.y
            val dx = 2 * u * (kx - ms.from.x) + 2 * e * (ms.to.x - kx)
            val dy = 2 * u * (ky - ms.from.y) + 2 * e * (ms.to.y - ky)
            val ang = Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat() + 55f
            parts += Particle(x, y, (vis.nextFloat() - 0.5f) * cs, (vis.nextFloat() - 0.5f) * cs, 0xFFFFC107.toInt(), 0f, 0f, 0.45f, 0.45f, cs * 0.24f, PK.FLAME)
            parts += Particle(x, y, (vis.nextFloat() - 0.5f) * cs * 0.5f, -cs * 0.3f, 0xFFEEEEEE.toInt(), 0f, 0f, 0.9f, 0.9f, cs * 0.14f, PK.SMOKE)
            val rs = cs * 1.5f
            c.save(); c.rotate(ang, x, y)
            tmpR.set(x - rs / 2, y - rs / 2, x + rs / 2, y + rs / 2)
            c.drawBitmap(Art.powerSprite(Pw.ROCKET, rs.toInt()), null, tmpR, bmpPaint)
            c.restore()
        }
        lineBursts.removeAll { n > it.start + 450 }
        for (bu in lineBursts) {
            if (n < bu.start) continue
            val f = (n - bu.start) / 450f
            stroke.color = withAlpha(bu.color, (255 * (1f - f)).toInt()); stroke.strokeWidth = cs * 0.1f * (1f - f) + 1f
            val r0 = bu.radius * (0.25f + 0.75f * f); val r1 = r0 + bu.radius * 0.4f * (1f - f)
            for (i in 0 until 14) {
                val a = i * 0.4488 + bu.x
                val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
                c.drawLine(bu.x + ca * r0, bu.y + sa * r0, bu.x + ca * r1, bu.y + sa * r1, stroke)
            }
        }
        rays.removeAll { n > it.start + it.dur }
        for (r in rays) {
            val f = (n - r.start).toFloat() / r.dur
            val a = (if (f < 0.2f) f / 0.2f else 1f - (f - 0.2f) / 0.8f).coerceIn(0f, 1f)
            fill.color = withAlpha(r.color, (110 * a).toInt())
            c.save(); c.rotate(f * 90f, r.x, r.y)
            val rr = r.radius * (0.6f + 0.4f * f)
            for (i in 0 until 12) {
                c.rotate(30f, r.x, r.y)
                val path = Path().apply { moveTo(r.x, r.y); lineTo(r.x - rr * 0.12f, r.y - rr); lineTo(r.x + rr * 0.12f, r.y - rr); close() }
                c.drawPath(path, fill)
            }
            c.restore()
            fill.color = Color.WHITE
            fill.shader = RadialGradient(r.x, r.y, rr * 0.5f, withAlpha(Color.WHITE, (200 * a).toInt()), withAlpha(r.color, 0), Shader.TileMode.CLAMP)
            c.drawCircle(r.x, r.y, rr * 0.5f, fill); fill.shader = null
        }
        projs.removeAll { n > it.start + it.dur }
        for (pj in projs) {
            if (n < pj.start) continue
            val f = (n - pj.start).toFloat() / pj.dur
            val x = pj.from.x + (pj.to.x - pj.from.x) * f
            val y = pj.from.y + (pj.to.y - pj.from.y) * f - sin(f * PI).toFloat() * cs * 1.5f
            parts += Particle(x, y, (vis.nextFloat() - 0.5f) * cs, (vis.nextFloat() - 0.5f) * cs, pj.color, 0f, 0f, 0.4f, 0.4f,
                cs * (if (pj.fire) 0.3f else 0.12f), if (pj.fire) PK.FLAME else PK.SPARK)
            fill.color = Color.WHITE
            fill.shader = RadialGradient(x, y, cs * 0.55f, intArrayOf(Color.WHITE, 0xFFFFEB3B.toInt(), withAlpha(pj.color, 0)), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, cs * 0.55f, fill); fill.shader = null
        }
        icons.removeAll { n > it.start + it.dur }
        for (ic in icons) {
            if (n < ic.start) continue
            val f = (n - ic.start).toFloat() / ic.dur
            val e = 1 - (1 - f) * (1 - f)
            val x = ic.from.x + (ic.to.x - ic.from.x) * e
            val y = ic.from.y + (ic.to.y - ic.from.y) * e - (if (ic.grow) 0f else sin(f * PI).toFloat() * cs * 2f)
            val sc = if (ic.grow) 1f + 1.4f * e else 1.6f - 0.6f * f
            val a = if (ic.grow) (1f - f) else 1f
            if (ic.pw >= 0) { if (a > 0.12f) drawPowerObj(c, ic.pw, x, y + cs * 0.35f * sc, cs * 0.9f * sc, n, 0); continue }
            emoji.textSize = cs * 0.7f * sc
            emoji.alpha = (255 * a).toInt()
            c.drawText(ic.icon, x, y + emoji.textSize * 0.35f, emoji)
            emoji.alpha = 255
        }
    }

    private fun drawFlashes(c: Canvas, n: Long) {
        flashes.removeAll { n > it.start + it.dur }
        for (fl in flashes) {
            val f = (n - fl.start).toFloat() / fl.dur
            fill.color = withAlpha(fl.color, (fl.maxA * (1 - f)).toInt())
            c.drawRect(0f, 0f, vw, vh, fill)
        }
    }

    private fun message(s: String, color: Int) { msg = s; msgColor = color; msgStart = now() }
    private fun shake(a: Float) { shakeStart = now(); shakeAmp = max(shakeAmp, a) }

    private fun burst(at: PointF, color: Int, n: Int) {
        repeat(fx(n)) {
            val a = vis.nextFloat() * 2 * PI.toFloat()
            val v = cs * (3f + vis.nextFloat() * 7f)
            val life = 0.7f + vis.nextFloat() * 0.5f
            parts += Particle(at.x, at.y, cos(a) * v, sin(a) * v - cs * 3f, if (vis.nextInt(3) == 0) Color.WHITE else color,
                0f, 0f, life, life, cs * (0.1f + vis.nextFloat() * 0.12f), PK.SPARK)
        }
    }

    private fun sparkle(at: PointF, color: Int, n: Int) {
        repeat(fx(n)) {
            val a = vis.nextFloat() * 2 * PI.toFloat()
            val v = cs * (1.5f + vis.nextFloat() * 3f)
            val life = 0.5f + vis.nextFloat() * 0.4f
            parts += Particle(at.x, at.y, cos(a) * v, sin(a) * v, color, vis.nextFloat() * 90f, 200f, life, life, cs * (0.12f + vis.nextFloat() * 0.1f), PK.SHARD)
        }
    }

    private fun puff(at: PointF, n: Int) {
        repeat(fx(n)) {
            val life = 0.4f + vis.nextFloat() * 0.3f
            parts += Particle(at.x + (vis.nextFloat() - 0.5f) * cs * 0.6f, at.y + cs * 0.25f, (vis.nextFloat() - 0.5f) * cs * 2f, -cs * 0.6f,
                0xFFFFFFFF.toInt(), 0f, 0f, life, life, cs * 0.12f, PK.SMOKE)
        }
    }

    private fun flames(at: PointF, n: Int) {
        repeat(fx(n)) {
            val life = 0.5f + vis.nextFloat() * 0.6f
            parts += Particle(at.x + (vis.nextFloat() - 0.5f) * cs * 0.9f, at.y + cs * 0.2f, (vis.nextFloat() - 0.5f) * cs * 1.5f,
                -cs * (2f + vis.nextFloat() * 3f), 0xFFFFC107.toInt(), 0f, 0f, life, life, cs * (0.18f + vis.nextFloat() * 0.18f), PK.FLAME)
        }
    }

    private fun explosion(at: PointF, power: Float) {
        punch(at, 0.045f * power)
        blasts += Blast(at.x, at.y, now(), power)
        rings += Ring(at.x, at.y, now(), 450, 0xFFFFE082.toInt(), cs * 3f * power)
        rings += Ring(at.x, at.y, now() + 80, 600, 0xFFFF7043.toInt(), cs * 4f * power)
        flames(at, (30 * power).toInt())
        repeat(fx((14 * power).toInt())) {
            val life = 0.8f + vis.nextFloat() * 0.7f
            parts += Particle(at.x + (vis.nextFloat() - 0.5f) * cs, at.y, (vis.nextFloat() - 0.5f) * cs * 3f, -cs * (0.5f + vis.nextFloat() * 1.5f),
                0xFF555555.toInt(), 0f, 0f, life, life, cs * (0.2f + vis.nextFloat() * 0.2f), PK.SMOKE)
        }
        burst(at, 0xFFFF9800.toInt(), (24 * power).toInt())
    }

    private fun shards(at: PointF, n: Int) {
        repeat(fx(n)) {
            val a = vis.nextFloat() * 2 * PI.toFloat()
            val v = cs * (2f + vis.nextFloat() * 5f)
            val life = 0.6f + vis.nextFloat() * 0.5f
            parts += Particle(at.x, at.y, cos(a) * v, sin(a) * v - cs * 2f, if (vis.nextBoolean()) 0xFFB3E5FC.toInt() else Color.WHITE,
                vis.nextFloat() * 360f, (vis.nextFloat() - 0.5f) * 800f, life, life, cs * (0.1f + vis.nextFloat() * 0.12f), PK.SHARD)
        }
        rings += Ring(at.x, at.y, now(), 500, 0xFFB3E5FC.toInt(), cs * 2f)
    }

    private fun confetti() {
        repeat(fx(160)) {
            val c = PCOLORS[vis.nextInt(np)]
            val life = 2.6f + vis.nextFloat() * 1.2f
            parts += Particle(bx + vis.nextFloat() * bs, by - cs * (1f + vis.nextFloat() * 4f), (vis.nextFloat() - 0.5f) * cs * 4f,
                cs * (2f + vis.nextFloat() * 5f), if (vis.nextInt(5) == 0) Color.WHITE else c, vis.nextFloat() * 360f,
                (vis.nextFloat() - 0.5f) * 900f, life, life, cs * (0.18f + vis.nextFloat() * 0.15f), PK.CONF)
        }
    }

    // ---------- input ----------
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_UP) return true
        usingKeys = false
        val x = e.x; val y = e.y
        if (abs(x - pauseR.centerX()) < pauseR.width() && abs(y - pauseR.centerY()) < pauseR.height()) { sound.play("click"); host.onPauseRequested(); return true }
        if (paused || !isHumanTurn()) return true
        val p = game.current
        if (picking) {
            for (i in 0..5) if (pickR[i].contains(x, y)) { choosePick(i + 1); return true }
            picking = false; invalidate(); return true
        }
        if (phase == Phase.ROLL) {
            val mr = RectF(magicR[p]); mr.inset(-B * 0.1f, -B * 0.1f)
            if (game.powerMode && game.magic[p] > 0 && mr.contains(x, y)) { openPicker(); return true }
            val br = RectF(boxR[p]); br.inset(-B * 0.3f, -B * 0.3f)
            if (br.contains(x, y) || yardRect(p).contains(x, y)) roll(null)
        } else if (phase == Phase.CHOOSE) {
            var best = -1
            var bd = Float.MAX_VALUE
            for (t in game.legalMoves(p, game.dice)) {
                val pt = drawn[p * 4 + t] ?: continue
                val dd = hypot(pt.x - x, pt.y - y)
                if (dd < bd) { bd = dd; best = t }
            }
            if (best >= 0 && bd < cs * 1.3f) move(best)
        } else if (phase == Phase.FLOOD) {
            for (i in 0..1) if (floodR[i].contains(x, y)) { doFlood(if (i == 0) -1 else 1); return true }
        } else if (phase == Phase.TARGET) {
            var hit: IntArray? = null
            var bd = Float.MAX_VALUE
            for (v in launchTargets) {
                val pt = drawn[v[0] * 4 + v[1]] ?: continue
                val dd = hypot(pt.x - x, pt.y - y)
                if (dd < bd) { bd = dd; hit = v }
            }
            val chosen = hit
            if (chosen != null && bd < cs * 1.6f) fireLauncher(chosen)
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val ok = keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER ||
            keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || keyCode == KeyEvent.KEYCODE_BUTTON_A || keyCode == KeyEvent.KEYCODE_SPACE
        if (ok) {
            usingKeys = true
            if (!paused && isHumanTurn()) {
                when {
                    picking -> choosePick(pickSel + 1)
                    phase == Phase.ROLL -> roll(null)
                    phase == Phase.CHOOSE && moves.isNotEmpty() -> move(moves[sel.coerceIn(0, moves.size - 1)])
                    phase == Phase.TARGET && launchTargets.isNotEmpty() -> fireLauncher(launchTargets[tsel.coerceIn(0, launchTargets.size - 1)])
                    phase == Phase.FLOOD -> doFlood(if (fsel == 0) -1 else 1)
                }
            }
            return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                usingKeys = true
                val dir = if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                if (picking) { pickSel = (pickSel + dir + 6) % 6; sound.play("click"); invalidate() }
                else if (phase == Phase.CHOOSE && moves.isNotEmpty()) { sel = (sel + dir + moves.size) % moves.size; sound.play("click"); invalidate() }
                else if (phase == Phase.FLOOD) { fsel = if (dir < 0) 0 else 1; sound.play("click"); invalidate() }
                else if (phase == Phase.TARGET && launchTargets.isNotEmpty()) { tsel = (tsel + dir + launchTargets.size) % launchTargets.size; sound.play("click"); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                usingKeys = true
                if (phase == Phase.ROLL && !picking) openPicker()
                else if (phase == Phase.CHOOSE && moves.isNotEmpty()) { sel = (sel - 1 + moves.size) % moves.size; sound.play("click"); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                usingKeys = true
                if (picking) { picking = false; invalidate() }
                else if (phase == Phase.CHOOSE && moves.isNotEmpty()) { sel = (sel + 1) % moves.size; sound.play("click"); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_BUTTON_START -> { host.onPauseRequested(); return true }
            KeyEvent.KEYCODE_BACK -> if (picking) { picking = false; invalidate(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---------- static board ----------
    /** Static artwork for the 5–10 seat star board. */
    private fun buildCachePolar() {
        val pad = (cs * 0.5f).toInt()
        val size = bs.toInt() + pad * 2
        cache?.recycle()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.translate(pad - bx, pad - by)
        val rout = bs / 2f
        val sweep = 360f / np
        fill.shader = null
        // coloured rim: one wedge per player, then the playing surface
        val oval = RectF(pcx - rout, pcy - rout, pcx + rout, pcy + rout)
        for (q in 0 until np) { fill.color = PCOLORS[q]; c.drawArc(oval, 180f + sweep * q, sweep + 0.5f, true, fill) }
        fill.color = Color.WHITE; c.drawCircle(pcx, pcy, rout - cs * 0.2f, fill)
        fill.color = 0xFFF3F0FF.toInt(); c.drawCircle(pcx, pcy, rout - cs * 0.3f, fill)
        // yards
        for (q in 0 until np) {
            val x = yx[q]; val y = yy[q]
            fill.color = darken(PCOLORS[q], 0.25f); c.drawCircle(x, y + cs * 0.1f, yardRad, fill)
            fill.color = PCOLORS[q]; c.drawCircle(x, y, yardRad, fill)
            fill.color = darken(PCOLORS[q], 0.12f); c.drawCircle(x, y, yardRad * 0.84f, fill)
            fill.color = Color.WHITE; c.drawCircle(x, y + cs * 0.04f, yardRad * 0.8f, fill)
            for (t in 0..3) {
                val sp = yardSlot(q, t)
                if (piece(c, Art.P_SOCKET, sp.x, sp.y, cs * 0.5f, PCOLORS[q])) continue
                fill.color = darken(PCOLORS[q], 0.1f); c.drawCircle(sp.x, sp.y + cs * 0.04f, cs * 0.44f, fill)
                fill.color = lighten(PCOLORS[q], 0.35f); c.drawCircle(sp.x, sp.y, cs * 0.4f, fill)
            }
        }
        // arms: 3 lanes x 6 squares each, rotated to the arm's direction
        for (q in 0 until np) {
            val deg = 180f + sweep * q
            for (i in 0..5) for (j in -1..1) {
                val pt = armPt(q, i, j)
                val own = (j == 0 && i >= 1) || (j == 1 && i == 1)
                val col = if (own) PCOLORS[q] else lighten(PCOLORS[q], 0.7f)
                val h = cs * 0.47f
                c.save(); c.rotate(deg, pt.x, pt.y)
                fill.color = darken(col, 0.2f); c.drawRoundRect(pt.x - h, pt.y - h, pt.x + h, pt.y + h, cs * 0.12f, cs * 0.12f, fill)
                fill.color = col; c.drawRoundRect(pt.x - h * 0.9f, pt.y - h * 0.9f, pt.x + h * 0.9f, pt.y + h * 0.9f, cs * 0.1f, cs * 0.1f, fill)
                c.restore()
            }
            // arrow on the entry square, pointing into the home column
            val e = armPt(q, 0, 0)
            if (piece(c, Art.P_ARROW, e.x, e.y, cs * 0.36f, PCOLORS[q], deg + 180f)) continue
            c.save(); c.rotate(deg, e.x, e.y)
            val arrow = Path().apply { moveTo(e.x - cs * 0.3f, e.y); lineTo(e.x + cs * 0.16f, e.y - cs * 0.26f); lineTo(e.x + cs * 0.16f, e.y + cs * 0.26f); close() }
            fill.color = PCOLORS[q]; c.drawPath(arrow, fill)
            c.restore()
        }
        if (game.safeStars) for (q in 0 until np) {
            val sp = armPt(q, 1, 1)
            if (!piece(c, Art.P_STAR, sp.x, sp.y, cs * 0.36f)) drawStar(c, sp.x, sp.y, cs * 0.3f, Color.WHITE, darken(PCOLORS[q], 0.2f))
            val st = trackPt(13 * q + 8)
            val oc = PCOLORS[(q + 1) % np]
            if (!piece(c, Art.P_STAR, st.x, st.y, cs * 0.36f, oc)) drawStar(c, st.x, st.y, cs * 0.3f, oc, darken(oc, 0.3f))
        }
        // centre polygon: one triangle per player
        for (q in 0 until np) {
            val ex = pcx + ux[q] * R0; val ey = pcy + uy[q] * R0
            val wx = -uy[q] * cs * 1.5f; val wy = ux[q] * cs * 1.5f
            val tri = Path().apply { moveTo(pcx, pcy); lineTo(ex + wx, ey + wy); lineTo(ex - wx, ey - wy); close() }
            fill.color = lighten(PCOLORS[q], 0.12f); c.drawPath(tri, fill)
            stroke.color = 0x99FFFFFF.toInt(); stroke.strokeWidth = cs * 0.05f; c.drawPath(tri, stroke)
        }
        piece(c, Art.P_MEDAL, pcx, pcy, cs * 0.75f, 0xFFFFD54F.toInt())
        cache = bmp
    }

    private fun buildCache() {
        if (bs <= 0f) return
        if (polar) { buildCachePolar(); return }
        val pad = (cs * 0.5f).toInt()
        val size = bs.toInt() + pad * 2
        cache?.recycle()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.translate(pad.toFloat(), pad.toFloat())
        val s = bs / 15f
        fun rc(c0: Float, r0: Float, c1: Float, r1: Float) = RectF(c0 * s, r0 * s, c1 * s, r1 * s)

        // frame
        fill.color = Color.WHITE
        val wood = Art.piece(Art.P_WOOD)
        if (wood != null) {   // a polished wooden rim
            fill.shader = android.graphics.BitmapShader(wood, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply {
                setLocalMatrix(android.graphics.Matrix().apply { setScale(s * 5f / wood.width, s * 5f / wood.height) })
            }
            c.drawRoundRect(rc(-0.42f, -0.42f, 15.42f, 15.42f), s * 0.7f, s * 0.7f, fill)
            fill.shader = null
            fill.color = 0x40000000; c.drawRoundRect(rc(-0.16f, -0.16f, 15.16f, 15.16f), s * 0.5f, s * 0.5f, fill)
        } else {
            fill.shader = android.graphics.SweepGradient(7.5f * s, 7.5f * s,
                intArrayOf(PCOLORS[1], PCOLORS[2], PCOLORS[3], PCOLORS[0], PCOLORS[1]), floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f))
            c.drawRoundRect(rc(-0.24f, -0.24f, 15.24f, 15.24f), s * 0.6f, s * 0.6f, fill)
            fill.shader = null
        }
        fill.color = Color.WHITE
        c.drawRoundRect(rc(-0.1f, -0.1f, 15.1f, 15.1f), s * 0.45f, s * 0.45f, fill)
        fill.color = 0xFFF3F0FF.toInt()
        c.drawRoundRect(rc(0f, 0f, 15f, 15f), s * 0.35f, s * 0.35f, fill)

        // track cells (3D tiles)
        fun tile(cx: Int, cy: Int, color: Int) {
            val r = rc(cx + 0.04f, cy + 0.04f, cx + 0.96f, cy + 0.96f)
            fill.color = darken(color, 0.12f)
            c.drawRoundRect(r.left, r.top + s * 0.06f, r.right, r.bottom + s * 0.02f, s * 0.12f, s * 0.12f, fill)
            fill.color = Color.WHITE
            fill.shader = LinearGradient(0f, r.top, 0f, r.bottom, lighten(color, 0.25f), color, Shader.TileMode.CLAMP)
            c.drawRoundRect(r.left, r.top, r.right, r.bottom - s * 0.05f, s * 0.12f, s * 0.12f, fill)
            fill.shader = null
        }
        for (i in 0..51) {
            val cc = Board.TRACK[i]
            val arm = when {
                cc[1] in 6..8 && cc[0] < 6 -> 0
                cc[0] in 6..8 && cc[1] < 6 -> 1
                cc[1] in 6..8 && cc[0] > 8 -> 2
                else -> 3
            }
            tile(cc[0], cc[1], lighten(PCOLORS[arm], 0.7f))
        }
        for (pl in 0..3) {
            for (k in 1..5) { val cc = Board.homeCell(pl, k); tile(cc[0], cc[1], PCOLORS[pl]) }
            val sc = Board.TRACK[Board.START[pl]]; tile(sc[0], sc[1], PCOLORS[pl])
        }

        // yards
        for (pl in 0..3) {
            val o = YARD[pl]
            val R = rc(o[0] + 0.05f, o[1] + 0.05f, o[0] + 5.95f, o[1] + 5.95f)
            fill.color = darken(PCOLORS[pl], 0.2f)
            c.drawRoundRect(R.left, R.top + s * 0.12f, R.right, R.bottom + s * 0.06f, s * 0.45f, s * 0.45f, fill)
            fill.color = Color.WHITE
            fill.shader = LinearGradient(R.left, R.top, R.left, R.bottom, lighten(PCOLORS[pl], 0.12f), PCOLORS[pl], Shader.TileMode.CLAMP)
            c.drawRoundRect(R, s * 0.45f, s * 0.45f, fill)
            fill.shader = null
            c.save(); c.clipRect(R)
            val sheen = Path().apply {
                moveTo(R.left + R.width() * 0.55f, R.top); lineTo(R.left + R.width() * 0.8f, R.top)
                lineTo(R.left + R.width() * 0.3f, R.bottom); lineTo(R.left + R.width() * 0.05f, R.bottom); close()
            }
            fill.color = 0x26FFFFFF; c.drawPath(sheen, fill)
            fill.color = 0x14FFFFFF
            for (dy in 0..5) for (dx in 0..5) if ((dx + dy) % 2 == 0) c.drawCircle(R.left + (dx + 0.5f) * s, R.top + (dy + 0.5f) * s, s * 0.12f, fill)
            c.restore()
            val inner = rc(o[0] + 1.2f, o[1] + 1.2f, o[0] + 4.8f, o[1] + 4.8f)
            // classic Ludo yard: a white panel holding four sockets in the player's colour
            fill.color = darken(PCOLORS[pl], 0.3f)
            c.drawRoundRect(inner.left, inner.top + s * 0.08f, inner.right, inner.bottom + s * 0.08f, s * 0.7f, s * 0.7f, fill)
            fill.color = Color.WHITE
            c.drawRoundRect(inner, s * 0.7f, s * 0.7f, fill)
            for (t in 0..3) {
                val x = (o[0] + 2.2f + (t % 2) * 1.6f) * s
                val y = (o[1] + 2.2f + (t / 2) * 1.6f) * s
                if (piece(c, Art.P_SOCKET, x, y, s * 0.56f, PCOLORS[pl])) continue
                fill.color = darken(PCOLORS[pl], 0.1f)
                c.drawCircle(x, y + s * 0.04f, s * 0.5f, fill)
                fill.color = lighten(PCOLORS[pl], 0.3f)
                c.drawCircle(x, y, s * 0.46f, fill)
            }
        }

        if (game.safeStars) {
            for (pl in 0..3) {
                val sc = Board.TRACK[Board.START[pl]]
                if (!piece(c, Art.P_STAR, (sc[0] + 0.5f) * s, (sc[1] + 0.5f) * s, s * 0.36f)) drawStar(c, (sc[0] + 0.5f) * s, (sc[1] + 0.47f) * s, s * 0.3f, Color.WHITE, darken(PCOLORS[pl], 0.2f))
                val st = Board.TRACK[Board.STARS[pl]]
                if (!piece(c, Art.P_STAR, (st[0] + 0.5f) * s, (st[1] + 0.5f) * s, s * 0.36f, PCOLORS[(pl + 1) % 4])) drawStar(c, (st[0] + 0.5f) * s, (st[1] + 0.47f) * s, s * 0.3f, PCOLORS[(pl + 1) % 4], darken(PCOLORS[(pl + 1) % 4], 0.3f))
            }
        }
        for (pl in 0..3) {
            val e = Board.cell(pl, 50)
            val cx = (e[0] + 0.5f) * s; val cy = (e[1] + 0.47f) * s
            val ang = when (pl) { 0 -> 0f; 1 -> 90f; 2 -> 180f; else -> 270f }
            if (piece(c, Art.P_ARROW, cx, cy, s * 0.36f, PCOLORS[pl], if (ang == 0f) 360f else ang)) continue
            c.save(); c.rotate(ang, cx, cy)
            val path = Path().apply { moveTo(cx + s * 0.3f, cy); lineTo(cx - s * 0.16f, cy - s * 0.26f); lineTo(cx - s * 0.16f, cy + s * 0.26f); close() }
            fill.color = PCOLORS[pl]; c.drawPath(path, fill)
            c.restore()
        }
        val C = PointF(7.5f * s, 7.5f * s)
        val tri = arrayOf(floatArrayOf(6f, 6f, 6f, 9f), floatArrayOf(6f, 6f, 9f, 6f), floatArrayOf(9f, 6f, 9f, 9f), floatArrayOf(6f, 9f, 9f, 9f))
        for (pl in 0..3) {
            val q = tri[pl]
            val path = Path().apply { moveTo(q[0] * s, q[1] * s); lineTo(q[2] * s, q[3] * s); lineTo(C.x, C.y); close() }
            fill.color = Color.WHITE
            fill.shader = RadialGradient(C.x, C.y, s * 2.3f, lighten(PCOLORS[pl], 0.35f), PCOLORS[pl], Shader.TileMode.CLAMP)
            c.drawPath(path, fill)
            fill.shader = null
            stroke.color = 0x88FFFFFF.toInt(); stroke.strokeWidth = s * 0.05f
            c.drawPath(path, stroke)
        }
        piece(c, Art.P_MEDAL, C.x, C.y, s * 0.8f, 0xFFFFD54F.toInt())
        cache = bmp
    }

    private fun drawStar(c: Canvas, x: Float, y: Float, r: Float, color: Int, edge: Int) {
        val path = Path()
        for (i in 0 until 10) {
            val rr = if (i % 2 == 0) r else r * 0.45f
            val a = -PI / 2 + i * PI / 5
            val px = x + (cos(a) * rr).toFloat(); val py = y + (sin(a) * rr).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        fill.color = color; c.drawPath(path, fill)
        stroke.color = edge; stroke.strokeWidth = r * 0.12f; c.drawPath(path, stroke)
    }

    // ---------- drawing ----------
    override fun onDraw(c: Canvas) {
        val sc = c.saveCount
        try { drawAll(c) }
        catch (e: Exception) {   // a broken effect must never take the game down: drop the effects and keep drawing
            Crash.save("draw", e)
            c.restoreToCount(sc)
            fill.shader = null; fill.alpha = 255
            flies.clear(); parts.clear(); rings.clear(); popups.clear(); flashes.clear(); rays.clear(); projs.clear(); icons.clear(); slashes.clear()
            auras.clear(); decals.clear(); lineBursts.clear(); twisters.clear(); bolts.clear(); blasts.clear(); missiles.clear(); bridges.clear()
            if (!paused) { if (perf) postInvalidateDelayed(28) else postInvalidateOnAnimation() }
        }
    }

    private fun drawAll(c: Canvas) {
        val n = now()
        val dt = if (lastFrame == 0L) 0f else min(0.05f, (n - lastFrame) / 1000f)
        val realMs = if (lastFrame == 0L) 0L else min(250L, n - lastFrame)
        lastFrame = n
        if (Mode.timed(game.mode) && !paused && phase != Phase.OVER && introStart == 0L && !timeUp) {
            val before = game.timeLeft
            game.timeLeft = max(0L, before - realMs)
            if (game.timeLeft <= 10000L && (before + 999) / 1000 != (game.timeLeft + 999) / 1000) sound.play("tick")
            if (game.timeLeft == 0L) { timeUp = true; if (phase == Phase.ROLL) finishByTime() }
        }
        val pulse = (sin(n / 1000.0 * 2 * PI * 1.1) * 0.5 + 0.5).toFloat()

        // background takes the colour of whoever's turn it is, cross-fading on each change
        if (game.current != bgCur) { bgPrev = bgCur; bgCur = game.current; bgT = n }
        val bf = ((n - bgT) / 450f).coerceIn(0f, 1f)
        fill.color = Color.WHITE
        if (bf < 1f) { fill.shader = bgShaders[bgPrev] ?: bgShader; c.drawRect(0f, 0f, vw, vh, fill) }
        fill.shader = bgShaders[bgCur] ?: bgShader
        fill.alpha = (255 * bf).toInt()
        c.drawRect(0f, 0f, vw, vh, fill)
        fill.alpha = 255
        fill.shader = null
        drawBgDecor(c, n)

        c.save()
        val se = (n - shakeStart) / 1000f
        if (shakeAmp > 0f && se < 0.45f) {
            val a = shakeAmp * (1 - se / 0.45f)
            c.translate((vis.nextFloat() - 0.5f) * 2 * a, (vis.nextFloat() - 0.5f) * 2 * a)
        } else shakeAmp = 0f
        val pe = n - punchStart
        if (punchAmt > 0f && pe < 420) {
            val k = 1f + punchAmt * sin(pe / 420f * PI).toFloat()
            c.scale(k, k, punchX, punchY)
        }

        fill.color = 0x55000000
        if (polar) c.drawCircle(pcx + cs * 0.1f, pcy + cs * 0.4f, bs / 2f, fill)
        else c.drawRoundRect(bx - cs * 0.2f, by + cs * 0.1f, bx + bs + cs * 0.4f, by + bs + cs * 0.75f, cs * 0.8f, cs * 0.8f, fill)
        cache?.let { c.drawBitmap(it, bx - (cs * 0.5f).toInt(), by - (cs * 0.5f).toInt(), bmpPaint) }
        drawShine(c, n)
        drawAmbient(c, n, pulse)

        drawYardOverlays(c, pulse)
        drawAmbient(c, n)
        drawTiles(c, n, pulse)
        drawBridges(c, n)
        drawTokens(c, n, pulse)
        drawParticles(c, dt)
        drawRings(c, n)
        drawFx(c, n)
        drawSlashes(c, n)
        drawPopups(c, n)      // score and status text sits above every effect
        if (instantRoll) drawCenterResult(c, n)
        c.restore()
        drawFlashes(c, n)

        for (p in 0 until np) drawBox(c, p, n, pulse)
        drawFlyingDice(c, n)
        drawPause(c)
        drawTimer(c, n)
        drawEmotes(c, n)      // reaction bubbles above the pause button and clock
        drawTurnToast(c, n)
        drawMessage(c, n)
        if (picking) drawPicker(c, pulse)
        if (phase == Phase.FLOOD) drawFloodPicker(c, pulse)

        if (!paused) { if (perf) postInvalidateDelayed(28) else postInvalidateOnAnimation() }
    }

    /** Vine bridges: a green span that grows from one square to the other, with planks across it. */
    private fun drawBridges(c: Canvas, n: Long) {
        bridges.removeAll { n > it.start + it.dur }
        for (br in bridges) {
            val el = n - br.start
            if (el < 0) continue
            val grow = min(1f, el / 350f)
            val fade = min(1f, (br.dur - el) / 250f).coerceIn(0f, 1f)
            val ex = br.a.x + (br.b.x - br.a.x) * grow; val ey = br.a.y + (br.b.y - br.a.y) * grow
            val span = Art.piece(Art.P_SPAN)
            if (span != null) {   // the bridge artwork, repeated along the span and cut off where the vine has grown to
                val total = hypot(br.b.x - br.a.x, br.b.y - br.a.y)
                val bw = cs * 0.95f; val seg = bw * span.width / span.height
                c.save()
                c.rotate(Math.toDegrees(kotlin.math.atan2((br.b.y - br.a.y).toDouble(), (br.b.x - br.a.x).toDouble())).toFloat(), br.a.x, br.a.y)
                c.clipRect(br.a.x, br.a.y - bw, br.a.x + total * grow, br.a.y + bw)
                tintPaint.colorFilter = null; tintPaint.alpha = (255 * fade).toInt().coerceIn(0, 255)
                var x0 = br.a.x
                while (x0 < br.a.x + total * grow) { pieceR.set(x0, br.a.y - bw / 2, x0 + seg, br.a.y + bw / 2); c.drawBitmap(span, null, pieceR, tintPaint); x0 += seg * 0.94f }
                c.restore()
                continue
            }
            stroke.color = withAlpha(0xFF1B5E20.toInt(), (255 * fade).toInt()); stroke.strokeWidth = cs * 0.62f
            c.drawLine(br.a.x, br.a.y, ex, ey, stroke)
            stroke.color = withAlpha(0xFF7CB342.toInt(), (255 * fade).toInt()); stroke.strokeWidth = cs * 0.46f
            c.drawLine(br.a.x, br.a.y, ex, ey, stroke)
            val len = hypot(br.b.x - br.a.x, br.b.y - br.a.y)
            if (len < 1f) continue
            val ux = (br.b.x - br.a.x) / len; val uy = (br.b.y - br.a.y) / len
            stroke.color = withAlpha(0xFF33691E.toInt(), (220 * fade).toInt()); stroke.strokeWidth = cs * 0.07f
            var d = cs * 0.4f
            while (d < len * grow) {   // planks
                val px = br.a.x + ux * d; val py = br.a.y + uy * d
                c.drawLine(px - uy * cs * 0.2f, py + ux * cs * 0.2f, px + uy * cs * 0.2f, py - ux * cs * 0.2f, stroke)
                d += cs * 0.45f
            }
        }
    }

    private fun drawBgDecor(c: Canvas, n: Long) {
        if (lowFx) return
        // slow rotating light rays behind the board
        val rp = raysPath ?: Path().also { pth ->
            val rr = hypot(vw, vh)
            for (i in 0 until 10) {
                val a0 = i * 36.0 * PI / 180.0; val a1 = a0 + 13.0 * PI / 180.0
                pth.moveTo(0f, 0f)
                pth.lineTo((cos(a0) * rr).toFloat(), (sin(a0) * rr).toFloat())
                pth.lineTo((cos(a1) * rr).toFloat(), (sin(a1) * rr).toFloat())
                pth.close()
            }
            raysPath = pth
        }
        c.save()
        c.translate(bx + bs / 2, by + bs / 2)
        c.rotate((n % 90000L) / 90000f * 360f)
        fill.shader = null
        fill.color = 0x10FFFFFF
        c.drawPath(rp, fill)
        c.restore()
        val t = n / 1000f
        fill.color = 0x0FFFFFFF
        for (i in 0 until 9) {
            val fx = ((i * 0.37f + t * 0.01f * (1 + i % 3)) % 1f) * vw
            val fy = ((i * 0.61f + 0.2f) % 1f) * vh + sin(t * 0.4f + i) * vh * 0.02f
            c.drawCircle(fx, fy, min(vw, vh) * (0.05f + (i % 4) * 0.025f), fill)
        }
    }

    private fun statText(p: Int): String {
        val rank = game.ranking.indexOf(p)
        return when {
            rank >= 0 -> "🏆 ${ordinal(rank + 1)}"
            Mode.timed(game.mode) -> "★ ${game.score(p)}"
            game.mode == Mode.DEATH -> "♥ ${game.aliveCount(p)}  ⌂ ${game.homeCount(p)}"
            game.mode == Mode.QUICK -> "⌂ ${game.homeCount(p)}/2"
                game.mode == Mode.SPRINT -> "⌂ ${game.homeCount(p)}/1"
            else -> "${game.progress(p)}%"
        }
    }

    /** Small life on the board itself: twinkles on the safe squares and a breathing glow in the centre. */
    private fun drawAmbient(c: Canvas, n: Long) {
        if (lowFx || phase == Phase.OVER) return
        val ctr = boardCenter()
        val g = 0.5f + 0.5f * sin(n / 900.0).toFloat()
        spr(c, Art.fxSprite(0), ctr.x, ctr.y, cs * (1.6f + 0.5f * g), (50 + 60 * g).toInt(), true)
        for (q in 0 until np) for (k in 0..1) {
            val sp = posOf(q, if (k == 0) 0 else 8, 0)
            val ph = sin(n / 420.0 + q * 1.7 + k * 2.3).toFloat()
            if (ph <= 0.2f) continue
            val sz = cs * 0.2f * (ph - 0.2f) / 0.8f
            c.save(); c.rotate((n / 20f + q * 40f) % 360f, sp.x + cs * 0.2f, sp.y - cs * 0.22f)
            star(c, sp.x + cs * 0.2f, sp.y - cs * 0.22f, sz, 0xE6FFFFFF.toInt())
            c.restore()
        }
    }

    private fun drawYardOverlays(c: Canvas, pulse: Float) {
        if (polar) {
            for (p in 0 until np) {
                fill.shader = null
                if (!game.active(p)) { fill.color = 0x99000000.toInt(); c.drawCircle(yx[p], yy[p], yardRad, fill); continue }
                for (t in 0..3) if (game.pos[p][t] == Board.DEAD) {
                    val ys = yardSlot(p, t); emoji.textSize = cs * 0.62f
                    c.drawText("💀", ys.x, ys.y + cs * 0.22f, emoji)
                }
                if (p == game.current && phase != Phase.OVER) {
                    stroke.color = withAlpha(Color.WHITE, (110 + 145 * pulse).toInt())
                    stroke.strokeWidth = cs * (0.1f + 0.08f * pulse)
                    c.drawCircle(yx[p], yy[p], yardRad * 0.95f, stroke)
                }
            }
            return
        }
        for (p in 0..3) {
            val r = yardRect(p)
            val top = p == 0 || p == 1
            if (!game.active(p)) {
                fill.color = 0x88000000.toInt()
                c.drawRoundRect(r.left + cs * 0.05f, r.top + cs * 0.05f, r.right - cs * 0.05f, r.bottom - cs * 0.05f, cs * 0.45f, cs * 0.45f, fill)
                continue
            }
            text.textSize = cs * 0.6f
            text.color = Color.WHITE
            text.setShadowLayer(cs * 0.1f, 0f, cs * 0.05f, 0x66000000)
            val label = Palette.custom[p]?.takeIf { it.isNotBlank() } ?: if (game.types[p] == PType.BOT) "Computer" else "Human"
            val rank = game.ranking.indexOf(p)
            val pct = when {
                rank >= 0 -> "🏆 ${ordinal(rank + 1)}"
                Mode.timed(game.mode) -> "★ ${game.score(p)}"
                game.mode == Mode.DEATH -> "♥ ${game.aliveCount(p)}  ⌂ ${game.homeCount(p)}"
                game.mode == Mode.QUICK -> "⌂ ${game.homeCount(p)}/2"
                game.mode == Mode.SPRINT -> "⌂ ${game.homeCount(p)}/1"
                else -> "${game.progress(p)}%"
            }
            for (t in 0..3) if (game.pos[p][t] == Board.DEAD) {
                val ys = yardSlot(p, t); emoji.textSize = cs * 0.62f
                c.drawText("💀", ys.x, ys.y + cs * 0.22f, emoji)
            }
            val yTop = r.top + cs * 0.82f
            val yBot = r.bottom - cs * 0.45f
            c.drawText(if (top) label else pct, r.centerX(), yTop, text)
            c.drawText(if (top) pct else label, r.centerX(), yBot, text)
            text.clearShadowLayer()
            if (p == game.current && phase != Phase.OVER) {
                stroke.color = Color.WHITE; stroke.alpha = (90 + 150 * pulse).toInt()
                stroke.strokeWidth = cs * (0.1f + 0.08f * pulse)
                c.drawRoundRect(r.left + cs * 0.12f, r.top + cs * 0.12f, r.right - cs * 0.12f, r.bottom - cs * 0.12f, cs * 0.4f, cs * 0.4f, stroke)
                stroke.alpha = 255
            }
        }
    }

    private fun drawTiles(c: Canvas, n: Long, pulse: Float) {
        tileObjs.clear()
        if (!game.powerMode) return
        // warning squares: red = about to be blasted, green = protected safe square
        zones.removeAll { n > it.start + it.dur }
        for (z in zones) {
            val blink = 0.5f + 0.5f * sin(n / 55.0).toFloat()
            val col = if (z.safe) 0xFF69F0AE.toInt() else 0xFFFF1744.toInt()
            fill.shader = null
            fill.color = withAlpha(col, (80 + 120 * blink).toInt())
            c.drawRoundRect(z.x - cs * 0.48f, z.y - cs * 0.48f, z.x + cs * 0.48f, z.y + cs * 0.48f, cs * 0.12f, cs * 0.12f, fill)
            stroke.color = col; stroke.strokeWidth = cs * 0.09f
            c.drawRoundRect(z.x - cs * 0.48f, z.y - cs * 0.48f, z.x + cs * 0.48f, z.y + cs * 0.48f, cs * 0.12f, cs * 0.12f, stroke)
        }
        // scorch / frost marks left by powers
        decals.removeAll { n > it.start + it.dur }
        for (d in decals) {
            val f = (n - d.start).toFloat() / d.dur
            val a = if (f > 0.6f) (1f - f) / 0.4f else 1f
            fill.shader = null
            fill.color = withAlpha(d.color, (120 * a).toInt())
            c.drawOval(d.x - d.radius, d.y - d.radius * 0.7f, d.x + d.radius, d.y + d.radius * 0.7f, fill)
            stroke.color = withAlpha(d.color, (200 * a).toInt()); stroke.strokeWidth = cs * 0.05f
            for (i in 0 until 8) {
                val ang = i * 0.785 + d.x
                c.drawLine(d.x + (cos(ang) * d.radius * 0.5f).toFloat(), d.y + (sin(ang) * d.radius * 0.35f).toFloat(),
                    d.x + (cos(ang) * d.radius * 1.3f).toFloat(), d.y + (sin(ang) * d.radius * 0.9f).toFloat(), stroke)
            }
        }
        for ((ti, fr) in game.fires) {
            val fp = trackPt(ti)
            fill.shader = null
            fill.color = withAlpha(0xFFFF6D00.toInt(), (90 + 70 * pulse).toInt())
            c.drawRoundRect(fp.x - cs * 0.46f, fp.y - cs * 0.46f, fp.x + cs * 0.46f, fp.y + cs * 0.46f, cs * 0.12f, cs * 0.12f, fill)
            stroke.color = PCOLORS[fr[0]]; stroke.strokeWidth = cs * 0.06f
            c.drawRoundRect(fp.x - cs * 0.46f, fp.y - cs * 0.46f, fp.x + cs * 0.46f, fp.y + cs * 0.46f, cs * 0.12f, cs * 0.12f, stroke)
            tileObjs += TO(fp.x, fp.y, fp.y + cs * 0.38f, 1, ti, fr[1])   // the flames are drawn with the pawns, in depth order
            if (!lowFx && vis.nextInt(14) == 0) parts += Particle(fp.x + (vis.nextFloat() - 0.5f) * cs * 0.6f, fp.y, 0f, -cs * (1f + vis.nextFloat()),
                0xFFFFC107.toInt(), 0f, 0f, 0.6f, 0.6f, cs * 0.05f, PK.SPARK)
        }
        for ((ti, ty) in game.tiles) {
            val pt = trackPt(ti)
            val bad = ty == Pw.MINE || ty == Pw.ICE || ty == Pw.TNT || ty == Pw.BANANA
            val glow = if (bad) 0xFFFF1744.toInt() else Color.WHITE
            val bob = sin(n / 350.0 + ti).toFloat() * cs * 0.07f
            // glowing pad, pulse ring and soft shadow under the floating object
            fill.shader = null
            fill.color = withAlpha(glow, (55 + 70 * pulse).toInt())
            c.drawOval(pt.x - cs * 0.44f, pt.y - cs * 0.08f, pt.x + cs * 0.44f, pt.y + cs * 0.36f, fill)
            val gp = ((n + ti * 137L) % 1400L) / 1400f
            stroke.color = withAlpha(glow, (190 * (1f - gp)).toInt()); stroke.strokeWidth = cs * 0.05f
            c.drawOval(pt.x - cs * (0.3f + 0.3f * gp), pt.y + cs * 0.14f - cs * (0.15f + 0.15f * gp), pt.x + cs * (0.3f + 0.3f * gp), pt.y + cs * 0.14f + cs * (0.15f + 0.15f * gp), stroke)
            fill.color = 0x44000000
            c.drawOval(pt.x - cs * 0.26f, pt.y + cs * 0.06f, pt.x + cs * 0.26f, pt.y + cs * 0.24f, fill)
            tileObjs += TO(pt.x, pt.y, pt.y + cs * 0.16f, 0, ty, ti)   // the object itself is drawn with the pawns, in depth order
        }
        tileObjs.sortBy { it.ground }
    }

    /** Something standing on the board that must be layered with the pawns: kind 0 a power-up (a = type, b = square), kind 1 flames (a = square, b = strength). */
    private class TO(val x: Float, val y: Float, val ground: Float, val kind: Int, val a: Int, val b: Int)
    private val tileObjs = ArrayList<TO>()
    private fun drawTileObj(c: Canvas, o: TO, n: Long) {
        if (o.kind == 0) drawPowerObj(c, o.a, o.x, o.y - cs * 0.02f, cs * 0.95f, n, o.b)
        else {
            drawFlame(c, o.x - cs * 0.16f, o.y + cs * 0.36f, cs * 0.2f, cs * 0.6f, n, o.a)
            drawFlame(c, o.x + cs * 0.14f, o.y + cs * 0.38f, cs * 0.24f, cs * (0.55f + 0.12f * o.b), n, o.a + 5)
        }
    }

    private class TD(val x: Float, val ground: Float, val r: Float, val p: Int, val t: Int, val lift: Float, val movable: Boolean)

    private fun drawTokens(c: Canvas, n: Long, pulse: Float) {
        val r = cs * 0.43f
        flies.removeAll { n > it.start + it.dur }
        auras.removeAll { n > it.start + it.dur }
        val groups = LinkedHashMap<Long, MutableList<IntArray>>()
        for (p in 0 until np) {
            if (!game.active(p)) continue
            for (t in 0..3) {
                drawn[p * 4 + t] = null
                val h = hop
                if (h != null && h.p == p && h.t == t) continue
                if (flies.any { it.p == p && it.t == t }) continue
                val rel = game.pos[p][t]
                if (rel == Board.DEAD) continue
                val key = when {
                    rel < 0 -> 1000L + p * 10 + t
                    rel >= game.finish -> 2000L + p
                    rel <= game.last -> 5000L + game.tix(p, rel)
                    else -> 9000L + p * 10 + (rel - game.last)
                }
                groups.getOrPut(key) { ArrayList() }.add(intArrayOf(p, t))
            }
        }
        val choosing = phase == Phase.CHOOSE
        val legal = if (choosing) game.legalMoves(game.current, game.dice).toSet() else emptySet()
        val list = ArrayList<TD>()
        if (choosing) for (t in legal) {   // show where each movable token would land
            val dp = posOf(game.current, game.target(game.current, t, game.dice), t)
            fill.shader = null
            fill.color = withAlpha(PCOLORS[game.current], (70 + 60 * pulse).toInt())
            c.drawCircle(dp.x, dp.y, cs * (0.36f + 0.1f * pulse), fill)
            stroke.color = withAlpha(Color.WHITE, (170 + 85 * pulse).toInt()); stroke.strokeWidth = cs * 0.07f
            c.drawCircle(dp.x, dp.y, cs * (0.36f + 0.1f * pulse), stroke)
        }
        for ((key, g) in groups) {
            val cnt = g.size
            val finished = key in 2000L..2009L
            val sc = when { finished -> 0.55f; cnt == 1 -> 1f; cnt == 2 -> 0.78f; else -> 0.64f }
            g.forEachIndexed { i, pt ->
                val p = pt[0]; val t = pt[1]
                val base = posOf(p, game.pos[p][t], t)
                var x = base.x; var y = base.y
                if (cnt > 1) {
                    if (finished) {
                        val a = 2 * PI * i / cnt
                        x += (cos(a) * cs * 0.22f).toFloat(); y += (sin(a) * cs * 0.22f).toFloat()
                    } else {
                        x += (i - (cnt - 1) / 2f) * cs * (if (cnt == 2) 0.32f else 0.24f)
                        y += if (i % 2 == 0) -cs * 0.05f else cs * 0.05f
                    }
                }
                val rr = r * sc
                val ground = y + rr * 0.22f
                drawn[p * 4 + t] = PointF(x, ground - rr * 0.9f)
                val movable = choosing && p == game.current && t in legal
                var lift = if (movable) cs * 0.14f * pulse else 0f
                if (!lowFx && !movable && phase != Phase.OVER) {   // pawns breathe; the player to roll gets a little wave of hops
                    lift += cs * 0.02f * (1f + sin(n / 380.0 + (p * 4 + t) * 1.3).toFloat())
                    if (p == game.current && phase == Phase.ROLL) {
                        val w = ((n % 2600L) / 1000f) - t * 0.14f
                        if (w > 0f && w < 0.34f) lift += sin(w / 0.34f * PI).toFloat() * cs * 0.2f
                    }
                }
                if (introStart != 0L) {
                    val local = ((n - introStart) - (p * 4 + t) * 55L) / 520f
                    if (local < 0f) return@forEachIndexed          // not dropped in yet
                    if (local < 1f) lift = (1f - bounceOut(local)) * cs * 7f
                    val bit = 1L shl (p * 4 + t)
                    if (local >= 0.36f && (introLanded and bit) == 0L) { introLanded = introLanded or bit; sound.play("drop", 0.8f + (p * 4 + t) * 0.03f, 0.45f); puff(PointF(x, ground), 3) }
                }
                list += TD(x, ground, rr, p, t, lift, movable)
            }
        }
        if (introStart != 0L && n - introStart > np * 220L + 1300L) introStart = 0L
        list.sortBy { it.ground }
        var oi = 0   // whatever stands lower on the board is drawn later, so it is in front
        for (d in list) {
            while (oi < tileObjs.size && tileObjs[oi].ground <= d.ground) drawTileObj(c, tileObjs[oi++], n)
            if (d.movable) {
                stroke.color = Color.WHITE
                stroke.strokeWidth = cs * 0.07f
                stroke.pathEffect = DashPathEffect(floatArrayOf(cs * 0.16f, cs * 0.1f), (n / 12f) % (cs * 0.26f))
                c.drawOval(d.x - d.r * 1.1f, d.ground - d.r * 0.5f, d.x + d.r * 1.1f, d.ground + d.r * 0.5f, stroke)
                stroke.pathEffect = null
            }
            drawPawn(c, d.x, d.ground, d.r, d.p, d.lift)
            drawStatus(c, d.x, d.ground - d.lift, d.r, d.p, d.t, n)
        }
        while (oi < tileObjs.size) drawTileObj(c, tileObjs[oi++], n)
        if (phase == Phase.TARGET) launchTargets.forEachIndexed { i, v ->   // crosshairs on everything the launcher can hit
            val gp = posOf(v[0], v[2], v[1])
            val tx0 = gp.x; val ty0 = gp.y - r * 0.5f
            val selected = usingKeys && i == tsel
            val rr = r * (1.5f + 0.25f * pulse) * (if (selected) 1.3f else 1f)
            stroke.color = if (selected) Color.WHITE else 0xFFFF1744.toInt(); stroke.strokeWidth = cs * 0.14f
            c.drawCircle(tx0, ty0, rr, stroke)
            stroke.color = 0xFFFF1744.toInt(); stroke.strokeWidth = cs * 0.08f
            c.drawCircle(tx0, ty0, rr, stroke); c.drawCircle(tx0, ty0, rr * 0.5f, stroke)
            c.save(); c.rotate((n / 12f) % 360f, tx0, ty0)
            c.drawLine(tx0 - rr * 1.3f, ty0, tx0 - rr * 0.7f, ty0, stroke); c.drawLine(tx0 + rr * 0.7f, ty0, tx0 + rr * 1.3f, ty0, stroke)
            c.drawLine(tx0, ty0 - rr * 1.3f, tx0, ty0 - rr * 0.7f, stroke); c.drawLine(tx0, ty0 + rr * 0.7f, tx0, ty0 + rr * 1.3f, stroke)
            c.restore()
        }
        if (choosing && moves.isNotEmpty() && usingKeys && isHumanTurn()) {
            val t = moves[sel.coerceIn(0, moves.size - 1)]
            drawn[game.current * 4 + t]?.let { pt ->
                val yy = pt.y - r * 2.2f - cs * 0.22f * pulse
                val path = Path().apply { moveTo(pt.x, yy + r * 0.7f); lineTo(pt.x - r * 0.55f, yy - r * 0.1f); lineTo(pt.x + r * 0.55f, yy - r * 0.1f); close() }
                fill.color = Color.WHITE; c.drawPath(path, fill)
                stroke.color = PDARK[game.current]; stroke.strokeWidth = cs * 0.06f; c.drawPath(path, stroke)
            }
        }
        hop?.let { h ->
            val el = n - h.start
            val steps = h.pts.size - 1
            val k = min((el / h.stepMs).toInt(), steps)
            while (h.landed < k) {
                h.landed++
                if (h.pts.size > 2 || h.landed == steps) sound.play("step", 0.9f + 0.05f * h.landed, if (h.rocket) 0.4f else 0.8f)
                if (!h.rocket) puff(h.pts[h.landed], 2)
            }
            val x: Float; val y: Float; var lift: Float
            if (k >= steps) {
                x = h.pts[steps].x; y = h.pts[steps].y; lift = 0f
            } else {
                val f = (el % h.stepMs).toFloat() / h.stepMs
                val ef = f * f * (3 - 2 * f)
                val a = h.pts[k]; val b = h.pts[k + 1]
                x = a.x + (b.x - a.x) * ef; y = a.y + (b.y - a.y) * ef
                lift = sin(f * PI).toFloat() * cs * (if (steps == 1) max(1.3f, hypot(b.x - a.x, b.y - a.y) / cs * 0.4f) else 0.6f)
                if (h.flat) lift = 0f   // sliding along the ground
                if (!lowFx && !h.rocket) parts += Particle(x + (vis.nextFloat() - 0.5f) * cs * 0.3f, y - lift, (vis.nextFloat() - 0.5f) * cs,
                    -cs * 0.5f, PLIGHT[h.p], 0f, 0f, 0.4f, 0.4f, cs * 0.07f, PK.SPARK)   // glitter trail
                if (h.rocket) {
                    lift = cs * 0.5f
                    parts += Particle(x, y + r * 0.22f - lift, (vis.nextFloat() - 0.5f) * cs, cs * 1.5f, 0xFFFFC107.toInt(), 0f, 0f, 0.35f, 0.35f, cs * 0.22f, PK.FLAME)
                    if (!lowFx) parts += Particle(x, y + r * 0.22f - lift, (vis.nextFloat() - 0.5f) * cs * 0.6f, cs * 0.3f, 0xFFBDBDBD.toInt(), 0f, 0f, 0.7f, 0.7f, cs * 0.15f, PK.SMOKE)
                }
            }
            if (h.horse && k < steps) {   // the pawn rides a horse: drawn under it, facing the way it runs, kicking up dust
                val a = h.pts[k]; val b = h.pts[k + 1]
                val hs = cs * 1.7f; val gy = y + r * 0.22f - lift
                c.save(); if (b.x < a.x) c.scale(-1f, 1f, x, gy)
                tmpR.set(x - hs / 2, gy - hs * 0.72f, x + hs / 2, gy + hs * 0.28f)
                c.drawBitmap(Art.powerSprite(Art.HORSE_RUN, hs.toInt()), null, tmpR, bmpPaint)
                c.restore()
                if (!lowFx) parts += Particle(x, gy, (vis.nextFloat() - 0.5f) * cs, -cs * 0.4f, 0xFFBCAAA4.toInt(), 0f, 0f, 0.5f, 0.5f, cs * 0.14f, PK.SMOKE)
                lift += cs * 0.4f
            }
            if (h.rocket && k < steps) {   // the pawn rides a rocket
                val a = h.pts[k]; val b = h.pts[k + 1]
                // the rocket artwork already leans about 35 degrees to the right, so turn it by that much less
                val ang = Math.toDegrees(kotlin.math.atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())).toFloat() + 55f
                val rs = cs * 1.5f; val ry0 = y + r * 0.22f - lift
                c.save(); c.rotate(ang, x, ry0)
                c.drawBitmap(Art.powerSprite(Pw.ROCKET, rs.toInt()), null, RectF(x - rs / 2, ry0 - rs / 2, x + rs / 2, ry0 + rs / 2), bmpPaint)
                c.restore()
            }
            drawPawn(c, x, y + r * 0.22f, r * (if (lift > 0f) 1.08f else 1f), h.p, lift)
            drawStatus(c, x, y + r * 0.22f - lift, r, h.p, h.t, n)
        }
        for (fl in flies) {
            if (n < fl.start) {
                drawPawn(c, fl.from.x, fl.from.y + r * 0.22f, r, fl.p, 0f); continue
            }
            val f = ((n - fl.start).toFloat() / fl.dur).coerceIn(0f, 1f)
            val ef = 1 - (1 - f) * (1 - f)
            val x = fl.from.x + (fl.to.x - fl.from.x) * ef
            val y = fl.from.y + (fl.to.y - fl.from.y) * ef
            val lift = sin(f * PI).toFloat() * cs * 2f
            c.save(); c.rotate(f * 720f, x, y + r * 0.22f - lift - r)
            drawPawn(c, x, y + r * 0.22f, r, fl.p, lift)
            c.restore()
        }
    }

    /** Power state drawn over a pawn: pick-up auras, the shield dome, the ice block. */
    private fun drawStatus(c: Canvas, x: Float, ground: Float, r: Float, p: Int, t: Int, n: Long) {
        var shieldIn = 1f
        var iceIn = 1f
        for (au in auras) {
            if (au.p != p || au.t != t || n < au.start) continue
            val f = ((n - au.start).toFloat() / au.dur).coerceIn(0f, 1f)
            val fade = if (f > 0.75f) (1f - f) / 0.25f else 1f
            when (au.kind) {
                0 -> for (i in 0..4) {
                    val a = i * 1.2566 + n / 300.0
                    drawFlame(c, x + (cos(a) * r * 0.9f).toFloat(), ground + (sin(a) * r * 0.3f).toFloat() + r * 0.1f,
                        r * 0.3f * fade, r * (1.3f + 0.3f * sin(a * 3).toFloat()) * fade, n, i)
                }
                1 -> for (i in 0..5) {
                    val a = i * 1.047 + n / 180.0
                    val hgt = ((n / 900.0 + i / 6.0) % 1.0).toFloat()
                    star(c, x + (cos(a) * r * 1.1f).toFloat(), ground - hgt * r * 2.4f, r * 0.24f * fade, 0xFFFFD54F.toInt())
                }
                2 -> shieldIn = bounceOut(min(1f, f * 2.2f))
                3 -> iceIn = 0.2f + 0.8f * bounceOut(f)
                else -> {   // "safe" ring on a pawn that is using TNT
                    stroke.color = withAlpha(0xFF69F0AE.toInt(), (255 * fade).toInt()); stroke.strokeWidth = r * 0.16f
                    c.drawCircle(x, ground - r * 0.9f, r * (1.55f + 0.12f * sin(n / 90.0).toFloat()), stroke)
                    spr(c, Art.fxSprite(3), x, ground - r * 0.9f, r * 1.9f, (90 * fade).toInt(), true)
                }
            }
        }
        if (game.shield[p][t] > 0) {
            val cy = ground - r * 0.95f
            val rr = r * 1.65f * shieldIn
            // pulse spreading on the ground
            val gp = (n % 1200L) / 1200f
            stroke.color = withAlpha(0xFF4DD0E1.toInt(), (200 * (1f - gp)).toInt()); stroke.strokeWidth = r * 0.08f
            c.drawOval(x - r * (0.9f + gp), ground - r * 0.32f * (0.9f + gp), x + r * (0.9f + gp), ground + r * 0.32f * (0.9f + gp), stroke)
            // glowing honeycomb dome with a glint sweeping across it
            spr(c, Art.fxSprite(3), x, cy, rr * 1.25f, (75 + 40 * sin(n / 260.0)).toInt(), true)
            tmpR.set(x - rr, cy - rr, x + rr, cy + rr)
            c.drawBitmap(Art.dome(), null, tmpR, sprPaint)
            val sw = (n % 1600L) / 1600f
            stroke.color = withAlpha(Color.WHITE, (230 * sin(sw * PI)).toInt()); stroke.strokeWidth = r * 0.11f
            c.drawArc(x - rr * 0.92f, cy - rr * 0.92f, x + rr * 0.92f, cy + rr * 0.92f, 180f + sw * 180f, 26f, false, stroke)
            // badge: shield icon and the turns it has left
            val es = r * 1.05f; val bx0 = x + rr * 0.8f; val by0 = cy - rr * 0.8f
            tmpR.set(bx0 - es / 2, by0 - es / 2, bx0 + es / 2, by0 + es / 2)
            c.drawBitmap(Art.powerSprite(Pw.SHIELD, (es * 1.5f).toInt()), null, tmpR, sprPaint)
            fill.shader = null
            fill.color = 0xFF004D5A.toInt(); c.drawCircle(bx0 + es * 0.42f, by0 + es * 0.38f, es * 0.3f, fill)
            text.textSize = es * 0.42f; text.color = Color.WHITE
            c.drawText("${game.shield[p][t]}", bx0 + es * 0.42f, by0 + es * 0.38f + es * 0.15f, text)
        }
        if (game.frozen[p][t] > 0) {
            // frost on the ground, a block of ice around the pawn, cold glow and a turning snowflake above
            fill.shader = null
            fill.color = 0x99E1F5FE.toInt()
            c.drawOval(x - r * 1.6f, ground - r * 0.5f, x + r * 1.6f, ground + r * 0.55f, fill)
            spr(c, Art.fxSprite(3), x, ground - r * 0.9f, r * 2.3f, 110, true)
            val bw = r * 1.3f * iceIn; val top = ground - r * 2.95f * iceIn
            tmpR.set(x - bw, top, x + bw, ground + r * 0.38f)
            sprPaint.alpha = 170   // see-through, so the frozen pawn shows inside
            c.drawBitmap(Art.iceBlock(), null, tmpR, sprPaint)
            sprPaint.alpha = 255
            for (i in 0..2) {
                val ph = sin(n / 200.0 + i * 2.1).toFloat()
                if (ph > 0f) star(c, x + r * (-0.6f + 0.6f * i), top + (ground - top) * (0.25f + 0.25f * i), r * 0.24f * ph, Color.WHITE)
            }
            val fs = r * 0.6f; val fy = top - fs * 0.7f + sin(n / 300.0).toFloat() * r * 0.08f
            c.save(); c.rotate((n / 25f) % 360f, x, fy)
            tmpR.set(x - fs, fy - fs, x + fs, fy + fs)
            c.drawBitmap(Art.snowflake(), null, tmpR, sprPaint)
            c.restore()
        }
    }

    private fun drawPawn(c: Canvas, x: Float, ground: Float, r: Float, p: Int, lift: Float) =
        Art.drawPawn(c, x, ground, r, p, lift, cs * 2.5f)

    private fun drawDice3D(c: Canvas, cx: Float, cy: Float, h: Float, R: FloatArray, p: Int, jump: Float) =
        Art.drawDice3D(c, cx, cy, h, R, p, jump)

    private fun drawFace(c: Canvas, face: Int, p: Int) = Art.drawFace(c, face, p)

    // ---------- player boxes ----------
    private fun drawBox(c: Canvas, p: Int, n: Long, pulse: Float) {
        val r = boxR[p]
        if (r.width() <= 0f) return
        val rad = B * 0.22f
        val activeP = game.active(p)
        val cur = activeP && p == game.current && phase != Phase.OVER
        fill.color = 0x44000000
        c.drawRoundRect(r.left, r.top + B * 0.05f, r.right, r.bottom + B * 0.05f, rad, rad, fill)
        fill.color = Color.WHITE
        fill.shader = LinearGradient(0f, r.top, 0f, r.bottom, if (activeP) lighten(PCOLORS[p], 0.32f) else 0xFF8C90F5.toInt(),
            if (activeP) darken(PCOLORS[p], 0.15f) else 0xFF6468DE.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(r, rad, rad, fill)
        fill.shader = null
        if (!activeP) {
            fill.color = 0x66000000; c.drawRoundRect(r, rad, rad, fill); return
        }
        stroke.color = Color.WHITE
        stroke.strokeWidth = B * (if (cur) 0.07f + 0.03f * pulse else 0.055f)
        c.drawRoundRect(r, rad, rad, stroke)
        if (game.teamPlay) {   // team letter on the corner of the box
            val tr = B * 0.17f; val tx = r.left + tr * 0.5f; val ty = r.top + tr * 0.5f
            fill.color = Color.WHITE; c.drawCircle(tx, ty, tr, fill)
            fill.color = 0xFF1B1B2F.toInt(); c.drawCircle(tx, ty, tr * 0.82f, fill)
            text.color = Color.WHITE; text.textSize = tr * 1.15f; text.shader = null
            c.drawText(('A' + game.teamOf[p] % 26).toString(), tx, ty + tr * 0.4f, text)
        }
        if (cur) {
            stroke.color = withAlpha(PCOLORS[p], (60 + 100 * pulse).toInt()); stroke.strokeWidth = B * 0.06f
            val g = B * (0.08f + 0.05f * pulse)
            c.drawRoundRect(r.left - g, r.top - g, r.right + g, r.bottom + g, rad * 1.3f, rad * 1.3f, stroke)
        }

        if (cur) {
            val h = B * 0.31f
            var R = diceRot
            var jump = 0f
            var scale = 1f
            if (phase == Phase.ROLLING) {
                val f = ((n - rollStart).toFloat() / rollDur).coerceIn(0f, 1f)
                val ease = 1.0 - (1.0 - f).pow(3)
                R = M3.mul(M3.axis(spinAxis, spinTotal * (1.0 - ease)), diceFinal)
                jump = abs(sin(f * PI * 3)).toFloat() * (1f - f).pow(1.4f) * B * 0.55f
                scale = 1f + 0.18f * sin(f * PI).toFloat()
            } else if (phase == Phase.ROLL && isHumanTurn() && !picking) {
                val t = n / 1000.0
                R = M3.mul(M3.ry(sin(t * 2.2) * 0.18), M3.mul(M3.rx(sin(t * 1.7) * 0.1), diceRot))
                jump = abs(sin(t * PI * 1.1)).toFloat() * B * 0.06f
            } else {
                val since = n - landTime
                if (since < 260) scale = 1f + 0.15f * sin(since / 260f * PI).toFloat()
            }
            if (!(diceAway(n) && rollPlayer == p)) drawDice3D(c, r.centerX(), r.centerY() - B * 0.02f, h * scale, R, p, jump)
            if ((phase == Phase.CHOOSE || phase == Phase.MOVING || phase == Phase.BUSY || phase == Phase.TARGET) && game.dice in 1..6) {
                val since = n - landTime
                val pop = if (since < 300) 0.5f + 0.5f * (since / 300f) + 0.2f * sin(since / 300f * PI).toFloat() else 1f
                val br = B * 0.2f * pop
                val bxp = r.right - B * 0.05f; val byp = r.bottom - B * 0.05f
                fill.color = 0x55000000; c.drawCircle(bxp, byp + B * 0.03f, br, fill)
                fill.color = PCOLORS[p]; c.drawCircle(bxp, byp, br, fill)
                stroke.color = Color.WHITE; stroke.strokeWidth = B * 0.035f; c.drawCircle(bxp, byp, br, stroke)
                text.textSize = br * 1.25f; text.color = if (Palette.isLight(p)) 0xFF3A2A00.toInt() else Color.WHITE
                c.drawText("${game.dice}", bxp, byp + br * 0.45f, text)
            }
        } else {
            val cx = r.centerX(); val cy = r.centerY()
            val rank = game.ranking.indexOf(p)
            val photo = if (game.types[p] == PType.HUMAN) Avatars.get(context, p) else null
            if (photo != null) {
                val ir = RectF(r.left + B * 0.05f, r.top + B * 0.05f, r.right - B * 0.05f, r.bottom - B * 0.05f)
                fxPath.reset(); fxPath.addRoundRect(ir, rad * 0.78f, rad * 0.78f, Path.Direction.CW)
                c.save(); c.clipPath(fxPath); c.drawBitmap(photo, null, ir, bmpPaint); c.restore()
                if (rank >= 0) { emoji.textSize = B * 0.3f; c.drawText("🏆", cx + B * 0.28f, cy + B * 0.38f, emoji) }
            } else {
                fill.color = Color.WHITE
                fill.shader = RadialGradient(cx - B * 0.1f, cy - B * 0.12f, B * 0.42f, Color.WHITE, 0xFFE3E4F5.toInt(), Shader.TileMode.CLAMP)
                c.drawCircle(cx, cy, B * 0.3f, fill); fill.shader = null
                emoji.textSize = B * 0.42f
                val face = when { rank >= 0 -> "🏆"; game.types[p] == PType.BOT -> "🤖"; else -> "🙂" }
                c.drawText(face, cx, cy + B * 0.15f, emoji)
            }
        }

        if (game.powerMode && game.magic[p] > 0) {
            val m = magicR[p]
            val bump = if (cur && phase == Phase.ROLL && isHumanTurn()) 1f + 0.12f * pulse else 1f
            fill.color = 0xFFFFC107.toInt()
            c.drawCircle(m.centerX(), m.centerY(), m.width() / 2 * bump, fill)
            stroke.color = Color.WHITE; stroke.strokeWidth = B * 0.03f
            c.drawCircle(m.centerX(), m.centerY(), m.width() / 2 * bump, stroke)
            emoji.textSize = m.width() * 0.55f
            tmpR.set(m.centerX() - m.width() * 0.4f, m.centerY() - m.width() * 0.4f, m.centerX() + m.width() * 0.4f, m.centerY() + m.width() * 0.4f)
            c.drawBitmap(Art.powerSprite(Pw.MAGIC, 64), null, tmpR, bmpPaint)
            if (game.magic[p] > 1) {
                text.textSize = m.width() * 0.38f; text.color = Color.WHITE
                c.drawText("×${game.magic[p]}", m.right + m.width() * 0.1f, m.bottom, text)
            }
        }

        // kills / deaths
        if (polar) {
            text.textSize = B * 0.17f; text.color = Color.WHITE; text.textAlign = Paint.Align.CENTER
            c.drawText(Palette.custom[p]?.takeIf { it.isNotBlank() } ?: "⚔${game.kills[p]}  💀${game.deaths[p]}", r.centerX(), r.bottom + B * 0.22f, text)
            c.drawText(statText(p), r.centerX(), r.bottom + B * 0.42f, text)
            return
        }
        val left = r.centerX() < vw / 2
        val gap = B * 0.12f
        val tx = if (left) r.left - gap else r.right + gap
        val ix = if (left) tx - B * 0.38f else tx + B * 0.38f
        text.textSize = B * 0.2f
        text.color = Color.WHITE
        text.textAlign = if (left) Paint.Align.RIGHT else Paint.Align.LEFT
        c.drawText("${game.kills[p]}", tx, r.top + B * 0.4f, text)
        c.drawText("${game.deaths[p]}", tx, r.top + B * 0.78f, text)
        text.textAlign = Paint.Align.CENTER
        emoji.textSize = B * 0.2f
        c.drawText("⚔️", ix, r.top + B * 0.4f, emoji)
        c.drawText("💀", ix, r.top + B * 0.78f, emoji)
    }

    private fun drawPause(c: Canvas) {
        val r = pauseR
        if (r.width() <= 0f) return
        val rad = r.width() * 0.25f
        fill.color = 0xFF3E8E1E.toInt()
        c.drawRoundRect(r.left, r.top + r.height() * 0.08f, r.right, r.bottom + r.height() * 0.08f, rad, rad, fill)
        fill.color = Color.WHITE
        fill.shader = LinearGradient(0f, r.top, 0f, r.bottom, 0xFF8EE04A.toInt(), 0xFF57B82A.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(r, rad, rad, fill)
        fill.shader = null
        fill.color = Color.WHITE
        val w = r.width() * 0.11f; val h = r.height() * 0.42f
        c.drawRoundRect(r.centerX() - w * 1.6f, r.centerY() - h / 2, r.centerX() - w * 0.6f, r.centerY() + h / 2, w / 3, w / 3, fill)
        c.drawRoundRect(r.centerX() + w * 0.6f, r.centerY() - h / 2, r.centerX() + w * 1.6f, r.centerY() + h / 2, w / 3, w / 3, fill)
    }

    private fun drawPicker(c: Canvas, pulse: Float) {
        fill.color = 0x99000000.toInt()
        c.drawRect(0f, 0f, vw, vh, fill)
        val p = game.current
        val pw = bs * 0.92f; val ph = bs * 0.36f
        val l = bx + (bs - pw) / 2; val t = by + (bs - ph) / 2
        fill.color = Color.WHITE
        fill.shader = LinearGradient(0f, t, 0f, t + ph, 0xFF8C90F5.toInt(), 0xFF5357C9.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(l, t, l + pw, t + ph, cs * 0.6f, cs * 0.6f, fill)
        fill.shader = null
        stroke.color = 0xFFFFC107.toInt(); stroke.strokeWidth = cs * 0.12f
        c.drawRoundRect(l, t, l + pw, t + ph, cs * 0.6f, cs * 0.6f, stroke)
        text.textSize = cs * 0.7f; text.color = Color.WHITE
        c.drawText("🎲 Magic Dice — pick a number", l + pw / 2, t + ph * 0.24f, text)
        val s = pw / 7.6f
        val gap = (pw - s * 6) / 7
        for (i in 0..5) {
            val x = l + gap + i * (s + gap)
            val y = t + ph * 0.38f
            pickR[i].set(x, y, x + s, y + s)
            val selected = usingKeys && pickSel == i
            c.save()
            val sc = if (selected) 1.1f + 0.05f * pulse else 1f
            c.scale(sc, sc, pickR[i].centerX(), pickR[i].centerY())
            c.translate(x, y); c.scale(s / 100f, s / 100f)
            drawFace(c, i + 1, p)
            c.restore()
            if (selected) {
                stroke.color = Color.WHITE; stroke.strokeWidth = cs * 0.1f
                c.drawRoundRect(pickR[i].left - cs * 0.15f, pickR[i].top - cs * 0.15f, pickR[i].right + cs * 0.15f, pickR[i].bottom + cs * 0.15f, cs * 0.3f, cs * 0.3f, stroke)
            }
        }
        text.textSize = cs * 0.42f; text.color = 0xCCFFFFFF.toInt()
        c.drawText(if (usingKeys) "◀ ▶ choose · OK confirm · ▼ cancel" else "Tap a number · tap outside to cancel", l + pw / 2, t + ph * 0.92f, text)
    }

    private fun drawRings(c: Canvas, n: Long) {
        if (rings.isEmpty()) return
        rings.removeAll { n > it.start + it.dur }
        for (r in rings) {
            if (n < r.start) continue
            val f = (n - r.start).toFloat() / r.dur
            stroke.color = withAlpha(r.color, (230 * (1 - f)).toInt())
            stroke.strokeWidth = cs * 0.22f * (1 - f) + 1f
            c.drawCircle(r.x, r.y, r.maxR * (1 - (1 - f) * (1 - f)), stroke)
        }
    }

    private fun drawPopups(c: Canvas, n: Long) {
        if (popups.isEmpty()) return
        popups.removeAll { n > it.start + 1200 }
        for (pp in popups) {
            val f = (n - pp.start) / 1200f
            val y = pp.y - f * cs * 1.8f
            val a = if (f > 0.7f) (1 - (f - 0.7f) / 0.3f) else 1f
            text.textSize = cs * 0.75f * (if (f < 0.12f) 0.6f + f / 0.12f * 0.4f else 1f)
            text.color = Color.WHITE; text.alpha = (255 * a).toInt()
            text.setShadowLayer(cs * 0.15f, 0f, cs * 0.06f, withAlpha(pp.color, (255 * a).toInt()))
            c.drawText(pp.text, pp.x, y, text)
            text.clearShadowLayer(); text.alpha = 255
        }
    }

    private fun drawParticles(c: Canvas, dt: Float) {
        if (parts.isEmpty()) return
        val cap = if (lowFx) 180 else 420
        if (parts.size > cap) parts.subList(0, parts.size - cap).clear()
        val g = cs * 14f
        val it = parts.iterator()
        while (it.hasNext()) {
            val q = it.next()
            q.life -= dt
            if (q.life <= 0f) { it.remove(); continue }
            val lf = q.life / q.maxLife
            when (q.kind) {
                PK.SPARK, PK.SHARD -> q.vy += g * dt
                PK.CONF -> { q.vy += g * dt * 0.3f; q.vx *= 0.99f }
                PK.SMOKE -> { q.size += cs * 0.8f * dt; q.vx *= 0.96f }
                PK.FLAME -> { q.size *= (1f - 1.2f * dt); q.vx *= 0.95f }
            }
            q.x += q.vx * dt; q.y += q.vy * dt; q.rot += q.vr * dt
            when (q.kind) {
                PK.FLAME -> {
                    spr(c, Art.fxSprite(if (lf > 0.6f) 0 else if (lf > 0.3f) 1 else 2), q.x, q.y, q.size * 2.4f, (255 * min(1f, lf * 1.6f)).toInt(), true)
                }
                PK.SMOKE -> {
                    spr(c, Art.fxSprite(if (Color.red(q.color) > 150) 4 else 5), q.x, q.y, q.size * 2.2f, (235 * lf).toInt(), false)
                }
                PK.CONF -> {
                    fill.color = withAlpha(q.color, (255 * min(1f, q.life * 2f)).toInt())
                    c.save(); c.rotate(q.rot, q.x, q.y)
                    c.drawRect(q.x - q.size, q.y - q.size * 0.5f, q.x + q.size, q.y + q.size * 0.5f, fill)
                    c.restore()
                }
                PK.SHARD -> {
                    fill.color = withAlpha(q.color, (255 * lf).toInt())
                    c.save(); c.rotate(q.rot, q.x, q.y)
                    c.drawRect(q.x - q.size * 0.35f, q.y - q.size, q.x + q.size * 0.35f, q.y + q.size, fill)
                    c.restore()
                }
                PK.SPARK -> {
                    // a bright streak along the direction of travel
                    stroke.color = withAlpha(q.color, (255 * min(1f, lf * 1.5f)).toInt()); stroke.strokeWidth = q.size * 1.3f
                    c.drawLine(q.x, q.y, q.x - q.vx * 0.035f, q.y - q.vy * 0.035f, stroke)
                }
            }
        }
    }

    private val HOLD = 700L
    private val RET = 300L

    private fun diceAway(n: Long): Boolean {
        if (instantRoll || phase == Phase.OVER) return false
        if (phase == Phase.ROLLING) return true
        return landTime != 0L && n - landTime < HOLD + RET
    }

    /** The dice jumps out of the player's box, tumbles on the middle of the board, shows the result, then flies back. */
    private fun drawFlyingDice(c: Canvas, n: Long) {
        if (!diceAway(n)) return
        val p = rollPlayer
        val from = boxCenter(p); val mid = boardCenter()
        val h0 = B * 0.31f; val h1 = cs * 1.35f
        val x: Float; val y: Float; val h: Float; var jump = 0f
        var R = diceFinal
        if (phase == Phase.ROLLING) {
            val f = ((n - rollStart).toFloat() / rollDur).coerceIn(0f, 1f)
            val go = 1f - (1f - min(1f, f / 0.35f)).pow(3)
            x = from.x + (mid.x - from.x) * go
            y = from.y + (mid.y - from.y) * go - sin(go * PI).toFloat() * cs * 1.6f
            h = h0 + (h1 - h0) * go
            val ease = 1.0 - (1.0 - f).pow(3)
            R = M3.mul(M3.axis(spinAxis, spinTotal * (1.0 - ease)), diceFinal)
            jump = abs(sin(f * PI * 3)).toFloat() * (1f - f).pow(1.4f) * cs * 1.7f * go
        } else {
            val e = n - landTime
            if (e < HOLD) {
                x = mid.x; y = mid.y
                h = h1 * (1f + (if (e < 220) 0.16f * sin(e / 220f * PI).toFloat() else 0f))
                val a = if (e > HOLD - 200) (HOLD - e) / 200f else 1f
                fill.shader = null
                fill.color = withAlpha(PCOLORS[p], (70 * a).toInt()); c.drawCircle(x, y, h * 2.3f, fill)
                fill.color = withAlpha(Color.WHITE, (60 * a).toInt()); c.drawCircle(x, y, h * 1.75f, fill)
            } else {
                val t = ((e - HOLD).toFloat() / RET).coerceIn(0f, 1f)
                val back = t * t
                x = mid.x + (from.x - mid.x) * back
                y = mid.y + (from.y - mid.y) * back - sin(back * PI).toFloat() * cs
                h = h1 + (h0 - h1) * back
            }
        }
        drawDice3D(c, x, y, h, R, p, jump)
    }

    private fun drawSlashes(c: Canvas, n: Long) {
        if (slashes.isEmpty()) return
        slashes.removeAll { n > it.start + 420 }
        for (sl in slashes) {
            val f = (n - sl.start) / 420f
            val grow = min(1f, f / 0.3f)
            val len = cs * 1.5f * grow
            stroke.color = withAlpha(sl.color, (255 * (1f - f)).toInt())
            stroke.strokeWidth = cs * 0.2f * (1f - f) + 1f
            c.drawLine(sl.x - len, sl.y - len, sl.x + len, sl.y + len, stroke)
            c.drawLine(sl.x + len, sl.y - len, sl.x - len, sl.y + len, stroke)
        }
    }

    /** Twinkling stars over the board and a breathing halo round the home centre in the current player's colour. */
    private fun drawAmbient(c: Canvas, n: Long, pulse: Float) {
        if (lowFx) return
        fill.shader = null
        val mx = bx + bs / 2; val my = by + bs / 2
        if (phase != Phase.OVER) {
            stroke.color = withAlpha(PCOLORS[game.current], (70 + 110 * pulse).toInt())
            stroke.strokeWidth = cs * (0.1f + 0.08f * pulse)
            c.drawCircle(mx, my, (if (polar) R0 + cs * 0.8f else cs * 2.25f) + cs * 0.12f * pulse, stroke)
        }
        for (i in 0 until 14) {
            val ph = (n / 900.0 + i * 1.7) % (2 * PI)
            val a = sin(ph).toFloat()
            if (a <= 0f) continue
            val cycle = (n / 900.0 + i * 1.7) / (2 * PI)
            val seed = i * 7919 + cycle.toInt() * 104729
            val x = bx + ((seed * 31 % 1000 + 1000) % 1000) / 1000f * bs
            val y = by + ((seed * 17 % 1000 + 1000) % 1000) / 1000f * bs
            val sz = cs * 0.22f * a
            fill.color = withAlpha(Color.WHITE, (200 * a).toInt())
            c.drawRect(x - sz, y - sz * 0.14f, x + sz, y + sz * 0.14f, fill)
            c.drawRect(x - sz * 0.14f, y - sz, x + sz * 0.14f, y + sz, fill)
        }
    }

    /** A soft light band sweeps across the board every few seconds. */
    private fun drawShine(c: Canvas, n: Long) {
        if (lowFx) return
        if (shineStart == 0L || n - shineStart > 7000) shineStart = n
        val f = (n - shineStart) / 1100f
        if (f > 1f) return
        c.save()
        c.clipRect(bx, by, bx + bs, by + bs)
        val x = bx - bs * 0.4f + f * bs * 1.6f
        val path = Path().apply { moveTo(x, by); lineTo(x + bs * 0.16f, by); lineTo(x - bs * 0.14f, by + bs); lineTo(x - bs * 0.3f, by + bs); close() }
        fill.shader = null
        fill.color = withAlpha(Color.WHITE, (38 * sin(f * PI)).toInt())
        c.drawPath(path, fill)
        c.restore()
    }

    private fun drawEmotes(c: Canvas, n: Long) {
        for (p in 0 until np) {
            val em = emoteOf[p] ?: continue
            if (n < em.start) continue
            val el = n - em.start
            val dur = 2000L
            if (el > dur) { emoteOf[p] = null; continue }
            val f = el.toFloat() / dur
            val pop = if (el < 260) (el / 260f).let { it * it * (3 - 2 * it) } * (1f + 0.35f * sin(el / 260f * PI).toFloat()) else 1f
            val a = if (f > 0.8f) (1f - f) / 0.2f else 1f
            val r = boxR[p]
            val left = r.centerX() < vw / 2
            val rad = B * 0.36f * pop
            val cx = if (polar) (if (left) r.right - B * 0.02f else r.left + B * 0.02f) else if (left) r.right + B * 0.5f else r.left - B * 0.5f
            val cy = r.centerY() - (if (polar) B * 0.55f else B * 0.12f) - (if (f > 0.8f) (f - 0.8f) / 0.2f * B * 0.3f else 0f) + sin(el / 180.0).toFloat() * B * 0.025f
            c.save()
            c.rotate(sin(el / 130.0).toFloat() * 7f * (1f - f), cx, cy)
            fill.shader = null
            fill.color = withAlpha(Color.BLACK, (60 * a).toInt()); c.drawCircle(cx, cy + rad * 0.12f, rad, fill)
            // tail towards the box
            val tx = if (left) cx - rad * 1.25f else cx + rad * 1.25f
            val tail = Path().apply { moveTo(tx, cy + rad * 0.45f); lineTo(cx, cy - rad * 0.2f); lineTo(cx, cy + rad * 0.6f); close() }
            fill.color = withAlpha(Color.WHITE, (255 * a).toInt())
            c.drawPath(tail, fill)
            c.drawCircle(cx, cy, rad, fill)
            stroke.color = withAlpha(PCOLORS[p], (255 * a).toInt()); stroke.strokeWidth = rad * 0.13f
            c.drawCircle(cx, cy, rad, stroke)
            emoji.textSize = rad * 1.25f; emoji.alpha = (255 * a).toInt()
            c.drawText(em.icon, cx, cy + rad * 0.45f, emoji)
            emoji.alpha = 255
            c.restore()
        }
    }

    /** Big dice face in the middle of the board so everyone sees the roll. */
    private fun drawCenterResult(c: Canvas, n: Long) {
        if (showFace !in 1..6) return
        val el = n - showStart
        val dur = 1300L
        if (el > dur) return
        val pop = when {
            el < 160 -> 0.3f + 0.85f * (el / 160f)
            el < 300 -> 1.15f - 0.15f * ((el - 160) / 140f)
            else -> 1f
        }
        val alpha = if (el > dur - 300) (dur - el) / 300f else 1f
        val size = cs * 2.4f * pop
        val cx = bx + bs / 2; val cy = by + bs / 2
        val p = game.current
        c.saveLayerAlpha(cx - size, cy - size, cx + size, cy + size, (255 * alpha).toInt())
        fill.color = withAlpha(PCOLORS[p], 110)
        c.drawCircle(cx, cy, size * 0.85f, fill)
        fill.color = 0x55000000
        c.drawRoundRect(cx - size / 2, cy - size / 2 + size * 0.07f, cx + size / 2, cy + size / 2 + size * 0.07f, size * 0.18f, size * 0.18f, fill)
        c.save()
        c.translate(cx - size / 2, cy - size / 2); c.scale(size / 100f, size / 100f)
        drawFace(c, showFace, p)
        c.restore()
        stroke.color = PCOLORS[p]; stroke.strokeWidth = size * 0.05f
        c.drawRoundRect(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2, size * 0.28f, size * 0.28f, stroke)
        c.restore()
    }

    private fun drawTimer(c: Canvas, n: Long) {
        if (!Mode.timed(game.mode)) return
        val secs = ((game.timeLeft + 999) / 1000).toInt()
        val low = secs <= 10 && phase != Phase.OVER
        val k = if (low) 1f + 0.1f * abs(sin(n / 160.0)).toFloat() else 1f
        val w = B * 0.48f * k; val h = B * 0.25f * k
        // top-left corner, opposite the pause button
        val cx = B * 0.62f; val cy = pauseR.centerY().coerceAtLeast(B * 0.36f)
        fill.shader = null
        fill.color = 0x55000000
        c.drawRoundRect(cx - w, cy - h + B * 0.04f, cx + w, cy + h + B * 0.04f, h, h, fill)
        fill.color = if (low) 0xFFE53935.toInt() else 0xFF2A2C7A.toInt()
        c.drawRoundRect(cx - w, cy - h, cx + w, cy + h, h, h, fill)
        stroke.color = Color.WHITE; stroke.strokeWidth = B * 0.03f
        c.drawRoundRect(cx - w, cy - h, cx + w, cy + h, h, h, stroke)
        text.textSize = h * 1.3f; text.color = Color.WHITE
        c.drawText("%d:%02d".format(secs / 60, secs % 60), cx, cy + h * 0.46f, text)
    }

    /** Event banner: a colour streak across the board with outlined text. */
    private fun drawMessage(c: Canvas, n: Long) {
        val m = msg ?: return
        val el = n - msgStart
        val dur = 1700L
        if (el > dur) { msg = null; return }
        val f = el.toFloat() / dur
        val alpha = if (f > 0.78f) (1 - (f - 0.78f) / 0.22f) else 1f
        val open = if (el < 180) (el / 180f).let { it * (2 - it) } else 1f
        val pop = if (el < 240) 0.7f + 0.3f * (el / 240f) + 0.14f * sin(el / 240f * PI).toFloat() else 1f
        val cx = bx + bs / 2; val cy = by + bs / 2 + cs * 2.7f
        val hh = cs * 0.95f * open
        val l = bx - cs * 0.2f; val r = bx + bs + cs * 0.2f
        val a = (235 * alpha).toInt()
        val dark = darken(msgColor, 0.6f)
        fill.color = Color.WHITE
        fill.shader = LinearGradient(l, 0f, r, 0f, intArrayOf(withAlpha(dark, 0), withAlpha(dark, a), withAlpha(dark, a), withAlpha(dark, 0)),
            floatArrayOf(0f, 0.18f, 0.82f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(l, cy - hh, r, cy + hh, fill)
        fill.shader = LinearGradient(l, 0f, r, 0f, intArrayOf(withAlpha(msgColor, 0), withAlpha(msgColor, a), withAlpha(msgColor, a), withAlpha(msgColor, 0)),
            floatArrayOf(0f, 0.25f, 0.75f, 1f), Shader.TileMode.CLAMP)
        val lh = cs * 0.09f
        c.drawRect(l, cy - hh - lh, r, cy - hh, fill)
        c.drawRect(l, cy + hh, r, cy + hh + lh, fill)
        fill.shader = null
        text.textSize = cs * 0.9f
        val tw = text.measureText(m)
        val maxW = bs * 0.86f
        if (tw > maxW) text.textSize *= maxW / tw
        c.save(); c.scale(pop, pop, cx, cy)
        val ty = cy + text.textSize * 0.35f
        text.style = Paint.Style.STROKE; text.strokeWidth = text.textSize * 0.16f; text.strokeJoin = Paint.Join.ROUND
        text.color = withAlpha(0xFF14123A.toInt(), (255 * alpha).toInt())
        c.drawText(m, cx, ty, text)
        text.style = Paint.Style.FILL
        text.color = withAlpha(Color.WHITE, (255 * alpha).toInt())
        c.drawText(m, cx, ty, text)
        text.color = Color.WHITE
        c.restore()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        dispose()
    }
}
