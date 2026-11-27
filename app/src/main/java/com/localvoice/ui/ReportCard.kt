package com.localvoice.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.localvoice.R
import com.localvoice.data.DaySummary
import com.localvoice.data.VoiceDao
import com.localvoice.status.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

/** A daily summary report, shown in the recordings list and on the Daily summaries screen. */
@Composable
fun ReportCard(d: DaySummary, dao: VoiceDao, initiallyOpen: Boolean = false) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by rememberSaveable(d.day) { mutableStateOf(initiallyOpen) }
    var confirmDelete by remember { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault()) }
    Card(Modifier.fillMaxWidth().then(if (!open) Modifier.clickable { open = true } else Modifier),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f))) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(painterResource(R.drawable.ic_sparkle), contentDescription = null, tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(20.dp))
                Text(d.day, style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                StatusChip("Daily summary" to MaterialTheme.colorScheme.secondary)
                IconButton(onClick = { open = !open }) {
                    Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (open) "Collapse" else "Expand")
                }
            }
            Text("${fmt.format(Date(d.createdMs))} · written by Gemma from today's recordings", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 30.dp))
            if (open) Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HorizontalDivider()
                CopyHeader("Summary", d.text, "${d.day} summary")
                MarkdownText(d.text)
                TextButton(onClick = { confirmDelete = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete") }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete report?") },
        text = { Text("\"${d.day}\" is permanently deleted. Your recordings are not affected. This cannot be undone.") },
        confirmButton = { Button(onClick = {
            confirmDelete = false
            scope.launch(Dispatchers.IO) { dao.deleteDaySummary(d.day); AppLog.i(ctx, "DaySummary", "Deleted ${d.day}") }
        }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError), shape = RoundedCornerShape(20.dp)) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}
