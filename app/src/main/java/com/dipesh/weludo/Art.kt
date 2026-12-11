package com.dipesh.weludo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Tiny 3x3 matrix helpers for the 3D dice. */
object M3 {
    fun mul(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(9)
        for (i in 0..2) for (j in 0..2) r[i * 3 + j] = a[i * 3] * b[j] + a[i * 3 + 1] * b[3 + j] + a[i * 3 + 2] * b[6 + j]
        return r
    }
    fun ap(m: FloatArray, x: Float, y: Float, z: Float, out: FloatArray) {
        out[0] = m[0] * x + m[1] * y + m[2] * z
        out[1] = m[3] * x + m[4] * y + m[5] * z
        out[2] = m[6] * x + m[7] * y + m[8] * z
    }
    fun rx(a: Double): FloatArray { val c = cos(a).toFloat(); val s = sin(a).toFloat(); return floatArrayOf(1f, 0f, 0f, 0f, c, -s, 0f, s, c) }
    fun ry(a: Double): FloatArray { val c = cos(a).toFloat(); val s = sin(a).toFloat(); return floatArrayOf(c, 0f, s, 0f, 1f, 0f, -s, 0f, c) }
    fun rz(a: Double): FloatArray { val c = cos(a).toFloat(); val s = sin(a).toFloat(); return floatArrayOf(c, -s, 0f, s, c, 0f, 0f, 0f, 1f) }
    fun axis(ax: FloatArray, a: Double): FloatArray {
        val c = cos(a).toFloat(); val s = sin(a).toFloat(); val t = 1 - c
        val x = ax[0]; val y = ax[1]; val z = ax[2]
        return floatArrayOf(
            t * x * x + c, t * x * y - s * z, t * x * z + s * y,
            t * x * y + s * z, t * y * y + c, t * y * z - s * x,
            t * x * z - s * y, t * y * z + s * x, t * z * z + c
        )
    }
    fun rad(d: Double) = d * PI / 180.0
    fun tilt() = mul(rx(rad(13.0)), ry(rad(-15.0)))
    fun align(face: Int): FloatArray = when (face) {
        6 -> ry(PI)
        3 -> ry(-PI / 2)
        4 -> ry(PI / 2)
        2 -> rx(PI / 2)
        5 -> rx(-PI / 2)
        else -> rz(0.0)
    }
}

/**
 * Shared, cached artwork. Everything expensive (lit pawns, dice faces, power tiles)
 * is rendered once into bitmaps so drawing a frame stays cheap on low-end tablets.
 */
object Art {
    private val bmp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val emoji = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    // ---------- pawns ----------
    private val pawnCache = HashMap<Int, Bitmap>()  // key = p * 10000 + height

    private fun pawnR(y: Float): Float {
        var r = 0f
        if (y in 0f..0.13f) { val e = min(y, 0.13f - y); r = max(r, 0.40f + min(0.02f, e * 0.6f) - (if (e < 0.03f) (0.03f - e) * 0.9f else 0f)) }
        if (y in 0.11f..0.24f) { val t = (y - 0.11f) / 0.13f; r = max(r, 0.36f - 0.2f * t * t) }
        if (y in 0.2f..0.64f) { val t = (y - 0.2f) / 0.44f; r = max(r, 0.12f + 0.16f * (1 - t) * (1 - t)) }
        if (y in 0.6f..0.69f) { val t = (y - 0.645f) / 0.045f; r = max(r, 0.2f * sqrt(max(0f, 1 - t * t))) }
        val hc = 0.835f; val hr = 0.165f
        if (y in hc - hr..hc + hr) r = max(r, sqrt(max(0f, hr * hr - (y - hc) * (y - hc))))
        return r
    }

