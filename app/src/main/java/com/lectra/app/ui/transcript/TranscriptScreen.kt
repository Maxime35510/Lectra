package com.lectra.app.ui.transcript

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lectra.app.R
import com.lectra.app.transcription.TranscriptLine
import com.lectra.app.transcription.TranscriptReader
import com.lectra.app.work.JobOutputRef
import com.lectra.app.work.JobRecord
import kotlinx.coroutines.launch


private sealed interface Loaded {
    data object Loading : Loaded
    data class Ready(val text: String, val lines: List<TranscriptLine>, val fromDrive: Boolean) : Loaded
    data class Missing(val reason: String) : Loaded
}

/** Minimal reader for a transcript Lectra produced: timestamps, search, copy, share. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranscriptScreen(job: JobRecord, file: JobOutputRef, autoShare: Boolean = false, onAutoShared: () -> Unit = {}, onClose: () -> Unit) {
    val title = job.title
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val loaded by produceState<Loaded>(Loaded.Loading, file.contentUri, file.driveFileId) {
        value = when (val t = TranscriptAccess.load(context, job, file)) {
            is TranscriptAccess.Text.Ready -> Loaded.Ready(t.text, TranscriptReader.parse(t.text), t.fromDrive)
            is TranscriptAccess.Text.Unavailable -> Loaded.Missing(t.reason)
        }
    }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var current by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(searching) { if (searching) focus.requestFocus() }
    val ready = loaded as? Loaded.Ready
    // Opened from the notification's "Share TXT": share once the text is loaded.
    LaunchedEffect(ready, autoShare) {
        if (autoShare && ready != null) {
            onAutoShared()
            TranscriptAccess.share(context, file, ready.text)
        }
    }
    val matches = remember(ready, query) { ready?.let { TranscriptReader.search(it.lines, query) }.orEmpty() }
    LaunchedEffect(matches, current) {
        matches.getOrNull(current)?.let { listState.animateScrollToItem(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it.take(80); current = 0 },
                            placeholder = { Text("Search in transcript") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        )
                    } else {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (searching) { searching = false; query = "" } else onClose() }) {
                        Icon(painterResource(if (searching) R.drawable.ic_close else R.drawable.ic_arrow_back), if (searching) "Close search" else "Back")
                    }
                },
                actions = {
                    if (!searching) {
                        IconButton(onClick = { searching = true }, enabled = ready != null) { Icon(painterResource(R.drawable.ic_search), "Search") }
                        IconButton(onClick = {
                            ready?.let {
                                copy(context, title, it.text)
                                scope.launch { snackbar.showSnackbar("Transcript copied") }
                            }
                        }, enabled = ready != null) { Icon(painterResource(R.drawable.ic_content_copy), "Copy") }
                        IconButton(onClick = { ready?.let { TranscriptAccess.share(context, file, it.text) } }, enabled = ready != null) {
                            Icon(painterResource(R.drawable.ic_share), "Share TXT")
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (ready?.fromDrive == true && !searching) {
                Text(
                    "Opened from Google Drive · the phone copy was deleted after upload",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (searching && query.isNotBlank()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (matches.isEmpty()) "No match" else "${current + 1} of ${matches.size}",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { current = (current - 1 + matches.size) % matches.size }, enabled = matches.size > 1) {
                        Icon(painterResource(R.drawable.ic_arrow_up), "Previous match")
                    }
                    IconButton(onClick = { current = (current + 1) % matches.size }, enabled = matches.size > 1) {
                        Icon(painterResource(R.drawable.ic_arrow_down), "Next match")
                    }
                }
            }
            when (val l = loaded) {
                Loaded.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                is Loaded.Missing -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(l.reason, style = MaterialTheme.typography.bodyLarge)
                }
                is Loaded.Ready -> SelectionContainer {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(l.lines) { index, line ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    line.timestamp.orEmpty(),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.width(64.dp).padding(top = 2.dp),
                                )
                                Text(
                                    highlight(line.text, query, index == matches.getOrNull(current), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun highlight(
    text: String,
    query: String,
    focused: Boolean,
    strong: androidx.compose.ui.graphics.Color,
    soft: androidx.compose.ui.graphics.Color,
): AnnotatedString {
    val ranges = TranscriptReader.matchRanges(text, query)
    if (ranges.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        ranges.forEach { addStyle(SpanStyle(background = if (focused) strong.copy(alpha = 0.35f) else soft), it.first, it.last + 1) }
    }
}

private fun copy(context: Context, title: String, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(title, text))
}
