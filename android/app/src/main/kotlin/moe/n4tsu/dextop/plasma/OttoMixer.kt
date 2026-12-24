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

    private fun prefs(context: Context) = context.getSharedPreferences("dextop_book", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean(ENABLED, true)

    private fun saved(context: Context): Map<String, Int> = prefs(context).all.mapNotNull { (key, value) ->
        if (key.startsWith(PREFIX) && value is Int) key.removePrefix(PREFIX) to value else null
    }.toMap()

    private fun byUid(context: Context, volumes: Map<String, Int>): Map<Int, Float> = volumes.mapNotNull { (pkg, percent) ->
        runCatching { context.packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull()?.let { it to percent / 100f }
    }.toMap()

    /** Keeps the volumes on players that appear later. Call whenever the setting may be on. */
    fun ensure(context: Context, host: BookHost) {
        if (looping || !enabled(context)) return
        looping = true
        val app = context.applicationContext
        handler.post(object : Runnable {
            override fun run() {
                if (!enabled(app)) { looping = false; return }
                val volumes = byUid(app, saved(app))
                if (volumes.isNotEmpty()) host.background { host.applyVolumes(volumes) }
                handler.postDelayed(this, 1_000L)
            }
        })
    }

    fun setEnabled(context: Context, host: BookHost, on: Boolean) {
        prefs(context).edit().putBoolean(ENABLED, on).apply()
        if (on) ensure(context, host)
        else {
            // Back to full volume; the chosen levels stay saved for next time.
            val full = byUid(context, saved(context)).mapValues { 1f }
            host.background { host.applyVolumes(full) }
        }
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
            volumes = volumes + (pkg to percent)
            prefs(context).edit().putInt(PREFIX + pkg, percent).apply()
            val level = byUid(context, mapOf(pkg to percent))
            host.background {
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
