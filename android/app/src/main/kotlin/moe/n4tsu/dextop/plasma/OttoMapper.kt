package moe.n4tsu.dextop.plasma

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** Buttons of one game, as fractions of its window. */
internal class OttoProfile(
    val keys: MutableMap<Int, PointF> = mutableMapOf(),
    /** Centre of the on-screen stick that W A S D move. */
    var stick: PointF? = null,
    /** Where a finger drags to turn the camera, and what the mouse buttons touch. */
    var look: PointF? = null,
    var fire: PointF? = null,
    var aim: PointF? = null,
    var sensitivity: Float = 1f,
)

/** Keyboard to touch, for games without keyboard or controller support. */
internal object OttoMapper {
    var active by mutableStateOf(false)
    var activePackage = ""
        private set
    private const val STICK = -1
    private val movement = setOf(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D)

    private fun prefs(context: Context) = context.getSharedPreferences("dextop_book", Context.MODE_PRIVATE)

    fun load(context: Context, pkg: String): OttoProfile {
        val profile = OttoProfile()
        runCatching {
            val root = JSONObject(prefs(context).getString("ottodex_map_$pkg", null) ?: return profile)
            val keys = root.getJSONObject("keys")
            keys.keys().forEach { code ->
                val point = keys.getJSONArray(code)
                profile.keys[code.toInt()] = PointF(point.getDouble(0).toFloat(), point.getDouble(1).toFloat())
            }
            fun point(name: String) = root.optJSONArray(name)?.let { PointF(it.getDouble(0).toFloat(), it.getDouble(1).toFloat()) }
            profile.stick = point("stick")
            profile.look = point("look")
            profile.fire = point("fire")
            profile.aim = point("aim")
            profile.sensitivity = root.optDouble("sensitivity", 1.0).toFloat()
        }
        return profile
    }

    fun save(context: Context, pkg: String, profile: OttoProfile) {
        val keys = JSONObject()
        profile.keys.forEach { (code, p) ->
            keys.put(code.toString(), org.json.JSONArray().put(p.x.toDouble()).put(p.y.toDouble()))
        }
        val root = JSONObject().put("keys", keys)
        listOf("stick" to profile.stick, "look" to profile.look, "fire" to profile.fire, "aim" to profile.aim).forEach { (name, p) ->
            p?.let { root.put(name, org.json.JSONArray().put(it.x.toDouble()).put(it.y.toDouble())) }
        }
        root.put("sensitivity", profile.sensitivity.toDouble())
        prefs(context).edit().putString("ottodex_map_$pkg", root.toString()).apply()
    }

    // Fingers currently down: a key code (or the stick) to its slot and place in display pixels.
    private val fingers = LinkedHashMap<Int, Pair<Int, PointF>>()
    private val directions = HashSet<Int>()
    private var profile = OttoProfile()
    private var downTime = 0L
    private var inject: ((MotionEvent) -> Unit)? = null

    fun start(context: Context, pkg: String) {
        release()
        profile = load(context, pkg)
        activePackage = pkg
        active = profile.keys.isNotEmpty() || profile.stick != null || profile.look != null ||
            profile.fire != null || profile.aim != null
    }

    fun stop() {
        release()
        active = false
        // It points at a window of the desktop.
        inject = null
    }

    val hasMouseControls get() = profile.look != null || profile.fire != null || profile.aim != null
    private const val LOOK = -2
    private const val FIRE = -3
    private const val AIM = -4
    private val idle = android.os.Handler(android.os.Looper.getMainLooper())
    private val liftLook = Runnable { lift(LOOK) }

