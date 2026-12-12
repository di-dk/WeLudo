package com.dipesh.weludo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.SystemClock
import android.view.View
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Custom player photos, stored privately on this device. */
object Avatars {
    private val cache = arrayOfNulls<Bitmap>(10)
    private val loaded = BooleanArray(10)

    private fun file(ctx: Context, p: Int) = File(ctx.filesDir, "avatar_$p.png")
    private fun libDir(ctx: Context) = File(ctx.filesDir, "avatar_lib").apply { mkdirs() }

    /** Every photo saved so far, newest first. */
    fun library(ctx: Context): List<File> {
        val dir = libDir(ctx)
        val marker = File(dir, ".migrated")
        if (!marker.exists()) {   // bring in photos set before the library existed
            try {
                for (p in 0..3) { val f = file(ctx, p); if (f.exists()) f.copyTo(File(dir, "a_old_$p.png"), overwrite = true) }
                marker.createNewFile()
            } catch (_: Exception) {
            }
        }
        return (dir.listFiles()?.filter { it.name.endsWith(".png") } ?: emptyList()).sortedByDescending { it.lastModified() }
    }

    /** Give player p a photo from the library. */
    fun use(ctx: Context, p: Int, f: File): Boolean = try {
        f.copyTo(file(ctx, p), overwrite = true)
        f.setLastModified(System.currentTimeMillis())
        loaded[p] = false; cache[p] = null
        true
    } catch (e: Exception) { false }

    fun get(ctx: Context, p: Int): Bitmap? {
        if (!loaded[p]) {
            loaded[p] = true
            val f = file(ctx, p)
            cache[p] = if (f.exists()) BitmapFactory.decodeFile(f.path) else null
        }
        return cache[p]
    }

    /** Loads the picked image, downsampled to at most ~1600px, upright. */
    fun decode(ctx: Context, uri: Uri): Bitmap? = try {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (max(opts.outWidth, opts.outHeight) / (sample * 2) >= 1600) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }
        val rot = if (android.os.Build.VERSION.SDK_INT < 24) 0f else try {
            ctx.contentResolver.openInputStream(uri)?.use {
                when (android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                    6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f
                }
            } ?: 0f
        } catch (_: Exception) { 0f }
        if (bmp != null && rot != 0f) {
            val m = android.graphics.Matrix().apply { postRotate(rot) }
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        } else bmp
    } catch (e: Exception) { null }

    fun save(ctx: Context, p: Int, round: Bitmap): Boolean = try {
        file(ctx, p).outputStream().use { round.compress(Bitmap.CompressFormat.PNG, 100, it) }
        cache[p] = round; loaded[p] = true
        try {   // keep a copy so it can be quick-picked later for any player
            File(libDir(ctx), "a_${System.currentTimeMillis()}.png").outputStream().use { round.compress(Bitmap.CompressFormat.PNG, 100, it) }
            library(ctx).drop(30).forEach { it.delete() }
        } catch (_: Exception) {
        }
        true
    } catch (e: Exception) { false }

    /** Swap two players' photos (used when their colours are swapped). */
    fun swap(ctx: Context, a: Int, b: Int) {
        try {
            val fa = file(ctx, a); val fb = file(ctx, b); val tmp = File(ctx.filesDir, "avatar_tmp.png")
            tmp.delete()
            if (fa.exists()) fa.renameTo(tmp)
            if (fb.exists()) fb.renameTo(fa)
            if (tmp.exists()) tmp.renameTo(fb)
        } catch (_: Exception) {
        }
        loaded[a] = false; loaded[b] = false; cache[a] = null; cache[b] = null
    }

    fun clear(ctx: Context, p: Int) {
        file(ctx, p).delete(); cache[p] = null; loaded[p] = true
    }
}

