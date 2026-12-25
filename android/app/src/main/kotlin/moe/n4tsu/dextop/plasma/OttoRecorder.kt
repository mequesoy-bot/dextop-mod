package moe.n4tsu.dextop.plasma

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.Display
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/** Screen recorder: its options and the way to start and stop it. */
internal object OttoRec {
    var recording by mutableStateOf(false)
    private var starting = false
    private var host: BookHost? = null

    fun prefs(context: Context) = context.getSharedPreferences("dextop_book", Context.MODE_PRIVATE)

    /** [beforeStart] clears the screen of Dextop's own windows for a single-app recording. */
    fun toggle(context: Context, host: BookHost, beforeStart: () -> Unit = {}) {
        if (recording) { context.stopService(Intent(context, OttoRecordService::class.java)); return }
        if (starting) return
        starting = true
        this.host = host
        if (prefs(context).getBoolean("ottodex_rec_app", false)) { beforeStart(); host.recordingFullScreen(true) }
        val pkg = context.packageName
        thread {
            // With ADB access Android grants these without its dialogs.
            host.shell("appops set $pkg PROJECT_MEDIA allow; pm grant $pkg android.permission.RECORD_AUDIO")
            Handler(Looper.getMainLooper()).post {
                runCatching {
                    context.startActivity(
                        Intent(context, OttoRecordActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        android.app.ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle(),
                    )
                }.onFailure { finished(context, "The recording permission could not be opened") }
            }
        }
    }

    fun finished(context: Context, message: String) {
        recording = false
        starting = false
        host?.recordingFullScreen(false)
        host = null
        Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
    }

    /** A recording goes on without the desktop; the closed desktop must not be kept. */
    fun detach(closed: BookHost) { if (host === closed) host = null }

    fun started() { recording = true; starting = false }

    @Composable
    fun Content(context: Context, host: BookHost, beforeStart: () -> Unit) {
        val colors = MaterialTheme.colorScheme
        val prefs = prefs(context)
        var height by remember { mutableStateOf(prefs.getInt("ottodex_rec_height", 1080)) }
        var fps by remember { mutableStateOf(prefs.getInt("ottodex_rec_fps", 60)) }
        var mbps by remember { mutableStateOf(prefs.getInt("ottodex_rec_mbps", 20)) }
        var internal by remember { mutableStateOf(prefs.getBoolean("ottodex_rec_internal", true)) }
        var mic by remember { mutableStateOf(prefs.getBoolean("ottodex_rec_mic", false)) }
        var onlyApp by remember { mutableStateOf(prefs.getBoolean("ottodex_rec_app", false)) }

        @Composable
        fun choices(title: String, values: List<Pair<String, Boolean>>, pick: (Int) -> Unit) {
            Text(title, color = colors.onSurface)
            Row {
                values.forEachIndexed { index, value ->
                    TextButton(onClick = { pick(index) }) { Text(if (value.second) "● ${value.first}" else value.first) }
                }
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val heights = listOf(720, 1080, 1440, 0)
            choices("Resolution", heights.map { (if (it == 0) "Native" else "${it}p") to (it == height) }) {
                height = heights[it]; prefs.edit().putInt("ottodex_rec_height", height).apply()
            }
            val rates = listOf(30, 60, 90, 120)
            choices("FPS (maximum)", rates.map { "$it" to (it == fps) }) {
                fps = rates[it]; prefs.edit().putInt("ottodex_rec_fps", fps).apply()
            }
            val bitrates = listOf(8, 20, 40, 80)
            choices("Bitrate (Mbps)", bitrates.map { "$it" to (it == mbps) }) {
                mbps = bitrates[it]; prefs.edit().putInt("ottodex_rec_mbps", mbps).apply()
            }
            choices("Internal audio", listOf("Yes" to internal, "No" to !internal)) {
                internal = it == 0; prefs.edit().putBoolean("ottodex_rec_internal", internal).apply()
            }
            choices("Microphone", listOf("Yes" to mic, "No" to !mic)) {
                mic = it == 0; prefs.edit().putBoolean("ottodex_rec_mic", mic).apply()
            }
            choices("What to record", listOf("Whole desktop" to !onlyApp, "Active app only" to onlyApp)) {
                onlyApp = it == 1; prefs.edit().putBoolean("ottodex_rec_app", onlyApp).apply()
            }
            Button(onClick = { toggle(context, host, beforeStart) }) { Text(if (recording) "Stop" else "Record") }
            Text("Shortcut: Ctrl + Alt + R. Videos are saved in Movies/OttoDex.", color = colors.onSurfaceVariant)
        }
    }
}

/** Invisible: only asks Android for the capture and hands it to the service. */
class OttoRecordActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val manager = getSystemService(MediaProjectionManager::class.java)
        val request = if (Build.VERSION.SDK_INT >= 34)
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else manager.createScreenCaptureIntent()
        startActivityForResult(request, 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK && data != null) {
            startForegroundService(Intent(this, OttoRecordService::class.java)
                .putExtra("code", resultCode).putExtra("data", data))
        } else OttoRec.finished(this, "Recording cancelled")
        finish()
    }
}

