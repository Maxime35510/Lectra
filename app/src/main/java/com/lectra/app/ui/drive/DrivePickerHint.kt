package com.lectra.app.ui.drive

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

/**
 * Shown before Google's Drive Picker: a single tap there opens a folder;
 * selecting it needs a long press, then Select (observed by the owner on
 * 28 November 2026, many students would not guess it).
 */
@Composable
fun DrivePickerHint(email: String, onOpen: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a Google Drive folder") },
        text = {
            Text(
                "Google's folder picker opens for $email.\n\n" +
                    "To choose a folder, press and hold it, then tap Select. A single tap opens the folder instead.",
            )
        },
        confirmButton = { TextButton(onClick = onOpen) { Text("Open Google Drive") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