/** Animated home-screen background: deep gradient with drifting glowing orbs. */
@SuppressLint("ViewConstructor")
class MenuBgView(ctx: Context, private val lowFx: Boolean) : View(ctx) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private var bg: Shader? = null
    private val orbs = Array(10) { floatArrayOf(Math.random().toFloat(), Math.random().toFloat(), 0.05f + Math.random().toFloat() * 0.12f, (it % 4).toFloat()) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        bg = LinearGradient(0f, 0f, w * 0.4f, h.toFloat(),
            intArrayOf(0xFF6A4CFF.toInt(), 0xFF3B2BB8.toInt(), 0xFF1A0F5C.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        fill.color = Color.WHITE; fill.shader = bg; c.drawRect(0f, 0f, w, h, fill); fill.shader = null
        if (lowFx) return
        val t = SystemClock.uptimeMillis() / 1000f
        for ((i, o) in orbs.withIndex()) {
            val x = ((o[0] + t * 0.012f * (1 + i % 3)) % 1.2f - 0.1f) * w
            val y = o[1] * h + sin(t * 0.5f + i) * h * 0.03f
            val r = o[2] * max(w, h)
            fill.color = Color.WHITE
            fill.shader = RadialGradient(x, y, r, withAlpha(PCOLORS[o[3].toInt()], 70), withAlpha(PCOLORS[o[3].toInt()], 0), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r, fill)
        }
        fill.shader = null
        postInvalidateOnAnimation()
    }
}

/** Home-screen header: bouncing LUDO letters, a spinning 3D dice and bobbing 3D pawns. */
class MenuHeaderView(ctx: Context) : View(ctx) {
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val axis = floatArrayOf(0.5f, 0.8f, 0.3f).let { val l = kotlin.math.sqrt(it[0] * it[0] + it[1] * it[1] + it[2] * it[2]); floatArrayOf(it[0] / l, it[1] / l, it[2] / l) }

    private val bp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val br = RectF()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val t = SystemClock.uptimeMillis() / 1000.0
        val logo = Art.piece(Art.P_LOGO)
        if (logo != null) {   // the logo, with pawns and dice either side and the tagline under it
            val lw = min(w * 0.6f, h * 0.6f * logo.width / logo.height); val lh = lw * logo.height / logo.width
            val ly = h * 0.42f + sin(t * 1.6).toFloat() * h * 0.012f
            br.set(w / 2 - lw / 2, ly - lh / 2, w / 2 + lw / 2, ly + lh / 2); c.drawBitmap(logo, null, br, bp)
            val side = (w - lw) / 2
            val sz = min(side * 0.82f, h * 0.44f) / 2
            Art.piece(Art.P_PAWNS)?.let { val y = h * 0.46f + sin(t * 2.0).toFloat() * h * 0.02f; br.set(side / 2 - sz, y - sz, side / 2 + sz, y + sz); c.drawBitmap(it, null, br, bp) }
            Art.piece(Art.P_DICE)?.let {
                val x = w - side / 2; val y = h * 0.46f + sin(t * 2.0 + 1.6).toFloat() * h * 0.02f
                c.save(); c.rotate(sin(t * 1.3).toFloat() * 6f, x, y); br.set(x - sz, y - sz, x + sz, y + sz); c.drawBitmap(it, null, br, bp); c.restore()
            }
            text.shader = null; text.textSize = min(h * 0.085f, w * 0.038f); text.color = 0xCCFFFFFF.toInt()
            c.drawText("Fair dice  ·  Power-ups  ·  2 to 10 players", w / 2, h * 0.88f, text)
            postInvalidateOnAnimation()
            return
        }
        val ts = min(h * 0.40f, w * 0.15f)
        text.textSize = ts; stroke.textSize = ts; stroke.strokeWidth = ts * 0.12f
        val word = "WeLudo"
        val spacing = ts * 0.78f
        val startX = w / 2 - spacing * 2.5f
        for (i in 0..5) {
            val bounce = abs(sin(t * 2.6 - i * 0.55)).toFloat() * ts * 0.12f
            val x = startX + i * spacing
            val y = h * 0.5f - bounce
            stroke.color = 0x66000000; c.drawText(word[i].toString(), x, y + ts * 0.06f, stroke)
            stroke.color = Color.WHITE; c.drawText(word[i].toString(), x, y, stroke)
            text.color = Color.WHITE
            text.shader = LinearGradient(0f, y - ts * 0.8f, 0f, y, lighten(PCOLORS[i % 4], 0.35f), PCOLORS[i % 4], Shader.TileMode.CLAMP)
            c.drawText(word[i].toString(), x, y, text)
            text.shader = null
        }
        // spinning dice
        val dh = min(h * 0.16f, w * 0.07f)
        val face = ((t / 1.6).toInt() % 6) + 1
        val R = M3.mul(M3.axis(axis, t * 1.7), M3.tilt())
        Art.drawDice3D(c, w / 2 + spacing * 3.45f, h * 0.22f + sin(t * 2).toFloat() * dh * 0.2f, dh, R, face % 4, 0f)
        // pawns
        val pr = min(h * 0.1f, w * 0.045f)
        for (i in 0..3) {
            val x = w / 2 + (i - 1.5f) * pr * 2.6f
            val lift = abs(sin(t * 3.0 + i * 0.8)).toFloat() * pr * 0.6f
            Art.drawPawn(c, x, h * 0.93f, pr, i, lift, pr * 3f)
        }
        text.textSize = min(h * 0.09f, w * 0.04f); text.color = 0xCCFFFFFF.toInt()
        c.drawText("fair dice · power-ups · 2 to 10 players", w / 2, h * 0.66f, text)
        postInvalidateOnAnimation()
    }
}

