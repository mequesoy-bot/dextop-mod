package moe.n4tsu.dextop.plasma

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

/** The row of virtual desktops at the top of the overview. */
internal class DesktopStripView(context: Context, private val desktop: Desktop) : View(context) {
    interface Desktop {
        val count: Int
        val current: Int
        val screenWidth: Int
        val screenHeight: Int
        val palette: PlasmaPalette
        /** Where the windows of one virtual desktop are, for its miniature. */
        fun windowsOn(index: Int): List<Rect>
        fun label(index: Int): String
        fun choose(index: Int)
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = PlasmaTheme.sans }
    private val rects = ArrayList<RectF>()

    override fun onDraw(canvas: Canvas) {
        rects.clear()
        val palette = desktop.palette
        val density = resources.displayMetrics.density
        val h = 72 * density
        val w = h * desktop.screenWidth / desktop.screenHeight
        val total = desktop.count * (w + 12 * density) - 12 * density
        var x = width / 2f - total / 2f
        for (index in 0 until desktop.count) {
            val r = RectF(x, 16 * density, x + w, 16 * density + h)
            rects += r
            val current = index == desktop.current
            paint.style = Paint.Style.FILL
            paint.color = if (current) PlasmaTheme.withAlpha(palette.accent, 0x55) else 0x66000000
            canvas.drawRoundRect(r, 6 * density, 6 * density, paint)
            val sx = r.width() / desktop.screenWidth
            val sy = r.height() / desktop.screenHeight
            desktop.windowsOn(index).forEach { frame ->
                paint.color = PlasmaTheme.withAlpha(palette.windowBackground, 0xDD)
                canvas.drawRect(r.left + frame.left * sx, r.top + frame.top * sy,
                    r.left + frame.right * sx, r.top + frame.bottom * sy, paint)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (current) 2 * density else 1f
            paint.color = if (current) palette.accent else 0x66FFFFFF
            canvas.drawRoundRect(r, 6 * density, 6 * density, paint)
            text.textSize = 11.5f * density
            text.color = 0xFFFCFCFC.toInt()
            canvas.drawText(desktop.label(index), r.centerX(), r.bottom + 15 * density, text)
            x += w + 12 * density
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val index = rects.indexOfFirst { it.contains(event.x, event.y) }
            if (index >= 0) desktop.choose(index)
        }
        return true
    }
}
