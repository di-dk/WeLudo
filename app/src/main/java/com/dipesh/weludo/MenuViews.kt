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
    private val cache = arrayOfNulls<Bitmap>(4)
    private val loaded = BooleanArray(4)

    private fun file(ctx: Context, p: Int) = File(ctx.filesDir, "avatar_$p.png")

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
        true
    } catch (e: Exception) { false }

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

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val t = SystemClock.uptimeMillis() / 1000.0
        val ts = min(h * 0.42f, w * 0.2f)
        text.textSize = ts; stroke.textSize = ts; stroke.strokeWidth = ts * 0.12f
        val word = "LUDO"
        val spacing = ts * 0.78f
        val startX = w / 2 - spacing * 1.5f
        for (i in 0..3) {
            val bounce = abs(sin(t * 2.6 - i * 0.55)).toFloat() * ts * 0.12f
            val x = startX + i * spacing
            val y = h * 0.5f - bounce
            stroke.color = 0x66000000; c.drawText(word[i].toString(), x, y + ts * 0.06f, stroke)
            stroke.color = Color.WHITE; c.drawText(word[i].toString(), x, y, stroke)
            text.color = Color.WHITE
            text.shader = LinearGradient(0f, y - ts * 0.8f, 0f, y, lighten(PCOLORS[i], 0.35f), PCOLORS[i], Shader.TileMode.CLAMP)
            c.drawText(word[i].toString(), x, y, text)
            text.shader = null
        }
        // spinning dice
        val dh = min(h * 0.16f, w * 0.07f)
        val face = ((t / 1.6).toInt() % 6) + 1
        val R = M3.mul(M3.axis(axis, t * 1.7), M3.tilt())
        Art.drawDice3D(c, w / 2 + spacing * 2.35f, h * 0.22f + sin(t * 2).toFloat() * dh * 0.2f, dh, R, face % 4, 0f)
        // pawns
        val pr = min(h * 0.1f, w * 0.045f)
        for (i in 0..3) {
            val x = w / 2 + (i - 1.5f) * pr * 2.6f
            val lift = abs(sin(t * 3.0 + i * 0.8)).toFloat() * pr * 0.6f
            Art.drawPawn(c, x, h * 0.93f, pr, i, lift, pr * 3f)
        }
        text.textSize = min(h * 0.09f, w * 0.04f); text.color = 0xCCFFFFFF.toInt()
        c.drawText("WeLudo · fair dice · power mode", w / 2, h * 0.66f, text)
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
        c.drawCircle(cx, cy, r, paint)
        val av = Avatars.get(context, p)
        if (av != null && !bot) {
            c.drawBitmap(av, null, RectF(cx - r * 0.86f, cy - r * 0.86f, cx + r * 0.86f, cy + r * 0.86f), paint)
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
        hole.addCircle(w / 2f, h / 2f, cr, android.graphics.Path.Direction.CCW)
        ring.strokeWidth = max(3f, cr * 0.02f)
    }

    private fun clampPan() {
        val cx = width / 2f; val cy = height / 2f
        tx = tx.coerceIn(cx + cr - src.width * scale, cx - cr)
        ty = ty.coerceIn(cy + cr - src.height * scale, cy - cr)
    }

    fun zoomBy(f: Float, fx: Float = width / 2f, fy: Float = height / 2f) {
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
        c.drawCircle(width / 2f, height / 2f, cr, ring)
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
        c.drawCircle(128f, 128f, 128f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader })
        return out
    }
}
