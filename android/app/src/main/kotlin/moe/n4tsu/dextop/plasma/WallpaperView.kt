package moe.n4tsu.dextop.plasma

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/** Plasma wallpaper; also the desktop click/right-click target. */
internal class WallpaperView(context: Context, private val desktop: Desktop) : View(context) {
    /** What the wallpaper needs to know about, and ask of, the desktop around it. */
    interface Desktop {
        val choice: String
        val book: Boolean
        val dark: Boolean
        val screens: List<Rect>
        val running: Boolean
        val mainHandler: Handler
        fun inBackground(work: () -> Unit)
        fun log(message: String)
        fun wallpaperService(): Any
        fun tapped()
        fun menu(rawX: Float, rawY: Float)
    }

    /** One picture per screen size, so each screen of an extended desktop has the whole wallpaper. */
    private val bitmaps = HashMap<Long, Bitmap>()
    private val detector = android.view.GestureDetector(context, object : android.view.GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean { desktop.tapped(); return true }
        override fun onLongPress(e: MotionEvent) = desktop.menu(e.rawX, e.rawY)
    })

    /** Android's own wallpaper for the "system" choice, read through Dextop's shell access. */
    private var system: Bitmap? = null
    private var systemLoading = false

    fun refresh() {
        bitmaps.values.forEach(Bitmap::recycle)
        bitmaps.clear()
        system?.recycle()
        system = null
        systemLoading = false
        invalidate()
    }

    private fun picture(w: Int, h: Int): Bitmap? {
        if (desktop.choice == "system") {
            val source = system ?: run { loadSystemWallpaper(); return null }
            return bitmaps.getOrPut((w.toLong() shl 32) or h.toLong()) { centerCrop(source, w, h) }
        }
        return bitmaps.getOrPut((w.toLong() shl 32) or h.toLong()) {
            if (desktop.book) BookTheme.wallpaper(w, h, desktop.dark) else PlasmaWallpaper.render(w, h)
        }
    }

    /** The wallpaper no larger than what covers this view; phone wallpapers often are much larger. */
    private fun fitted(source: Bitmap): Bitmap {
        if (width <= 0 || height <= 0) return source
        val scale = maxOf(width / source.width.toFloat(), height / source.height.toFloat())
        if (scale >= 1f) return source
        val small = Bitmap.createScaledBitmap(source, (source.width * scale).roundToInt().coerceAtLeast(1),
            (source.height * scale).roundToInt().coerceAtLeast(1), true)
        if (small !== source) source.recycle()
        return small
    }

    /** [source] scaled to cover [w]×[h], cut to it around the centre. */
    private fun centerCrop(source: Bitmap, w: Int, h: Int): Bitmap {
        val scale = maxOf(w / source.width.toFloat(), h / source.height.toFloat())
        val cropW = (w / scale).roundToInt().coerceIn(1, source.width)
        val cropH = (h / scale).roundToInt().coerceIn(1, source.height)
        val cut = Bitmap.createBitmap(source, (source.width - cropW) / 2, (source.height - cropH) / 2, cropW, cropH)
        return Bitmap.createScaledBitmap(cut, w, h, true).also { if (it !== cut && cut !== source) cut.recycle() }
    }

    private fun loadSystemWallpaper() {
        if (systemLoading) return
        systemLoading = true
        desktop.inBackground {
            val bitmap = runCatching { readSystemWallpaper() }
                .onFailure { desktop.log("Plasma v2 system wallpaper unavailable: ${it.message}") }
                .getOrNull()
            // The shell's main-thread handler: inside this View, `handler` would be View.getHandler(),
            // which is null while the view is detached (e.g. while Plasma restarts).
            desktop.mainHandler.post {
                if (!desktop.running || !systemLoading || desktop.choice != "system") { bitmap?.recycle(); return@post }
                system = bitmap?.let(::fitted)
                invalidate()
            }
        }
    }

    /**
     * The phone's home-screen wallpaper. Dextop itself may not read it (READ_WALLPAPER_INTERNAL),
     * the shell may; a live wallpaper has no picture and leaves the plain background.
     */
    private fun readSystemWallpaper(): Bitmap? {
        val service = desktop.wallpaperService()
        val method = service.javaClass.methods.firstOrNull { it.name == "getWallpaperWithFeature" }
            ?: service.javaClass.methods.first { it.name == "getWallpaper" }
        var strings = 0
        var ints = 0
        val userId = android.os.Process.myUserHandle().hashCode()
        // (callingPkg, featureId, callback, which = FLAG_SYSTEM, outParams, userId, getCropped)
        val args = method.parameterTypes.map { type ->
            when (type) {
                String::class.java -> if (strings++ == 0) "com.android.shell" else null
                Int::class.javaPrimitiveType -> if (ints++ == 0) android.app.WallpaperManager.FLAG_SYSTEM else userId
                Boolean::class.javaPrimitiveType -> true
                android.os.Bundle::class.java -> android.os.Bundle()
                else -> null
            }
        }
        val descriptor = method.invoke(service, *args.toTypedArray()) as? android.os.ParcelFileDescriptor ?: return null
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use(android.graphics.BitmapFactory::decodeStream)
    }

    override fun onDraw(canvas: Canvas) {
        val screens = desktop.screens.ifEmpty { listOf(Rect(0, 0, width, height)) }
        canvas.drawColor(if (desktop.choice == "system") 0xFF101418.toInt() else 0xFF000000.toInt())
        // Rotating or changing resolution left a full-screen picture behind for every old size.
        val sizes = screens.map { (it.width().coerceAtLeast(1).toLong() shl 32) or it.height().coerceAtLeast(1).toLong() }
        bitmaps.keys.retainAll(sizes.toSet())
        screens.forEach { output ->
            val picture = picture(output.width().coerceAtLeast(1), output.height().coerceAtLeast(1)) ?: return@forEach
            canvas.drawBitmap(picture, output.left.toFloat(), output.top.toFloat(), null)
        }
    }

    /** A right-click gesture: its release must not reach the tap detector (which closed the menu). */
    private var secondaryGesture = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && event.isButtonPressed(MotionEvent.BUTTON_SECONDARY)) {
            secondaryGesture = true
            desktop.menu(event.rawX, event.rawY)
            return true
        }
        if (secondaryGesture) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) secondaryGesture = false
            return true
        }
        return detector.onTouchEvent(event)
    }
}
