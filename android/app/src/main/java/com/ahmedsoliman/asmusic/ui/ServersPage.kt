package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.core.Servers

private val Good = Color(0xFF43A047)
private val Bad = Color(0xFFE53935)

/**
 * Settings → Servers: every server the app streams/downloads from, with live status,
 * a "test all" button, test/remove per server, and "add your own".
 */
@Composable
fun ServersPage() {
    val status by Servers.status.collectAsState()
    val version by Servers.version.collectAsState()
    val testing by Servers.testing.collectAsState()
    var progress by remember { mutableStateOf(0 to 0) }
    val testingOne = remember { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
    var note by remember { mutableStateOf("") }
    val list = remember(version) { Servers.all() }

    val working = list.count { status[it.id]?.ok == true }
    val dead = list.count { status[it.id]?.ok == false }
    val untested = list.size - working - dead

    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            "When you play a song the app asks all of these at once and plays whoever answers first. " +
                "Remove the dead ones, or add your own.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Stat("$working", "working", Good)
            Stat("$dead", "dead", Bad)
            Stat("$untested", "not tested", MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Button(
            onClick = {
                note = ""
                kotlin.concurrent.thread(isDaemon = true) {
                    Servers.testAll { d, t -> progress = d to t }
                }
            },
            enabled = !testing,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (testing) "Testing… ${progress.first}/${progress.second}" else "Test all servers")
        }
        if (testing && progress.second > 0) LinearProgressIndicator(
            progress = { progress.first / progress.second.toFloat() },
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (dead > 0) OutlinedButton(onClick = {
                val n = Servers.removeDead()
                note = "Removed $n dead server${if (n == 1) "" else "s"}"
            }, enabled = !testing) { Text("Remove all dead ($dead)") }
            val removedCount = remember(version) { Servers.removedCount() }
            if (removedCount > 0) OutlinedButton(onClick = {
                Servers.restoreDefaults(); note = "Built-in servers restored"
            }) { Text("Restore removed ($removedCount)") }
        }
        if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }

    val groups = listOf(
        "Direct" to listOf(Servers.Kind.DEVICE),
        "Converters" to listOf(Servers.Kind.CNVCX, Servers.Kind.MP3JUICE, Servers.Kind.CNVMP3),
        "Cobalt" to listOf(Servers.Kind.COBALT),
        "Your /extract servers" to listOf(Servers.Kind.EXTRACT),
        "Piped" to listOf(Servers.Kind.PIPED),
        "Invidious" to listOf(Servers.Kind.INVIDIOUS)
    )
    groups.forEach { (title, kinds) ->
        val group = list.filter { it.kind in kinds }
        if (group.isEmpty()) return@forEach
        SettingsCard("$title (${group.size})") {
            group.forEach { s ->
                ServerRow(
                    s = s,
                    st = status[s.id],
                    busy = testing || testingOne[s.id] == true,
                    onTest = {
                        testingOne[s.id] = true
                        kotlin.concurrent.thread(isDaemon = true) {
                            try { Servers.test(s) } finally { testingOne.remove(s.id) }
                        }
                    },
                    onRemove = {
                        Servers.remove(s)
                        note = "Removed ${s.name}" + (if (s.builtin) " · \"Restore removed\" brings it back" else "")
                    }
                )
            }
        }
    }

    AddServerCard()
    Spacer(Modifier.size(24.dp))
}

@Composable
private fun Stat(value: String, label: String, color: Color) {
    Column {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = color)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ServerRow(
    s: Servers.Server,
    st: Servers.Status?,
    busy: Boolean,
    onTest: () -> Unit,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(10.dp).clip(CircleShape).background(
                when (st?.ok) { true -> Good; false -> Bad; null -> MaterialTheme.colorScheme.outline }
            )
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (s.kind.needsUrl) Servers.host(s.url) else s.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                statusLine(st) + if (!s.builtin) " · added by you" else "",
                style = MaterialTheme.typography.bodySmall,
                color = when (st?.ok) { true -> Good; false -> Bad; null -> MaterialTheme.colorScheme.onSurfaceVariant },
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (busy) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        } else {
            IconButton(onClick = onTest) { Icon(AsIcons.Refresh, contentDescription = "Test ${s.name}") }
        }
        IconButton(onClick = onRemove) {
            Icon(AsIcons.Delete, contentDescription = "Remove ${s.name}", tint = Bad)
        }
    }
}

private fun statusLine(st: Servers.Status?): String {
    if (st == null) return "Not tested yet"
    val ago = (System.currentTimeMillis() - st.at) / 60_000
    val whenText = when {
        ago < 1 -> "just now"
        ago < 60 -> "${ago} min ago"
        ago < 48 * 60 -> "${ago / 60} h ago"
        else -> "${ago / 1440} days ago"
    }
    return if (st.ok) "Working · %.1f s · %s".format(st.ms / 1000.0, whenText)
    else "Dead · %s".format(whenText)
}

@Composable
private fun AddServerCard() {
    var kind by remember { mutableStateOf(Servers.Kind.PIPED) }
    var url by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    SettingsCard("Add a server") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Servers.Kind.values().filter { it.needsUrl }.forEach { k ->
                    FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.label) })
                }
            }
            OutlinedTextField(
                value = url,
                onValueChange = { url = it; msg = null },
                singleLine = true,
                label = { Text("Server address") },
                placeholder = {
                    Text(
                        when (kind) {
                            Servers.Kind.PIPED -> "https://pipedapi.example.com"
                            Servers.Kind.INVIDIOUS -> "https://invidious.example.com"
                            Servers.Kind.COBALT -> "https://cobalt-api.example.com"
                            else -> "https://my-server.example.com"
                        }
                    )
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Button(onClick = {
                val err = Servers.add(kind, url)
                if (err == null) {
                    val added = Servers.find(kind, url)
                    msg = "Added. Testing it…"
                    url = ""
                    if (added != null) kotlin.concurrent.thread(isDaemon = true) {
                        Servers.test(added)
                        msg = if (Servers.status.value[added.id]?.ok == true) "Added · it works" else "Added, but it did not answer the test"
                    }
                } else msg = err
            }, enabled = url.isNotBlank()) { Text("Add") }
            msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            Text(
                when (kind) {
                    Servers.Kind.PIPED -> "Piped API address (usually starts with pipedapi. or api.)."
                    Servers.Kind.INVIDIOUS -> "Any Invidious instance."
                    Servers.Kind.COBALT -> "A cobalt API that doesn't require a captcha token, e.g. your own."
                    else -> "Answers GET /extract?v=ID with {\"url\": \"…\", \"ext\": \"m4a\"}."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
