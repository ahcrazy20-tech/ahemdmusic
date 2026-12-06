@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp

/** Interface size and text size, set by hand. Takes effect immediately. */
@Composable
fun SizeSettings(app: AsMusicApp) {
    val ui by app.prefs.uiScale.collectAsState()
    val tx by app.prefs.textScale.collectAsState()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Interface size (icons, buttons, spacing)", style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Very compact" to 0.78f, "Compact" to 0.85f, "Normal" to 1f, "Large" to 1.12f, "Extra large" to 1.25f).forEach { (l, v) ->
                FilterChip(selected = kotlin.math.abs(ui - v) < 0.01f, onClick = { app.prefs.setUiScale(v) }, label = { Text(l) })
            }
        }
        Text("Text size", style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Small" to 0.85f, "Compact" to 0.92f, "Normal" to 1f, "Large" to 1.15f, "Extra large" to 1.3f).forEach { (l, v) ->
                FilterChip(selected = kotlin.math.abs(tx - v) < 0.01f, onClick = { app.prefs.setTextScale(v) }, label = { Text(l) })
            }
        }
        TextButton(onClick = { app.prefs.setUiScale(0.85f); app.prefs.setTextScale(0.92f) }) { Text("Reset to default") }
    }
}
