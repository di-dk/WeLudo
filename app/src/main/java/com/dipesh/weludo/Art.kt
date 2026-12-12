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
import kotlin.math.floor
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
        for (i in pawnTint.indices) pawnTint[i] = null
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

    // ---------- artwork images (res/drawable-nodpi/art_*.png) ----------
    private var res: android.content.res.Resources? = null
    fun init(ctx: android.content.Context) { res = ctx.applicationContext.resources }

    private val assetCache = HashMap<Int, Bitmap>()
    private fun asset(id: Int): Bitmap? {
        assetCache[id]?.let { return it }
        val r = res ?: return null
        val o = android.graphics.BitmapFactory.Options().apply { inScaled = false }
        val b = android.graphics.BitmapFactory.decodeResource(r, id, o) ?: return null
        assetCache[id] = b
        return b
    }

    private val powerRes = intArrayOf(
        R.drawable.art_rocket, R.drawable.art_shield, R.drawable.art_magic, R.drawable.art_fire, R.drawable.art_tnt,
        R.drawable.art_mine, R.drawable.art_ice, R.drawable.art_launcher, R.drawable.art_warp, R.drawable.art_lightning,
        R.drawable.art_blizzard, R.drawable.art_heart, R.drawable.art_bonus, R.drawable.art_swap,
        R.drawable.art_flood, R.drawable.art_trampoline, R.drawable.art_push, R.drawable.art_tornado, R.drawable.art_banana,
        R.drawable.art_plant, R.drawable.art_sprout, R.drawable.art_horseshoe
    )
    const val TROPHY = 100
    const val IMPACT = 101
    const val CROWN = 102
    const val CONFETTI = 103
    const val SKULL = 104
    const val SWORDS = 105
    const val FIREWORKS = 106
    const val BITE = 107
    const val HORSE_RUN = 108
    // board, lightning and menu pieces
    const val P_BOLT = 0; const val P_CLOUD = 1; const val P_ZAP = 2; const val P_LOGO = 3; const val P_PAWNS = 4; const val P_DICE = 5
    const val P_CELL = 6; const val P_STAR = 7; const val P_FRAME = 8; const val P_SOCKET = 9; const val P_ARROW = 10; const val P_MEDAL = 11; const val P_WOOD = 12; const val P_SPAN = 13
    private val pieceRes = intArrayOf(
        R.drawable.art_bolt, R.drawable.art_cloud, R.drawable.art_zap, R.drawable.art_logo, R.drawable.art_pawns, R.drawable.art_dicepair,
        R.drawable.art_cell, R.drawable.art_star, R.drawable.art_frame, R.drawable.art_socket, R.drawable.art_arrow, R.drawable.art_medal, R.drawable.art_wood, R.drawable.art_span
    )
    fun piece(k: Int): Bitmap? = asset(pieceRes[k])
    fun explosionArt(): Bitmap? = asset(R.drawable.art_explosion)

    private val pawnTint = arrayOfNulls<Bitmap>(10)
    /** The white pawn artwork tinted to a player's colour (its shading and highlights are kept). */
    private fun pawnArt(p: Int): Bitmap? {
        pawnTint[p]?.let { return it }
        val base = asset(R.drawable.art_pawn) ?: return null
        val b = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val pt = Paint(Paint.FILTER_BITMAP_FLAG)
        pt.colorFilter = android.graphics.LightingColorFilter(lighten(PCOLORS[p], 0.12f), 0x00141414)
        Canvas(b).drawBitmap(base, 0f, 0f, pt)
        pawnTint[p] = b
        return b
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
        if (type == TROPHY) asset(R.drawable.art_trophy)?.let { return it }
        if (type == IMPACT) asset(R.drawable.art_impact)?.let { return it }
        if (type == CROWN) asset(R.drawable.art_crown)?.let { return it }
        if (type == CONFETTI) asset(R.drawable.art_confetti)?.let { return it }
        if (type == SKULL) asset(R.drawable.art_skull)?.let { return it }
        if (type == SWORDS) asset(R.drawable.art_swords)?.let { return it }
        if (type == FIREWORKS) asset(R.drawable.art_fireworks)?.let { return it }
        if (type == BITE) asset(R.drawable.art_plantbite)?.let { return it }
        if (type == HORSE_RUN) asset(R.drawable.art_horserun)?.let { return it }
        if (type in powerRes.indices) asset(powerRes[type])?.let { return it }
        if (type == Pw.SHIELD) return shieldObj()   // lit 3D reliefs, one size each
        if (type == Pw.ICE) return crystal()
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
            Pw.WARP -> {
                P.reset()
                for (i in 0 until 10) {
                    val rr = if (i % 2 == 0) 44.0 else 19.0
                    val a = -PI / 2 + i * PI / 5
                    val px = 50f + (cos(a) * rr).toFloat(); val py = 52f + (sin(a) * rr).toFloat()
                    if (i == 0) P.moveTo(px, py) else P.lineTo(px, py)
                }
                P.close()
                fill.color = 0xFFB26A00.toInt(); c.save(); c.translate(0f, 3f); c.drawPath(P, fill); c.restore()
                grad(20f, 8f, 80f, 96f, 0xFFFFF9C4.toInt(), 0xFFFFC107.toInt(), 0xFFFF8F00.toInt()); c.drawPath(P, fill)
                fill.shader = null
                stroke.color = Color.WHITE; stroke.strokeWidth = 3.5f; stroke.strokeJoin = Paint.Join.ROUND; c.drawPath(P, stroke)
                fill.color = 0xAAFFFFFF.toInt(); c.drawOval(36f, 30f, 50f, 42f, fill)
            }
            Pw.LIGHTNING -> {
                P.reset(); P.moveTo(60f, 3f); P.lineTo(22f, 54f); P.lineTo(46f, 54f); P.lineTo(36f, 97f); P.lineTo(80f, 40f); P.lineTo(55f, 40f); P.lineTo(68f, 3f); P.close()
                fill.color = 0xFFB26A00.toInt(); c.save(); c.translate(2f, 3f); c.drawPath(P, fill); c.restore()
                grad(0f, 3f, 0f, 97f, 0xFFFFFDE7.toInt(), 0xFFFFEB3B.toInt(), 0xFFFF8F00.toInt()); c.drawPath(P, fill)
                fill.shader = null
                stroke.color = Color.WHITE; stroke.strokeWidth = 3f; stroke.strokeJoin = Paint.Join.ROUND; c.drawPath(P, stroke)
            }
            Pw.BLIZZARD -> {
                val flake = snowflake()
                fill.style = Paint.Style.FILL
                fill.color = 0xFF01579B.toInt(); c.drawCircle(50f, 53f, 44f, fill)
                fill.color = Color.WHITE
                fill.shader = RadialGradient(40f, 38f, 60f, 0xFFB3E5FC.toInt(), 0xFF0288D1.toInt(), Shader.TileMode.CLAMP)
                c.drawCircle(50f, 50f, 44f, fill); fill.shader = null
                stroke.color = Color.WHITE; stroke.strokeWidth = 3.5f; c.drawCircle(50f, 50f, 44f, stroke)
                c.drawBitmap(flake, null, RectF(14f, 14f, 86f, 86f), bmp)
            }
            Pw.HEART -> {
                P.reset(); P.moveTo(50f, 90f)
                P.cubicTo(8f, 60f, 6f, 26f, 29f, 17f); P.cubicTo(41f, 13f, 50f, 22f, 50f, 30f)
                P.cubicTo(50f, 22f, 59f, 13f, 71f, 17f); P.cubicTo(94f, 26f, 92f, 60f, 50f, 90f); P.close()
                fill.color = 0xFF7F0000.toInt(); c.save(); c.translate(0f, 3f); c.drawPath(P, fill); c.restore()
                grad(10f, 14f, 90f, 90f, 0xFFFF8A80.toInt(), 0xFFE53935.toInt(), 0xFFB71C1C.toInt()); c.drawPath(P, fill)
                fill.shader = null
                stroke.color = Color.WHITE; stroke.strokeWidth = 3.5f; stroke.strokeJoin = Paint.Join.ROUND; c.drawPath(P, stroke)
                fill.color = 0xAAFFFFFF.toInt(); c.drawOval(22f, 24f, 38f, 38f, fill)
            }
            Pw.BONUS -> {
                grad(16f, 0f, 84f, 0f, 0xFFFF8A80.toInt(), 0xFFE53935.toInt(), 0xFFB71C1C.toInt()); c.drawRoundRect(16f, 44f, 84f, 94f, 5f, 5f, fill)
                grad(12f, 0f, 88f, 0f, 0xFFFFAB91.toInt(), 0xFFF4511E.toInt(), 0xFFBF360C.toInt()); c.drawRoundRect(11f, 30f, 89f, 48f, 5f, 5f, fill)
                grad(42f, 0f, 58f, 0f, 0xFFFFF59D.toInt(), 0xFFFFC107.toInt()); c.drawRect(43f, 30f, 57f, 94f, fill)
                fill.shader = null
                fill.color = 0xFFFFC107.toInt(); c.drawOval(27f, 10f, 50f, 31f, fill); c.drawOval(50f, 10f, 73f, 31f, fill)
                fill.color = 0xFFFF8F00.toInt(); c.drawOval(34f, 16f, 46f, 27f, fill); c.drawOval(54f, 16f, 66f, 27f, fill)
                fill.color = 0xFFFFE082.toInt(); c.drawCircle(50f, 28f, 6f, fill)
                fill.color = 0x44FFFFFF; c.drawRoundRect(20f, 48f, 40f, 90f, 3f, 3f, fill)
            }
            Pw.SWAP -> {
                fill.color = 0xFF00602A.toInt(); c.drawCircle(50f, 53f, 44f, fill)
                fill.color = Color.WHITE
                fill.shader = RadialGradient(40f, 38f, 60f, 0xFF9CFFCB.toInt(), 0xFF00B84D.toInt(), Shader.TileMode.CLAMP)
                c.drawCircle(50f, 50f, 44f, fill); fill.shader = null
                stroke.color = Color.WHITE; stroke.strokeWidth = 3.5f; c.drawCircle(50f, 50f, 44f, stroke)
                stroke.strokeWidth = 8f; stroke.strokeCap = Paint.Cap.ROUND
                fill.color = Color.WHITE
                for (i in 0..1) {
                    c.save(); c.rotate(i * 180f, 50f, 50f)
                    c.drawArc(RectF(26f, 26f, 74f, 74f), 200f, 118f, false, stroke)
                    P.reset(); P.moveTo(77f, 49f); P.lineTo(79f, 32f); P.lineTo(62f, 43f); P.close(); c.drawPath(P, fill)
                    c.restore()
                }
            }
            Pw.FLOOD, Pw.TRAMPOLINE, Pw.PUSH, Pw.TORNADO, Pw.BANANA, Pw.PLANT, Pw.BRIDGE, Pw.HORSE -> {   // stand-in badge until artwork for these is added
                val base = when (type) { Pw.FLOOD -> 0xFF0288D1.toInt(); Pw.TRAMPOLINE -> 0xFFFB8C00.toInt(); Pw.TORNADO -> 0xFF607D8B.toInt(); Pw.BANANA -> 0xFF7CB342.toInt(); Pw.PLANT -> 0xFF2E7D32.toInt(); Pw.BRIDGE -> 0xFF558B2F.toInt(); Pw.HORSE -> 0xFF8D6E63.toInt(); else -> 0xFFD32F2F.toInt() }
                fill.color = darken(base, 0.4f); c.drawCircle(50f, 53f, 44f, fill)
                fill.color = Color.WHITE
                fill.shader = RadialGradient(40f, 38f, 60f, lighten(base, 0.5f), base, Shader.TileMode.CLAMP)
                c.drawCircle(50f, 50f, 44f, fill); fill.shader = null
                stroke.color = Color.WHITE; stroke.strokeWidth = 3.5f; c.drawCircle(50f, 50f, 44f, stroke)
                emoji.textSize = 50f
                c.drawText(Pw.ICON[type], 50f, 68f, emoji)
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

    // ---------- per-pixel 3D rendering (same idea as the pawns: computed once, then reused) ----------

    /**
     * Renders a lit 3D relief from a height field. [shape] gets x, y in -1..1 and fills
     * out = [height, r, g, b, alpha, shine]; it returns false outside the object.
     * Surface normals come from the height differences, then the surface is lit from the top-left
     * with a specular highlight, so flat planes look like cut facets and curved ones look rounded.
     */
    private fun relief(S: Int, shape: (Float, Float, FloatArray) -> Boolean): Bitmap {
        val h = FloatArray(S * S); val inside = BooleanArray(S * S)
        val col = FloatArray(S * S * 5)
        val o = FloatArray(6)
        for (j in 0 until S) for (i in 0 until S) {
            val k = j * S + i
            if (shape((i + 0.5f) / S * 2f - 1f, (j + 0.5f) / S * 2f - 1f, o)) {
                inside[k] = true; h[k] = o[0]
                col[k * 5] = o[1]; col[k * 5 + 1] = o[2]; col[k * 5 + 2] = o[3]; col[k * 5 + 3] = o[4]; col[k * 5 + 4] = o[5]
            }
        }
        val px = IntArray(S * S)
        val lx = -0.45f; val ly = -0.6f; val lz = 0.66f
        val hz = lz + 1f
        val hl = sqrt(lx * lx + ly * ly + hz * hz)
        val step = 2f / S
        for (j in 0 until S) for (i in 0 until S) {
            val k = j * S + i
            if (!inside[k]) continue
            val li = i > 0 && inside[k - 1]; val ri = i < S - 1 && inside[k + 1]
            val ui = j > 0 && inside[k - S]; val di = j < S - 1 && inside[k + S]
            val wx = (if (li) 1 else 0) + (if (ri) 1 else 0); val wy = (if (ui) 1 else 0) + (if (di) 1 else 0)
            val dx = if (wx == 0) 0f else ((if (ri) h[k + 1] else h[k]) - (if (li) h[k - 1] else h[k])) / (wx * step)
            val dy = if (wy == 0) 0f else ((if (di) h[k + S] else h[k]) - (if (ui) h[k - S] else h[k])) / (wy * step)
            var nx = -dx; var ny = -dy; var nz = 1f
            val nl = sqrt(nx * nx + ny * ny + nz * nz)
            nx /= nl; ny /= nl; nz /= nl
            val diff = max(0f, nx * lx + ny * ly + nz * lz)
            val shine = col[k * 5 + 4]
            val spec = max(0f, (nx * lx + ny * ly + nz * hz) / hl).pow(42f) * shine
            val lit = 0.40f + 0.80f * diff
            val r = (col[k * 5] * lit + spec).coerceIn(0f, 1f)
            val g = (col[k * 5 + 1] * lit + spec).coerceIn(0f, 1f)
            val bl = (col[k * 5 + 2] * lit + spec).coerceIn(0f, 1f)
            val al = (col[k * 5 + 3] + spec * 0.6f).coerceIn(0f, 1f)
            px[k] = Color.argb((al * 255).toInt(), (r * 255).toInt(), (g * 255).toInt(), (bl * 255).toInt())
        }
        return Bitmap.createBitmap(px, S, S, Bitmap.Config.ARGB_8888)
    }

    /** A cut block of ice: eight chiselled side facets and a flat top; clear in the middle, frosty at the edges. */
    private fun iceBlockShape(x: Float, y: Float, o: FloatArray): Boolean {
        var hm = 0.42f
        var which = 8
        for (k in 0 until 8) {
            val a = (k * 45.0 + 22.5) * PI / 180.0
            val off = 0.80f + 0.07f * ((k * 5) % 3 - 1)
            val hk = (off - (x * cos(a).toFloat() + y * sin(a).toFloat())) * 1.5f
            if (hk < hm) { hm = hk; which = k }
        }
        if (hm <= 0f) return false
        val edge = 1f - min(1f, hm / 0.42f)
        val crack = abs(x * 0.8f + y * 0.5f - 0.12f) < 0.009f && x > -0.3f && x < 0.3f
        o[0] = hm * 0.6f
        o[1] = if (crack) 0.95f else 0.80f + 0.04f * (which % 2); o[2] = if (crack) 0.98f else 0.93f; o[3] = 1f
        o[4] = if (crack) 0.7f else 0.46f + 0.44f * edge
        o[5] = 1.5f
        return true
    }

    /** A hexagonal ice crystal cut like a gem. */
    private fun crystalShape(x: Float, y: Float, o: FloatArray): Boolean {
        var hm = 0.62f      // small flat table on top
        var which = 12
        for (k in 0 until 6) {
            val a = (k * 60.0 + 30.0) * PI / 180.0      // steep girdle facets
            val hk = (0.70f - (x * cos(a).toFloat() + y * 0.72f * sin(a).toFloat())) * 2.4f
            if (hk < hm) { hm = hk; which = k }
            val a2 = k * 60.0 * PI / 180.0               // shallower crown facets, turned 30 degrees
            val hk2 = 0.30f + (0.62f - (x * cos(a2).toFloat() + y * 0.72f * sin(a2).toFloat())) * 0.85f
            if (hk2 < hm) { hm = hk2; which = 6 + k }
        }
        if (hm <= 0f) return false
        val tint = 0.90f + 0.05f * (which % 3)
        val glow = 0.12f * max(0f, 1f - (x * x + y * y) * 1.6f)
        o[0] = hm * 0.6f
        o[1] = min(1f, 0.62f * tint + glow); o[2] = min(1f, 0.88f * tint + glow); o[3] = 1f
        o[4] = 0.96f; o[5] = 2.0f
        return true
    }

    /** A domed metal shield: raised silver rim, bulging cyan face, embossed white cross. */
    private fun shieldShape(x: Float, y: Float, o: FloatArray): Boolean {
        if (y > 0.96f) return false
        val w = if (y < -0.05f) 0.80f else 0.80f * (1f - ((y + 0.05f) / 1.01f).pow(2.1f)).coerceAtLeast(0f).pow(0.62f)
        val e = min(w - abs(x), y + 0.90f)
        if (e <= 0f) return false
        val rim = 0.13f
        if (e < rim) {
            o[0] = 0.10f + 0.10f * sin(PI * e / rim).toFloat()
            o[1] = 0.90f; o[2] = 0.95f; o[3] = 1f; o[4] = 1f; o[5] = 1.2f
            return true
        }
        val bx = x / 0.85f; val by = (y + 0.1f) / 1.05f
        var hgt = 0.12f + 0.26f * sqrt(max(0f, 1f - bx * bx - by * by))
        val cross = (abs(x) < 0.10f && y > -0.58f && y < 0.42f) || (abs(y + 0.16f) < 0.10f && abs(x) < 0.42f)
        val k = ((y + 0.9f) / 1.8f).coerceIn(0f, 1f)
        if (cross) { hgt += 0.05f; o[1] = 1f; o[2] = 1f; o[3] = 1f }
        else { o[1] = 0.30f * (1f - k); o[2] = 0.88f - 0.30f * k; o[3] = 1f - 0.22f * k }
        o[0] = hgt; o[4] = 1f; o[5] = 0.9f
        return true
    }

    private var iceBmp: Bitmap? = null
    fun iceBlock(): Bitmap = asset(R.drawable.art_iceblock) ?: iceBmp ?: relief(176, ::iceBlockShape).also { iceBmp = it }
    private var crystalBmp: Bitmap? = null
    fun crystal(): Bitmap = crystalBmp ?: relief(160, ::crystalShape).also { crystalBmp = it }
    private var shieldBmp: Bitmap? = null
    fun shieldObj(): Bitmap = shieldBmp ?: relief(176, ::shieldShape).also { shieldBmp = it }

    private fun smooth(a: Float, b: Float, v: Float): Float { val t = ((v - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }
    private fun fmod(a: Float, b: Float): Float { val m = a % b; return if (m < 0f) m + b else m }

    /** Distance from the centre of the nearest honeycomb cell: 0 in the middle, 0.5 on the cell wall. */
    private fun hexDist(px: Float, py: Float): Float {
        val sy = 1.7320508f
        val ax = fmod(px, 1f) - 0.5f; val ay = fmod(py, sy) - sy / 2
        val bx = fmod(px - 0.5f, 1f) - 0.5f; val by = fmod(py - sy / 2, sy) - sy / 2
        val useA = ax * ax + ay * ay < bx * bx + by * by
        val gx = abs(if (useA) ax else bx); val gy = abs(if (useA) ay else by)
        return max(gx, gx * 0.5f + gy * 0.8660254f)
    }

    private var domeBmp: Bitmap? = null
    /**
     * Energy-shield bubble rendered as a real sphere: see-through in the middle, brighter towards the rim
     * (as glass is), a honeycomb that curves round the surface, and a specular highlight.
     */
    fun dome(): Bitmap {
        asset(R.drawable.art_bubble)?.let { return it }
        domeBmp?.let { return it }
        val S = 208
        val px = IntArray(S * S)
        val lx = -0.45f; val ly = -0.6f; val lz = 0.66f
        val hz = lz + 1f
        val hl = sqrt(lx * lx + ly * ly + hz * hz)
        for (j in 0 until S) for (i in 0 until S) {
            val x = (i + 0.5f) / S * 2f - 1f; val y = (j + 0.5f) / S * 2f - 1f
            val r2 = x * x + y * y
            if (r2 >= 1f) continue
            val z = sqrt(1f - r2)
            val fres = (1f - z) * (1f - z)
            val edge = smooth(0.40f, 0.5f, hexDist(x / (1f + z) * 5.4f, y / (1f + z) * 5.4f))
            val ndl = max(0f, x * lx + y * ly + z * lz)
            val spec = max(0f, (x * lx + y * ly + z * hz) / hl).pow(70f)
            val sheen = ndl * ndl * ndl * 0.22f
            val rimAA = smooth(1f, 0.97f, sqrt(r2))
            val a = ((0.05f + 0.80f * fres + edge * (0.20f + 0.30f * fres) + sheen + spec) * rimAA).coerceIn(0f, 1f)
            val w = (edge * 0.45f + sheen * 1.5f + spec + fres * 0.35f).coerceIn(0f, 1f)   // how far towards white
            val r = 0.10f + 0.90f * w; val g = 0.85f + 0.15f * w; val b = 1f
            px[j * S + i] = Color.argb((a * 255).toInt(), (r * 255).toInt(), (g * 255).toInt(), (b * 255).toInt())
        }
        return Bitmap.createBitmap(px, S, S, Bitmap.Config.ARGB_8888).also { domeBmp = it }
    }

    private fun hash(ix: Int, iy: Int): Float {
        var h = ix * 374761393 + iy * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }

    /** Smooth value noise that repeats every [py] units vertically, so the flame animation loops seamlessly. */
    private fun vnoise(x: Float, y: Float, py: Int): Float {
        val x0 = floor(x).toInt(); val y0 = floor(y).toInt()
        var fx = x - x0; var fy = y - y0
        fx = fx * fx * (3f - 2f * fx); fy = fy * fy * (3f - 2f * fy)
        val ya = ((y0 % py) + py) % py; val yb = (((y0 + 1) % py) + py) % py
        val a = hash(x0, ya); val b = hash(x0 + 1, ya); val c = hash(x0, yb); val d = hash(x0 + 1, yb)
        return (a + (b - a) * fx) * (1f - fy) + (c + (d - c) * fx) * fy
    }

    private var flameBmps: Array<Bitmap>? = null
    /**
     * Animated fire: 12 looping frames of a turbulent flame, shaded per pixel from a white-hot core
     * through yellow and orange to dark red at the licking edges.
     */
    fun flames(): Array<Bitmap> {
        flameBmps?.let { return it }
        val N = 12; val W = 64; val H = 96
        val frames = Array(N) { f ->
            val off = f * 4f / N
            val px = IntArray(W * H)
            for (j in 0 until H) for (i in 0 until W) {
                val u = (i + 0.5f) / W * 2f - 1f
                val v = 1f - (j + 0.5f) / H
                val turb = vnoise(u * 1.6f + 10f, v * 3f - off, 4) * 0.62f + vnoise(u * 3.2f + 20f, v * 6f - off * 2f, 8) * 0.38f
                val sway = (turb - 0.5f) * 0.8f * v
                var width = (0.86f * (1f - v).pow(0.95f) + 0.03f) * (0.72f + 0.56f * vnoise(u * 0.9f + 5f, v * 4f - off, 4))
                if (v < 0.14f) width *= sqrt(min(1f, v / 0.14f * 0.7f + 0.3f))
                val d = abs(u - sway) / width
                if (d >= 1f) continue
                val t = ((1f - d).pow(0.8f) * (1.25f - v * 0.8f) * (0.45f + 1.1f * turb)).coerceIn(0f, 1f)
                val a = smooth(0.06f, 0.30f, t) * smooth(0f, 0.08f, v)
                val r: Float; val g: Float; val b: Float
                if (t < 0.35f) { val k = t / 0.35f; r = 0.80f + 0.20f * k; g = 0.10f + 0.35f * k; b = 0.02f }
                else if (t < 0.65f) { val k = (t - 0.35f) / 0.30f; r = 1f; g = 0.45f + 0.42f * k; b = 0.02f + 0.18f * k }
                else { val k = (t - 0.65f) / 0.35f; r = 1f; g = 0.87f + 0.13f * k; b = 0.20f + 0.70f * k }
                px[j * W + i] = Color.argb((a * 255).toInt(), (r * 255).toInt(), (g * 255).toInt(), (b * 255).toInt())
            }
            Bitmap.createBitmap(px, W, H, Bitmap.Config.ARGB_8888)
        }
        flameBmps = frames
        return frames
    }

    /** Pre-compute the heavier sprites off the UI thread. */
    fun warm() { flames(); dome(); iceBlock(); for (i in powerRes.indices) powerSprite(i, 64); for (p in 0..3) pawn(p) }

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
