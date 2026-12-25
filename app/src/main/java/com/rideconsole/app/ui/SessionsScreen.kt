package com.rideconsole.app.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rideconsole.app.RideApp
import com.rideconsole.app.data.SessionInfo
import com.rideconsole.app.data.SessionRecorder
import com.rideconsole.app.data.SessionText
import java.io.File
import kotlinx.coroutines.launch

@Composable
fun SessionsScreen(app: RideApp, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val recording by app.recorder.current.collectAsStateWithLifecycle()
    val error by app.recorder.error.collectAsStateWithLifecycle()
    var sessions by remember { mutableStateOf<List<SessionInfo>?>(null) }
    var openName by rememberSaveable { mutableStateOf<String?>(null) }

    // Load again when a recording starts or ends, and when returning from a session.
    LaunchedEffect(recording, openName) { sessions = app.recorder.list() }

    val open = sessions?.find { it.file.name == openName }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (open != null) {
            BackHandler { openName = null }
            SessionDetail(
                app = app,
                session = open,
                recording = open.file == recording,
                onBack = { openName = null },
                onDelete = {
                    scope.launch {
                        app.recorder.delete(open.file)
                        openName = null
                    }
                },
            )
        } else {
            SessionList(sessions, recording) { openName = it.file.name }
        }
    }
}

@Composable
private fun SessionList(sessions: List<SessionInfo>?, recording: File?, onOpen: (SessionInfo) -> Unit) {
    val context = LocalContext.current
    if (sessions == null) return // still loading
    if (sessions.isEmpty()) {
        Text("No sessions yet. Recording starts by itself when the bike connects.")
        return
    }
    LazyColumn {
        items(sessions, key = { it.file.name }) { session ->
            ListItem(
                headlineContent = { Text(session.title) },
                supportingContent = {
                    val size = Formatter.formatShortFileSize(context, session.sizeBytes)
                    Text(if (session.file == recording) "$size, recording now" else size)
                },
                modifier = Modifier.clickable { onOpen(session) },
            )
            HorizontalDivider()
        }
    }
}

@Composable
private fun SessionDetail(
    app: RideApp,
    session: SessionInfo,
    recording: Boolean,
    onBack: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    var text by remember(session.file) { mutableStateOf<SessionText?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(session.file, refresh) { text = app.recorder.read(session.file) }

    Text(session.title, style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { shareSession(context, session) }) { Text("Share") }
        if (recording) {
            OutlinedButton(onClick = { refresh++ }) { Text("Refresh") }
        } else {
            OutlinedButton(onClick = { confirmDelete = true }) { Text("Delete") }
        }
        TextButton(onClick = onBack) { Text("All sessions") }
    }
    text?.let { content ->
        SelectionContainer {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { LogText(content.header.joinToString("\n")) }
                item {
                    Text(
                        if (content.totalLines > SessionRecorder.PREVIEW_LINES) {
                            "Last ${SessionRecorder.PREVIEW_LINES} of ${content.totalLines} lines, newest first. " +
                                "Share the file to see all."
                        } else {
                            "${content.totalLines} lines, newest first"
                        },
                    )
                }
                items(content.lastLines.asReversed()) { LogText(it.replace('\t', '\n')) }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this session?") },
            text = { Text("The recording from ${session.title} will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun LogText(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)

/** Lets the chosen app read this one file, without opening the rest of our storage. */
private fun shareSession(context: Context, session: SessionInfo) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", session.file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, "Ride session ${session.title}")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, "Share session"))
}
