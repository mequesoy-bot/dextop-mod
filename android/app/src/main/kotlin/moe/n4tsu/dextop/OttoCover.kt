package moe.n4tsu.dextop

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.ImageView

/** The loading screen: its own window, above the desktop and Dextop's other layers. */
internal object OttoCover {
    private val handler = Handler(Looper.getMainLooper())
    private var cover: View? = null
    private var manager: WindowManager? = null
    private var leaving = false
    private val fade = Runnable {
        val view = cover ?: return@Runnable
        leaving = true
        view.animate().alpha(0f).setDuration(600L).withEndAction { remove() }.start()
    }
    private val giveUp = Runnable { remove() }

    /**
     * Shows the cover, or lifts it above windows added since: the new one goes on
     * top before the old one leaves, so nothing shows through.
     */
    fun show(service: AccessibilityService) {
        if (leaving) return
        val windows = service.getSystemService(WindowManager::class.java)
        val next = ImageView(service).apply {
            setBackgroundColor(Color.BLACK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.ottodex_loading)
        }
        val params = WindowManager.LayoutParams(
            -1, -1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Never takes input, so it cannot lock the person out.
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            windowAnimations = 0
        }
        if (runCatching { windows.addView(next, params) }.isFailure) return
        val old = cover
        cover = next
        manager = windows
        // Keep the old one a few frames, until the new one has been drawn.
        if (old != null) handler.postDelayed({ runCatching { windows.removeViewImmediate(old) } }, 100L)
        handler.removeCallbacks(giveUp)
        handler.postDelayed(giveUp, 10_000L)
    }

    /** The desktop is there: keep the name a moment, then fade into it. */
    fun ready() {
        if (cover == null || leaving) return
        handler.removeCallbacks(fade)
        handler.postDelayed(fade, 1_500L)
    }

    fun remove() {
        handler.removeCallbacks(fade)
        handler.removeCallbacks(giveUp)
        cover?.let { runCatching { manager?.removeViewImmediate(it) } }
        cover = null
        manager = null
        leaving = false
    }
}