/** A drawable-free rounded avatar circle for menu rows. */
@SuppressLint("ViewConstructor")
class AvatarView(ctx: Context, private val p: Int) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val emoji = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    var bot = false

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        val cx = width / 2f; val cy = height / 2f; val r = s / 2f
        paint.color = PCOLORS[p]
        c.drawRoundRect(cx - r, cy - r, cx + r, cy + r, r * 0.3f, r * 0.3f, paint)
        val av = Avatars.get(context, p)
        if (av != null && !bot) {
            val ir = RectF(cx - r * 0.88f, cy - r * 0.88f, cx + r * 0.88f, cy + r * 0.88f)
            val clip = android.graphics.Path().apply { addRoundRect(ir, r * 0.24f, r * 0.24f, android.graphics.Path.Direction.CW) }
            c.save(); c.clipPath(clip); c.drawBitmap(av, null, ir, paint); c.restore()
        } else {
            paint.color = Color.WHITE
            c.drawCircle(cx, cy, r * 0.82f, paint)
            emoji.textSize = r * 1.0f
            c.drawText(if (bot) "🤖" else "🙂", cx, cy + r * 0.36f, emoji)
        }
    }
}

/** Drag / pinch (or D-pad) to position a photo inside the avatar circle. */
@SuppressLint("ViewConstructor")
class CropView(ctx: Context, private val src: Bitmap) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB3000000.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
    private val hole = android.graphics.Path()
    private var scale = 1f
    private var tx = 0f
    private var ty = 0f
    private var minScale = 1f
    private var cr = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

    private val scaler = android.view.ScaleGestureDetector(ctx, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: android.view.ScaleGestureDetector): Boolean { zoomBy(d.scaleFactor, d.focusX, d.focusY); return true }
    })

    init { isFocusable = true; isFocusableInTouchMode = true }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        cr = min(w, h) * 0.38f
        minScale = (2 * cr) / min(src.width, src.height)
        scale = minScale
        tx = w / 2f - src.width * scale / 2; ty = h / 2f - src.height * scale / 2
        hole.reset()
        hole.addRect(0f, 0f, w.toFloat(), h.toFloat(), android.graphics.Path.Direction.CW)
        hole.addRoundRect(RectF(w / 2f - cr, h / 2f - cr, w / 2f + cr, h / 2f + cr), cr * 0.22f, cr * 0.22f, android.graphics.Path.Direction.CCW)
        ring.strokeWidth = max(3f, cr * 0.02f)
    }

    private fun clampPan() {
        val cx = width / 2f; val cy = height / 2f
        // at minimum zoom rounding can make lo a hair above hi; coerceIn would throw on that
        val loX = cx + cr - src.width * scale; val hiX = cx - cr
        tx = if (loX <= hiX) tx.coerceIn(loX, hiX) else (loX + hiX) / 2
        val loY = cy + cr - src.height * scale; val hiY = cy - cr
        ty = if (loY <= hiY) ty.coerceIn(loY, hiY) else (loY + hiY) / 2
    }

    fun zoomBy(f: Float, fx: Float = width / 2f, fy: Float = height / 2f) {
        if (f.isNaN() || f <= 0f || minScale <= 0f || scale <= 0f) return
        val ns = (scale * f).coerceIn(minScale, minScale * 6f)
        val k = ns / scale
        tx = fx - (fx - tx) * k; ty = fy - (fy - ty) * k
        scale = ns; clampPan(); invalidate()
    }

    fun pan(dx: Float, dy: Float) { tx += dx; ty += dy; clampPan(); invalidate() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        scaler.onTouchEvent(e)
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y; dragging = true }
            android.view.MotionEvent.ACTION_POINTER_DOWN -> dragging = false
            android.view.MotionEvent.ACTION_MOVE -> if (dragging && e.pointerCount == 1 && !scaler.isInProgress) {
                pan(e.x - lastX, e.y - lastY); lastX = e.x; lastY = e.y
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        val step = cr * 0.08f
        when (keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> pan(step, 0f)
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> pan(-step, 0f)
            android.view.KeyEvent.KEYCODE_DPAD_UP -> pan(0f, step)
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> pan(0f, -step)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(0xFF120B3A.toInt())
        c.drawBitmap(src, null, RectF(tx, ty, tx + src.width * scale, ty + src.height * scale), paint)
        c.drawPath(hole, dim)
        c.drawRoundRect(width / 2f - cr, height / 2f - cr, width / 2f + cr, height / 2f + cr, cr * 0.22f, cr * 0.22f, ring)
    }

    /** The circle's contents as a 256px round avatar. */
    fun result(): Bitmap {
        val out = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val k = 256f / (2 * cr)
        val left = (tx - (width / 2f - cr)) * k
        val top = (ty - (height / 2f - cr)) * k
        val shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val m = android.graphics.Matrix()
        m.setScale(scale * k, scale * k); m.postTranslate(left, top)
        shader.setLocalMatrix(m)
        c.drawRect(0f, 0f, 256f, 256f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader })
        return out
    }
}


