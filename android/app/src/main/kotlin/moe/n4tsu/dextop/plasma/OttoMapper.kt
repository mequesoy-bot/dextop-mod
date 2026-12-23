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
            root.optJSONArray("stick")?.let { profile.stick = PointF(it.getDouble(0).toFloat(), it.getDouble(1).toFloat()) }
        }
        return profile
    }

    fun save(context: Context, pkg: String, profile: OttoProfile) {
        val keys = JSONObject()
        profile.keys.forEach { (code, p) ->
            keys.put(code.toString(), org.json.JSONArray().put(p.x.toDouble()).put(p.y.toDouble()))
        }
        val root = JSONObject().put("keys", keys)
        profile.stick?.let { root.put("stick", org.json.JSONArray().put(it.x.toDouble()).put(it.y.toDouble())) }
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
        active = profile.keys.isNotEmpty() || profile.stick != null
    }

    fun stop() {
        release()
        active = false
    }

    /** Lifts every finger, so no button stays held after a window change. */
    fun release() {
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
                Text("Abre primero el juego, haz clic en su ventana y vuelve aquí.", color = colors.onSurface)
                return@Column
            }
            Text("Juego: $target", style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            Button(onClick = { host.mapperEdit() }) { Text("Colocar botones") }
            TextButton(onClick = { host.mapperToggle() }) {
                Text(if (active && activePackage == target) "Desactivar mapeo" else "Activar mapeo")
            }
            TextButton(onClick = { stop(); save(context, target, OttoProfile()) }) { Text("Borrar botones de este juego") }
            Text("Atajo: Ctrl + Alt + M. Convierte teclas en toques; no mueve la cámara con el mouse. " +
                "Algunos juegos en línea prohíben mapeadores.", color = colors.onSurfaceVariant)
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
    private var placingStick = false
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stickButton get() = RectF(12 * density, height - 56 * density, 172 * density, height - 12 * density)
    private val doneButton get() = RectF(184 * density, height - 56 * density, 300 * density, height - 12 * density)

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
        pending?.let { dot(it, "¿?", 24f, 0xCCCC6633.toInt()) }
        label(canvas, when {
            placingStick -> "Haz clic en el centro de la palanca del juego"
            pending != null -> "Presiona la tecla para este punto"
            else -> "Clic: nuevo botón · clic sobre uno: quitarlo · Esc: terminar"
        }, width / 2f, 28 * density)
        paint.color = 0xFF222222.toInt()
        canvas.drawRoundRect(stickButton, 12 * density, 12 * density, paint)
        canvas.drawRoundRect(doneButton, 12 * density, 12 * density, paint)
        label(canvas, "Palanca WASD", stickButton.centerX(), stickButton.centerY())
        label(canvas, "Listo", doneButton.centerX(), doneButton.centerY())
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_UP) return true
        if (doneButton.contains(event.x, event.y)) { done(); return true }
        if (stickButton.contains(event.x, event.y)) { placingStick = true; pending = null; invalidate(); return true }
        val spot = PointF(event.x / width, event.y / height)
        fun near(p: PointF) = kotlin.math.hypot(p.x * width - event.x, p.y * height - event.y) < 28 * density
        val existing = profile.keys.entries.firstOrNull { near(it.value) }?.key
        when {
            placingStick -> { profile.stick = spot; placingStick = false }
            existing != null -> profile.keys.remove(existing)
            profile.stick?.let(::near) == true -> profile.stick = null
            else -> pending = spot
        }
        invalidate()
        return true
    }
}
