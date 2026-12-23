package moe.n4tsu.dextop.plasma

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File
import kotlinx.coroutines.delay

/** Plays the audio and video files Android itself can decode. */
internal object OttoPlayer {
    private val video = setOf("mp4", "m4v", "mkv", "webm", "3gp", "mov", "ts")
    private val audio = setOf("mp3", "m4a", "aac", "wav", "ogg", "flac", "opus", "amr", "mid")
    fun handles(file: File) = file.extension.lowercase().let { it in video || it in audio }

    private var current by mutableStateOf<File?>(null)
    private var playing by mutableStateOf(false)
    private var position by mutableStateOf(0)
    private var duration by mutableStateOf(0)
    private var ratio by mutableStateOf(16f / 9f)
    private var error by mutableStateOf("")
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var ready = false
    private var playlist: List<File> = emptyList()

    fun play(file: File) {
        release()
        current = file
        error = ""
        if (playlist.none { it == file }) {
            playlist = file.parentFile?.listFiles()?.filter { it.isFile && handles(it) }
                ?.sortedBy { it.name.lowercase() }.orEmpty()
        }
        val next = MediaPlayer()
        player = next
        runCatching {
            next.setDataSource(file.path)
            surface?.let(next::setSurface)
            next.setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) ratio = w.toFloat() / h }
            next.setOnPreparedListener { ready = true; duration = it.duration; it.start(); playing = true }
            next.setOnCompletionListener { step(1) }
            next.setOnErrorListener { _, _, _ -> error = "Android no puede reproducir este formato."; playing = false; true }
            next.prepareAsync()
        }.onFailure { error = "No se pudo abrir el archivo." }
    }

    fun release() {
        player?.release()
        player = null
        ready = false
        playing = false
        position = 0
        duration = 0
    }

    private fun step(by: Int) {
        val index = playlist.indexOf(current)
        playlist.getOrNull(index + by)?.let(::play) ?: run { playing = false }
    }

    private fun toggle() {
        val active = player
        if (active == null) { current?.let(::play); return }
        if (!ready) return
        if (active.isPlaying) active.pause() else active.start()
        playing = active.isPlaying
    }

    private fun time(ms: Int) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

    @Composable
    fun Content() {
        val colors = MaterialTheme.colorScheme
        val file = current
        LaunchedEffect(playing) {
            while (playing) {
                if (ready) position = player?.currentPosition ?: 0
                delay(500L)
            }
        }
        DisposableEffect(Unit) { onDispose { surface = null; player?.setSurface(null) } }
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
                if (file != null && file.extension.lowercase() in video) {
                    AndroidView({ context ->
                        TextureView(context).apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                                    surface = Surface(texture)
                                    player?.setSurface(surface)
                                }
                                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {}
                                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                                    player?.setSurface(null)
                                    surface?.release()
                                    surface = null
                                    return true
                                }
                                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
                            }
                        }
                    }, Modifier.aspectRatio(ratio))
                } else Text(file?.name ?: "Abre un video o una canción desde Archivos.", color = Color.White)
            }
            if (file != null) Text(file.name, color = colors.onSurface, maxLines = 1)
            if (error.isNotEmpty()) Text(error, color = colors.error)
            Slider(
                value = if (duration > 0) position.toFloat() / duration else 0f,
                onValueChange = {
                    if (ready && duration > 0) { position = (it * duration).toInt(); player?.seekTo(position) }
                },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { step(-1) }) { Text("Anterior") }
                TextButton(onClick = ::toggle) { Text(if (playing) "Pausa" else "Reproducir") }
                TextButton(onClick = { step(1) }) { Text("Siguiente") }
                Text("${time(position)} / ${time(duration)}", color = colors.onSurfaceVariant)
            }
        }
    }
}
