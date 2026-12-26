package pl.techkrzysiek.betternvr.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.annotation.FontRes
import pl.techkrzysiek.betternvr.R
import kotlin.math.ceil

/** Draws the plate of [PlateLayout]: white text on a rounded, half-transparent black field. */
class CameraPlate(context: Context) {
    private val namePaint = textPaint(context, R.font.poppins_semibold)
    private val timePaint = textPaint(context, R.font.poppins_tabular_medium)
    private val fieldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(FIELD_ALPHA, 0, 0, 0) }
    private val outline = Path()

    /** Draws the plate into the corner of a picture [frameHeight] pixels high. */
    fun draw(canvas: Canvas, frameHeight: Int, name: String, time: String?) {
        val p = place(name, time)
        val k = frameHeight / PlateLayout.FRAME_HEIGHT
        canvas.save()
        canvas.scale(k, k)
        paint(canvas, p, name, time)
        canvas.restore()
    }

    /** The plate alone, as large as on a picture [frameHeight] pixels high. */
    fun bitmap(frameHeight: Int, name: String, time: String?): Bitmap {
        val p = place(name, time)
        val k = frameHeight / PlateLayout.FRAME_HEIGHT
        val bitmap = Bitmap.createBitmap(
            ceil(p.width * k).toInt().coerceAtLeast(1),
            ceil(p.height * k).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(bitmap)
        canvas.scale(k, k)
        canvas.translate(-p.left, -p.top)
        paint(canvas, p, name, time)
        return bitmap
    }

    private fun paint(canvas: Canvas, p: PlatePlacement, name: String, time: String?) {
        canvas.drawRoundRect(p.left, p.top, p.left + p.width, p.top + p.height, p.radius, p.radius, fieldPaint)
        namePaint.textSize = p.nameSize
        canvas.drawText(name, p.textX, p.nameBaseline, namePaint)
        if (time != null) {
            timePaint.textSize = p.timeSize
            canvas.drawText(time, p.textX, p.timeBaseline, timePaint)
        }
    }

    private fun place(name: String, time: String?): PlatePlacement {
        val cap = ink(namePaint, "H", PROBE_TALL)
        val tall = ink(namePaint, TALL_LETTERS, PROBE_TALL)
        val digit = ink(timePaint, "0", PROBE_TALL)
        // The digits of the time font all have one width: measured as zeros, the plate keeps its width while the clock runs.
        val zeros = time?.map { if (it.isDigit()) '0' else it }?.joinToString("")
        return PlateLayout.place(
            PlateMetrics(
                nameCap = cap.height() / PROBE_TALL,
                nameAscent = -tall.top / PROBE_TALL,
                nameDescent = tall.bottom / PROBE_TALL,
                nameWidth = ink(namePaint, name, PROBE_TEXT).right / PROBE_TEXT,
                timeDigit = digit.height() / PROBE_TALL,
                timeBelow = digit.bottom / PROBE_TALL,
                timeWidth = zeros?.let { ink(timePaint, it, PROBE_TEXT).right / PROBE_TEXT } ?: 0f,
            ),
            withTime = time != null,
        )
    }

    /** What [text] covers at font size [size], measured from the start of the line on the baseline. */
    private fun ink(paint: Paint, text: String, size: Float): RectF {
        paint.textSize = size
        paint.getTextPath(text, 0, text.length, 0f, 0f, outline)
        // The form without the flag needs Android 15.
        @Suppress("DEPRECATION")
        return RectF().also { outline.computeBounds(it, true) }
    }

    private companion object {
        /** Opacity of the black field, 0..255. */
        const val FIELD_ALPHA = 143

        /** Font sizes of the measuring: large for letter heights, smaller for whole texts. */
        const val PROBE_TALL = 400f
        const val PROBE_TEXT = 100f
        const val TALL_LETTERS = "Hbdfhklgjpqy"

        fun textPaint(context: Context, @FontRes font: Int) =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
                typeface = context.resources.getFont(font)
                color = Color.WHITE
                hinting = Paint.HINTING_OFF
            }
    }
}
