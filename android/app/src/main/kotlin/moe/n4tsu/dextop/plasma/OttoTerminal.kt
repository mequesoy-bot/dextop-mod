package moe.n4tsu.dextop.plasma

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ADB shell: commands run with Dextop's own privileged access. */
internal object OttoTerminal {
    private val lines = mutableStateListOf<String>()
    private var directory by mutableStateOf("/sdcard")
    private var running by mutableStateOf(false)

    @Composable
    fun Content(host: BookHost) {
        val colors = MaterialTheme.colorScheme
        val scope = rememberCoroutineScope()
        val list = rememberLazyListState()
        var input by remember { mutableStateOf("") }
        var last by remember { mutableStateOf("") }
        fun run() {
            val command = input.trim()
            if (command.isEmpty() || running) return
            input = ""
            last = command
            if (command == "clear") { lines.clear(); return }
            running = true
            lines.add("$directory $ $command")
            val from = directory
            scope.launch {
                // The working directory is carried from one command to the next.
                val script = "cd '" + from.replace("'", "'\\''") + "' 2>/dev/null || cd /\n" +
                    command + "\nprintf '\\n__OTTO_PWD__%s' \"\$PWD\""
                val output = withContext(Dispatchers.IO) { host.shell(script) }
                if (output == null) lines.add("No ADB access, or the command did not answer.")
                else {
                    if (output.contains("__OTTO_PWD__")) directory = output.substringAfterLast("__OTTO_PWD__").trim()
                    val text = output.substringBeforeLast("__OTTO_PWD__").trimEnd()
                    if (text.isNotEmpty()) lines.addAll(text.lines())
                }
                while (lines.size > 1000) lines.removeAt(0)
                running = false
            }
        }
        LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.scrollToItem(lines.size - 1) }
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            SelectionContainer(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(state = list) {
                    items(lines.size) { index ->
                        Text(lines[index], fontFamily = FontFamily.Monospace, color = colors.onSurface,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Row {
                TextButton(onClick = { input = last }) { Text("↑") }
                TextButton(onClick = { lines.clear() }) { Text("Clear") }
                Text(if (running) "Running… (30 s at most)" else directory, color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp))
            }
            TextField(input, { input = it }, Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Command (without “adb shell”)") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { run() }))
        }
    }
}
