package com.dipesh.weludo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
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
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

val PCOLORS = intArrayOf(0xFFE53935.toInt(), 0xFF43A047.toInt(), 0xFFFBC02D.toInt(), 0xFF1E88E5.toInt())
val PLIGHT = intArrayOf(0xFFFFCDD2.toInt(), 0xFFC8E6C9.toInt(), 0xFFFFF59D.toInt(), 0xFFBBDEFB.toInt())
val PDARK = intArrayOf(0xFFB71C1C.toInt(), 0xFF1B5E20.toInt(), 0xFFE65100.toInt(), 0xFF0D47A1.toInt())
val PNAMES = arrayOf("Red", "Green", "Yellow", "Blue")

fun ordinal(n: Int) = when (n) { 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "${n}th" }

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
    private val instantRoll: Boolean
) : View(ctx) {

    enum class Phase { ROLL, ROLLING, CHOOSE, MOVING, BUSY, OVER }

    var phase = Phase.BUSY
        private set

    /** The only source of dice values: cryptographically secure, unbiased, same for humans and bots. */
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

    private fun spd(ms: Long) = max(0L, (ms * speed).toLong())
    private fun after(ms: Long, f: () -> Unit) {
        val g = gen
        handler.postDelayed({ if (g == gen) { if (paused) pending += f else f() } }, spd(ms))
    }

    fun dispose() { gen++; handler.removeCallbacksAndMessages(null); pending.clear() }

    // ---------- layout ----------
    private var bx = 0f; private var by = 0f; private var bs = 0f; private var cs = 0f
    private var vw = 0f; private var vh = 0f
    private val panels = Array(4) { RectF() }
    private val diceR = Array(4) { RectF() }
    private val pauseR = RectF()
    private var cache: Bitmap? = null
    private var bgShader: Shader? = null
    private val YARD = arrayOf(intArrayOf(0, 0), intArrayOf(9, 0), intArrayOf(9, 9), intArrayOf(0, 9))

    // ---------- state for animation ----------
    private var moves: List<Int> = emptyList()
    private var sel = 0
    private var usingKeys = false
    private var diceFace = 6
    private var rollStart = 0L
    private var rollDur = 1L
    private var visFace = 1
    private var visTick = -1L
    private var landTime = 0L

    private class Hop(val p: Int, val t: Int, val pts: List<PointF>, val start: Long, val stepMs: Long) { var landed = 0 }
    private var hop: Hop? = null

    private class Fly(val p: Int, val t: Int, val from: PointF, val to: PointF, val start: Long, val dur: Long)
    private val flies = ArrayList<Fly>()

    private class Particle(var x: Float, var y: Float, var vx: Float, var vy: Float, val color: Int, var rot: Float, val vr: Float, var life: Float, val size: Float, val rect: Boolean)
    private val parts = ArrayList<Particle>()
    private var lastFrame = 0L

    private var msg: String? = null
    private var msgColor = Color.WHITE
    private var msgStart = 0L

    private val drawn = arrayOfNulls<PointF>(16)

    // ---------- paints ----------
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    private fun now() = SystemClock.uptimeMillis()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        vw = w.toFloat(); vh = h.toFloat()
        val W = vw; val H = vh
        val landscape = W > H * 1.1f
        val m = min(W, H) * 0.025f
        if (landscape) {
            bs = min(H - 2 * m, W * 0.6f)
            bx = (W - bs) / 2; by = (H - bs) / 2
            val pw = bx - 2 * m
            val ph = min(bs * 0.4f, pw * 0.85f)
            panels[0].set(m, by, m + pw, by + ph)
            panels[3].set(m, by + bs - ph, m + pw, by + bs)
            panels[1].set(W - m - pw, by, W - m, by + ph)
            panels[2].set(W - m - pw, by + bs - ph, W - m, by + bs)
            val ps = min(pw * 0.3f, bs * 0.1f)
            pauseR.set(m + pw / 2 - ps / 2, H / 2 - ps / 2, m + pw / 2 + ps / 2, H / 2 + ps / 2)
        } else {
            bs = min(W - 2 * m, H * 0.64f)
            bx = (W - bs) / 2; by = (H - bs) / 2
            val ph = min(by - 2 * m, bs * 0.3f)
            val pw = bs * 0.42f
            panels[0].set(bx, by - m - ph, bx + pw, by - m)
            panels[1].set(bx + bs - pw, by - m - ph, bx + bs, by - m)
            panels[3].set(bx, by + bs + m, bx + pw, by + bs + m + ph)
            panels[2].set(bx + bs - pw, by + bs + m, bx + bs, by + bs + m + ph)
            val ps = min(ph * 0.45f, bs * 0.1f)
            pauseR.set(W / 2 - ps / 2, by - m - ph / 2 - ps / 2, W / 2 + ps / 2, by - m - ph / 2 + ps / 2)
        }
        cs = bs / 15f
        for (p in 0..3) {
            val r = panels[p]
            val d = min(r.height() * 0.58f, r.width() * 0.4f)
            val left = p == 0 || p == 3
            val dx = if (left) r.right - r.width() * 0.07f - d else r.left + r.width() * 0.07f
            diceR[p].set(dx, r.centerY() - d / 2, dx + d, r.centerY() + d / 2)
        }
        bgShader = RadialGradient(W / 2, H / 2, max(W, H) * 0.75f,
            intArrayOf(0xFF2A3166.toInt(), 0xFF141833.toInt(), 0xFF0A0C1C.toInt()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        buildCache()
    }

    // ---------- geometry helpers ----------
    private fun cellCenter(c: IntArray) = PointF(bx + (c[0] + 0.5f) * cs, by + (c[1] + 0.5f) * cs)
    private fun yardSlot(p: Int, t: Int): PointF {
        val o = YARD[p]
        return PointF(bx + (o[0] + 2f + (t % 2) * 2f) * cs, by + (o[1] + 2f + (t / 2) * 2f) * cs)
    }
    private fun finishSpot(p: Int): PointF = when (p) {
        0 -> PointF(bx + 6.55f * cs, by + 7.5f * cs)
        1 -> PointF(bx + 7.5f * cs, by + 6.55f * cs)
        2 -> PointF(bx + 8.45f * cs, by + 7.5f * cs)
        else -> PointF(bx + 7.5f * cs, by + 8.45f * cs)
    }
    private fun posOf(p: Int, rel: Int, t: Int): PointF = when {
        rel < 0 -> yardSlot(p, t)
        rel >= Board.FINISH -> finishSpot(p)
        else -> cellCenter(Board.cell(p, rel))
    }

    // ---------- turn flow ----------
    fun start() {
        if (game.over) return
        startTurn()
    }

    private fun isHumanTurn() = game.types[game.current] == PType.HUMAN

    private fun startTurn() {
        phase = Phase.ROLL
        host.onSave(game)
        if (!isHumanTurn()) after(500) { roll() } else sound.play("turn", 1f, 0.5f)
        invalidate()
    }

    fun shakeRoll() { if (isHumanTurn() && phase == Phase.ROLL && !paused) roll() }

    private fun roll() {
        if (phase != Phase.ROLL || paused) return
        phase = Phase.ROLLING
        val d = rng.nextInt(6) + 1
        val ms = if (instantRoll) 120L else 700L
        rollStart = now(); rollDur = max(1L, spd(ms))
        sound.play("dice", if (instantRoll) 1.6f else 1f)
        after(ms) { onRolled(d) }
        invalidate()
    }

    private fun onRolled(d: Int) {
        val p = game.current
        game.dice = d
        diceFace = d
        landTime = now()
        host.onRoll(d)
        if (d == 6) { game.sixRun++; sound.play("six", 1f, 0.7f) }
        if (game.threeSixes && game.sixRun >= 3) {
            game.sixRun = 0
            message("Three 6s! Turn lost", 0xFFFF7043.toInt())
            sound.play("bust")
            phase = Phase.BUSY
            after(1200) { endTurn(false) }
            return
        }
        val legal = game.legalMoves(p, d)
        if (legal.isEmpty()) {
            phase = Phase.BUSY
            if (isHumanTurn()) message("No moves", Color.WHITE)
            after(if (isHumanTurn()) 900 else 500) { endTurn(d == 6) }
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

    private fun move(t: Int) {
        if (phase != Phase.CHOOSE && phase != Phase.BUSY) return
        phase = Phase.MOVING
        val p = game.current
        val d = game.dice
        val from = game.pos[p][t]
        val pts = ArrayList<PointF>()
        val step: Long
        if (from == -1) {
            pts += yardSlot(p, t); pts += posOf(p, 0, t); step = 320
            sound.play("enter")
        } else {
            pts += posOf(p, from, t)
            for (r in from + 1..from + d) pts += posOf(p, r, t)
            step = 150
        }
        hop = Hop(p, t, pts, now(), max(1L, spd(step)))
        after(step * (pts.size - 1) + 40) { finishMove(p, t, d) }
        invalidate()
    }

    private fun finishMove(p: Int, t: Int, d: Int) {
        val res = game.apply(p, t, d)
        hop = null
        var wait = 200L
        if (res.captured.isNotEmpty()) {
            val n = now()
            for (cap in res.captured) {
                flies += Fly(cap[0], cap[1], posOf(cap[0], cap[2], cap[1]), yardSlot(cap[0], cap[1]), n, max(1L, spd(550)))
            }
            val victim = res.captured[0][0]
            sound.play("capture")
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            message("${PNAMES[p]} cut ${PNAMES[victim]}!", PCOLORS[p])
            burst(posOf(p, game.pos[p][t], t), PCOLORS[victim], 26)
            wait = 750
        }
        if (res.reachedHome) {
            sound.play("home")
            burst(finishSpot(p), PCOLORS[p], 34)
            wait = max(wait, 500)
        }
        if (res.playerFinished) {
            message("${PNAMES[p]} finished ${ordinal(game.ranking.size)}!", PCOLORS[p])
            sound.play("win")
            confetti()
            wait = 1400
        }
        val rem = game.remaining()
        if (rem.size <= 1) {
            for (r in rem) if (r !in game.ranking) game.ranking += r
            game.over = true
            phase = Phase.OVER
            host.onSave(null)
            if (!res.playerFinished) { sound.play("win"); confetti() }
            after(2000) { host.onGameOver(game) }
            invalidate()
            return
        }
        val extra = !res.playerFinished && (d == 6 || res.captured.isNotEmpty() || res.reachedHome)
        if (extra && d != 6 && res.captured.isEmpty() && res.reachedHome && !res.playerFinished) message("Home! Bonus roll", PCOLORS[p])
        phase = Phase.BUSY
        after(wait) { endTurn(extra) }
        invalidate()
    }

    private fun endTurn(extra: Boolean) {
        if (!extra) { game.sixRun = 0; game.nextPlayer() } else if (game.dice != 6) game.sixRun = 0
        startTurn()
    }

    // ---------- effects ----------
    private fun message(s: String, color: Int) { msg = s; msgColor = color; msgStart = now() }

    private fun burst(at: PointF, color: Int, n: Int) {
        repeat(n) {
            val a = vis.nextFloat() * 2 * PI.toFloat()
            val v = cs * (3f + vis.nextFloat() * 6f)
            parts += Particle(at.x, at.y, cos(a) * v, sin(a) * v - cs * 3f, if (vis.nextInt(3) == 0) Color.WHITE else color,
                vis.nextFloat() * 360f, (vis.nextFloat() - 0.5f) * 720f, 0.9f + vis.nextFloat() * 0.5f, cs * (0.12f + vis.nextFloat() * 0.12f), false)
        }
    }

    private fun confetti() {
        repeat(140) {
            val c = PCOLORS[vis.nextInt(4)]
            parts += Particle(bx + vis.nextFloat() * bs, by - cs * (1f + vis.nextFloat() * 4f), (vis.nextFloat() - 0.5f) * cs * 4f,
                cs * (2f + vis.nextFloat() * 5f), if (vis.nextInt(5) == 0) Color.WHITE else c, vis.nextFloat() * 360f,
                (vis.nextFloat() - 0.5f) * 900f, 2.4f + vis.nextFloat() * 1.2f, cs * (0.18f + vis.nextFloat() * 0.15f), true)
        }
    }

    // ---------- input ----------
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_UP) return true
        usingKeys = false
        val x = e.x; val y = e.y
        if (pauseR.contains(x, y)) { sound.play("click"); host.onPauseRequested(); return true }
        if (paused || !isHumanTurn()) return true
        val p = game.current
        if (phase == Phase.ROLL) {
            val r = RectF(panels[p]); r.inset(-cs * 0.5f, -cs * 0.5f)
            if (r.contains(x, y)) roll()
        } else if (phase == Phase.CHOOSE) {
            var best = -1
            var bd = Float.MAX_VALUE
            for (t in game.legalMoves(p, game.dice)) {
                val pt = drawn[p * 4 + t] ?: continue
                val dd = hypot(pt.x - x, pt.y - y)
                if (dd < bd) { bd = dd; best = t }
            }
            if (best >= 0 && bd < cs * 1.2f) move(best)
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_SPACE -> {
                usingKeys = true
                if (!paused && isHumanTurn()) {
                    if (phase == Phase.ROLL) roll()
                    else if (phase == Phase.CHOOSE && moves.isNotEmpty()) move(moves[sel.coerceIn(0, moves.size - 1)])
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP -> {
                usingKeys = true
                if (phase == Phase.CHOOSE && moves.isNotEmpty()) { sel = (sel - 1 + moves.size) % moves.size; sound.play("click"); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> {
                usingKeys = true
                if (phase == Phase.CHOOSE && moves.isNotEmpty()) { sel = (sel + 1) % moves.size; sound.play("click"); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_BUTTON_START -> { host.onPauseRequested(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---------- static board ----------
    private fun buildCache() {
        val size = bs.toInt()
        if (size <= 0) return
        cache?.recycle()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val s = bs / 15f
        fun rc(c0: Float, r0: Float, c1: Float, r1: Float) = RectF(c0 * s, r0 * s, c1 * s, r1 * s)

        fill.shader = null
        fill.color = 0xFFFDFDFB.toInt()
        c.drawRoundRect(rc(0f, 0f, 15f, 15f), s * 0.45f, s * 0.45f, fill)

        // yards
        for (pl in 0..3) {
            val o = YARD[pl]
            val R = rc(o[0].toFloat(), o[1].toFloat(), o[0] + 6f, o[1] + 6f)
            fill.shader = LinearGradient(R.left, R.top, R.right, R.bottom, lighten(PCOLORS[pl], 0.18f), PCOLORS[pl], Shader.TileMode.CLAMP)
            c.drawRoundRect(R, s * 0.45f, s * 0.45f, fill)
            fill.shader = null
            val inner = rc(o[0] + 0.8f, o[1] + 0.8f, o[0] + 5.2f, o[1] + 5.2f)
            fill.color = 0x40000000
            c.drawRoundRect(RectF(inner.left, inner.top + s * 0.08f, inner.right, inner.bottom + s * 0.08f), s * 0.7f, s * 0.7f, fill)
            fill.color = Color.WHITE
            c.drawRoundRect(inner, s * 0.7f, s * 0.7f, fill)
            for (t in 0..3) {
                val x = (o[0] + 2f + (t % 2) * 2f) * s
                val y = (o[1] + 2f + (t / 2) * 2f) * s
                fill.color = PLIGHT[pl]
                c.drawCircle(x, y, s * 0.62f, fill)
                stroke.color = PCOLORS[pl]; stroke.strokeWidth = s * 0.09f
                c.drawCircle(x, y, s * 0.62f, stroke)
            }
        }
        // track
        for (i in 0..51) {
            val cc = Board.TRACK[i]
            fill.color = Color.WHITE
            c.drawRect(rc(cc[0].toFloat(), cc[1].toFloat(), cc[0] + 1f, cc[1] + 1f), fill)
        }
        for (pl in 0..3) {
            for (k in 1..5) {
                val cc = Board.homeCell(pl, k)
                fill.color = PCOLORS[pl]
                c.drawRect(rc(cc[0].toFloat(), cc[1].toFloat(), cc[0] + 1f, cc[1] + 1f), fill)
            }
            val sc = Board.TRACK[Board.START[pl]]
            fill.color = PCOLORS[pl]
            c.drawRect(rc(sc[0].toFloat(), sc[1].toFloat(), sc[0] + 1f, sc[1] + 1f), fill)
        }
        // grid lines
        stroke.color = 0xFF9EA3B0.toInt(); stroke.strokeWidth = s * 0.035f
        for (i in 0..51) { val cc = Board.TRACK[i]; c.drawRect(rc(cc[0].toFloat(), cc[1].toFloat(), cc[0] + 1f, cc[1] + 1f), stroke) }
        for (pl in 0..3) for (k in 1..5) { val cc = Board.homeCell(pl, k); c.drawRect(rc(cc[0].toFloat(), cc[1].toFloat(), cc[0] + 1f, cc[1] + 1f), stroke) }

        // stars and start markers
        if (game.safeStars) {
            for (pl in 0..3) {
                val sc = Board.TRACK[Board.START[pl]]
                drawStar(c, (sc[0] + 0.5f) * s, (sc[1] + 0.5f) * s, s * 0.36f, Color.WHITE, 0x55000000)
                val st = Board.TRACK[Board.STARS[pl]]
                drawStar(c, (st[0] + 0.5f) * s, (st[1] + 0.5f) * s, s * 0.36f, 0xFFCFD3DC.toInt(), 0xFF8A90A0.toInt())
            }
        }
        // entry arrows into each home column
        for (pl in 0..3) {
            val e = Board.cell(pl, 50)
            val cx = (e[0] + 0.5f) * s; val cy = (e[1] + 0.5f) * s
            val ang = when (pl) { 0 -> 0f; 1 -> 90f; 2 -> 180f; else -> 270f }
            c.save(); c.rotate(ang, cx, cy)
            val path = Path().apply {
                moveTo(cx + s * 0.32f, cy); lineTo(cx - s * 0.18f, cy - s * 0.28f); lineTo(cx - s * 0.18f, cy + s * 0.28f); close()
            }
            fill.color = PCOLORS[pl]; c.drawPath(path, fill)
            c.restore()
        }
        // center triangles
        val C = PointF(7.5f * s, 7.5f * s)
        val tri = arrayOf(
            floatArrayOf(6f, 6f, 6f, 9f), floatArrayOf(6f, 6f, 9f, 6f),
            floatArrayOf(9f, 6f, 9f, 9f), floatArrayOf(6f, 9f, 9f, 9f)
        )
        for (pl in 0..3) {
            val q = tri[pl]
            val path = Path().apply { moveTo(q[0] * s, q[1] * s); lineTo(q[2] * s, q[3] * s); lineTo(C.x, C.y); close() }
            fill.shader = RadialGradient(C.x, C.y, s * 2.2f, lighten(PCOLORS[pl], 0.25f), PCOLORS[pl], Shader.TileMode.CLAMP)
            c.drawPath(path, fill)
            fill.shader = null
            stroke.color = Color.WHITE; stroke.strokeWidth = s * 0.06f
            c.drawPath(path, stroke)
        }
        stroke.color = 0xFF2A3157.toInt(); stroke.strokeWidth = s * 0.12f
        c.drawRoundRect(rc(0.06f, 0.06f, 14.94f, 14.94f), s * 0.42f, s * 0.42f, stroke)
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
        val n = now()
        val dt = if (lastFrame == 0L) 0f else min(0.05f, (n - lastFrame) / 1000f)
        lastFrame = n
        val pulse = (sin(n / 1000.0 * 2 * PI * 1.1) * 0.5 + 0.5).toFloat()

        fill.shader = bgShader
        c.drawRect(0f, 0f, vw, vh, fill)
        fill.shader = null

        // board shadow + board
        fill.color = 0x66000000
        c.drawRoundRect(bx + cs * 0.1f, by + cs * 0.25f, bx + bs + cs * 0.1f, by + bs + cs * 0.35f, cs * 0.5f, cs * 0.5f, fill)
        cache?.let { c.drawBitmap(it, bx, by, null) }

        // glow around current player's yard
        if (phase != Phase.OVER) {
            val o = YARD[game.current]
            stroke.color = Color.WHITE; stroke.alpha = (90 + 140 * pulse).toInt()
            stroke.strokeWidth = cs * (0.12f + 0.1f * pulse)
            c.drawRoundRect(bx + o[0] * cs + cs * 0.15f, by + o[1] * cs + cs * 0.15f, bx + (o[0] + 6) * cs - cs * 0.15f,
                by + (o[1] + 6) * cs - cs * 0.15f, cs * 0.4f, cs * 0.4f, stroke)
            stroke.alpha = 255
        }

        drawTokens(c, n, pulse)
        for (p in 0..3) drawPanel(c, p, n, pulse)
        drawPause(c)
        drawParticles(c, dt)
        drawMessage(c, n)

        if (!paused) postInvalidateOnAnimation()
    }

    private fun drawTokens(c: Canvas, n: Long, pulse: Float) {
        val r = cs * 0.36f
        flies.removeAll { n > it.start + it.dur }
        val groups = LinkedHashMap<Long, MutableList<IntArray>>()
        val order = (0..3).map { (game.current + 1 + it) % 4 } // current player drawn last (on top)
        for (p in order) {
            if (!game.active(p)) continue
            for (t in 0..3) {
                drawn[p * 4 + t] = null
                val h = hop
                if (h != null && h.p == p && h.t == t) continue
                if (flies.any { it.p == p && it.t == t }) continue
                val rel = game.pos[p][t]
                val key = when {
                    rel < 0 -> 1000L + p * 10 + t
                    rel >= Board.FINISH -> 2000L + p
                    else -> { val cc = Board.cell(p, rel); (cc[0] * 100 + cc[1]).toLong() }
                }
                groups.getOrPut(key) { ArrayList() }.add(intArrayOf(p, t))
            }
        }
        val choosing = phase == Phase.CHOOSE
        val legal = if (choosing) game.legalMoves(game.current, game.dice).toSet() else emptySet()
        for ((key, list) in groups) {
            val cnt = list.size
            val finished = key in 2000L..2003L
            val scale = when { finished -> 0.55f; cnt == 1 -> 1f; cnt <= 3 -> 0.75f; else -> 0.62f }
            list.forEachIndexed { i, pt ->
                val p = pt[0]; val t = pt[1]
                val base = posOf(p, game.pos[p][t], t)
                var x = base.x; var y = base.y
                if (cnt > 1) {
                    val a = 2 * PI * i / cnt - PI / 2
                    val off = cs * (if (finished) 0.2f else 0.22f)
                    x += (cos(a) * off).toFloat(); y += (sin(a) * off).toFloat()
                }
                drawn[p * 4 + t] = PointF(x, y)
                val movable = choosing && p == game.current && t in legal
                val lift = if (movable) cs * 0.12f * pulse else 0f
                if (movable) {
                    stroke.color = Color.WHITE; stroke.alpha = (120 + 135 * pulse).toInt()
                    stroke.strokeWidth = cs * 0.08f
                    c.drawCircle(x, y, r * scale * (1.25f + 0.25f * pulse), stroke)
                    stroke.alpha = 255
                }
                drawToken(c, x, y, r * scale, p, lift)
            }
        }
        // selection arrow (keyboard / remote)
        if (choosing && moves.isNotEmpty() && (usingKeys || moves.size > 1) && isHumanTurn()) {
            val t = moves[sel.coerceIn(0, moves.size - 1)]
            val pt = drawn[game.current * 4 + t]
            if (pt != null && usingKeys) {
                val yy = pt.y - r * 2.1f - cs * 0.2f * pulse
                val path = Path().apply { moveTo(pt.x, yy + r * 0.7f); lineTo(pt.x - r * 0.55f, yy - r * 0.1f); lineTo(pt.x + r * 0.55f, yy - r * 0.1f); close() }
                fill.color = Color.WHITE; c.drawPath(path, fill)
                stroke.color = PDARK[game.current]; stroke.strokeWidth = cs * 0.06f; c.drawPath(path, stroke)
            }
        }
        // hopping token
        hop?.let { h ->
            val el = n - h.start
            val steps = h.pts.size - 1
            val k = min((el / h.stepMs).toInt(), steps)
            while (h.landed < k) {
                h.landed++
                if (h.pts.size > 2 || h.landed == steps) sound.play("step", 0.9f + 0.05f * h.landed, 0.8f)
            }
            if (k >= steps) {
                val e = h.pts[steps]; drawToken(c, e.x, e.y, r, h.p, 0f)
            } else {
                val f = (el % h.stepMs).toFloat() / h.stepMs
                val ef = f * f * (3 - 2 * f)
                val a = h.pts[k]; val b = h.pts[k + 1]
                val x = a.x + (b.x - a.x) * ef; val y = a.y + (b.y - a.y) * ef
                val lift = sin(f * PI).toFloat() * cs * (if (steps == 1 && h.pts.size == 2) 1.2f else 0.55f)
                drawToken(c, x, y, r * (1f + 0.15f * sin(f * PI).toFloat()), h.p, lift)
            }
        }
        // captured tokens flying home
        for (fl in flies) {
            val f = ((n - fl.start).toFloat() / fl.dur).coerceIn(0f, 1f)
            val ef = 1 - (1 - f) * (1 - f)
            val x = fl.from.x + (fl.to.x - fl.from.x) * ef
            val y = fl.from.y + (fl.to.y - fl.from.y) * ef
            c.save(); c.rotate(f * 720f, x, y - sin(f * PI).toFloat() * cs * 1.5f)
            drawToken(c, x, y, r, fl.p, sin(f * PI).toFloat() * cs * 1.5f)
            c.restore()
        }
    }

    private fun drawToken(c: Canvas, x: Float, y: Float, r: Float, p: Int, lift: Float) {
        fill.shader = null
        fill.color = 0x55000000
        val sh = 1f - min(0.5f, lift / (cs * 2f))
        c.drawOval(x - r * 0.9f * sh, y + r * 0.45f, x + r * 0.9f * sh, y + r * 0.95f, fill)
        val ty = y - lift - r * 0.2f
        fill.shader = RadialGradient(x - r * 0.35f, ty - r * 0.4f, r * 1.4f,
            intArrayOf(lighten(PCOLORS[p], 0.45f), PCOLORS[p], PDARK[p]), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, ty, r, fill)
        fill.shader = null
        stroke.color = Color.WHITE; stroke.strokeWidth = r * 0.16f
        c.drawCircle(x, ty, r * 0.92f, stroke)
        fill.color = Color.WHITE
        c.drawCircle(x, ty, r * 0.42f, fill)
        fill.color = PDARK[p]
        c.drawCircle(x, ty, r * 0.26f, fill)
        fill.color = 0x88FFFFFF.toInt()
        c.drawCircle(x - r * 0.38f, ty - r * 0.42f, r * 0.16f, fill)
    }

    private fun drawPanel(c: Canvas, p: Int, n: Long, pulse: Float) {
        val r = panels[p]
        if (r.width() <= 0f) return
        val rad = r.height() * 0.16f
        if (!game.active(p)) {
            stroke.color = 0x22FFFFFF; stroke.strokeWidth = cs * 0.05f
            c.drawRoundRect(r, rad, rad, stroke)
            return
        }
        val cur = p == game.current && phase != Phase.OVER
        fill.shader = LinearGradient(r.left, r.top, r.right, r.bottom,
            if (cur) (PCOLORS[p] and 0x00FFFFFF) or 0x55000000 else 0x22FFFFFF, 0x14FFFFFF, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, rad, rad, fill)
        fill.shader = null
        if (cur) {
            stroke.color = PCOLORS[p]; stroke.alpha = (160 + 95 * pulse).toInt(); stroke.strokeWidth = cs * (0.1f + 0.06f * pulse)
            c.drawRoundRect(r, rad, rad, stroke); stroke.alpha = 255
        }
        val left = p == 0 || p == 3
        val d = diceR[p]
        val infoL = if (left) r.left else d.right
        val infoR = if (left) d.left else r.right
        val ix = (infoL + infoR) / 2
        val iw = infoR - infoL
        val h = r.height()
        val av = min(h * 0.19f, iw * 0.25f)
        val ay = r.top + h * 0.3f
        fill.shader = RadialGradient(ix - av * 0.3f, ay - av * 0.3f, av * 1.4f, lighten(PCOLORS[p], 0.4f), PCOLORS[p], Shader.TileMode.CLAMP)
        c.drawCircle(ix, ay, av, fill)
        fill.shader = null
        stroke.color = Color.WHITE; stroke.strokeWidth = av * 0.1f
        c.drawCircle(ix, ay, av, stroke)
        text.textSize = av * 1.05f
        text.color = Color.WHITE
        c.drawText(if (game.types[p] == PType.BOT) "🤖" else "🙂", ix, ay + text.textSize * 0.36f, text)

        text.textSize = min(h * 0.14f, iw * 0.2f)
        text.color = Color.WHITE
        val label = if (game.types[p] == PType.BOT) "${PNAMES[p]} · CPU" else PNAMES[p]
        val ts = text.textSize
        while (text.measureText(label) > iw * 0.92f && text.textSize > 8f) text.textSize *= 0.9f
        c.drawText(label, ix, r.top + h * 0.66f, text)
        text.textSize = ts

        val rank = game.ranking.indexOf(p)
        if (rank >= 0) {
            text.textSize = h * 0.13f
            text.color = 0xFFFFD54F.toInt()
            c.drawText("🏆 ${ordinal(rank + 1)}", ix, r.top + h * 0.88f, text)
        } else {
            val bw = iw * 0.66f; val bh = h * 0.07f; val byy = r.top + h * 0.79f
            fill.color = 0x33FFFFFF
            c.drawRoundRect(ix - bw / 2, byy, ix + bw / 2, byy + bh, bh / 2, bh / 2, fill)
            fill.color = PCOLORS[p]
            val pr = game.progress(p) / 100f
            if (pr > 0f) c.drawRoundRect(ix - bw / 2, byy, ix - bw / 2 + bw * pr, byy + bh, bh / 2, bh / 2, fill)
            text.textSize = h * 0.1f; text.color = 0xCCFFFFFF.toInt()
            c.drawText("${game.progress(p)}%", ix, byy + bh + h * 0.12f, text)
        }

        // dice
        if (cur) {
            var face = diceFace
            var angle = 0f
            var scale = 1f
            var jump = 0f
            if (phase == Phase.ROLLING) {
                val f = ((n - rollStart).toFloat() / rollDur).coerceIn(0f, 1f)
                val tick = (n - rollStart) / 65
                if (tick != visTick) { visTick = tick; visFace = vis.nextInt(6) + 1 }
                face = visFace
                angle = (1 - f) * (1 - f) * 900f
                scale = 1f + 0.22f * sin(f * PI).toFloat()
                jump = sin(f * PI * 2).let { if (it > 0) it else -it * 0.4f }.toFloat() * d.height() * 0.25f
            } else if (phase == Phase.ROLL && isHumanTurn()) {
                scale = 1f + 0.07f * pulse
                stroke.color = PCOLORS[p]; stroke.alpha = (90 + 160 * pulse).toInt(); stroke.strokeWidth = d.width() * 0.07f
                val g = d.width() * (0.1f + 0.08f * pulse)
                c.drawRoundRect(d.left - g, d.top - g, d.right + g, d.bottom + g, d.width() * 0.3f, d.width() * 0.3f, stroke)
                stroke.alpha = 255
            } else if (phase != Phase.ROLL) {
                val since = n - landTime
                if (since < 250) scale = 1f + 0.18f * sin(since / 250f * PI).toFloat()
            }
            if (phase == Phase.ROLL && !isHumanTurn()) face = diceFace
            drawDice(c, d, face, p, angle, scale, jump)
            if (phase == Phase.ROLL && isHumanTurn()) {
                text.textSize = d.height() * 0.17f; text.color = Color.WHITE
                c.drawText(if (usingKeys) "PRESS OK" else "TAP", d.centerX(), d.bottom + d.height() * 0.3f, text)
            }
        } else {
            stroke.color = 0x22FFFFFF; stroke.strokeWidth = d.width() * 0.04f
            c.drawRoundRect(d, d.width() * 0.2f, d.width() * 0.2f, stroke)
        }
    }

    private fun drawDice(c: Canvas, r: RectF, face: Int, p: Int, angle: Float, scale: Float, jump: Float) {
        val s = r.width()
        c.save()
        c.translate(0f, -jump)
        c.rotate(angle, r.centerX(), r.centerY())
        c.scale(scale, scale, r.centerX(), r.centerY())
        fill.shader = null
        fill.color = 0x66000000
        c.drawRoundRect(r.left + s * 0.04f, r.top + s * 0.08f, r.right + s * 0.04f, r.bottom + s * 0.08f, s * 0.2f, s * 0.2f, fill)
        fill.shader = LinearGradient(r.left, r.top, r.right, r.bottom, Color.WHITE, 0xFFD9DCE4.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(r, s * 0.2f, s * 0.2f, fill)
        fill.shader = null
        stroke.color = PCOLORS[p]; stroke.strokeWidth = s * 0.06f
        c.drawRoundRect(r.left + s * 0.03f, r.top + s * 0.03f, r.right - s * 0.03f, r.bottom - s * 0.03f, s * 0.18f, s * 0.18f, stroke)
        val pips = when (face) {
            1 -> listOf(0.5f to 0.5f)
            2 -> listOf(0.27f to 0.27f, 0.73f to 0.73f)
            3 -> listOf(0.27f to 0.27f, 0.5f to 0.5f, 0.73f to 0.73f)
            4 -> listOf(0.27f to 0.27f, 0.73f to 0.27f, 0.27f to 0.73f, 0.73f to 0.73f)
            5 -> listOf(0.27f to 0.27f, 0.73f to 0.27f, 0.5f to 0.5f, 0.27f to 0.73f, 0.73f to 0.73f)
            else -> listOf(0.27f to 0.25f, 0.73f to 0.25f, 0.27f to 0.5f, 0.73f to 0.5f, 0.27f to 0.75f, 0.73f to 0.75f)
        }
        val pr = s * (if (face == 1) 0.12f else 0.085f)
        for ((px, py) in pips) {
            val x = r.left + px * s; val y = r.top + py * s
            fill.shader = RadialGradient(x - pr * 0.3f, y - pr * 0.3f, pr * 1.3f, lighten(PCOLORS[p], 0.2f), PDARK[p], Shader.TileMode.CLAMP)
            c.drawCircle(x, y, pr, fill)
        }
        fill.shader = null
        c.restore()
    }

    private fun drawPause(c: Canvas) {
        val r = pauseR
        if (r.width() <= 0f) return
        fill.color = 0x33FFFFFF
        c.drawCircle(r.centerX(), r.centerY(), r.width() / 2, fill)
        fill.color = Color.WHITE
        val w = r.width() * 0.12f; val h = r.height() * 0.4f
        c.drawRoundRect(r.centerX() - w * 1.6f, r.centerY() - h / 2, r.centerX() - w * 0.6f, r.centerY() + h / 2, w / 3, w / 3, fill)
        c.drawRoundRect(r.centerX() + w * 0.6f, r.centerY() - h / 2, r.centerX() + w * 1.6f, r.centerY() + h / 2, w / 3, w / 3, fill)
    }

    private fun drawParticles(c: Canvas, dt: Float) {
        if (parts.isEmpty()) return
        val g = cs * 14f
        val it = parts.iterator()
        while (it.hasNext()) {
            val q = it.next()
            q.life -= dt
            if (q.life <= 0f) { it.remove(); continue }
            q.vy += g * dt * (if (q.rect) 0.35f else 1f)
            if (q.rect) q.vx *= 0.99f
            q.x += q.vx * dt; q.y += q.vy * dt; q.rot += q.vr * dt
            fill.color = q.color
            fill.alpha = (255 * min(1f, q.life * 2f)).toInt()
            c.save(); c.rotate(q.rot, q.x, q.y)
            if (q.rect) c.drawRect(q.x - q.size, q.y - q.size * 0.5f, q.x + q.size, q.y + q.size * 0.5f, fill)
            else c.drawCircle(q.x, q.y, q.size, fill)
            c.restore()
        }
        fill.alpha = 255
    }

    private fun drawMessage(c: Canvas, n: Long) {
        val m = msg ?: return
        val el = n - msgStart
        val dur = 1500L
        if (el > dur) { msg = null; return }
        val f = el.toFloat() / dur
        val alpha = if (f > 0.75f) (1 - (f - 0.75f) / 0.25f) else 1f
        val pop = if (el < 180) 0.6f + 0.4f * (el / 180f) + 0.1f * sin(el / 180f * PI).toFloat() else 1f
        text.textSize = cs * 0.85f
        val tw = text.measureText(m)
        val cx = bx + bs / 2; val cy = by + bs / 2
        c.save(); c.scale(pop, pop, cx, cy)
        fill.color = 0xE6141833.toInt(); fill.alpha = (230 * alpha).toInt()
        val pw = tw / 2 + cs * 0.8f; val ph = cs * 0.85f
        c.drawRoundRect(cx - pw, cy - ph, cx + pw, cy + ph, ph, ph, fill)
        stroke.color = msgColor; stroke.alpha = (255 * alpha).toInt(); stroke.strokeWidth = cs * 0.1f
        c.drawRoundRect(cx - pw, cy - ph, cx + pw, cy + ph, ph, ph, stroke)
        text.color = Color.WHITE; text.alpha = (255 * alpha).toInt()
        c.drawText(m, cx, cy + text.textSize * 0.35f, text)
        text.alpha = 255; stroke.alpha = 255; fill.alpha = 255
        c.restore()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        dispose()
    }
}

fun lighten(color: Int, amt: Float): Int {
    val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
    return Color.rgb(r + ((255 - r) * amt).toInt(), g + ((255 - g) * amt).toInt(), b + ((255 - b) * amt).toInt())
}
