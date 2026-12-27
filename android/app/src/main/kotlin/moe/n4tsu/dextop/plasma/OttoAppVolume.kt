package moe.n4tsu.dextop.plasma

import android.util.Log

/** Sets the level of other apps' audio players through Android's audio service. */
internal class OttoAppVolume(connect: () -> Any) {
    private val audioService by lazy {
        org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("")
        connect()
    }

    /** Asked with privileged identity, Android tells whose each player is and hands over its control. */
    fun apply(volumes: Map<Int, Float>): Boolean = runCatching {
        val players = audioService.javaClass.getMethod("getActivePlaybackConfigurations")
            .invoke(audioService) as List<*>
        players.filterNotNull().forEach { player ->
            val uid = player.javaClass.getMethod("getClientUid").invoke(player) as Int
            val level = volumes[uid] ?: return@forEach
            // A player that has just ended refuses; the others still get theirs.
            runCatching {
                val proxy = player.javaClass.getMethod("getPlayerProxy").invoke(player)!!
                proxy.javaClass.getMethod("setVolume", Float::class.javaPrimitiveType).invoke(proxy, level)
            }
        }
    }.onFailure { Log.w("OttoDex", "app volume failed", it) }.isSuccess
}
