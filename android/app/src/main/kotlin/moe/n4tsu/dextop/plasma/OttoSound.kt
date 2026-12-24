package moe.n4tsu.dextop.plasma

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** A short chime of its own for every application, made from its package name. */
internal object OttoSound {
    const val ENABLED = "ottodex_app_sounds"
    private const val RATE = 44_100
    private var last = 0L

    private fun prefs(context: Context) = context.getSharedPreferences("dextop_book", Context.MODE_PRIVATE)

    /** Gives the application the next of its sounds. */
    fun change(context: Context, pkg: String) {
        val key = "ottodex_sound_$pkg"
        prefs(context).edit().putInt(key, prefs(context).getInt(key, 0) + 1).apply()
        play(context, pkg, preview = true)
    }

    fun play(context: Context, pkg: String, preview: Boolean = false) {
        if (!preview) {
            if (!prefs(context).getBoolean(ENABLED, false)) return
            // Several windows restored at once should not all ring.
            val now = SystemClock.uptimeMillis()
            if (now - last < 1_500L) return
            last = now
        }
        runCatching {
            var seed = (pkg.hashCode() + prefs(context).getInt("ottodex_sound_$pkg", 0) * 7919) and 0x7fffffff
            // Three notes of a pentatonic scale, so that any combination sounds pleasant.
            val scale = intArrayOf(0, 2, 4, 7, 9, 12, 14, 16, 19, 21)
            val notes = IntArray(3) { (seed % scale.size).also { seed = seed / scale.size + 31 * it } }
            val length = RATE * 9 / 100
            val samples = ShortArray(length * notes.size)
            notes.forEachIndexed { n, note ->
                val frequency = 523.25 * 2.0.pow(scale[note] / 12.0)
                for (i in 0 until length) {
                    val envelope = minOf(1.0, i / 300.0) * (1.0 - i.toDouble() / length)
                    samples[n * length + i] = (sin(2 * PI * frequency * i / RATE) * envelope * 9_000).toInt().toShort()
                }
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(samples.size * 2)
                .build()
            track.write(samples, 0, samples.size)
            track.play()
            Handler(Looper.getMainLooper()).postDelayed({ track.release() }, 800L)
        }
    }
}
