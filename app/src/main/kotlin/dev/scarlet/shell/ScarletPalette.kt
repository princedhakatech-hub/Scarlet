package dev.scarlet.shell

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

object ScarletPalette {
    const val BLACK = 0xFF000000.toInt()
    const val KEY_BG = 0xFF050203.toInt()
    const val KEY_PRESSED = 0xFF2E050A.toInt()
    const val KEY_ACCENT_BG = 0xFF3A060B.toInt()
    const val CRIMSON = 0xFFE50914.toInt()
    const val SCARLET_BRIGHT = 0xFFFF2A3C.toInt()
    const val SCARLET_GLOW = 0xFFFF4D5C.toInt()
    const val EMBER = 0xFF8C1D27.toInt()          // Lifted slightly for OLED readability
    const val BORDER_DIM = 0xFF4D0B10.toInt()
    const val BORDER_KEY = 0xFF8B0000.toInt()
    const val TEXT_MAIN = 0xFFFFECEE.toInt()      // Crisp pale-rose white for active input
    const val TEXT_MUTED = 0xFFB8323D.toInt()     // WCAG-improved muted crimson (~3.9:1 on #000)
    const val TEXT_DIM = 0xFF9E2530.toInt()       // Readable hints & timestamps
    const val TEXT_OK = 0xFFFF7A85.toInt()
    const val TEXT_WARN = 0xFFFF8833.toInt()
    const val TEXT_ERR = 0xFFFF2A3C.toInt()
    const val TRACK_BG = 0xFF1E0407.toInt()

    val MONO: Typeface = Typeface.MONOSPACE
    val MONO_BOLD: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    fun dp(ctx: Context, value: Float): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            ctx.resources.displayMetrics
        ).roundToInt()

    fun dpMin1(ctx: Context, value: Float): Int = max(1, dp(ctx, value))

    fun dpF(ctx: Context, value: Float): Float =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            ctx.resources.displayMetrics
        )

    /**
     * Responsive keyboard height (~33% of screen height, clamped to 224..286dp)
     * so both compact 360x640 and tall 412x915 phones keep clean proportions.
     */
    fun recommendedKeyboardHeightPx(ctx: Context): Int {
        val dm = ctx.resources.displayMetrics
        val minPx = dp(ctx, 224f)
        val maxPx = dp(ctx, 286f)
        return (dm.heightPixels * 0.33f).roundToInt().coerceIn(minPx, maxPx)
    }

    /** Respect Android "Remove animations" / reduced motion accessibility setting. */
    fun animationsEnabled(ctx: Context): Boolean = try {
        Settings.Global.getFloat(
            ctx.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) > 0f
    } catch (_: Throwable) {
        true
    }

    fun dividerLine(ctx: Context): View = View(ctx).apply {
        setBackgroundColor(BORDER_DIM)
    }

    fun boxDrawable(
        fill: Int = BLACK,
        stroke: Int = BORDER_KEY,
        strokePx: Int = 2,
        radiusPx: Float = 4f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        setStroke(max(1, strokePx), stroke)
        cornerRadius = radiusPx
    }

    fun chamferStateDrawable(
        context: Context,
        normalStroke: Int = CRIMSON,
        pressedStroke: Int = SCARLET_BRIGHT,
        normalFill: Int = BLACK,
        pressedFill: Int = KEY_PRESSED,
        cutDp: Float = 7f
    ): Drawable = StateListDrawable().apply {
        addState(
            intArrayOf(android.R.attr.state_pressed),
            chamferIconDrawable(context, pressedStroke, pressedFill, cutDp, strokeDp = 1.6f)
        )
        addState(
            intArrayOf(android.R.attr.state_focused),
            chamferIconDrawable(context, pressedStroke, pressedFill, cutDp, strokeDp = 1.6f)
        )
        addState(
            intArrayOf(),
            chamferIconDrawable(context, normalStroke, normalFill, cutDp, strokeDp = 1.25f)
        )
    }

    fun chamferIconDrawable(
        context: Context,
        strokeColor: Int = CRIMSON,
        fillColor: Int = BLACK,
        cutDp: Float = 7f,
        strokeDp: Float = 1.25f
    ): Drawable = object : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            style = Paint.Style.STROKE
            strokeWidth = max(1f, dpF(context, strokeDp))
        }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val inset = strokePaint.strokeWidth / 2f + 1f
            val l = b.left.toFloat() + inset
            val t = b.top.toFloat() + inset
            val r = b.right.toFloat() - inset
            val bt = b.bottom.toFloat() - inset
            val c = dpF(context, cutDp)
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
 * Minimal crisp vector icons drawn directly on Canvas — balanced handset/camera stroke weight,
 * zero drawable bloat, pixel-sharp on OLED across all densities.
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
    private val path = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val s = minOf(w, h).toFloat()
        if (s <= 0f) return
        val pad = s * 0.26f
        paint.strokeWidth = max(2.5f, s * 0.052f)
        path.reset()

        when (kind) {
            Kind.PHONE -> {
                // Symmetrical crisp tactical handset centered inside the chamfer frame
                val cx = w / 2f
                val cy = h / 2f
                val u = s * 0.23f
                path.moveTo(cx - u * 0.85f, cy - u * 0.90f)
                path.lineTo(cx - u * 0.35f, cy - u * 0.95f)
                path.lineTo(cx - u * 0.15f, cy - u * 0.35f)
                path.lineTo(cx - u * 0.45f, cy - u * 0.08f)
                path.quadTo(cx - u * 0.15f, cy + u * 0.38f, cx + u * 0.12f, cy + u * 0.48f)
                path.lineTo(cx + u * 0.40f, cy + u * 0.18f)
                path.lineTo(cx + u * 0.95f, cy + u * 0.40f)
                path.lineTo(cx + u * 0.88f, cy + u * 0.90f)
                path.quadTo(cx + u * 0.02f, cy + u * 1.05f, cx - u * 0.65f, cy + u * 0.30f)
                path.quadTo(cx - u * 1.02f, cy - u * 0.22f, cx - u * 0.85f, cy - u * 0.90f)
                path.close()
            }
            Kind.CAMERA -> {
                val l = pad
                val r = w - pad
                val t = pad + s * 0.10f
                val b = h - pad - s * 0.04f
                path.moveTo(l, t + s * 0.05f)
                path.lineTo(l + s * 0.12f, t + s * 0.05f)
                path.lineTo(l + s * 0.17f, t - s * 0.04f)
                path.lineTo(r - s * 0.17f, t - s * 0.04f)
                path.lineTo(r - s * 0.12f, t + s * 0.05f)
                path.lineTo(r, t + s * 0.05f)
                path.lineTo(r, b)
                path.lineTo(l, b)
                path.close()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (path.isEmpty) return
        canvas.drawPath(path, paint)
        if (kind == Kind.CAMERA) {
            val s = minOf(width, height).toFloat()
            val pad = s * 0.26f
            val t = pad + s * 0.10f
            val b = height - pad - s * 0.04f
            canvas.drawCircle(width / 2f, (t + b) / 2f + s * 0.02f, s * 0.11f, paint)
        }
    }
}
