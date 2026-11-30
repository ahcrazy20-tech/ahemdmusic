package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Intel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Optional free keys that add more sources to the artist and song checks. Without
 * them the app still uses MusicBrainz, Wikidata, Deezer and iTunes.
 */
@Composable
fun AccuracyKeysSection(app: AsMusicApp) {
    val keys by Intel.keys.collectAsState()
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val status = remember { mutableStateOf<Map<Intel.KeyKind, String>>(emptyMap()) }
    val testing = remember { mutableStateOf<Intel.KeyKind?>(null) }

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Extra sources (optional, free keys)", fontWeight = FontWeight.Bold)
        Text(
            "Works without them (MusicBrainz, Wikidata, Deezer, iTunes). Each key you add is one more vote for who really sings a song.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Intel.KeyKind.entries.forEach { k ->
            OutlinedTextField(
                value = keys[k].orEmpty(), onValueChange = { Intel.setKey(k, it) },
                singleLine = true, label = { Text(k.label) },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { runCatching { uri.openUri(k.url) } }) { Text("Get a free key") }
                Button(enabled = testing.value == null, onClick = {
                    testing.value = k
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { Intel.test(k) }
                        status.value = status.value + (k to r); testing.value = null
                    }
                }) { Text(if (testing.value == k) "Testing…" else "Test") }
                status.value[k]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            }
        }
        Text("Gemini (the AI judge, used only when sources disagree)", fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { runCatching { uri.openUri(Intel.GEMINI_KEY_URL) } }) { Text("Get a free key") }
            Text("Paste it in Settings → AI → Google Gemini", style = MaterialTheme.typography.bodySmall)
        }
    }
}
