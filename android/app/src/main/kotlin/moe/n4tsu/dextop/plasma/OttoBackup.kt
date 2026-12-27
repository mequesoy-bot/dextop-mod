package moe.n4tsu.dextop.plasma

import android.content.Context
import android.util.Base64
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** Saves Dextop's preferences to Downloads, where uninstalling does not remove them. */
internal object OttoBackup {
    private const val PATH = "/sdcard/Download/ottodex-config.json"
    private val files = listOf("FlutterSharedPreferences", "dextop_book", "dextop_auto_ui",
        "dextop_display_environment", "dextop_input_routing", "dextop_linux_controllers", "dextop_topology_layout")
    // Setup state, permissions, pairing and widget ids belong to one installation.
    private val skipped = Regex("(?i)setup|onboard|permission|session|recover|pairing|token|secret|password|grid_widgets")

    fun export(context: Context, host: BookHost): String {
        val root = JSONObject()
        files.forEach { file ->
            val entries = JSONObject()
            context.getSharedPreferences(file, Context.MODE_PRIVATE).all.forEach { (key, value) ->
                if (skipped.containsMatchIn(key)) return@forEach
                val type = when (value) {
                    is String -> "s"; is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is Set<*> -> "a"
                    else -> return@forEach
                }
                entries.put(key, JSONArray().put(type).put(if (value is Set<*>) JSONArray(value.toList()) else value))
            }
            root.put(file, entries)
        }
        // Written in pieces: one command argument has a size limit.
        val encoded = Base64.encodeToString(root.toString().toByteArray(), Base64.NO_WRAP)
        if (host.shell(": > $PATH.b64") == null) return "No ADB access."
        encoded.chunked(40_000).forEach { piece ->
            if (host.shell("printf %s '$piece' >> $PATH.b64") == null) return "Could not save."
        }
        val result = host.shell("base64 -d $PATH.b64 > $PATH && rm $PATH.b64 && echo OK")
        return if (result?.contains("OK") == true) "Saved to Download/ottodex-config.json" else "Could not save."
    }

    fun import(context: Context, host: BookHost): String {
        val size = host.shell("wc -c < $PATH")?.trim()?.toIntOrNull() ?: return "Download/ottodex-config.json was not found"
        if (size > 2_000_000) return "The file is too large."
        // Read in pieces: each reply is limited in size.
        val bytes = java.io.ByteArrayOutputStream()
        var block = 0
        while (block * 48_000 < size) {
            val piece = host.shell("dd if=$PATH bs=48000 skip=$block count=1 2>/dev/null | base64") ?: return "Could not read it."
            bytes.write(Base64.decode(piece, Base64.DEFAULT))
            block++
        }
        val root = runCatching { JSONObject(bytes.toString("UTF-8")) }.getOrNull() ?: return "The file is damaged."
        files.forEach { file ->
            val entries = root.optJSONObject(file) ?: return@forEach
            val editor = context.getSharedPreferences(file, Context.MODE_PRIVATE).edit()
            entries.keys().forEach { key ->
                if (!skipped.containsMatchIn(key)) runCatching {
                    val pair = entries.getJSONArray(key)
                    when (pair.getString(0)) {
                        "s" -> editor.putString(key, pair.getString(1))
                        "b" -> editor.putBoolean(key, pair.getBoolean(1))
                        "i" -> editor.putInt(key, pair.getInt(1))
                        "l" -> editor.putLong(key, pair.getLong(1))
                        "f" -> editor.putFloat(key, pair.getDouble(1).toFloat())
                        "a" -> pair.getJSONArray(1).let { array ->
                            editor.putStringSet(key, (0 until array.length()).map { array.getString(it) }.toSet())
                        }
                    }
                }
            }
            editor.apply()
        }
        return "Imported. Close OttoDex completely and open it again."
    }
}
