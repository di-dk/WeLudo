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

    private val rTab = FloatArray(1026) { pawnR(min(1f, it / 1024f)) }
    private fun rAt(y: Float): Float {
        if (y < 0f || y > 1f) return -1f
        val yy = y * 1024f; val i = min(yy.toInt(), 1023); val f = yy - i
        return rTab[i] * (1 - f) + rTab[i + 1] * f
    }

    /** Ray-traced pawn geometry seen by a perspective camera looking down at ~50°. Shared by all colours. */
    private class PawnGeo(val w: Int, val h: Int, val diff: FloatArray, val spec: FloatArray, val rim: FloatArray,
                          val ao: FloatArray, val cov: FloatArray, val ax: Float, val ay: Float, val baseW: Float)
    private var geo: PawnGeo? = null
    private val pawnBmp = arrayOfNulls<Bitmap>(10)

    private fun buildGeo(): PawnGeo {
        val e = 50.0 * PI / 180; val D = 3.4f
        val s = sin(e).toFloat(); val c = cos(e).toFloat()
        val tx = 0f; val ty = 0.42f; val tz = 0f
        val cx = tx; val cy = ty + D * s; val cz = tz + D * c
        val fx = 0f; val fy = -s; val fz = -c          // forward
        val ux = 0f; val uy = c; val uz = -s           // up (right = +x)
        fun projX(x: Float, y: Float, z: Float): Float { val zc = (y - cy) * fy + (z - cz) * fz; return (x - cx) / zc }
        fun projY(x: Float, y: Float, z: Float): Float { val zc = (y - cy) * fy + (z - cz) * fz; return ((y - cy) * uy + (z - cz) * uz) / zc }
        var minX = 1e9f; var maxX = -1e9f; var minY = 1e9f; var maxY = -1e9f
        for (k in 0..60) {
            val y = k / 60f; val r = pawnR(y)
            for (a in 0 until 32) {
                val ang = a * 2 * PI / 32
                val x = (r * cos(ang)).toFloat(); val z = (r * sin(ang)).toFloat()
                val px = projX(x, y, z); val py = projY(x, y, z)
                minX = min(minX, px); maxX = max(maxX, px); minY = min(minY, py); maxY = max(maxY, py)
            }
        }
        val pad = 0.01f; minX -= pad; maxX += pad; minY -= pad; maxY += pad
        val H = 160
        val sc = H / (maxY - minY)
        val W = ((maxX - minX) * sc).toInt() + 1
        val n = W * H
        val diff = FloatArray(n); val spec = FloatArray(n); val rim = FloatArray(n); val ao = FloatArray(n); val cov = FloatArray(n)
        var lx = -0.45f; var ly = 0.8f; var lz = 0.4f
        val ll = sqrt(lx * lx + ly * ly + lz * lz); lx /= ll; ly /= ll; lz /= ll
        val step = 0.007f
        val ocx = cx - tx; val ocy = cy - ty; val ocz = cz - tz
        val occ = ocx * ocx + ocy * ocy + ocz * ocz - 0.64f
        for (j in 0 until H) for (i in 0 until W) {
            val xc = minX + (i + 0.5f) / sc; val yc = maxY - (j + 0.5f) / sc
            var dx = xc; var dy = fy + uy * yc; var dz = fz + uz * yc
            val dl = sqrt(dx * dx + dy * dy + dz * dz); dx /= dl; dy /= dl; dz /= dl
            val b = dx * ocx + dy * ocy + dz * ocz
            val disc = b * b - occ
            if (disc <= 0f) continue
            val sq = sqrt(disc)
            var t = -b - sq; val t1 = -b + sq
            var hitT = -1f; var minD = 9f; var minT = t
            while (t < t1) {
                val py = cy + dy * t
                val r = rAt(py)
                if (r >= 0f) {
                    val px = cx + dx * t; val pz = cz + dz * t
                    val d = sqrt(px * px + pz * pz) - r
                    if (d <= 0f) { hitT = t; break }
                    if (d < minD) { minD = d; minT = t }
                }
                t += step
            }
            val tt: Float
            val idx = j * W + i
            if (hitT >= 0f) {
                var lo = hitT - step; var hi = hitT
                repeat(6) {
                    val m = (lo + hi) / 2
                    val py = cy + dy * m; val r = rAt(py)
                    val px = cx + dx * m; val pz = cz + dz * m
                    if (r >= 0f && sqrt(px * px + pz * pz) - r <= 0f) hi = m else lo = m
                }
                tt = hi; cov[idx] = 1f
            } else {
                tt = minT
                cov[idx] = (0.5f - minD / (tt / sc)).coerceIn(0f, 1f)
                if (cov[idx] <= 0f) continue
            }
            val px = cx + dx * tt; val py = (cy + dy * tt).coerceIn(0f, 1f); val pz = cz + dz * tt
            val ee = 1f / 1024f
            val R = max(0.001f, rAt(py))
            val dR = (rAt(min(1f, py + ee)).coerceAtLeast(0f) - rAt(max(0f, py - ee)).coerceAtLeast(0f)) / (2 * ee)
            var nx = px; var ny = -R * dR; var nz = pz
            val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f); nx /= nl; ny /= nl; nz /= nl
            val vx = -dx; val vy = -dy; val vz = -dz
            var hx = lx + vx; var hy = ly + vy; var hz = lz + vz
            val hl = sqrt(hx * hx + hy * hy + hz * hz); hx /= hl; hy /= hl; hz /= hl
            diff[idx] = max(0f, nx * lx + ny * ly + nz * lz)
            spec[idx] = max(0f, nx * hx + ny * hy + nz * hz).pow(40f) * 0.9f
            rim[idx] = (1f - max(0f, nx * vx + ny * vy + nz * vz)).pow(3f) * 0.3f
            ao[idx] = if (py < 0.05f) 0.75f + py * 5f else 1f
        }
        val ax = (projX(0f, 0f, 0f) - minX) * sc
        val ay = (maxY - projY(0f, 0f, 0f)) * sc
        val baseW = (projX(0.42f, 0f, 0f) - projX(-0.42f, 0f, 0f)) * sc
        return PawnGeo(W, H, diff, spec, rim, ao, cov, ax, ay, baseW)
    }

    @Synchronized
    fun pawn(p: Int): Bitmap {
        pawnBmp[p]?.let { return it }
        val g = geo ?: buildGeo().also { geo = it }
        val base = PCOLORS[p]
        val br = Color.red(base) / 255f; val bg = Color.green(base) / 255f; val bb = Color.blue(base) / 255f
        val px = IntArray(g.w * g.h)
        for (i in px.indices) {
            val cv = g.cov[i]
            if (cv <= 0f) continue
            val k = (0.35f + 0.8f * g.diff[i]) * g.ao[i]
            val rr = (br * k + g.spec[i] + g.rim[i] * 0.6f).coerceIn(0f, 1f)
            val gg = (bg * k + g.spec[i] + g.rim[i] * 0.6f).coerceIn(0f, 1f)
            val bl = (bb * k + g.spec[i] + g.rim[i] * 0.8f).coerceIn(0f, 1f)
            px[i] = Color.argb((cv * 255).toInt(), (rr * 255).toInt(), (gg * 255).toInt(), (bl * 255).toInt())
        }
        val b = Bitmap.createBitmap(px, g.w, g.h, Bitmap.Config.ARGB_8888)
        pawnBmp[p] = b
        return b
    }

    /** Draw a pawn whose base centre sits on [ground]; r is the nominal token radius. */
    fun drawPawn(c: Canvas, x: Float, ground: Float, r: Float, p: Int, lift: Float, liftScale: Float) {
        val sh = 1f - min(0.5f, lift / max(1f, liftScale))
        fill.shader = null
        fill.color = withAlpha(Color.BLACK, (95 * sh).toInt())
        c.drawOval(x - r * 0.9f * sh, ground - r * 0.5f * sh, x + r * 0.9f * sh, ground + r * 0.55f * sh, fill)
        val spr = pawn(p)
        val g = geo ?: return
        val k = (r * 1.7f) / g.baseW
        val left = x - g.ax * k
        val top = ground - lift - g.ay * k
        c.drawBitmap(spr, null, RectF(left, top, left + g.w * k, top + g.h * k), bmp)
    }

    /** Drop colour-dependent sprites (after the board colours change). */
    fun clearCaches() {
        for (i in faceCache.indices) faceCache[i] = null
        for (i in pawnBmp.indices) pawnBmp[i] = null
    }

    // ---------- dice ----------
    private const val FS = 128
    private val faceCache = arrayOfNulls<Bitmap>(66)   // 4 players + the purple Magic Dice (p = 4)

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
        fill.color = Color.WHITE
        fill.shader = RadialGradient(35f, 30f, 95f, Color.WHITE, 0xFFF0F1F7.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(0f, 0f, 100f, 100f, 26f, 26f, fill)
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
        val pc = if (p >= 10) 0xFF7B1FA2.toInt() else if (Palette.isLight(p)) darken(PCOLORS[p], 0.15f) else PCOLORS[p]
        for ((x, y) in pips) {
            fill.color = 0x40FFFFFF
            c.drawCircle(x, y + 1.6f, pr + 1.2f, fill)
            fill.color = darken(pc, 0.45f)
            c.drawCircle(x, y, pr, fill)
            fill.color = Color.WHITE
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

    private val hullPath = android.graphics.Path()
    private val hp = FloatArray(16)

    fun drawDice3D(c: Canvas, cx: Float, cy: Float, h: Float, R: FloatArray, p: Int, jump: Float) {
        val sh = 1f - min(0.6f, jump / (h * 3f))
        fill.shader = null
        fill.color = withAlpha(Color.BLACK, (80 * sh).toInt())
        c.drawOval(cx - h * 1.25f * sh, cy + h * 1.0f, cx + h * 1.25f * sh, cy + h * 1.45f, fill)
        val D = 4.5f
        // 1) rounded body: convex hull of the 8 projected corners, drawn with round joins
        val k = 0.86f
        var n = 0
        for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) for (sz in intArrayOf(-1, 1)) {
            M3.ap(R, sx * k, sy * k, sz * k, v3)
            val persp = D / (D - v3[2])
            hp[n * 2] = cx + v3[0] * h * persp; hp[n * 2 + 1] = cy - v3[1] * h * persp - jump; n++
        }
        hull(hp, 8, hullPath)
        fill.color = Color.WHITE
        fill.shader = LinearGradient(cx - h, cy - h - jump, cx + h, cy + h - jump, 0xFFFFFFFF.toInt(), 0xFFC4C7D6.toInt(), Shader.TileMode.CLAMP)
        fill.style = Paint.Style.FILL_AND_STROKE
        fill.strokeJoin = Paint.Join.ROUND
        fill.strokeWidth = h * 0.3f
        c.drawPath(hullPath, fill)
        fill.style = Paint.Style.FILL
        fill.shader = null
        // 2) inset rounded faces with lighting
        for (fd in faceDefs) {
            M3.ap(R, fd[1], fd[2], fd[3], v3)
            val nx = v3[0]; val ny = v3[1]; val nz = v3[2]
            // perspective back-face cull: the camera sits at z = D, so a face is visible only if it faces the camera point
            if (nz * D <= 1.02f) continue
            val inset = 0.9f
            for (i in 0..3) {
                val a = corners[i][0] * inset; val b = corners[i][1] * inset
                M3.ap(R, fd[1] + fd[4] * a + fd[7] * b, fd[2] + fd[5] * a + fd[8] * b, fd[3] + fd[6] * a + fd[9] * b, v3)
                val persp = D / (D - v3[2])
                dst[i * 2] = cx + v3[0] * h * persp
                dst[i * 2 + 1] = cy - v3[1] * h * persp - jump
            }
            // and the projected quad must keep clockwise winding with a real area (skips edge-on slivers)
            var area = 0f
            for (i in 0..3) { val j = (i + 1) % 4; area += dst[i * 2] * dst[j * 2 + 1] - dst[j * 2] * dst[i * 2 + 1] }
            if (area <= h * h * 0.02f) continue
            if (!mtx.setPolyToPoly(src, 0, dst, 0, 4)) continue
            c.save()
            c.concat(mtx)
            c.drawBitmap(face(p, fd[0].toInt()), 0f, 0f, bmp)
            val light = (nx * -0.35f + ny * 0.55f + nz * 0.76f).coerceIn(0f, 1f)
            val r = FS * 0.26f
            fill.color = withAlpha(0xFF1A1A40.toInt(), ((1f - light) * 140).toInt())
            c.drawRoundRect(0f, 0f, FS.toFloat(), FS.toFloat(), r, r, fill)
            if (light > 0.85f) {
                fill.color = withAlpha(Color.WHITE, ((light - 0.85f) * 300).toInt())
                c.drawRoundRect(0f, 0f, FS.toFloat(), FS.toFloat(), r, r, fill)
            }
            c.restore()
        }
    }

    /** Convex hull (monotone chain) of n points in xy pairs into [out]. */
    private fun hull(xy: FloatArray, n: Int, out: android.graphics.Path) {
        val idx = (0 until n).sortedWith(compareBy({ xy[it * 2] }, { xy[it * 2 + 1] }))
        fun cross(o: Int, a: Int, b: Int) = (xy[a * 2] - xy[o * 2]) * (xy[b * 2 + 1] - xy[o * 2 + 1]) - (xy[a * 2 + 1] - xy[o * 2 + 1]) * (xy[b * 2] - xy[o * 2])
        val h = IntArray(2 * n); var k = 0
        for (i in idx) { while (k >= 2 && cross(h[k - 2], h[k - 1], i) <= 0) k--; h[k++] = i }
        val lower = k + 1
        for (i in idx.reversed()) { while (k >= lower && cross(h[k - 2], h[k - 1], i) <= 0) k--; h[k++] = i }
        out.reset()
        for (j in 0 until k - 1) { val q = h[j]; if (j == 0) out.moveTo(xy[q * 2], xy[q * 2 + 1]) else out.lineTo(xy[q * 2], xy[q * 2 + 1]) }
        out.close()
    }

    // ---------- 3D power objects ----------
    private val powerCache = HashMap<Int, Bitmap>()
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = Color.WHITE; typeface = android.graphics.Typeface.DEFAULT_BOLD }

    private fun grad(x0: Float, y0: Float, x1: Float, y1: Float, vararg cols: Int) {
        fill.color = Color.WHITE
        fill.shader = LinearGradient(x0, y0, x1, y1, cols, null, Shader.TileMode.CLAMP)
    }

    /** Shaded object for a power-up (rocket, shield, TNT, mine, ice crystal), painted once and cached. */
    fun powerSprite(type: Int, sizePx: Int): Bitmap {
        val S = ((max(32, sizePx) + 15) / 16) * 16
        val key = type * 10000 + S
        powerCache[key]?.let { return it }
        val b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.scale(S / 100f, S / 100f)
        val P = android.graphics.Path()
        fill.style = Paint.Style.FILL; fill.shader = null
        when (type) {
            Pw.ROCKET -> {
                fill.color = 0xFFC62828.toInt()
                P.reset(); P.moveTo(32f, 58f); P.lineTo(12f, 90f); P.lineTo(36f, 80f); P.close(); c.drawPath(P, fill)
                P.reset(); P.moveTo(68f, 58f); P.lineTo(88f, 90f); P.lineTo(64f, 80f); P.close(); c.drawPath(P, fill)
                fill.color = 0xFF455A64.toInt(); c.drawRoundRect(40f, 76f, 60f, 88f, 3f, 3f, fill)
                P.reset(); P.moveTo(50f, 4f); P.quadTo(78f, 30f, 68f, 80f); P.lineTo(32f, 80f); P.quadTo(22f, 30f, 50f, 4f); P.close()
                grad(26f, 0f, 74f, 0f, Color.WHITE, 0xFFE3E6F0.toInt(), 0xFF8E95AD.toInt()); c.drawPath(P, fill)
                c.save(); c.clipPath(P)
                grad(26f, 0f, 74f, 0f, 0xFFFF8A80.toInt(), 0xFFE53935.toInt(), 0xFF8E0000.toInt()); c.drawRect(0f, 0f, 100f, 30f, fill)
                c.drawRect(0f, 68f, 100f, 74f, fill)
                c.restore()
                fill.shader = null
                fill.color = 0xFF37474F.toInt(); c.drawCircle(50f, 46f, 11f, fill)
                fill.color = Color.WHITE
                fill.shader = RadialGradient(46f, 42f, 12f, 0xFFB3E5FC.toInt(), 0xFF0288D1.toInt(), Shader.TileMode.CLAMP)
                c.drawCircle(50f, 46f, 8f, fill); fill.shader = null
                fill.color = 0xCCFFFFFF.toInt(); c.drawCircle(46.5f, 42.5f, 2.5f, fill)
                fill.color = 0xFFB71C1C.toInt(); c.drawRoundRect(47f, 62f, 53f, 90f, 3f, 3f, fill)
            }
            Pw.SHIELD -> {
                P.reset(); P.moveTo(50f, 6f); P.lineTo(86f, 19f); P.lineTo(86f, 48f); P.quadTo(86f, 80f, 50f, 96f); P.quadTo(14f, 80f, 14f, 48f); P.lineTo(14f, 19f); P.close()
                fill.color = 0xFF004D5A.toInt(); c.save(); c.translate(0f, 3f); c.drawPath(P, fill); c.restore()
                grad(14f, 6f, 86f, 96f, 0xFFB2F5FF.toInt(), 0xFF00BCD4.toInt(), 0xFF006978.toInt()); c.drawPath(P, fill)
                fill.shader = null
                val H = android.graphics.Path()
                H.moveTo(50f, 6f); H.lineTo(86f, 19f); H.lineTo(86f, 48f); H.quadTo(86f, 80f, 50f, 96f); H.close()
                fill.color = 0x2A000000; c.drawPath(H, fill)
                stroke.color = Color.WHITE; stroke.strokeWidth = 4.5f; stroke.strokeJoin = Paint.Join.ROUND; c.drawPath(P, stroke)
                fill.color = 0xF2FFFFFF.toInt()
                c.drawRoundRect(44f, 28f, 56f, 72f, 3f, 3f, fill); c.drawRoundRect(30f, 42f, 70f, 54f, 3f, 3f, fill)
                fill.color = 0x66FFFFFF; c.drawOval(22f, 16f, 46f, 30f, fill)
            }
            Pw.TNT -> {
                for (x in intArrayOf(20, 40, 60)) {
                    val xf = x.toFloat()
                    grad(xf, 0f, xf + 20f, 0f, 0xFFFF8A80.toInt(), 0xFFE53935.toInt(), 0xFF8E0000.toInt())
                    c.drawRoundRect(xf, 26f, xf + 20f, 90f, 6f, 6f, fill)
                    fill.shader = null
                    fill.color = 0xFFFFB4AB.toInt(); c.drawOval(xf, 21f, xf + 20f, 32f, fill)
                    fill.color = 0xFF8E0000.toInt(); c.drawOval(xf + 6f, 24f, xf + 14f, 29f, fill)
                }
                grad(0f, 48f, 0f, 68f, 0xFF6D4C41.toInt(), 0xFF3E2723.toInt()); c.drawRect(17f, 48f, 83f, 68f, fill)
                fill.shader = null
                label.textSize = 15f; c.drawText("TNT", 50f, 63.5f, label)
                stroke.color = 0xFF5D4037.toInt(); stroke.strokeWidth = 3f; stroke.strokeCap = Paint.Cap.ROUND
                P.reset(); P.moveTo(50f, 24f); P.quadTo(55f, 9f, 66f, 8f); c.drawPath(P, stroke)
            }
            Pw.MINE -> {
                fill.color = 0xFF37474F.toInt()
                for (i in 0 until 8) {
                    c.save(); c.rotate(i * 45f, 50f, 54f)
                    P.reset(); P.moveTo(43f, 28f); P.lineTo(50f, 10f); P.lineTo(57f, 28f); P.close(); c.drawPath(P, fill)
                    c.restore()
                }
                fill.color = Color.WHITE
                fill.shader = RadialGradient(40f, 43f, 38f, intArrayOf(0xFFB0BEC5.toInt(), 0xFF455A64.toInt(), 0xFF111517.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
                c.drawCircle(50f, 54f, 30f, fill); fill.shader = null
                fill.color = 0x55FFFFFF; c.drawOval(32f, 32f, 48f, 42f, fill)
                fill.color = 0xFF263238.toInt(); c.drawCircle(50f, 54f, 11f, fill)
                fill.color = 0xFF7F0000.toInt(); c.drawCircle(50f, 54f, 7.5f, fill)
            }
            Pw.LAUNCHER -> {
                c.save(); c.rotate(-32f, 50f, 52f)
                // rear flare
                fill.color = 0xFF37474F.toInt()
                P.reset(); P.moveTo(20f, 42f); P.lineTo(6f, 34f); P.lineTo(6f, 70f); P.lineTo(20f, 62f); P.close(); c.drawPath(P, fill)
                // tube
                grad(0f, 40f, 0f, 64f, 0xFFAED581.toInt(), 0xFF689F38.toInt(), 0xFF33691E.toInt()); c.drawRoundRect(18f, 40f, 78f, 64f, 5f, 5f, fill)
                fill.shader = null
                fill.color = 0xFF263238.toInt(); c.drawRect(28f, 38f, 34f, 66f, fill); c.drawRect(60f, 38f, 66f, 66f, fill)
                fill.color = 0x55FFFFFF; c.drawRoundRect(22f, 42f, 74f, 46f, 2f, 2f, fill)
                // sight and grip
                fill.color = 0xFF263238.toInt(); c.drawRoundRect(42f, 30f, 54f, 40f, 2f, 2f, fill)
                c.drawRoundRect(40f, 64f, 48f, 84f, 3f, 3f, fill); c.drawRoundRect(52f, 64f, 58f, 76f, 2f, 2f, fill)
                // rocket nose poking out
                grad(0f, 42f, 0f, 62f, 0xFFFF8A80.toInt(), 0xFFE53935.toInt(), 0xFF8E0000.toInt())
                P.reset(); P.moveTo(78f, 42f); P.quadTo(98f, 46f, 99f, 52f); P.quadTo(98f, 58f, 78f, 62f); P.close(); c.drawPath(P, fill)
                fill.shader = null
                fill.color = 0xCCFFFFFF.toInt(); c.drawOval(82f, 45f, 90f, 49f, fill)
                c.restore()
            }
            else -> {   // ice crystal
                val px = floatArrayOf(50f, 80f, 80f, 50f, 20f, 20f)
                val py = floatArrayOf(4f, 30f, 70f, 96f, 70f, 30f)
                val cols = intArrayOf(0xFFB3E5FC.toInt(), 0xFF81D4FA.toInt(), 0xFF4FC3F7.toInt(), 0xFF29B6F6.toInt(), 0xFF81D4FA.toInt(), 0xFFE1F5FE.toInt())
                for (i in 0 until 6) {
                    val j = (i + 1) % 6
                    P.reset(); P.moveTo(px[i], py[i]); P.lineTo(px[j], py[j]); P.lineTo(46f, 46f); P.close()
                    fill.color = cols[i]; c.drawPath(P, fill)
                }
                P.reset(); P.moveTo(px[0], py[0]); for (i in 1 until 6) P.lineTo(px[i], py[i]); P.close()
                stroke.color = Color.WHITE; stroke.strokeWidth = 3f; stroke.strokeJoin = Paint.Join.ROUND; c.drawPath(P, stroke)
                stroke.color = 0x99FFFFFF.toInt(); stroke.strokeWidth = 1.5f
                for (i in 0 until 6) c.drawLine(px[i], py[i], 46f, 46f, stroke)
                fill.color = 0xAAFFFFFF.toInt(); c.drawOval(28f, 24f, 40f, 44f, fill)
            }
        }
        fill.shader = null
        powerCache[key] = b
        return b
    }

    // ---------- soft effect sprites ----------
    private val fxCache = arrayOfNulls<Bitmap>(6)

    /** Soft radial sprites: 0 white-hot, 1 orange fire, 2 red embers, 3 icy glow, 4 light smoke, 5 dark smoke. */
    fun fxSprite(k: Int): Bitmap {
        fxCache[k]?.let { return it }
        val S = 96
        val b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val cols = when (k) {
            0 -> intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFF3C4.toInt(), 0x88FFC107.toInt(), 0x00FF9800)
            1 -> intArrayOf(0xFFFFE082.toInt(), 0xFFFF9800.toInt(), 0x66FF5722, 0x00E64A19)
            2 -> intArrayOf(0xFFFF8A65.toInt(), 0xCCE53935.toInt(), 0x44B71C1C, 0x00B71C1C)
            3 -> intArrayOf(0xFFFFFFFF.toInt(), 0xCCB3E5FC.toInt(), 0x554FC3F7, 0x0029B6F6)
            4 -> intArrayOf(0xAAFFFFFF.toInt(), 0x77F5F5F5, 0x22EEEEEE, 0x00EEEEEE)
            else -> intArrayOf(0xAA424242.toInt(), 0x77303030, 0x22212121, 0x00212121)
        }
        fill.style = Paint.Style.FILL
        fill.color = Color.WHITE
        fill.shader = RadialGradient(S / 2f, S / 2f, S / 2f, cols, floatArrayOf(0f, 0.28f, 0.62f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(S / 2f, S / 2f, S / 2f, fill)
        fill.shader = null
        fxCache[k] = b
        return b
    }

    private var iceBmp: Bitmap? = null
    /** A translucent faceted block of ice that encases a frozen pawn. */
    fun iceBlock(): Bitmap {
        iceBmp?.let { return it }
        val S = 160
        val b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.scale(S / 100f, S / 100f)
        val P = android.graphics.Path()
        val vx = floatArrayOf(24f, 58f, 84f, 94f, 90f, 62f, 26f, 8f, 10f)
        val vy = floatArrayOf(10f, 2f, 12f, 40f, 90f, 99f, 95f, 60f, 30f)
        P.moveTo(vx[0], vy[0]); for (i in 1 until vx.size) P.lineTo(vx[i], vy[i]); P.close()
        fill.style = Paint.Style.FILL
        grad(8f, 2f, 94f, 99f, 0xD9F1FBFF.toInt(), 0xB07FD3FA.toInt(), 0xC03FA9F5.toInt()); c.drawPath(P, fill)
        fill.shader = null
        val F = android.graphics.Path()
        F.moveTo(58f, 2f); F.lineTo(84f, 12f); F.lineTo(94f, 40f); F.lineTo(90f, 90f); F.lineTo(62f, 99f); F.lineTo(64f, 50f); F.close()
        fill.color = 0x2A0277BD; c.drawPath(F, fill)
        F.reset(); F.moveTo(24f, 10f); F.lineTo(58f, 2f); F.lineTo(64f, 50f); F.lineTo(10f, 30f); F.close()
        fill.color = 0x33FFFFFF; c.drawPath(F, fill)
        stroke.strokeJoin = Paint.Join.ROUND; stroke.strokeCap = Paint.Cap.ROUND
        stroke.color = 0x99FFFFFF.toInt(); stroke.strokeWidth = 1.2f
        for (i in intArrayOf(1, 3, 5, 6, 8)) c.drawLine(64f, 50f, vx[i], vy[i], stroke)
        stroke.color = 0xF2FFFFFF.toInt(); stroke.strokeWidth = 2.6f; c.drawPath(P, stroke)
        F.reset(); F.moveTo(20f, 24f); F.lineTo(30f, 18f); F.lineTo(23f, 58f); F.lineTo(15f, 56f); F.close()
        fill.color = 0xAAFFFFFF.toInt(); c.drawPath(F, fill)
        fill.color = 0xDDFFFFFF.toInt()
        c.drawCircle(74f, 26f, 2.2f, fill); c.drawCircle(80f, 70f, 1.8f, fill); c.drawCircle(38f, 82f, 2f, fill); c.drawCircle(48f, 16f, 1.5f, fill)
        iceBmp = b
        return b
    }

    private var domeBmp: Bitmap? = null
    /** Energy-shield dome: clear in the middle, glowing honeycomb rim, glass highlight. */
    fun dome(): Bitmap {
        domeBmp?.let { return it }
        val S = 192
        val b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.scale(S / 100f, S / 100f)
        fill.style = Paint.Style.FILL
        fill.color = Color.WHITE
        fill.shader = RadialGradient(50f, 50f, 48f, intArrayOf(0x0000E5FF, 0x1800E5FF, 0x7000D5F0, 0xF0B2F5FF.toInt()), floatArrayOf(0f, 0.6f, 0.93f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(50f, 50f, 48f, fill)
        fill.shader = null
        val clip = android.graphics.Path(); clip.addCircle(50f, 50f, 46.5f, android.graphics.Path.Direction.CW)
        c.save(); c.clipPath(clip)
        stroke.color = 0x6680DEEA; stroke.strokeWidth = 1.1f; stroke.strokeJoin = Paint.Join.ROUND
        val H = android.graphics.Path()
        for (row in -1..8) for (col in -1..7) {
            val hx = col * 15.6f + (row and 1) * 7.8f; val hy = row * 13.5f
            H.reset()
            for (i in 0 until 6) {
                val a = PI / 6 + i * PI / 3
                val px = hx + (cos(a) * 9.0).toFloat(); val py = hy + (sin(a) * 9.0).toFloat()
                if (i == 0) H.moveTo(px, py) else H.lineTo(px, py)
            }
            H.close(); c.drawPath(H, stroke)
        }
        c.restore()
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.color = 0xDDFFFFFF.toInt(); stroke.strokeWidth = 4f
        c.drawArc(RectF(12f, 12f, 88f, 88f), 205f, 55f, false, stroke)
        stroke.color = 0x88FFFFFF.toInt(); stroke.strokeWidth = 2.4f
        c.drawArc(RectF(21f, 21f, 79f, 79f), 215f, 30f, false, stroke)
        stroke.color = 0xCCB2F5FF.toInt(); stroke.strokeWidth = 2f
        c.drawCircle(50f, 50f, 47f, stroke)
        domeBmp = b
        return b
    }

    private var flakeBmp: Bitmap? = null
    fun snowflake(): Bitmap {
        flakeBmp?.let { return it }
        val S = 96
        val b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.scale(S / 100f, S / 100f)
        fill.style = Paint.Style.FILL; fill.color = Color.WHITE
        fill.shader = RadialGradient(50f, 50f, 50f, 0x8881D4FA.toInt(), 0x0081D4FA, Shader.TileMode.CLAMP)
        c.drawCircle(50f, 50f, 50f, fill); fill.shader = null
        stroke.strokeCap = Paint.Cap.ROUND; stroke.color = Color.WHITE; stroke.strokeWidth = 6f
        for (i in 0 until 6) {
            c.save(); c.rotate(i * 60f, 50f, 50f)
            c.drawLine(50f, 50f, 50f, 8f, stroke)
            c.drawLine(50f, 24f, 40f, 14f, stroke); c.drawLine(50f, 24f, 60f, 14f, stroke)
            c.drawLine(50f, 36f, 43f, 29f, stroke); c.drawLine(50f, 36f, 57f, 29f, stroke)
            c.restore()
        }
        flakeBmp = b
        return b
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
        fill.color = Color.WHITE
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
