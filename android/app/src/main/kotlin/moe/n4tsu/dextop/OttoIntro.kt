package moe.n4tsu.dextop

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View

/**
 * The "Otto DeX" animation as vector frames. Each line of the file is
 * `milliseconds;alpha:x,y,…|x,y,…;alpha:…` on a 3840 × 2160 canvas.
 */
internal class OttoIntro(context: Context) : View(context) {
    private class Shape(val alpha: Int, val path: Path)
    private class Frame(val at: Long, val shapes: List<Shape>)

    private val frames = load(context)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        if (frames.isEmpty()) return
        // Shared by every cover, so lifting the cover never restarts the animation.
        if (began == 0L) began = SystemClock.uptimeMillis()
        val elapsed = SystemClock.uptimeMillis() - began
        val frame = frames.lastOrNull { it.at <= elapsed } ?: frames.first()
        val scale = minOf(width / 3840f, height / 2160f)
        canvas.translate((width - 3840 * scale) / 2, (height - 2160 * scale) / 2)
        canvas.scale(scale, scale)
        frame.shapes.forEach {
            paint.alpha = it.alpha
            canvas.drawPath(it.path, paint)
        }
        if (elapsed < frames.last().at) postInvalidateOnAnimation()
    }

    companion object {
        private var began = 0L
        private var cached: List<Frame>? = null

        /** Forget the clock, so the next opening plays from the start. */
        fun rewind() { began = 0L }

        /** The frames are only needed while the cover is on screen. */
        fun free() { cached = null }

        /** How much of the animation is still to be seen. */
        fun remaining(): Long {
            val length = cached?.lastOrNull()?.at ?: return 0L
            return if (began == 0L) length else (began + length - SystemClock.uptimeMillis()).coerceAtLeast(0L)
        }

        private fun load(context: Context): List<Frame> = cached ?: runCatching {
            context.resources.openRawResource(R.raw.ottodex_intro).bufferedReader().useLines { lines ->
                lines.filter { it.isNotBlank() }.map { line ->
                    val parts = line.split(';')
                    val shapes = parts.drop(1).filter { it.isNotEmpty() }.map { text ->
                        val path = Path().apply { fillType = Path.FillType.EVEN_ODD }
                        text.substringAfter(':').split('|').forEach { ring ->
                            val values = ring.split(',')
                            path.moveTo(values[0].toFloat(), values[1].toFloat())
                            for (i in 2 until values.size step 2) path.lineTo(values[i].toFloat(), values[i + 1].toFloat())
                            path.close()
                        }
                        Shape(text.substringBefore(':').toInt(), path)
                    }
                    Frame(parts[0].toLong(), shapes)
                }.toList()
            }
        }.getOrDefault(emptyList()).also { cached = it }
    }
}