    /** One captured mouse event: movement drags the camera finger, buttons tap their spots. */
    fun mouse(event: MotionEvent, width: Int, height: Int, sink: (MotionEvent) -> Unit) {
        inject = sink
        val button = when (event.actionButton) {
            MotionEvent.BUTTON_PRIMARY -> FIRE to profile.fire
            MotionEvent.BUTTON_SECONDARY -> AIM to profile.aim
            else -> null
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS -> button?.let { (id, p) ->
                if (p != null && id !in fingers) press(id, PointF(p.x * width, p.y * height))
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> button?.let { (id, _) -> lift(id) }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_MOVE -> {
                val centre = profile.look ?: return
                var dx = event.x
                var dy = event.y
                for (i in 0 until event.historySize) {
                    dx += event.getHistoricalX(i)
                    dy += event.getHistoricalY(i)
                }
                dx *= profile.sensitivity
                dy *= profile.sensitivity
                if (dx == 0f && dy == 0f) return
                val start = PointF(centre.x * width, centre.y * height)
                if (LOOK !in fingers) press(LOOK, PointF(start.x, start.y))
                var from = fingers[LOOK]!!.second
                // Out of room: lift and put the finger back in the middle.
                val x = from.x + dx
                val y = from.y + dy
                if (kotlin.math.abs(x - start.x) > width * .2f || kotlin.math.abs(y - start.y) > height * .3f ||
                    x < 1f || y < 1f || x > width - 1f || y > height - 1f) {
                    lift(LOOK)
                    press(LOOK, PointF(start.x, start.y))
                    from = start
                }
                val slot = fingers[LOOK]!!.first
                fingers[LOOK] = slot to PointF((from.x + dx).coerceIn(1f, width - 1f), (from.y + dy).coerceIn(1f, height - 1f))
                send(MotionEvent.ACTION_MOVE)
                idle.removeCallbacks(liftLook)
                idle.postDelayed(liftLook, 250L)
            }
        }
    }

    /** Lifts every finger, so no button stays held after a window change. */
    fun release() {
        idle.removeCallbacks(liftLook)
        if (fingers.isNotEmpty()) send(MotionEvent.ACTION_CANCEL)
        fingers.clear()
        directions.clear()
    }

    private fun send(action: Int) {
        val count = fingers.size
        if (count == 0) return
        val properties = fingers.values.map { (slot, _) ->
            MotionEvent.PointerProperties().apply { id = slot; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }.toTypedArray()
        val places = fingers.values.map { (_, p) ->
            MotionEvent.PointerCoords().apply { x = p.x; y = p.y; pressure = 1f; size = 1f }
        }.toTypedArray()
        inject?.invoke(MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, count, properties, places,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0))
    }

    private fun press(key: Int, place: PointF) {
        val slot = (0..15).first { free -> fingers.values.none { it.first == free } }
        if (fingers.isEmpty()) downTime = SystemClock.uptimeMillis()
        fingers[key] = slot to place
        send(if (fingers.size == 1) MotionEvent.ACTION_DOWN
            else MotionEvent.ACTION_POINTER_DOWN or ((fingers.size - 1) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
    }

    private fun lift(key: Int) {
        val index = fingers.keys.indexOf(key)
        if (index < 0) return
        send(if (fingers.size == 1) MotionEvent.ACTION_UP
            else MotionEvent.ACTION_POINTER_UP or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
        fingers.remove(key)
    }

    /** True when the key belongs to the game's buttons. */
    fun key(event: KeyEvent, width: Int, height: Int, sink: (MotionEvent) -> Unit): Boolean {
        inject = sink
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        val centre = profile.stick
        if (centre != null && code in movement) {
            if (down) { if (!directions.add(code)) return true } else directions.remove(code)
            if (directions.isEmpty()) { lift(STICK); return true }
            val reach = minOf(width, height) * .12f
            var x = 0f
            var y = 0f
            if (KeyEvent.KEYCODE_A in directions) x -= 1f
            if (KeyEvent.KEYCODE_D in directions) x += 1f
            if (KeyEvent.KEYCODE_W in directions) y -= 1f
            if (KeyEvent.KEYCODE_S in directions) y += 1f
            if (x != 0f && y != 0f) { x *= .707f; y *= .707f }
            if (STICK !in fingers) press(STICK, PointF(centre.x * width, centre.y * height))
            val slot = fingers[STICK]!!.first
            fingers[STICK] = slot to PointF(centre.x * width + x * reach, centre.y * height + y * reach)
            send(MotionEvent.ACTION_MOVE)
            return true
        }
        val point = profile.keys[code] ?: return false
        if (down) { if (code !in fingers) press(code, PointF(point.x * width, point.y * height)) } else lift(code)
        return true
    }

    @Composable
    fun Content(context: Context, host: BookHost) {
        val colors = MaterialTheme.colorScheme
        val target = host.mapperTarget()
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (target == null) {
                Text("Open the game first, click its window and come back here.", color = colors.onSurface)
                return@Column
            }
            Text("Game: $target", style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            Button(onClick = { host.mapperEdit() }) { Text("Place buttons") }
            TextButton(onClick = { host.mapperToggle() }) {
                Text(if (active && activePackage == target) "Turn mapping off" else "Turn mapping on")
            }
            TextButton(onClick = { stop(); save(context, target, OttoProfile()) }) { Text("Delete this game's buttons") }
            var sensitivity by androidx.compose.runtime.remember(target) { mutableStateOf(load(context, target).sensitivity) }
            Text("Mouse sensitivity", color = colors.onSurface)
            androidx.compose.foundation.layout.Row {
                listOf("Low" to .6f, "Medium" to 1f, "High" to 1.6f).forEach { (label, value) ->
                    TextButton(onClick = {
                        sensitivity = value
                        save(context, target, load(context, target).also { it.sensitivity = value })
                        if (active) start(context, target)
                    }) { Text(if (sensitivity == value) "● $label" else label) }
                }
            }
            Text("Shooting mode: press F1 to capture the mouse, F1 or Esc to release it. Needs a real mouse.",
                color = colors.onSurface)
            Text("Shortcut: Ctrl + Alt + M. Turns keys and mouse into touches. " +
                "Some online games ban key mappers.", color = colors.onSurfaceVariant)
        }
    }
}

/** Drawn over the game's window: click a spot, then press the key that will touch it. */
internal class OttoEditor(
    context: Context,
    private val profile: OttoProfile,
    private val done: () -> Unit,
) : View(context) {
    private var pending: PointF? = null
    /** Which special control the next click places; -1 when placing a key. */
    private var placing = -1
    private val specials = listOf("WASD stick", "Camera", "Left click", "Right click", "Done")
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun special(index: Int) = RectF(width * index / 5f + 4 * density, height - 52 * density,
        width * (index + 1) / 5f - 4 * density, height - 10 * density)

    fun assign(code: Int) {
        val spot = pending ?: return
        profile.keys[code] = spot
        pending = null
        invalidate()
    }

    fun finish() = done()

    private fun label(canvas: Canvas, text: String, x: Float, y: Float) {
        paint.color = -0x1
        paint.textSize = 14 * density
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(text, x, y + 5 * density, paint)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0x99000000.toInt())
        fun dot(p: PointF, text: String, radius: Float, color: Int) {
            paint.color = color
            canvas.drawCircle(p.x * width, p.y * height, radius * density, paint)
            label(canvas, text, p.x * width, p.y * height)
        }
        profile.stick?.let { dot(it, "WASD", 42f, 0x8033AA66.toInt()) }
        profile.keys.forEach { (code, p) ->
            dot(p, KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_"), 24f, 0xCC3366CC.toInt())
        }
        profile.look?.let { dot(it, "CAM", 30f, 0x80AA44AA.toInt()) }
        profile.fire?.let { dot(it, "LMB", 24f, 0xCCAA3333.toInt()) }
        profile.aim?.let { dot(it, "RMB", 24f, 0xCCAA7733.toInt()) }
        pending?.let { dot(it, "¿?", 24f, 0xCCCC6633.toInt()) }
        label(canvas, when {
            placing == 0 -> "Click the centre of the game's joystick"
            placing == 1 -> "Click an empty area where you drag to look around"
            placing >= 2 -> "Click the game button for that mouse button"
            pending != null -> "Press the key for this spot"
            else -> "Click: new button · click one: remove it · Esc: done"
        }, width / 2f, 28 * density)
        specials.forEachIndexed { index, name ->
            val box = special(index)
            paint.color = 0xFF222222.toInt()
            canvas.drawRoundRect(box, 12 * density, 12 * density, paint)
            label(canvas, name, box.centerX(), box.centerY())
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_UP) return true
        val chosen = specials.indices.firstOrNull { special(it).contains(event.x, event.y) }
        if (chosen == specials.lastIndex) { done(); return true }
        if (chosen != null) { placing = chosen; pending = null; invalidate(); return true }
        val spot = PointF(event.x / width, event.y / height)
        fun near(p: PointF) = kotlin.math.hypot(p.x * width - event.x, p.y * height - event.y) < 28 * density
        val existing = profile.keys.entries.firstOrNull { near(it.value) }?.key
        when {
            placing >= 0 -> {
                when (placing) {
                    0 -> profile.stick = spot
                    1 -> profile.look = spot
                    2 -> profile.fire = spot
                    else -> profile.aim = spot
                }
                placing = -1
            }
            existing != null -> profile.keys.remove(existing)
            profile.stick?.let(::near) == true -> profile.stick = null
            profile.look?.let(::near) == true -> profile.look = null
            profile.fire?.let(::near) == true -> profile.fire = null
            profile.aim?.let(::near) == true -> profile.aim = null
            else -> pending = spot
        }
        invalidate()
        return true
    }
}
