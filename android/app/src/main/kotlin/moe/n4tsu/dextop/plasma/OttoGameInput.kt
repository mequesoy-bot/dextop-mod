package moe.n4tsu.dextop.plasma

import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.Toast

/** Keys and mouse on their way to a game: the mapper, its button editor and mouse capture. */
internal class OttoGameInput(private val desktop: Desktop) {
    interface Desktop {
        val context: Context
        /** The app window the mapper would act on. */
        fun gameWindow(): V2Window?
        fun overlayRoot(): FrameLayout?
        /** A Book window or a popup is using the keyboard. */
        val keysBelongElsewhere: Boolean
        fun focusShell()
        fun inject(event: MotionEvent, displayId: Int)
        fun clearOwnWindows()
    }

    private var editor: OttoEditor? = null
    private var mouseWindow: V2Window? = null

    fun toggle() {
        val pkg = desktop.gameWindow()?.packageName ?: return
        mouseOff()
        if (OttoMapper.active && OttoMapper.activePackage == pkg) OttoMapper.stop()
        else OttoMapper.start(desktop.context, pkg)
        desktop.clearOwnWindows()
    }

    fun edit() {
        val window = desktop.gameWindow() ?: return
        val root = desktop.overlayRoot() ?: return
        if (editor != null) return
        mouseOff()
        OttoMapper.stop()
        desktop.clearOwnWindows()
        val pkg = window.packageName
        val profile = OttoMapper.load(desktop.context, pkg)
        val view = OttoEditor(root.context, profile) {
            editor?.let(root::removeView)
            editor = null
            OttoMapper.save(desktop.context, pkg, profile)
            OttoMapper.start(desktop.context, pkg)
        }
        // Exactly over the game's picture.
        val content = IntArray(2).also(window.view.content::getLocationInWindow)
        val origin = IntArray(2).also(root::getLocationInWindow)
        root.addView(view, FrameLayout.LayoutParams(window.view.content.width, window.view.content.height).apply {
            leftMargin = content[0] - origin[0]
            topMargin = content[1] - origin[1]
        })
        editor = view
    }

    private fun mouseOn(window: V2Window) {
        val content = window.view.content
        mouseWindow = window
        desktop.focusShell()
        content.isFocusable = true
        content.isFocusableInTouchMode = true
        content.setOnCapturedPointerListener { _, event ->
            OttoMapper.mouse(event, window.displayWidth, window.displayHeight) { desktop.inject(it, window.displayId) }
            true
        }
        // Capture is only granted once our window has the focus.
        content.postDelayed({
            if (mouseWindow === window) { content.requestFocus(); content.requestPointerCapture() }
        }, 150L)
        Toast.makeText(desktop.context, "Shooting mode. F1 or Esc to release the mouse.", Toast.LENGTH_SHORT).show()
    }

    private fun mouseOff() {
        val window = mouseWindow ?: return
        mouseWindow = null
        window.view.content.setOnCapturedPointerListener(null)
        window.view.content.releasePointerCapture()
        OttoMapper.release()
    }

    /** The system took the mouse back (focus change): leave shooting mode. */
    fun captureLost(window: V2Window) {
        if (window !== mouseWindow || window.view.content.hasPointerCapture()) return
        mouseWindow = null
        window.view.content.setOnCapturedPointerListener(null)
        OttoMapper.release()
    }

    /** True when the key was for the game or the editor. */
    fun key(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        editor?.let { open ->
            if (down && event.repeatCount == 0) {
                if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) open.finish() else open.assign(event.keyCode)
            }
            return true
        }
        if (!OttoMapper.active) return false
        val window = desktop.gameWindow()
        val otherApp = window == null || window.packageName != OttoMapper.activePackage
        // Shortcuts, Book's windows and other apps keep their keys.
        if (window == null || otherApp || desktop.keysBelongElsewhere ||
            event.isMetaPressed || (event.isCtrlPressed && event.isAltPressed)) {
            OttoMapper.release()
            if (otherApp || desktop.keysBelongElsewhere) mouseOff()
            return false
        }
        val capturing = mouseWindow != null
        if (event.keyCode == KeyEvent.KEYCODE_F1 && OttoMapper.hasMouseControls ||
            event.keyCode == KeyEvent.KEYCODE_ESCAPE && capturing) {
            if (down && event.repeatCount == 0) { if (capturing) mouseOff() else mouseOn(window) }
            return true
        }
        return OttoMapper.key(event, window.displayWidth, window.displayHeight) { desktop.inject(it, window.displayId) }
    }

    fun detach() {
        editor = null
        mouseWindow = null
    }
}