/**
 * Colour setup: a mini board with the four corners. Tap a corner to select it, drag one corner
 * onto another to swap the two players, and use the hue / shade bars or swatches for any colour.
 */
@SuppressLint("ViewConstructor")
class ColorSetupView(ctx: Context, private val onChange: () -> Unit, private val onSwap: (Int, Int) -> Unit) : View(ctx) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = Color.WHITE; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val quad = Array(4) { RectF() }
    private val hueR = RectF()
    private val toneR = RectF()
    private val swatch = Array(Palette.PRESETS.size) { RectF() }
    private var hueShader: Shader? = null
    var sel = 0
    private var editing = false
    private var dragFrom = -1
    private var dragging = false
    private var downX = 0f; private var downY = 0f
    private var curX = 0f; private var curY = 0f
    private var grab = 0   // 0 none, 1 quadrant, 2 hue, 3 tone

    init { isFocusable = true; isFocusableInTouchMode = true }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val W = w.toFloat(); val H = h.toFloat()
        val wide = W > H * 1.2f
        val pad = min(W, H) * 0.05f
        val S = if (wide) min(H - 2 * pad, W * 0.42f) else min(W - 2 * pad, H * 0.44f)
        val left = if (wide) pad else (W - S) / 2
        val top = if (wide) (H - S) / 2 else pad * 1.6f
        val g = S * 0.03f; val q = (S - g) / 2
        quad[0].set(left, top, left + q, top + q)
        quad[1].set(left + q + g, top, left + S, top + q)
        quad[2].set(left + q + g, top + q + g, left + S, top + S)
        quad[3].set(left, top + q + g, left + q, top + S)
        val cx0 = if (wide) left + S + pad * 1.5f else pad
        val cw = if (wide) W - cx0 - pad else W - 2 * pad
        var y = if (wide) top + S * 0.1f else top + S + pad * 1.6f
        val bh = min(H * 0.06f, cw * 0.1f)
        hueR.set(cx0, y, cx0 + cw, y + bh); y += bh * 2.1f
        toneR.set(cx0, y, cx0 + cw, y + bh); y += bh * 2.0f
        val n = swatch.size; val perRow = 7
        val sw = min(cw / perRow, bh * 1.7f)
        for (i in 0 until n) {
            val col = i % perRow; val row = i / perRow
            val x = cx0 + (cw - sw * perRow) / 2 + col * sw
            swatch[i].set(x + sw * 0.1f, y + row * sw + sw * 0.1f, x + sw * 0.9f, y + row * sw + sw * 0.9f)
        }
        val hues = IntArray(13) { Color.HSVToColor(floatArrayOf(it * 30f % 360f, 1f, 1f)) }
        hueShader = LinearGradient(hueR.left, 0f, hueR.right, 0f, hues, null, Shader.TileMode.CLAMP)
    }

    private fun hsvOf(c: Int): FloatArray { val f = FloatArray(3); Color.colorToHSV(c, f); return f }
    private fun toneOf(c: Int): Float {
        val f = hsvOf(c)
        return if (f[1] >= 0.98f) ((f[2] - 0.45f) / 0.55f * 0.5f).coerceIn(0f, 0.5f) else (0.5f + (1f - f[1]) / 0.6f * 0.5f).coerceIn(0.5f, 1f)
    }
    private fun colorFor(hue: Float, tone: Float): Int {
        val t = tone.coerceIn(0f, 1f)
        val v = if (t < 0.5f) 0.45f + t / 0.5f * 0.55f else 1f
        val s = if (t < 0.5f) 1f else 1f - (t - 0.5f) / 0.5f * 0.6f
        return Color.HSVToColor(floatArrayOf(((hue % 360f) + 360f) % 360f, s, v))
    }

    private fun setColor(c: Int) {
        val cols = PCOLORS.copyOf(); cols[sel] = c or 0xFF000000.toInt()
        Palette.apply(cols); onChange(); invalidate()
    }

    private fun quadAt(x: Float, y: Float): Int { for (i in 0..3) if (quad[i].contains(x, y)) return i; return -1 }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y; curX = x; curY = y; dragging = false
                val q = quadAt(x, y)
                val hr = RectF(hueR); hr.inset(-hr.height() * 0.3f, -hr.height() * 0.8f)
                val tr = RectF(toneR); tr.inset(-tr.height() * 0.3f, -tr.height() * 0.8f)
                grab = when {
                    q >= 0 -> { dragFrom = q; sel = q; 1 }
                    hr.contains(x, y) -> 2
                    tr.contains(x, y) -> 3
                    else -> {
                        for (i in swatch.indices) if (swatch[i].contains(x, y)) setColor(Palette.PRESETS[i])
                        0
                    }
                }
                if (grab >= 2) slide(x)
                invalidate()
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                curX = x; curY = y
                if (grab == 1 && !dragging && kotlin.math.hypot(x - downX, y - downY) > quad[0].width() * 0.12f) dragging = true
                if (grab >= 2) slide(x)
                invalidate()
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                if (grab == 1 && dragging) {
                    val q = quadAt(x, y)
                    if (q >= 0 && q != dragFrom) swapCorners(dragFrom, q)
                }
                grab = 0; dragging = false; dragFrom = -1; invalidate()
            }
        }
        return true
    }

    private fun slide(x: Float) {
        val cur = PCOLORS[sel]
        if (grab == 2) {
            val hue = ((x - hueR.left) / hueR.width()).coerceIn(0f, 1f) * 359.9f
            setColor(colorFor(hue, toneOf(cur)))
        } else if (grab == 3) {
            val t = ((x - toneR.left) / toneR.width()).coerceIn(0f, 1f)
            setColor(colorFor(hsvOf(cur)[0], t))
        }
    }

    private fun swapCorners(a: Int, b: Int) {
        val cols = PCOLORS.copyOf(); val t = cols[a]; cols[a] = cols[b]; cols[b] = t
        Palette.apply(cols); onSwap(a, b); sel = b; onChange(); invalidate()
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        val K = android.view.KeyEvent.KEYCODE_DPAD_LEFT
        when (keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_BUTTON_A -> { editing = !editing; invalidate(); return true }
            K, android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val d = if (keyCode == K) -1 else 1
                if (editing) setColor(colorFor(hsvOf(PCOLORS[sel])[0] + d * 6f, toneOf(PCOLORS[sel])))
                else { sel = intArrayOf(1, 0, 3, 2)[sel]; invalidate() }
                return true
            }
            android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                val d = if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP) 1 else -1
                if (editing) { setColor(colorFor(hsvOf(PCOLORS[sel])[0], toneOf(PCOLORS[sel]) + d * 0.04f)); return true }
                // leave the mini board downwards so the Reset / Done buttons can take focus
                if (d == -1 && (sel == 2 || sel == 3)) return super.onKeyDown(keyCode, event)
                sel = intArrayOf(3, 2, 1, 0)[sel]; invalidate(); return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDraw(c: Canvas) {
        val names = arrayOf("Top-left", "Top-right", "Bottom-right", "Bottom-left")
        for (i in 0..3) {
            val r = quad[i]; val rad = r.width() * 0.14f
            val lifted = dragging && i == dragFrom
            fill.shader = null
            fill.color = darken(PCOLORS[i], 0.3f)
            c.drawRoundRect(r.left, r.top + r.height() * 0.04f, r.right, r.bottom + r.height() * 0.04f, rad, rad, fill)
            fill.color = Color.WHITE
            fill.shader = LinearGradient(0f, r.top, 0f, r.bottom, lighten(PCOLORS[i], 0.2f), PCOLORS[i], Shader.TileMode.CLAMP)
            fill.alpha = if (lifted) 110 else 255
            c.drawRoundRect(r, rad, rad, fill)
            fill.alpha = 255; fill.shader = null
            if (!lifted) Art.drawPawn(c, r.centerX(), r.centerY() + r.height() * 0.12f, r.width() * 0.2f, i, 0f, 1f)
            text.textSize = r.width() * 0.11f
            text.color = if (Palette.isLight(i)) 0xFF3A2A00.toInt() else Color.WHITE
            c.drawText(PNAMES[i], r.centerX(), r.bottom - r.height() * 0.08f, text)
            if (i == sel) {
                stroke.color = Color.WHITE; stroke.strokeWidth = r.width() * (if (editing) 0.07f else 0.045f)
                c.drawRoundRect(r, rad, rad, stroke)
            }
        }
        text.color = Color.WHITE
        // hue bar
        fill.color = Color.WHITE; fill.shader = hueShader
        c.drawRoundRect(hueR, hueR.height() / 2, hueR.height() / 2, fill); fill.shader = null
        val hsv = hsvOf(PCOLORS[sel])
        knob(c, hueR.left + hsv[0] / 360f * hueR.width(), hueR.centerY(), hueR.height() * 0.75f)
        // tone bar
        fill.color = Color.WHITE
        fill.shader = LinearGradient(toneR.left, 0f, toneR.right, 0f,
            intArrayOf(colorFor(hsv[0], 0f), colorFor(hsv[0], 0.5f), colorFor(hsv[0], 1f)), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(toneR, toneR.height() / 2, toneR.height() / 2, fill); fill.shader = null
        knob(c, toneR.left + toneOf(PCOLORS[sel]) * toneR.width(), toneR.centerY(), toneR.height() * 0.75f)
        text.textSize = hueR.height() * 0.6f
        c.drawText("${names[sel]} colour  ·  drag a corner onto another to swap", (hueR.left + hueR.right) / 2, hueR.top - hueR.height() * 0.55f, text)
        // swatches
        for (i in swatch.indices) {
            val r = swatch[i]
            fill.color = Palette.PRESETS[i]
            c.drawCircle(r.centerX(), r.centerY(), r.width() / 2, fill)
            stroke.color = Color.WHITE; stroke.strokeWidth = r.width() * 0.07f
            c.drawCircle(r.centerX(), r.centerY(), r.width() / 2, stroke)
        }
        if (dragging && dragFrom >= 0) {
            fill.color = PCOLORS[dragFrom]
            c.drawCircle(curX, curY, quad[0].width() * 0.22f, fill)
            stroke.color = Color.WHITE; stroke.strokeWidth = quad[0].width() * 0.03f
            c.drawCircle(curX, curY, quad[0].width() * 0.22f, stroke)
            Art.drawPawn(c, curX, curY + quad[0].width() * 0.05f, quad[0].width() * 0.13f, dragFrom, 0f, 1f)
        }
    }

    private fun knob(c: Canvas, x: Float, y: Float, r: Float) {
        fill.shader = null
        fill.color = 0x55000000; c.drawCircle(x, y + r * 0.12f, r, fill)
        fill.color = Color.WHITE; c.drawCircle(x, y, r, fill)
        fill.color = PCOLORS[sel]; c.drawCircle(x, y, r * 0.72f, fill)
    }
}
