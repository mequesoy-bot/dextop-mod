package moe.n4tsu.dextop.plasma

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.os.Handler
import android.os.Looper
import android.webkit.MimeTypeMap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A small file explorer for the shared storage. */
internal object OttoFiles {
    private const val ROOT = "/storage/emulated/0"
    private var folder by mutableStateOf(File(ROOT))
    // Which entries of a protected folder are folders: File cannot tell there.
    private val shellFolders = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /** Android/data and Android/obb are closed to apps; ADB access can open them. */
    private fun protectedPath(file: File) = file.path == "$ROOT/Android" || file.path.startsWith("$ROOT/Android/")
    private fun isFolder(file: File) = if (protectedPath(file)) file.path in shellFolders else file.isDirectory
    private fun quote(file: File) = "'" + file.path.replace("'", "'\\''") + "'"

    private fun run(host: BookHost, command: String, seconds: Int = 30) =
        host.shell("$command && echo __OTTO_OK__", seconds)?.contains("__OTTO_OK__") == true

    private fun list(host: BookHost, parent: File): List<File>? {
        if (!protectedPath(parent)) return parent.listFiles()?.toList().orEmpty()
        val output = host.shell("ls -1Ap ${quote(parent)} && echo __OTTO_OK__") ?: return null
        if (!output.contains("__OTTO_OK__")) return null
        return output.substringBefore("__OTTO_OK__").lines().filter { it.isNotEmpty() }.map { name ->
            File(parent, name.removeSuffix("/")).also {
                if (name.endsWith("/")) shellFolders.add(it.path) else shellFolders.remove(it.path)
            }
        }
    }

    @Composable
    fun Content(context: Context, host: BookHost, play: (File) -> Unit) {
        val colors = MaterialTheme.colorScheme
        val scope = rememberCoroutineScope()
        var entries by remember { mutableStateOf<List<File>>(emptyList()) }
        var selected by remember { mutableStateOf<File?>(null) }
        var clipboard by remember { mutableStateOf<File?>(null) }
        var moving by remember { mutableStateOf(false) }
        var name by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("") }
        var version by remember { mutableStateOf(0) }
        LaunchedEffect(folder, version) {
            entries = withContext(Dispatchers.IO) {
                if (version == 0) host.shell("appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
                val found = list(host, folder)
                if (found == null) message = "No ADB access to this folder."
                found.orEmpty().sortedWith(compareBy<File>({ !isFolder(it) }, { it.name.lowercase() }))
            }
            selected = null
            confirm = false
        }
        fun work(action: () -> Boolean) {
            scope.launch {
                val done = withContext(Dispatchers.IO) { runCatching(action).getOrDefault(false) }
                message = if (done) "Hecho." else "It did not work."
                version++
            }
        }
        /** A free name inside [folder] for the typed text, never a path. */
        fun typed(): File? = name.trim().takeIf { it.isNotEmpty() && '/' !in it && it != "." && it != ".." }
            ?.let { File(folder, it) }?.takeIf { new -> !new.exists() && entries.none { it.name == new.name } }
        fun open(file: File) {
            if (protectedPath(file)) {
                // Other apps cannot read there: open a copy from Downloads.
                scope.launch {
                    val copy = File("$ROOT/Download/OttoDex-temp", file.name)
                    message = "Copying to open…"
                    val done = withContext(Dispatchers.IO) {
                        run(host, "mkdir -p ${quote(copy.parentFile!!)} && cp ${quote(file)} ${quote(copy)}", 600)
                    }
                    if (done) { message = "Opened a copy from Download/OttoDex-temp."; open(copy) }
                    else message = "Could not copy the file."
                }
                return
            }
            if (OttoPlayer.handles(file)) { play(file); return }
            MediaScannerConnection.scanFile(context, arrayOf(file.path), null) { _, uri ->
                Handler(Looper.getMainLooper()).post {
                    if (uri == null) { message = "This file cannot be opened from here."; return@post }
                    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
                    host.openSystemSettings(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            Row {
                TextButton(onClick = {
                    if (folder.path != ROOT) folder = folder.parentFile ?: folder
                }) { Text("Back") }
                Text(folder.path.removePrefix(ROOT).ifEmpty { "Storage" },
                    color = colors.onSurface, modifier = Modifier.padding(top = 12.dp))
            }
            Row {
                listOf("Data" to "data", "Obb" to "obb", "Media" to "media").forEach { (label, child) ->
                    TextButton(onClick = { folder = File("$ROOT/Android/$child") }) { Text(label) }
                }
            }
            Row {
                TextField(name, { name = it }, Modifier.weight(1f), singleLine = true,
                    placeholder = { Text("New name") })
                TextButton(onClick = { typed()?.let { target -> work { if (protectedPath(target)) run(host, "mkdir ${quote(target)}") else target.mkdir() } } }) { Text("New folder") }
            }
            clipboard?.let { source ->
                Row {
                    TextButton(onClick = {
                        var target = File(folder, source.name)
                        if (target.exists() || entries.any { it.name == source.name }) target = File(folder, "copia_${System.currentTimeMillis()}_${source.name}")
                        val move = moving
                        clipboard = null
                        work {
                            // A folder cannot go inside itself.
                            if (folder.canonicalPath == source.canonicalPath ||
                                folder.canonicalPath.startsWith(source.canonicalPath + "/")) false
                            else if (protectedPath(source) || protectedPath(target))
                                run(host, (if (move) "mv " else "cp -r ") + quote(source) + " " + quote(target), 600)
                            else if (move && source.renameTo(target)) true
                            else source.copyRecursively(target) && (!move || source.deleteRecursively())
                        }
                    }) { Text("Paste ${source.name}") }
                    TextButton(onClick = { clipboard = null }) { Text("Cancel") }
                }
            }
            selected?.let { file ->
                Text(file.name, color = colors.primary)
                Row {
                    TextButton(onClick = { clipboard = file; moving = false }) { Text("Copy") }
                    TextButton(onClick = { clipboard = file; moving = true }) { Text("Move") }
                    TextButton(onClick = { typed()?.let { target -> work { if (protectedPath(file)) run(host, "mv ${quote(file)} ${quote(target)}") else file.renameTo(target) } } }) { Text("Rename") }
                    TextButton(onClick = {
                        // Never the Android folder or its main folders.
                        val core = file.path in listOf("$ROOT/Android", "$ROOT/Android/data", "$ROOT/Android/obb", "$ROOT/Android/media")
                        if (core) message = "This folder cannot be deleted."
                        else if (confirm) work {
                            if (protectedPath(file)) run(host, "rm -rf ${quote(file)}", 600) else file.deleteRecursively()
                        } else confirm = true
                    }) { Text(if (confirm) "Sure? Delete" else "Delete", color = colors.error) }
                }
            }
            if (message.isNotEmpty()) Text(message, color = colors.primary)
            LazyColumn(Modifier.weight(1f)) {
                items(entries) { file ->
                    Row(Modifier.fillMaxWidth()) {
                        Text((if (isFolder(file)) "📁 " else "📄 ") + file.name, color = colors.onSurface,
                            modifier = Modifier.weight(1f).clickable {
                                if (isFolder(file)) folder = file else open(file)
                            }.padding(vertical = 10.dp))
                        TextButton(onClick = { selected = file; name = ""; confirm = false }) { Text("⋮") }
                    }
                }
            }
        }
    }
}
