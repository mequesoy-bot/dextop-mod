package moe.n4tsu.dextop.plasma

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** OttoDex: options added on top of Dextop. */
internal object OttoDex {
    const val WINDOWS_BAR = "ottodex_windows_bar"
    private const val REMAPS = "ottodex_remaps"
    private fun prefs(context: Context) = context.getSharedPreferences("dextop_book", Context.MODE_PRIVATE)

    fun remaps(context: Context): Map<Int, Int> = prefs(context).getString(REMAPS, "").orEmpty().split(',').mapNotNull {
        val parts = it.split(':')
        val from = parts.getOrNull(0)?.toIntOrNull()
        val to = parts.getOrNull(1)?.toIntOrNull()
        if (from == null || to == null) null else from to to
    }.toMap()

    fun save(context: Context, map: Map<Int, Int>) =
        prefs(context).edit().putString(REMAPS, map.entries.joinToString(",") { "${it.key}:${it.value}" }).apply()

    /** Set while the settings page waits for a physical key. */
    @Volatile var capture: ((Int) -> Unit)? = null
    private var capturedKey = 0
    private val held = HashSet<Int>()

    fun consumeCapture(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP && event.keyCode == capturedKey) { capturedKey = 0; return true }
        val listener = capture ?: return false
        if (event.action != KeyEvent.ACTION_DOWN) return false
        // Back and the system keys stay usable, so capturing can never lock the person out.
        if (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_HOME) return false
        capture = null
        capturedKey = event.keyCode
        Handler(Looper.getMainLooper()).post { listener(capturedKey) }
        return true
    }

    private fun modifierBits(code: Int) = when (code) {
        KeyEvent.KEYCODE_CTRL_LEFT -> KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        KeyEvent.KEYCODE_CTRL_RIGHT -> KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_RIGHT_ON
        KeyEvent.KEYCODE_ALT_LEFT -> KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        KeyEvent.KEYCODE_ALT_RIGHT -> KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON
        KeyEvent.KEYCODE_SHIFT_LEFT -> KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        KeyEvent.KEYCODE_SHIFT_RIGHT -> KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_RIGHT_ON
        KeyEvent.KEYCODE_META_LEFT -> KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON
        KeyEvent.KEYCODE_META_RIGHT -> KeyEvent.META_META_ON or KeyEvent.META_META_RIGHT_ON
        KeyEvent.KEYCODE_CAPS_LOCK -> KeyEvent.META_CAPS_LOCK_ON
        else -> 0
    }

    /** The event as remapped, or [event] itself when nothing changes. */
    fun remap(context: Context, event: KeyEvent): KeyEvent {
        val map = remaps(context)
        if (map.isEmpty()) { held.clear(); return event }
        val source = event.keyCode
        val code = map[source] ?: source
        if (source in map) {
            if (event.action == KeyEvent.ACTION_DOWN) held.add(source) else held.remove(source)
        }
        var meta = event.metaState
        map.keys.forEach { meta = meta and modifierBits(it).inv() }
        // Modifiers still physically held that were not remapped keep their bits.
        held.forEach { key -> map[key]?.let { if (it != KeyEvent.KEYCODE_CAPS_LOCK) meta = meta or modifierBits(it) } }
        meta = KeyEvent.normalizeMetaState(meta)
        if (code == source && meta == event.metaState) return event
        return KeyEvent(event.downTime, event.eventTime, event.action, code, event.repeatCount, meta,
            event.deviceId, if (code == source) event.scanCode else 0, event.flags, event.source)
    }

    private val targets = listOf(
        KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_CTRL_LEFT,
        KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_TAB,
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_FORWARD_DEL, KeyEvent.KEYCODE_F5,
    )

    fun name(code: Int) = when (code) {
        KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT -> "Windows"
        else -> KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").replace('_', ' ')
    }

    @Composable
    fun Page(context: Context, host: BookHost, changed: () -> Unit) {
        var backup by remember { mutableStateOf("") }
        val colors = MaterialTheme.colorScheme
        var map by remember { mutableStateOf(remaps(context)) }
        var waiting by remember { mutableStateOf(false) }
        var from by remember { mutableStateOf<Int?>(null) }
        var bar by remember { mutableStateOf(BookStore.flag(context, WINDOWS_BAR, true)) }
        var previews by remember { mutableStateOf(BookStore.flag(context, "ottodex_preview", true)) }
        var mixer by remember { mutableStateOf(OttoMixer.enabled(context)) }
        var sounds by remember { mutableStateOf(BookStore.flag(context, OttoSound.ENABLED, false)) }
        DisposableEffect(Unit) { onDispose { capture = null } }
        fun finish(to: Int) {
            val key = from ?: return
            capture = null
            from = null
            map = if (key == to) map - key else map + (key to to)
            save(context, map)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BookGroup(null, listOf({ shape ->
                BookSwitchItem("Windows-style taskbar", bar, {
                    bar = it; BookStore.setFlag(context, WINDOWS_BAR, it); changed()
                }, shape, summary = "A single bar at the bottom", symbol = "dock_to_bottom")
            }, { shape ->
                BookSwitchItem("Window previews", previews, {
                    previews = it; BookStore.setFlag(context, "ottodex_preview", it)
                }, shape, summary = "Rest the mouse on a running app", symbol = "dock_to_bottom")
            }, { shape ->
                BookSwitchItem("Volume per app", mixer, {
                    mixer = it; OttoMixer.setEnabled(context, host, it)
                }, shape, summary = "Mixer in the Tools panel", symbol = "settings")
            }, { shape ->
                BookSwitchItem("App sounds", sounds, {
                    sounds = it; BookStore.setFlag(context, OttoSound.ENABLED, it)
                }, shape, summary = "Each app opens with its own chime", symbol = "settings")
            }))
            if (sounds) host.openApps().forEach { (pkg, label) ->
                Row {
                    Text(label, color = colors.onSurface)
                    TextButton(onClick = { OttoSound.play(context, pkg, preview = true) }) { Text("Play") }
                    TextButton(onClick = { OttoSound.change(context, pkg) }) { Text("Change sound") }
                }
            }
            Text("Full screen: Ctrl + Alt + F. The same shortcut brings the bars back.", color = colors.onSurface)
            Row {
                TextButton(onClick = { host.background {
                    val result = OttoBackup.export(context, host)
                    Handler(Looper.getMainLooper()).post { backup = result }
                } }) { Text("Export settings") }
                TextButton(onClick = { host.background {
                    val result = OttoBackup.import(context, host)
                    Handler(Looper.getMainLooper()).post {
                        backup = result
                        map = remaps(context)
                        bar = BookStore.flag(context, WINDOWS_BAR, true)
                        previews = BookStore.flag(context, "ottodex_preview", true)
                        mixer = OttoMixer.enabled(context)
                        sounds = BookStore.flag(context, OttoSound.ENABLED, false)
                        OttoMixer.ensure(context, host)
                        changed()
                    }
                } }) { Text("Import settings") }
            }
            if (backup.isNotEmpty()) Text(backup, color = colors.primary)
            Text("Remap keys", style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            map.forEach { (key, to) ->
                Row {
                    Text("${name(key)}  →  ${name(to)}", color = colors.onSurface)
                    TextButton(onClick = { map = map - key; save(context, map) }) { Text("Remove") }
                }
            }
            when {
                waiting -> Text("Press the physical key you want to change…", color = colors.primary)
                from != null -> {
                    Text("What should ${name(from!!)} do? Pick one or press another key.", color = colors.primary)
                    targets.chunked(3).forEach { line ->
                        Row { line.forEach { code -> TextButton(onClick = { finish(code) }) { Text(name(code)) } } }
                    }
                }
            }
            Row {
                TextButton(onClick = {
                    from = null
                    waiting = true
                    capture = { first -> waiting = false; from = first; capture = { finish(it) } }
                }) { Text("Add key") }
                if (waiting || from != null) TextButton(onClick = { capture = null; waiting = false; from = null }) { Text("Cancel") }
                if (map.isNotEmpty()) TextButton(onClick = { map = emptyMap(); save(context, map) }) { Text("Reset all") }
            }
        }
    }
}