class OttoRecordService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var muxer: MediaMuxer? = null
    private var video: MediaCodec? = null
    private val threads = mutableListOf<Thread>()
    @Volatile private var stopping = false
    private var muxing = false
    private var expectedTracks = 1
    private var addedTracks = 0
    private var samples = 0
    private var uri: android.net.Uri? = null
    private var file: android.os.ParcelFileDescriptor? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { stopSelf(); return START_NOT_STICKY }
        if (projection != null) return START_NOT_STICKY
        @Suppress("DEPRECATION") val data = intent?.getParcelableExtra<Intent>("data")
        if (intent == null || data == null) { stopSelf(); return START_NOT_STICKY }
        try {
            val prefs = OttoRec.prefs(this)
            val wantsMic = prefs.getBoolean("ottodex_rec_mic", false)
            val wantsInternal = prefs.getBoolean("ottodex_rec_internal", true)
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (wantsMic && Build.VERSION.SDK_INT >= 30) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(7301, notification(), type)
            val capture = getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(intent.getIntExtra("code", 0), data) ?: error("no permission")
            projection = capture
            capture.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, Handler(Looper.getMainLooper()))
            record(capture, wantsInternal, wantsMic)
            OttoRec.started()
        } catch (failure: Exception) {
            android.util.Log.e("OttoDex", "recording failed", failure)
            Toast.makeText(this, "Could not record: ${failure.message}", Toast.LENGTH_LONG).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("ottodex_rec", "Recording", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, OttoRecordService::class.java).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "ottodex_rec").setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("OttoDex is recording").setContentText("Tap to stop")
            .setContentIntent(stop).setOngoing(true).build()
    }

    private fun record(capture: MediaProjection, internal: Boolean, mic: Boolean) {
        val prefs = OttoRec.prefs(this)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
        val wanted = prefs.getInt("ottodex_rec_height", 1080)
        val short = minOf(metrics.widthPixels, metrics.heightPixels)
        val scale = if (wanted == 0 || wanted >= short) 1f else wanted.toFloat() / short
        val width = (metrics.widthPixels * scale).toInt() and 7.inv()
        val height = (metrics.heightPixels * scale).toInt() and 7.inv()
        val fps = prefs.getInt("ottodex_rec_fps", 60)

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "OttoDex_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/OttoDex")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val target = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("no output file")
        uri = target
        val descriptor = contentResolver.openFileDescriptor(target, "rw") ?: error("no output file")
        file = descriptor
        val output = MediaMuxer(descriptor.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer = output

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, prefs.getInt("ottodex_rec_mbps", 20) * 1_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setFloat("max-fps-to-encoder", fps.toFloat())
            // A still screen sends no frames; repeat the last one.
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        video = encoder
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = encoder.createInputSurface()
        encoder.start()

        val sources = audioSources(capture, internal, mic)
        expectedTracks = if (sources.isEmpty()) 1 else 2
        display = capture.createVirtualDisplay("OttoDexRecorder", width, height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null)
        threads += thread { drainVideo(encoder) }
        if (sources.isNotEmpty()) threads += thread { recordAudio(sources) }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun audioSources(capture: MediaProjection, internal: Boolean, mic: Boolean): List<AudioRecord> {
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(48_000).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        val list = mutableListOf<AudioRecord>()
        if (internal) list += AudioRecord.Builder().setAudioFormat(format).setBufferSizeInBytes(65_536)
            .setAudioPlaybackCaptureConfig(AudioPlaybackCaptureConfiguration.Builder(capture)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build())
            .build()
        if (mic) list += AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(format).setBufferSizeInBytes(65_536).build()
        return list
    }

    @Synchronized private fun addTrack(format: MediaFormat): Int {
        val output = muxer ?: return -1
        val track = output.addTrack(format)
        if (++addedTracks == expectedTracks) {
            output.start()
            muxing = true
            video?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        }
        return track
    }

    @Synchronized private fun write(track: Int, buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (!muxing || track < 0 || info.size <= 0 || info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) return
        muxer?.writeSampleData(track, buffer, info)
        samples++
    }

    private fun drainVideo(encoder: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var track = -1
        var deadline = 0L
        runCatching {
            while (true) {
                if (stopping) {
                    if (deadline == 0L) deadline = System.currentTimeMillis() + 1_500
                    else if (System.currentTimeMillis() > deadline) break
                }
                val index = encoder.dequeueOutputBuffer(info, 10_000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) track = addTrack(encoder.outputFormat)
                else if (index >= 0) {
                    encoder.getOutputBuffer(index)?.let { write(track, it, info) }
                    encoder.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        }.onFailure { android.util.Log.e("OttoDex", "video", it) }
    }

    private fun recordAudio(sources: List<AudioRecord>) {
        var encoder: MediaCodec? = null
        runCatching {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 48_000, 2).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder = codec
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            sources.forEach { it.startRecording() }
            val info = MediaCodec.BufferInfo()
            val mixed = ShortArray(2048)
            val part = ShortArray(2048)
            val base = System.nanoTime() / 1000
            var frames = 0L
            var track = -1
            var ended = false
            var deadline = 0L
            while (!ended) {
                if (stopping && deadline == 0L) deadline = System.currentTimeMillis() + 1_500
                if (deadline != 0L && System.currentTimeMillis() > deadline) break
                val input = codec.dequeueInputBuffer(10_000)
                if (input >= 0) {
                    val pts = base + frames * 1_000_000 / 48_000
                    if (stopping) codec.queueInputBuffer(input, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    else {
                        mixed.fill(0)
                        var count = 0
                        sources.forEach { source ->
                            val read = source.read(part, 0, part.size)
                            for (i in 0 until read) mixed[i] = (mixed[i] + part[i]).coerceIn(-32768, 32767).toShort()
                            count = maxOf(count, read)
                        }
                        val buffer = codec.getInputBuffer(input)!!
                        buffer.clear()
                        buffer.order(ByteOrder.nativeOrder()).asShortBuffer().put(mixed, 0, count)
                        codec.queueInputBuffer(input, 0, count * 2, pts, 0)
                        frames += count / 2
                    }
                }
                var index = codec.dequeueOutputBuffer(info, 0)
                while (index != MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) track = addTrack(codec.outputFormat)
                    else if (index >= 0) {
                        codec.getOutputBuffer(index)?.let { write(track, it, info) }
                        codec.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
                    }
                    index = codec.dequeueOutputBuffer(info, 0)
                }
            }
        }.onFailure { android.util.Log.e("OttoDex", "audio", it) }
        sources.forEach { runCatching { it.stop() }; it.release() }
        runCatching { encoder?.stop() }
        encoder?.release()
    }

    override fun onDestroy() {
        stopping = true
        runCatching { video?.signalEndOfInputStream() }
        threads.forEach { it.join(3_000) }
        var saved = false
        synchronized(this) {
            if (muxing) saved = runCatching { muxer?.stop() }.isSuccess && samples > 0
            muxing = false
            runCatching { muxer?.release() }
            muxer = null
        }
        runCatching { display?.release() }
        runCatching { video?.stop() }
        video?.release()
        video = null
        val capture = projection
        projection = null
        runCatching { capture?.stop() }
        runCatching { file?.close() }
        uri?.let {
            if (saved) contentResolver.update(it, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            else contentResolver.delete(it, null, null)
        }
        uri = null
        OttoRec.finished(this, if (saved) "Video saved in Movies/OttoDex" else "No video was saved")
        super.onDestroy()
    }
}