    /** Lit, glossy pawn (per-pixel shading of a lathe shape), cached per colour and size bucket. */
    fun pawn(p: Int, heightPx: Int): Bitmap {
        val H = ((max(40, heightPx) + 15) / 16) * 16
        val key = p * 10000 + H
        pawnCache[key]?.let { return it }
        val W = (H * 0.9f).toInt()
        val lx = -0.45f; val ly = 0.62f; val lz = 0.64f
        val hz = lz + 1f
        val hl = sqrt(lx * lx + ly * ly + hz * hz)
        val px = IntArray(W * H)
        val base = PCOLORS[p]
        val br = Color.red(base) / 255f; val bg = Color.green(base) / 255f; val bb = Color.blue(base) / 255f
        for (j in 0 until H) {
            val y = 1f - (j + 0.5f) / H
            val R = pawnR(y)
            if (R <= 0f) continue
            val e = 1f / H
            val dR = (pawnR(min(1f, y + e)) - pawnR(max(0f, y - e))) / (2 * e)
            for (i in 0 until W) {
                val x = ((i + 0.5f) - W / 2f) / H
                val edge = (R - abs(x)) * H
                if (edge <= -0.5f) continue
                val cov = (edge + 0.5f).coerceIn(0f, 1f)
                val xc = x.coerceIn(-R, R)
                val z = sqrt(max(0f, R * R - xc * xc))
                var nx = xc; var ny = R * dR; var nz = z
                val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-4f)
                nx /= nl; ny /= nl; nz /= nl
                val diff = max(0f, nx * lx + ny * ly + nz * lz)
                val spec = max(0f, (nx * lx + ny * ly + nz * hz) / hl).pow(40f) * 0.9f
                val rim = (1f - nz).pow(3f) * 0.25f
                val ao = if (y < 0.05f) 0.75f + y * 5f else 1f
                val k = (0.38f + 0.75f * diff) * ao
                val rr = (br * k + spec + rim * 0.6f).coerceIn(0f, 1f)
                val gg = (bg * k + spec + rim * 0.6f).coerceIn(0f, 1f)
                val bl = (bb * k + spec + rim * 0.8f).coerceIn(0f, 1f)
                px[j * W + i] = Color.argb((cov * 255).toInt(), (rr * 255).toInt(), (gg * 255).toInt(), (bl * 255).toInt())
            }
        }
        val b = Bitmap.createBitmap(px, W, H, Bitmap.Config.ARGB_8888)
        pawnCache[key] = b
        return b
    }

    /** Draw a pawn whose base sits on [ground]; r is the nominal token radius. */
    fun drawPawn(c: Canvas, x: Float, ground: Float, r: Float, p: Int, lift: Float, liftScale: Float) {
        val sh = 1f - min(0.5f, lift / max(1f, liftScale))
        fill.shader = null
        fill.color = withAlpha(Color.BLACK, (100 * sh).toInt())
        c.drawOval(x - r * 0.85f * sh, ground - r * 0.28f * sh, x + r * 0.85f * sh, ground + r * 0.28f * sh, fill)
        val b = ground - lift
        val h = r * 2.3f
        val spr = pawn(p, (h * 1.25f).toInt())
        val w = h * spr.width / spr.height
        c.drawBitmap(spr, null, RectF(x - w / 2, b - h + r * 0.12f, x + w / 2, b + r * 0.12f), bmp)
    }

    // ---------- dice ----------
    private const val FS = 128
    private val faceCache = arrayOfNulls<Bitmap>(24)

    fun face(p: Int, f: Int): Bitmap {
        val i = p * 6 + (f - 1)
        faceCache[i]?.let { return it }
        val b = Bitmap.createBitmap(FS, FS, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.scale(FS / 100f, FS / 100f)
        paintFace(c, f, p)
        faceCache[i] = b
        return b
    }

    private fun paintFace(c: Canvas, face: Int, p: Int) {
        fill.shader = null
        fill.color = 0xFFDADCE8.toInt()
        c.drawRect(0f, 0f, 100f, 100f, fill)
        fill.shader = RadialGradient(35f, 30f, 90f, Color.WHITE, 0xFFEFF0F7.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(2f, 2f, 98f, 98f, 30f, 30f, fill)
        fill.shader = null
        val pips = when (face) {
            1 -> listOf(50f to 50f)
            2 -> listOf(28f to 28f, 72f to 72f)
            3 -> listOf(27f to 27f, 50f to 50f, 73f to 73f)
            4 -> listOf(28f to 28f, 72f to 28f, 28f to 72f, 72f to 72f)
            5 -> listOf(27f to 27f, 73f to 27f, 50f to 50f, 27f to 73f, 73f to 73f)
            else -> listOf(29f to 24f, 71f to 24f, 29f to 50f, 71f to 50f, 29f to 76f, 71f to 76f)
        }
        val pr = if (face == 1) 15f else 10.5f
        val pc = if (p == 2) 0xFFE09000.toInt() else PCOLORS[p]
        for ((x, y) in pips) {
            fill.color = 0x40FFFFFF
            c.drawCircle(x, y + 1.6f, pr + 1.2f, fill)
            fill.color = darken(pc, 0.45f)
            c.drawCircle(x, y, pr, fill)
            fill.shader = RadialGradient(x + pr * 0.25f, y + pr * 0.35f, pr * 1.05f,
                intArrayOf(lighten(pc, 0.15f), pc, darken(pc, 0.35f)), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y + pr * 0.08f, pr * 0.86f, fill)
            fill.shader = null
        }
    }

    /** Flat face drawn into a 100x100 local square. */
    fun drawFace(c: Canvas, f: Int, p: Int) {
        c.drawBitmap(face(p, f), null, RectF(0f, 0f, 100f, 100f), bmp)
    }

    // value, normal(xyz), right(xyz), up(xyz)
    private val faceDefs = arrayOf(
        floatArrayOf(1f, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f),
        floatArrayOf(6f, 0f, 0f, -1f, -1f, 0f, 0f, 0f, 1f, 0f),
        floatArrayOf(3f, 1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f),
        floatArrayOf(4f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f),
        floatArrayOf(2f, 0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, -1f),
        floatArrayOf(5f, 0f, -1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
    )
    private val corners = arrayOf(floatArrayOf(-1f, 1f), floatArrayOf(1f, 1f), floatArrayOf(1f, -1f), floatArrayOf(-1f, -1f))
    private val src = floatArrayOf(0f, 0f, FS.toFloat(), 0f, FS.toFloat(), FS.toFloat(), 0f, FS.toFloat())
    private val dst = FloatArray(8)
    private val mtx = Matrix()
    private val v3 = FloatArray(3)

    fun drawDice3D(c: Canvas, cx: Float, cy: Float, h: Float, R: FloatArray, p: Int, jump: Float) {
        val sh = 1f - min(0.6f, jump / (h * 3f))
        fill.shader = null
        fill.color = withAlpha(Color.BLACK, (80 * sh).toInt())
        c.drawOval(cx - h * 1.2f * sh, cy + h * 1.05f, cx + h * 1.2f * sh, cy + h * 1.45f, fill)
        val D = 4.5f
        for (fd in faceDefs) {
            M3.ap(R, fd[1], fd[2], fd[3], v3)
            val nz = v3[2]
            if (nz <= 0.03f) continue
            val nx = v3[0]; val ny = v3[1]
            for (i in 0..3) {
                val a = corners[i][0]; val b = corners[i][1]
                M3.ap(R, fd[1] + fd[4] * a + fd[7] * b, fd[2] + fd[5] * a + fd[8] * b, fd[3] + fd[6] * a + fd[9] * b, v3)
                val persp = D / (D - v3[2])
                dst[i * 2] = cx + v3[0] * h * persp
                dst[i * 2 + 1] = cy - v3[1] * h * persp - jump
            }
            if (!mtx.setPolyToPoly(src, 0, dst, 0, 4)) continue
            c.save()
            c.concat(mtx)
            c.drawBitmap(face(p, fd[0].toInt()), 0f, 0f, bmp)
            val light = (nx * -0.35f + ny * 0.55f + nz * 0.76f).coerceIn(0f, 1f)
            fill.color = withAlpha(0xFF1A1A40.toInt(), ((1f - light) * 150).toInt())
            c.drawRect(0f, 0f, FS.toFloat(), FS.toFloat(), fill)
            if (light > 0.85f) {
                fill.color = withAlpha(Color.WHITE, ((light - 0.85f) * 300).toInt())
                c.drawRect(0f, 0f, FS.toFloat(), FS.toFloat(), fill)
            }
            c.restore()
        }
    }

    // ---------- power tiles ----------
    private val tileCache = HashMap<Int, Bitmap>()

    fun tile(type: Int, sizePx: Int): Bitmap {
        val S = max(24, sizePx)
        val key = type * 10000 + S
        tileCache[key]?.let { return it }
        val b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val base = when (type) {
            Pw.MINE -> 0xFFFF8A80.toInt(); Pw.ICE -> 0xFF81D4FA.toInt(); Pw.FIRE -> 0xFFFFAB40.toInt(); Pw.TNT -> 0xFFFF7043.toInt()
            Pw.SHIELD -> 0xFF4DD0E1.toInt(); Pw.MAGIC -> 0xFFFFD54F.toInt(); else -> 0xFFB388FF.toInt()
        }
        val s = S.toFloat(); val rad = s * 0.18f
        fill.shader = null
        fill.color = darken(base, 0.3f)
        c.drawRoundRect(s * 0.04f, s * 0.08f, s * 0.96f, s * 0.98f, rad, rad, fill)
        fill.shader = LinearGradient(0f, 0f, 0f, s, lighten(base, 0.45f), base, Shader.TileMode.CLAMP)
        c.drawRoundRect(s * 0.04f, s * 0.02f, s * 0.96f, s * 0.9f, rad, rad, fill)
        fill.shader = null
        fill.color = 0x55FFFFFF
        c.drawRoundRect(s * 0.12f, s * 0.07f, s * 0.88f, s * 0.3f, rad * 0.7f, rad * 0.7f, fill)
        stroke.color = Color.WHITE; stroke.strokeWidth = s * 0.05f
        c.drawRoundRect(s * 0.06f, s * 0.04f, s * 0.94f, s * 0.88f, rad, rad, stroke)
        emoji.textSize = s * 0.56f
        c.drawText(Pw.ICON[type], s / 2, s * 0.67f, emoji)
        tileCache[key] = b
        return b
    }

    fun drawTile(c: Canvas, type: Int, cx: Float, cy: Float, size: Float) {
        val b = tile(type, size.toInt())
        c.drawBitmap(b, null, RectF(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2), bmp)
    }
}
