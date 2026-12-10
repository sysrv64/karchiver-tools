package com.kerneldroid.karchiver.text.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

data class FolderPickerItem(
    val path: String,
    val name: String
)

@Composable
fun KArchiverFolderPickerDialog(
    startPath: String,
    title: String,
    confirmLabel: String,
    cancelLabel: String,
    emptyLabel: String,
    upContentDescription: String?,
    listSubfolders: suspend (String) -> List<FolderPickerItem>,
    onPick: (dirPath: String, fileName: String) -> Unit,
    onDismiss: () -> Unit,
    initialFileName: String? = null,
    fileNameLabel: String? = null
) {
    var currentPath by remember(startPath) { mutableStateOf(startPath) }
    var fileName by remember(initialFileName) { mutableStateOf(initialFileName.orEmpty()) }
    var dirs by remember { mutableStateOf<List<FolderPickerItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(currentPath) {
        isLoading = true
        dirs = if (currentPath.isNotEmpty()) listSubfolders(currentPath) else emptyList()
        isLoading = false
    }

    val parentPath = remember(currentPath) {
        val trimmed = currentPath.trimEnd('/')
        val idx = trimmed.lastIndexOf('/')
        when {
            idx < 0 -> null
            idx == 0 && trimmed.length > 1 -> "/"
            idx > 0 -> trimmed.substring(0, idx)
            else -> null
        }
    }

    val requireFileName = initialFileName != null && fileNameLabel != null
    val trimmedName = fileName.trim()
    val isFileNameValid = !requireFileName || (
        trimmedName.isNotEmpty() &&
            trimmedName != "." &&
            trimmedName != ".." &&
            trimmedName.indexOf('/') < 0 &&
            trimmedName.indexOf('\\') < 0 &&
            trimmedName.indexOf('\u0000') < 0
        )

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(KtIcons.FolderOpen, contentDescription = null) },
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                if (requireFileName) {
                    OutlinedTextField(
                        value = fileName,
                        onValueChange = { fileName = it },
                        label = { Text(fileNameLabel.orEmpty()) },
                        isError = !isFileNameValid,
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { parentPath?.let { currentPath = it } },
                        enabled = parentPath != null
                    ) {
                        Icon(KtIcons.ArrowBack, contentDescription = upContentDescription)
                    }
                    Text(
                        text = currentPath,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                HorizontalDivider()
                when {
                    isLoading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    }
                    dirs.isEmpty() -> {
                        Text(
                            text = emptyLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )
                    }
                    else -> {
                        LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                            items(dirs, key = { it.path }) { dir ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { currentPath = dir.path }
                                        .padding(vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        KtIcons.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(dir.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanName = if (requireFileName) trimmedName else fileName.trim()
                    onPick(currentPath, cleanName)
                },
                enabled = !isLoading && isFileNameValid
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(cancelLabel)
            }
        }
    )
}
