package dev.scarlet.shell

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View

object ScarletPalette {
    const val BLACK = 0xFF000000.toInt()
    const val KEY_BG = 0xFF050203.toInt()
    const val KEY_PRESSED = 0xFF2E050A.toInt()
    const val CRIMSON = 0xFFE50914.toInt()
    const val SCARLET_BRIGHT = 0xFFFF2A3C.toInt()
    const val EMBER = 0xFF7A1018.toInt()
    const val BORDER_DIM = 0xFF4D0B10.toInt()
    const val BORDER_KEY = 0xFF8B0000.toInt()
    const val TEXT_MAIN = 0xFFFFE8EA.toInt()
    const val TEXT_MUTED = 0xFFB8323D.toInt()
    const val TEXT_OK = 0xFFFF6B76.toInt()
    const val TRACK_BG = 0xFF1E0407.toInt()

    val MONO: Typeface = Typeface.MONOSPACE
    val MONO_BOLD: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    fun dp(ctx: Context, value: Float): Int =
        (value * ctx.resources.displayMetrics.density + 0.5f).toInt()

    fun boxDrawable(
        fill: Int = BLACK,
        stroke: Int = BORDER_KEY,
        strokePx: Int = 2,
        radiusPx: Float = 4f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        setStroke(strokePx, stroke)
        cornerRadius = radiusPx
    }

    fun chamferIconDrawable(
        context: Context,
        strokeColor: Int = CRIMSON,
        fillColor: Int = Color.BLACK,
        cutDp: Float = 8f
    ): android.graphics.drawable.Drawable = object : android.graphics.drawable.Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            style = Paint.Style.STROKE
            strokeWidth = dp(context, 1.25f).toFloat()
        }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val l = b.left.toFloat() + 2f
            val t = b.top.toFloat() + 2f
            val r = b.right.toFloat() - 2f
            val bt = b.bottom.toFloat() - 2f
            val c = dp(context, cutDp).toFloat()
            path.reset()
            path.moveTo(l + c, t)
            path.lineTo(r - c, t)
            path.lineTo(r, t + c)
            path.lineTo(r, bt - c)
            path.lineTo(r - c, bt)
            path.lineTo(l + c, bt)
            path.lineTo(l, bt - c)
            path.lineTo(l, t + c)
            path.close()
            canvas.drawPath(path, fillPaint)
            canvas.drawPath(path, strokePaint)
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            strokePaint.alpha = alpha
        }

        override fun setColorFilter(cf: android.graphics.ColorFilter?) {
            fillPaint.colorFilter = cf
            strokePaint.colorFilter = cf
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }
}

/**
 * Minimal crisp vector icons drawn directly on Canvas — zero drawable bloat, pixel-sharp on OLED.
 */
class ScarletIconView(
    context: Context,
    private val kind: Kind,
    private val color: Int = ScarletPalette.SCARLET_BRIGHT
) : View(context) {
    enum class Kind { PHONE, CAMERA }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = this@ScarletIconView.color
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val s = minOf(w, h)
        val pad = s * 0.27f
        paint.strokeWidth = (s * 0.055f).coerceAtLeast(3f)

        when (kind) {
            Kind.PHONE -> {
                val p = Path().apply {
                    moveTo(pad + s * 0.08f, pad + s * 0.04f)
                    lineTo(pad + s * 0.19f, pad + s * 0.04f)
                    lineTo(pad + s * 0.23f, pad + s * 0.19f)
                    lineTo(pad + s * 0.15f, pad + s * 0.26f)
                    quadTo(
                        pad + s * 0.21f, pad + s * 0.36f,
                        pad + s * 0.30f, pad + s * 0.39f
                    )
                    lineTo(pad + s * 0.37f, pad + s * 0.31f)
                    lineTo(pad + s * 0.48f, pad + s * 0.37f)
                    lineTo(pad + s * 0.46f, pad + s * 0.47f)
                    quadTo(
                        pad + s * 0.24f, pad + s * 0.50f,
                        pad + s * 0.08f, pad + s * 0.25f
                    )
                    quadTo(
                        pad + s * 0.04f, pad + s * 0.14f,
                        pad + s * 0.08f, pad + s * 0.04f
                    )
                    close()
                }
                canvas.drawPath(p, paint)
            }
            Kind.CAMERA -> {
                val l = pad
                val r = w - pad
                val t = pad + s * 0.09f
                val b = h - pad - s * 0.03f
                val body = Path().apply {
                    moveTo(l, t + s * 0.05f)
                    lineTo(l + s * 0.12f, t + s * 0.05f)
                    lineTo(l + s * 0.17f, t - s * 0.03f)
                    lineTo(r - s * 0.17f, t - s * 0.03f)
                    lineTo(r - s * 0.12f, t + s * 0.05f)
                    lineTo(r, t + s * 0.05f)
                    lineTo(r, b)
                    lineTo(l, b)
                    close()
                }
                canvas.drawPath(body, paint)
                canvas.drawCircle(w / 2f, (t + b) / 2f + s * 0.02f, s * 0.11f, paint)
            }
        }
    }
}
