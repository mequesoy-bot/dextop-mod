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
    private var folder by mutableStateOf(File("/storage/emulated/0"))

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
                folder.listFiles()?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() })).orEmpty()
            }
            selected = null
            confirm = false
        }
        fun work(action: () -> Boolean) {
            scope.launch {
                val done = withContext(Dispatchers.IO) { runCatching(action).getOrDefault(false) }
                message = if (done) "Hecho." else "No se pudo."
                version++
            }
        }
        /** A free name inside [folder] for the typed text, never a path. */
        fun typed(): File? = name.trim().takeIf { it.isNotEmpty() && '/' !in it && it != "." && it != ".." }
            ?.let { File(folder, it) }?.takeIf { !it.exists() }
        fun open(file: File) {
            if (OttoPlayer.handles(file)) { play(file); return }
            MediaScannerConnection.scanFile(context, arrayOf(file.path), null) { _, uri ->
                Handler(Looper.getMainLooper()).post {
                    if (uri == null) { message = "Este archivo no se puede abrir desde aquí."; return@post }
                    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
                    host.openSystemSettings(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            Row {
                TextButton(onClick = {
                    if (folder.path != "/storage/emulated/0") folder = folder.parentFile ?: folder
                }) { Text("Atrás") }
                Text(folder.path.removePrefix("/storage/emulated/0").ifEmpty { "Almacenamiento" },
                    color = colors.onSurface, modifier = Modifier.padding(top = 12.dp))
            }
            Row {
                TextField(name, { name = it }, Modifier.weight(1f), singleLine = true,
                    placeholder = { Text("Nombre nuevo") })
                TextButton(onClick = { typed()?.let { target -> work { target.mkdir() } } }) { Text("Crear carpeta") }
            }
            clipboard?.let { source ->
                Row {
                    TextButton(onClick = {
                        var target = File(folder, source.name)
                        if (target.exists()) target = File(folder, "copia_${System.currentTimeMillis()}_${source.name}")
                        val move = moving
                        clipboard = null
                        work {
                            // A folder cannot go inside itself.
                            if (folder.canonicalPath == source.canonicalPath ||
                                folder.canonicalPath.startsWith(source.canonicalPath + "/")) false
                            else if (move && source.renameTo(target)) true
                            else source.copyRecursively(target) && (!move || source.deleteRecursively())
                        }
                    }) { Text("Pegar ${source.name}") }
                    TextButton(onClick = { clipboard = null }) { Text("Cancelar") }
                }
            }
            selected?.let { file ->
                Text(file.name, color = colors.primary)
                Row {
                    TextButton(onClick = { clipboard = file; moving = false }) { Text("Copiar") }
                    TextButton(onClick = { clipboard = file; moving = true }) { Text("Mover") }
                    TextButton(onClick = { typed()?.let { target -> work { file.renameTo(target) } } }) { Text("Renombrar") }
                    TextButton(onClick = {
                        if (confirm) work { file.deleteRecursively() } else confirm = true
                    }) { Text(if (confirm) "¿Seguro? Borrar" else "Borrar", color = colors.error) }
                }
            }
            if (message.isNotEmpty()) Text(message, color = colors.primary)
            LazyColumn(Modifier.weight(1f)) {
                items(entries) { file ->
                    Row(Modifier.fillMaxWidth()) {
                        Text((if (file.isDirectory) "📁 " else "📄 ") + file.name, color = colors.onSurface,
                            modifier = Modifier.weight(1f).clickable {
                                if (file.isDirectory) folder = file else open(file)
                            }.padding(vertical = 10.dp))
                        TextButton(onClick = { selected = file; name = ""; confirm = false }) { Text("⋮") }
                    }
                }
            }
        }
    }
}
