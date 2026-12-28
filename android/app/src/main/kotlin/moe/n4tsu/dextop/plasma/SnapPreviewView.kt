package moe.n4tsu.dextop.plasma

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** KWin quick-tile outline shown while dragging a window to a screen edge. */
internal class SnapPreviewView(context: Context, private val paletteProvider: () -> PlasmaPalette) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var target: RectF? = null
    private val current = RectF()
    private var animator: ValueAnimator? = null
    private var alphaValue = 0f
    private val density = resources.displayMetrics.density

    fun show(next: RectF?) {
        if (next == target || (next != null && target != null && next == target)) return
        val from = RectF(current)
        val fromAlpha = alphaValue
        target = next
        animator?.cancel()
        if (next != null && fromAlpha == 0f) from.set(next.centerX(), next.centerY(), next.centerX(), next.centerY())
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200L
            interpolator = PlasmaTheme.outCubic
            addUpdateListener {
                val t = it.animatedValue as Float
                val to = next ?: from
                current.set(from.left + (to.left - from.left) * t, from.top + (to.top - from.top) * t,
                    from.right + (to.right - from.right) * t, from.bottom + (to.bottom - from.bottom) * t)
                alphaValue = fromAlpha + ((if (next == null) 0f else 1f) - fromAlpha) * t
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (alphaValue <= 0f) return
        val palette = paletteProvider()
        paint.style = Paint.Style.FILL
        paint.color = PlasmaTheme.withAlpha(palette.accent, (0x40 * alphaValue).toInt())
        canvas.drawRoundRect(current, 8 * density, 8 * density, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * density
        paint.color = PlasmaTheme.withAlpha(palette.accent, (0xDD * alphaValue).toInt())
        canvas.drawRoundRect(current, 8 * density, 8 * density, paint)
    }
}
