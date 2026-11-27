package com.localvoice.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.localvoice.R

/** Puts [text] on the clipboard and shows a "Copied to clipboard" toast. */
fun copyToClipboard(ctx: Context, label: String, text: String) {
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(ctx, "Copied to clipboard", Toast.LENGTH_SHORT).show()
}

/** Section label ("Summary", "Transcript") with a small copy button at the end; the button hides when there is nothing to copy. */
@Composable
fun CopyHeader(title: String, text: String?, copyLabel: String = title) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f))
        if (!text.isNullOrBlank()) IconButton(onClick = { copyToClipboard(ctx, copyLabel, text) }, modifier = Modifier.size(32.dp)) {
            Icon(painterResource(R.drawable.ic_copy), contentDescription = "Copy $title", modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary)
        }
    }
}
