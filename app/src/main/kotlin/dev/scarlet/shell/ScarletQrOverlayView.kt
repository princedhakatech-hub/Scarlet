package dev.scarlet.shell

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Full-screen OLED offline QR viewer (`qr <text>`).
 * Tap the QR to toggle high-contrast white-on-black vs classic black-on-white for stubborn scanners.
 */
class ScarletQrOverlayView(
    context: Context,
    private val onClose: () -> Unit
) : LinearLayout(context) {

    private var qrMatrix: Array<BooleanArray>? = null
    private var standardContrast = true // Black modules on white quiet zone (most reliable for cameras)

    private val titleView: TextView
    private val captionView: TextView
    private val qrCanvas: View
    private val fgPaint = Paint().apply { style = Paint.Style.FILL }
    private val bgPaint = Paint().apply { style = Paint.Style.FILL }

    init {
        orientation = VERTICAL
        setBackgroundColor(ScarletPalette.BLACK)
        gravity = Gravity.CENTER_HORIZONTAL

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(10f))
        }
        titleView = TextView(context).apply {
            text = "SCARLET :: QR MATRIX"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 12.5f
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
        }
        header.addView(titleView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(context).apply {
            text = "[CLOSE]"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11.5f
            setTextColor(ScarletPalette.TEXT_MAIN)
            setPadding(dp(10f), dp(4f), dp(4f), dp(4f))
            setOnClickListener { onClose() }
        })
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(ScarletPalette.dividerLine(context), LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        val centerWrap = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24f), dp(24f), dp(24f), dp(24f))
        }

        qrCanvas = object : View(context) {
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val m = qrMatrix ?: return
                val n = m.size
                val quiet = 4
                val total = n + quiet * 2
                val side = minOf(width, height).toFloat()
                val cell = side / total
                val ox = (width - side) / 2f
                val oy = (height - side) / 2f

                bgPaint.color = if (standardContrast) Color.WHITE else Color.BLACK
                fgPaint.color = if (standardContrast) Color.BLACK else ScarletPalette.SCARLET_BRIGHT
                canvas.drawRect(ox, oy, ox + side, oy + side, bgPaint)

                for (y in 0 until n) {
                    for (x in 0 until n) {
                        if (m[y][x]) {
                            val l = ox + (x + quiet) * cell
                            val t = oy + (y + quiet) * cell
                            canvas.drawRect(l, t, l + cell + 0.5f, t + cell + 0.5f, fgPaint)
                        }
                    }
                }
            }
        }.apply {
            setOnClickListener {
                standardContrast = !standardContrast
                invalidate()
            }
        }

        val qrSize = (context.resources.displayMetrics.widthPixels * 0.78f).toInt().coerceAtMost(dp(320f))
        centerWrap.addView(qrCanvas, LayoutParams(qrSize, qrSize))

        captionView = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(ScarletPalette.TEXT_DIM)
            setPadding(0, dp(16f), 0, 0)
        }
        centerWrap.addView(captionView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        addView(centerWrap, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun show(text: String): Boolean {
        val m = ScarletQrEncoder.encode(text) ?: return false
        qrMatrix = m
        standardContrast = true
        setBackgroundColor(ScarletPalette.BLACK)
        titleView.setTextColor(ScarletPalette.SCARLET_BRIGHT)
        captionView.setTextColor(ScarletPalette.TEXT_DIM)
        captionView.text = "${text.take(96)}\n\n[tap QR to toggle white / crimson OLED mode]"
        qrCanvas.invalidate()
        return true
    }

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
    private fun dpMin1(v: Float): Int = ScarletPalette.dpMin1(context, v)
}
