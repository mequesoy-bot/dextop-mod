package moe.n4tsu.dextop.plasma

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class OttoProcess(val pid: Int, val user: String, val ramKb: Long, val name: String, val cpu: Float)

/** Task manager: processes, memory, processor and the phone's temperatures. */
internal object OttoTasks {
    private const val FILE = "ottodex_disabled"
    private val frozen = mutableStateListOf<String>()

    fun disabled(context: Context): Map<String, Long> =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).all.mapNotNull { (key, value) ->
            (value as? Long)?.let { key to it }
        }.toMap()

    /** Turns apps back on once their time is over. Runs while Dextop runs. */
    fun reenableExpired(context: Context, host: BookHost) {
        val now = System.currentTimeMillis()
        disabled(context).filterValues { it <= now }.keys.forEach { enable(context, host, it) }
    }

    private fun enable(context: Context, host: BookHost, pkg: String) {
        val output = host.shell("pm enable --user 0 $pkg") ?: return
        if (output.contains("new state")) {
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(pkg).apply()
        }
    }

    private fun appInfo(context: Context, pkg: String): ApplicationInfo? =
        runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.getOrNull()

    private const val PROTECTED = 0
    private const val OPTIONAL = 1
    private const val INSTALLED = 2

    // What the phone needs to stay usable: never offered, whatever else matches.
    private val critical = Regex("^(android$|com\\.android\\.(systemui|settings|phone|shell|bluetooth|nfc|se|wifi|vending|" +
        "providers|server|keychain|location|permissioncontroller|packageinstaller|networkstack|inputdevices|externalstorage)" +
        "|com\\.google\\.android\\.(gms|gsf|webview|permissioncontroller|packageinstaller|networkstack|providers|telephony|" +
        "ext\\.services|documentsui)|com\\.qualcomm|com\\.mediatek|moe\\.shizuku|roro\\.stellar)(\\.|$)")
    // Preinstalled extras that run in the background.
    private val extras = setOf("com.google.android.apps.wellbeing", "com.google.android.googlequicksearchbox",
        "com.google.android.as", "com.miui.analytics", "com.miui.msa.global", "com.miui.daemon",
        "com.samsung.android.bixby.agent", "com.facebook.appmanager", "com.facebook.services", "com.facebook.system")

    private fun homePackage(context: Context) = context.packageManager.resolveActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName

    /** How far the task manager may go with a package. */
    private fun level(context: Context, pkg: String): Int {
        val info = appInfo(context, pkg) ?: return PROTECTED
        val keyboard = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            .orEmpty().substringBefore('/')
        if (pkg == context.packageName || pkg == keyboard || critical.containsMatchIn(pkg)) return PROTECTED
        if (pkg == homePackage(context)) return OPTIONAL
        if (info.flags and ApplicationInfo.FLAG_SYSTEM == 0) return INSTALLED
        // A system app with its own icon, or a known extra, is not what keeps Android running.
        val visible = context.packageManager.getLaunchIntentForPackage(pkg) != null
        return if (visible || pkg in extras) OPTIONAL else PROTECTED
    }

    private fun processes(host: BookHost): List<OttoProcess>? {
        val table = host.shell("ps -A -o PID,USER,RSS,NAME") ?: return null
        val cpu = host.shell("top -b -n 1 -q -o PID,%CPU").orEmpty().lines().mapNotNull { line ->
            val parts = line.trim().split(Regex("\\s+"))
            val pid = parts.getOrNull(0)?.toIntOrNull()
            val value = parts.getOrNull(1)?.toFloatOrNull()
            if (pid == null || value == null) null else pid to value
        }.toMap()
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        return table.lines().mapNotNull { line ->
            val parts = line.trim().split(Regex("\\s+"), limit = 4)
            val pid = parts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
            val ram = parts.getOrNull(2)?.toLongOrNull() ?: return@mapNotNull null
            if (ram == 0L) return@mapNotNull null
            OttoProcess(pid, parts[1], ram, parts.getOrNull(3) ?: return@mapNotNull null, (cpu[pid] ?: 0f) / cores)
        }
    }

    private fun device(context: Context, host: BookHost): String {
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        val cpu = Regex("mValue=([0-9.]+), mType=0,").findAll(host.shell("dumpsys thermalservice").orEmpty())
            .mapNotNull { it.groupValues[1].toFloatOrNull() }.maxOrNull()
        val battery = host.shell("dumpsys battery").orEmpty().lines().associate {
            it.substringBefore(':').trim() to it.substringAfter(':', "").trim()
        }
        val storage = StatFs(Environment.getDataDirectory().path)
        val gb = 1024.0 * 1024.0 * 1024.0
        return "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n" +
            "CPU: " + (cpu?.let { "%.1f °C".format(it) } ?: "temperature unavailable") + "\n" +
            "Battery: ${battery["level"] ?: "?"} % · " +
            (battery["temperature"]?.toIntOrNull()?.let { "%.1f °C".format(it / 10f) } ?: "? °C") +
            " · ${battery["voltage"] ?: "?"} mV\n" +
            "RAM: %.1f free of %.1f GB\n".format(memory.availMem / gb, memory.totalMem / gb) +
            "Storage: %.1f free of %.1f GB\n".format(storage.availableBytes / gb, storage.totalBytes / gb) +
            "Uptime ${SystemClock.elapsedRealtime() / 3_600_000} h"
    }

    @Composable
    fun Content(context: Context, host: BookHost) {
        val colors = MaterialTheme.colorScheme
        val scope = rememberCoroutineScope()
        var list by remember { mutableStateOf<List<OttoProcess>>(emptyList()) }
        var info by remember { mutableStateOf("Leyendo…") }
        var off by remember { mutableStateOf(disabled(context)) }
        var selected by remember { mutableStateOf<Int?>(null) }
        var byCpu by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        // Asking the package manager for every row on every refresh costs CPU.
        val labels = remember { HashMap<String, String?>() }
        LaunchedEffect(Unit) {
            while (true) {
                val result = withContext(Dispatchers.IO) { processes(host) to device(context, host) }
                if (result.first == null) message = "No ADB access." else list = result.first!!
                info = result.second
                off = disabled(context)
                delay(5_000L)
            }
        }
        fun act(command: String) {
            scope.launch {
                val output = withContext(Dispatchers.IO) { host.shell(command) }
                message = output?.ifBlank { "Hecho." } ?: "It did not work."
                off = disabled(context)
            }
        }
        val sorted = if (byCpu) list.sortedByDescending { it.cpu } else list.sortedByDescending { it.ramKb }
        LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item { Text(info, color = colors.onSurface) }
            item {
                Row {
                    TextButton(onClick = { byCpu = false }) { Text(if (byCpu) "RAM" else "● RAM") }
                    TextButton(onClick = { byCpu = true }) { Text(if (byCpu) "● CPU" else "CPU") }
                }
            }
            if (message.isNotEmpty()) item { Text(message, color = colors.primary) }
            items(off.entries.toList()) { (pkg, until) ->
                Row {
                    val minutes = ((until - System.currentTimeMillis()) / 60_000).coerceAtLeast(0)
                    Text("Disabled: $pkg ($minutes min)", color = colors.error, modifier = Modifier.weight(1f))
                    TextButton(onClick = { scope.launch {
                        withContext(Dispatchers.IO) { enable(context, host, pkg) }
                        off = disabled(context)
                    } }) { Text("Enable again") }
                }
            }
            items(sorted, key = { it.pid }) { process ->
                val pkg = process.name.substringBefore(':')
                val label = labels.getOrPut(pkg) {
                    appInfo(context, pkg)?.let { context.packageManager.getApplicationLabel(it).toString() }
                }
                Column(Modifier.fillMaxWidth().clickable { selected = if (selected == process.pid) null else process.pid }
                    .padding(vertical = 6.dp)) {
                    Row {
                        Text(label ?: process.name,
                            color = colors.onSurface, maxLines = 1, modifier = Modifier.weight(1f))
                        Text("%d MB · %.1f %%".format(process.ramKb / 1024, process.cpu), color = colors.onSurfaceVariant)
                    }
                    if (selected == process.pid) {
                        Text("${process.name} · PID ${process.pid} · ${process.user}", color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall)
                        val level = level(context, pkg)
                        val isHome = pkg == homePackage(context)
                        /** System extras need a second tap. */
                        fun guarded(key: String, action: () -> Unit) {
                            if (level == INSTALLED || confirm == key) { confirm = ""; action() }
                            else {
                                confirm = key
                                message = if (isHome) "This is your launcher: the home screen may stop responding until you " +
                                    "unfreeze it or restart the phone. Tap again to continue."
                                else "System app: something on the phone may stop working. Tap again to continue."
                            }
                        }
                        if (level == OPTIONAL) Text(if (isHome) "Launcher · optional" else "System app · optional",
                            color = colors.error, style = MaterialTheme.typography.bodySmall)
                        Row {
                            if (level != PROTECTED) {
                                TextButton(onClick = { guarded("kill$pkg") { act("am force-stop $pkg") } }) { Text("Kill") }
                                val cold = process.name in frozen
                                TextButton(onClick = {
                                    if (cold) { frozen.remove(process.name); act("am unfreeze --sticky ${process.name}") }
                                    else guarded("freeze${process.name}") {
                                        frozen.add(process.name); act("am freeze --sticky ${process.name}")
                                    }
                                }) { Text(if (cold) "Unfreeze" else "Freeze") }
                            } else Text("Protected (needed by the phone or the desktop)", color = colors.onSurfaceVariant)
                        }
                        // Never disable the launcher: there would be no home screen left.
                        if (level != PROTECTED && !isHome) Row {
                            Text("Disable:", color = colors.onSurface, modifier = Modifier.padding(top = 12.dp))
                            listOf("15 min" to 15L, "1 h" to 60L, "8 h" to 480L).forEach { (label, minutes) ->
                                TextButton(onClick = { guarded("off$pkg$minutes") {
                                    // Recorded first, so it is re-enabled even if the reply is lost.
                                    context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
                                        .putLong(pkg, System.currentTimeMillis() + minutes * 60_000).apply()
                                    act("pm disable-user --user 0 $pkg")
                                } }) { Text(label) }
                            }
                        }
                    }
                }
            }
        }
    }
}
