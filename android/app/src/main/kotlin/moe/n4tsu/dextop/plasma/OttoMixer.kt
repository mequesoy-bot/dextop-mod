package moe.n4tsu.dextop.plasma

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** A volume of its own for every application, on top of the phone's media volume. */
internal object OttoMixer {
    const val ENABLED = "ottodex_mixer"
    private const val PREFIX = "ottodex_volume_"
    private val handler = Handler(Looper.getMainLooper())
    private var looping = false
    // The desktop can be restarted; the loop always talks to the newest one.
    private var current: BookHost? = null

    private fun prefs(context: Context) = context.getSharedPreferences("dextop_book", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean(ENABLED, true)

    private fun saved(context: Context): Map<String, Int> = prefs(context).all.mapNotNull { (key, value) ->
        if (key.startsWith(PREFIX) && value is Int) key.removePrefix(PREFIX) to value else null
    }.toMap()

    private fun byUid(context: Context, volumes: Map<String, Int>): Map<Int, Float> = volumes.mapNotNull { (pkg, percent) ->
        runCatching { context.packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull()?.let { it to percent / 100f }
    }.toMap()

    private var app: Context? = null
    private val tick = object : Runnable {
        override fun run() {
            val context = app
            val desktop = current
            // Only apps below full volume need watching; with none, the loop ends.
            val volumes = if (context != null && enabled(context)) saved(context).filterValues { it < 100 } else emptyMap()
            if (context == null || desktop == null || volumes.isEmpty()) { looping = false; return }
            val levels = byUid(context, volumes)
            desktop.background { desktop.applyVolumes(levels) }
            handler.postDelayed(this, 1_000L)
        }
    }

    /** Keeps the volumes on players that appear later. Call whenever there may be work. */
    fun ensure(context: Context, host: BookHost) {
        current = host
        app = context.applicationContext
        if (looping || !enabled(context)) return
        looping = true
        handler.post(tick)
    }

    /** The desktop closed: stop and let it be freed. */
    fun detach(host: BookHost) {
        if (current !== host) return
        handler.removeCallbacks(tick)
        looping = false
        current = null
    }

    fun setEnabled(context: Context, host: BookHost, on: Boolean) {
        prefs(context).edit().putBoolean(ENABLED, on).apply()
        if (on) {
            val muted = saved(context).filterValues { it == 0 }.keys
            host.background { muted.forEach { systemMute(host, it, true) } }
            ensure(context, host)
        }
        else {
            // Back to full volume; the chosen levels stay saved for next time.
            val levels = saved(context)
            val full = byUid(context, levels).mapValues { 1f }
            host.background {
                levels.keys.forEach { systemMute(host, it, false) }
                host.applyVolumes(full)
            }
        }
    }

    /** Android's own mute also silences games with native audio, which ignore player volume. */
    private fun systemMute(host: BookHost, pkg: String, muted: Boolean) {
        host.shell("appops set $pkg PLAY_AUDIO ${if (muted) "ignore" else "allow"}")
    }

    @Composable
    fun Content(context: Context, host: BookHost) {
        val colors = MaterialTheme.colorScheme
        var volumes by remember { mutableStateOf(saved(context)) }
        var working by remember { mutableStateOf(true) }
        val apps = (host.openApps() + volumes.keys.map { pkg ->
            pkg to (runCatching {
                context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString()
            }.getOrNull() ?: pkg)
        }).distinctBy { it.first }
        fun set(pkg: String, percent: Int) {
            val muteChanged = (volumes[pkg] == 0) != (percent == 0)
            volumes = volumes + (pkg to percent)
            prefs(context).edit().putInt(PREFIX + pkg, percent).apply()
            ensure(context, host)
            val level = byUid(context, mapOf(pkg to percent))
            host.background {
                if (muteChanged) systemMute(host, pkg, percent == 0)
                val done = host.applyVolumes(level)
                handler.post { working = done }
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            if (!enabled(context)) {
                Text("Turn on “Volume per app” in Settings → OttoDex.", color = colors.onSurface)
                return@Column
            }
            if (!working) Text("Android did not allow changing the volume.", color = colors.error)
            if (apps.isEmpty()) Text("Open an app to see it here.", color = colors.onSurface)
            apps.forEach { (pkg, label) ->
                val percent = volumes[pkg] ?: 100
                Row {
                    Text("$label · $percent %", color = colors.onSurface, modifier = Modifier.weight(1f).padding(top = 12.dp))
                    TextButton(onClick = { set(pkg, if (percent == 0) 100 else 0) }) {
                        Text(if (percent == 0) "Unmute" else "Mute")
                    }
                }
                Slider(value = percent / 100f, onValueChange = { set(pkg, (it * 100).roundToInt()) })
            }
        }
    }
}
