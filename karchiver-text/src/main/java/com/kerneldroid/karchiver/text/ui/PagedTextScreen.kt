package com.kerneldroid.karchiver.text.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kerneldroid.karchiver.text.R
import com.kerneldroid.karchiver.text.api.splitTextPage

@Composable
internal fun PagedTextScreen(controller: PagedTextController, onExit: () -> Unit) {
    BackHandler(onBack = onExit)
    val context = LocalContext.current
    val page = controller.page
    val blocks = remember(page) { splitTextPage(page?.text.orEmpty()) }
    val list = rememberLazyListState()
    var lastPage by rememberSaveable { mutableLongStateOf(-1L) }
    var jumpOpen by rememberSaveable { mutableStateOf(false) }
    var jumpText by rememberSaveable { mutableStateOf("") }
    var findOpen by rememberSaveable { mutableStateOf(false) }
    // A query can itself contain a secret copied from a log. Do not write it
    // into the saved instance state or a persistent preference.
    var find by remember { mutableStateOf("") }
    val blockOffsets = remember(blocks) {
        var offset = 0
        blocks.map { block -> offset.also { offset += block.length } }
    }
    val matches = remember(page, find) {
        val text = page?.text.orEmpty()
        if (find.isBlank()) emptyList() else buildList {
            var from = 0
            while (from <= text.length - find.length) {
                val match = text.indexOf(find, from, ignoreCase = true)
                if (match < 0) break
                add(match until match + find.length)
                from = match + find.length
            }
        }
    }
    val firstMatch = remember(matches, blockOffsets) {
        matches.firstOrNull()?.first?.let { offset -> blockOffsets.indexOfLast { it <= offset } } ?: -1
    }
    val matchColor = MaterialTheme.colorScheme.primaryContainer
    LaunchedEffect(page?.start) {
        val offset = page?.start ?: return@LaunchedEffect
        if (lastPage != offset) {
            list.scrollToItem(0)
            lastPage = offset
        }
    }
    LaunchedEffect(firstMatch, find) {
        if (firstMatch >= 0) list.scrollToItem(firstMatch)
    }
    LaunchedEffect(controller) { controller.begin() }
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onExit) {
                    Icon(KtIcons.ArrowBack, stringResource(R.string.kt_back))
                }
                Column(Modifier.weight(1f)) {
                    Text(controller.displayName, style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.kt_large_read_only, controller.encoding),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = {
                    findOpen = !findOpen
                    if (!findOpen) find = ""
                }, enabled = page != null) {
                    Icon(KtIcons.Search, stringResource(R.string.kt_large_find))
                }
            }
            Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    val summary = if (page == null) stringResource(R.string.kt_large_opening)
                    else if (controller.size != null) stringResource(R.string.kt_large_range,
                        page.start, page.endExclusive, controller.size!!)
                    else stringResource(R.string.kt_large_stream_range, page.start, page.endExclusive)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(summary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            val current = controller.page ?: return@TextButton
                            val clip = ClipData.newPlainText("KArchiver Text", current.text)
                            clip.description.extras = PersistableBundle().apply {
                                putBoolean("android.content.extra.IS_SENSITIVE", true)
                            }
                            (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                                ?.setPrimaryClip(clip)
                        }, enabled = page != null && !controller.busy) {
                            Text(stringResource(R.string.kt_large_copy_window))
                        }
                    }
                    if (page?.malformed == true) {
                        Text(stringResource(R.string.kt_large_malformed), style = MaterialTheme.typography.bodySmall)
                    }
                    if (controller.failed) {
                        Text(stringResource(R.string.kt_large_read_failed), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (findOpen) {
                OutlinedTextField(
                    value = find,
                    onValueChange = { find = it.take(256) },
                    label = { Text(stringResource(R.string.kt_large_find_window)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    supportingText = {
                        if (find.isNotBlank() && firstMatch < 0) Text(stringResource(R.string.kt_large_no_match))
                    }
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (page == null && controller.busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
                else if (page != null) {
                    LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                            itemsIndexed(blocks) { index, block ->
                                val displayed = block.removeSuffix("\n")
                                val start = blockOffsets[index]
                                val rich = remember(displayed, start, matches, matchColor) {
                                    buildAnnotatedString {
                                        append(displayed)
                                        for (match in matches) {
                                            if (match.last < start) continue
                                            if (match.first >= start + displayed.length) break
                                            val a = (match.first - start).coerceAtLeast(0)
                                            val b = (match.last + 1 - start).coerceAtMost(displayed.length)
                                            if (a < b) addStyle(SpanStyle(background = matchColor), a, b)
                                        }
                                    }
                                }
                                // Per-block selection cannot fabricate line breaks between
                                // chunks of a long line. Copy window retains the original decoded text.
                                SelectionContainer {
                                    Text(text = rich,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
                                }
                            }
                        }
                }
            }
            HorizontalDivider()
            if (controller.canSeek) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = { controller.jump(controller.firstOffset) },
                        enabled = !controller.busy && !controller.failed) { Text(stringResource(R.string.kt_large_start)) }
                    TextButton(onClick = {
                        jumpText = controller.page?.start?.toString().orEmpty()
                        jumpOpen = true
                    }, enabled = !controller.busy && !controller.failed) { Text(stringResource(R.string.kt_large_jump)) }
                    TextButton(onClick = controller::tail,
                        enabled = !controller.busy && !controller.failed) { Text(stringResource(R.string.kt_large_end)) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = controller::previous, modifier = Modifier.weight(1f),
                    enabled = controller.canPrevious && !controller.busy && !controller.failed) {
                    Text(stringResource(R.string.kt_large_previous))
                }
                FilledTonalButton(onClick = controller::next, modifier = Modifier.weight(1f),
                    enabled = controller.canNext && !controller.busy && !controller.failed) {
                    Text(stringResource(R.string.kt_large_next))
                }
            }
        }
    }
    if (jumpOpen) {
        val offset = jumpText.toLongOrNull()
        val valid = offset != null && offset >= controller.firstOffset && offset < (controller.size ?: 0L)
        AlertDialog(
            onDismissRequest = { jumpOpen = false },
            title = { Text(stringResource(R.string.kt_large_jump)) },
            text = { OutlinedTextField(
                value = jumpText,
                onValueChange = { jumpText = it.filter(Char::isDigit).take(19) },
                label = { Text(stringResource(R.string.kt_large_byte_offset)) },
                singleLine = true
            ) },
            confirmButton = { TextButton(onClick = {
                jumpOpen = false
                offset?.let(controller::jump)
            }, enabled = valid) { Text(stringResource(R.string.kt_large_jump)) } },
            dismissButton = { TextButton(onClick = { jumpOpen = false }) { Text(stringResource(R.string.kt_cancel)) } }
        )
    }
}
