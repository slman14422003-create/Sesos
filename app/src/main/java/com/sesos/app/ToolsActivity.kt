package com.sesos.app

import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.sesos.app.ui.SesosTheme
import kotlinx.coroutines.launch
import java.util.Calendar

class ToolsActivity : ComponentActivity() {
    private var watched by mutableStateOf(emptySet<String>())

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        watched = Automation.set(this, "watched")
        setContent { SesosTheme { Surface(Modifier.fillMaxSize()) { Content() } } }
    }

    @Composable
    private fun Content() {
        var link by rememberSaveable { mutableStateOf("") }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            // reading a large list on the main thread froze the screen
            if (uri != null) lifecycleScope.launch {
                runCatching {
                    val links = withContext(Dispatchers.IO) {
                        contentResolver.openInputStream(uri)!!.bufferedReader().use { reader ->
                            val buffer = CharArray(500_000)
                            var size = 0
                            while (size < buffer.size) {
                                val n = reader.read(buffer, size, buffer.size - size)
                                if (n < 0) break
                                size += n
                            }
                            BatchLinks.parse(String(buffer, 0, size))
                        }
                    }
                    toast(getString(R.string.tool_added, links.count { Automation.queue(applicationContext, it) }))
                }.onFailure { toast(getString(R.string.tool_failed)) }
            }
        }
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(onClick = { picker.launch(arrayOf("text/plain")) }) { Text(stringResource(R.string.tool_batch)) }
            OutlinedTextField(link, { link = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.tool_link)) })
            Button(onClick = { withLink(link) { pickTime(it) } }) { Text(stringResource(R.string.tool_schedule)) }
            Button(onClick = { withLink(link) { follow(it) } }) { Text(stringResource(R.string.tool_watch)) }
            watched.forEach { url ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(url, Modifier.weight(1f), maxLines = 1)
                    TextButton(onClick = { follow(url) }) { Text(stringResource(R.string.tool_check)) }
                    TextButton(onClick = {
                        Automation.unwatch(applicationContext, url)
                        watched = Automation.set(applicationContext, "watched")
                    }) { Text(stringResource(R.string.tool_remove)) }
                }
            }
            Toggle("subtitles", R.string.tool_subtitles)
            Toggle("sponsor", R.string.tool_sponsor)
            Toggle("metadata", R.string.tool_metadata)
            var fragments by remember { mutableIntStateOf(Automation.prefs(this@ToolsActivity).getInt("fragments", 4)) }
            Text(stringResource(R.string.tool_fragments))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 4, 8).forEach { n ->
                    FilterChip(fragments == n, {
                        fragments = n
                        Automation.prefs(this@ToolsActivity).edit().putInt("fragments", n).apply()
                    }, { Text("$n") })
                }
            }
        }
    }

    @Composable
    private fun Toggle(key: String, label: Int, default: Boolean = false) {
        var on by remember { mutableStateOf(Automation.prefs(this).getBoolean(key, default)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(label), Modifier.weight(1f))
            Switch(on, {
                on = it
                Automation.prefs(this@ToolsActivity).edit().putBoolean(key, it).apply()
            })
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun withLink(text: String, action: (String) -> Unit) {
        val url = UrlUtils.extract(text)
        if (url == null) toast(getString(R.string.invalid_url)) else action(url)
    }

    private fun follow(url: String) {
        lifecycleScope.launch {
            runCatching { Automation.watch(applicationContext, url) }.onFailure { toast(getString(R.string.tool_failed)) }
            watched = Automation.set(applicationContext, "watched")
        }
    }

    private fun pickTime(url: String) {
        val c = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d ->
            TimePickerDialog(this, { _, h, min ->
                c.set(y, m, d, h, min, 0)
                if (c.timeInMillis <= System.currentTimeMillis()) toast(getString(R.string.tool_failed))
                else {
                    Automation.schedule(applicationContext, c.timeInMillis, url)
                    toast(getString(R.string.tool_scheduled))
                }
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show()
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }
}
