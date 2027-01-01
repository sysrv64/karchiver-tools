package com.kerneldroid.karchiver.text.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.kerneldroid.karchiver.text.R
import com.kerneldroid.karchiver.text.theme.LocalTextAppearance
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val BAR_TINT_MILLIS = 600
private const val WINDOW_PREFETCH_ROWS = 24

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PagedTextScreen(controller: PagedTextController, onExit: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val density = LocalDensity.current
    val colors = MaterialTheme.colorScheme
    val appearance = LocalTextAppearance.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val prefs = remember(context) { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    var showLineNumbers by remember { mutableStateOf(prefs.getBoolean(PREF_LINE_NUMBERS, true)) }
    var wordWrap by remember { mutableStateOf(prefs.getBoolean(PREF_WORD_WRAP, true)) }
    var monospace by remember { mutableStateOf(prefs.getBoolean(PREF_MONOSPACE, true)) }
    var fontSizeSp by remember { mutableFloatStateOf(prefs.getFloat(PREF_FONT_SIZE, 14f).coerceIn(11f, 22f)) }

    var showToolsSheet by remember { mutableStateOf(false) }
    var jumpOpen by rememberSaveable { mutableStateOf(false) }
    var jumpText by rememberSaveable { mutableStateOf("") }
    var findOpen by rememberSaveable { mutableStateOf(false) }
    // A query can itself contain a secret copied from a log. Do not write it
    // into saved instance state or persistent preferences.
    var findQuery by remember { mutableStateOf("") }
    var caseSensitive by remember { mutableStateOf(false) }
    var activeMatchDocOffset by remember { mutableStateOf<Long?>(null) }
    var selectFirst by remember { mutableStateOf<SearchInput?>(null) }

    val window = controller.window
    val listState = rememberLazyListState()
    val hScroll = rememberScrollState()
    var pendingPrependAnchor by remember { mutableStateOf<Pair<Long, Int>?>(null) }
    var handledTransitionVersion by remember { mutableLongStateOf(0L) }

    fun handleBack() {
        if (findOpen) {
            findOpen = false
            findQuery = ""
            activeMatchDocOffset = null
            selectFirst = null
        } else {
            onExit()
        }
    }

    BackHandler(onBack = ::handleBack)

    val request = if (!findOpen || findQuery.isEmpty() || window == null) null else {
        SearchInput(window.text, findQuery, caseSensitive)
    }
    val completedSearch by produceState<EditorSearch?>(initialValue = null, request) {
        value = request?.let { withContext(Dispatchers.Default) { EditorSearch.find(it) } }
    }
    val search = completedSearch?.takeIf { it.input == request }

    val currentMatchIndex = remember(search, window, activeMatchDocOffset) {
        val docOffset = activeMatchDocOffset ?: return@remember -1
        if (search == null || window == null) return@remember -1
        val localLong = docOffset - window.origin
        if (localLong < 0L || localLong > window.text.length.toLong()) return@remember -1
        val localStart = localLong.toInt()
        search.rank(localStart, localStart + search.input.query.length)
    }

    fun revealMatch(currentWindow: LogWindow, range: IntRange?) {
        if (range == null) return
        activeMatchDocOffset = currentWindow.origin + range.first
        val row = currentWindow.rowAt(range.first)
        scope.launch {
            if (appearance.microAnimations) listState.animateScrollToItem(row) else listState.scrollToItem(row)
        }
    }

    LaunchedEffect(search, selectFirst, window) {
        if (search != null && window != null && search.input == selectFirst) {
            selectFirst = null
            revealMatch(window, search.navigate(0, forward = true))
        }
    }

    fun jumpToMatch(forward: Boolean) {
        val index = search ?: return
        val currentWindow = window ?: return
        val localActive = activeMatchDocOffset?.let { it - currentWindow.origin }
        val from = if (localActive != null && localActive in 0L..currentWindow.text.length.toLong()) {
            val start = localActive.toInt()
            if (forward) start + index.input.query.length else start - 1
        } else {
            if (forward) 0 else -1
        }
        revealMatch(currentWindow, index.navigate(from, forward))
    }

    LaunchedEffect(controller) { controller.begin() }

    LaunchedEffect(controller.transitionVersion) {
        val version = controller.transitionVersion
        val current = controller.window ?: return@LaunchedEffect
        when (controller.transition) {
            WindowTransition.JUMP_START -> {
                pendingPrependAnchor = null
                listState.scrollToItem(0)
            }
            WindowTransition.JUMP_END -> {
                pendingPrependAnchor = null
                listState.scrollToItem((current.count - 1).coerceAtLeast(0))
            }
            WindowTransition.PREPEND -> {
                val anchor = pendingPrependAnchor
                pendingPrependAnchor = null
                if (anchor != null && current.count > 0) {
                    val (docKey, offsetPx) = anchor
                    val local = (docKey - current.origin).coerceIn(0L, current.text.length.toLong()).toInt()
                    val targetRow = current.rowAt(local)
                    if (listState.firstVisibleItemIndex != targetRow) {
                        listState.scrollToItem(targetRow, offsetPx)
                    }
                }
            }
            WindowTransition.INITIAL, WindowTransition.APPEND -> Unit
        }
        handledTransitionVersion = version
    }

    LaunchedEffect(listState, window, controller.busy, controller.failed, handledTransitionVersion) {
        if (window == null || controller.busy || controller.failed) return@LaunchedEffect
        if (handledTransitionVersion != controller.transitionVersion) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            Triple(
                listState.firstVisibleItemIndex,
                info.visibleItemsInfo.lastOrNull()?.index ?: -1,
                info.totalItemsCount
            )
        }
            .distinctUntilChanged()
            .collect { (firstVisible, lastVisible, total) ->
                if (total <= 0 || controller.busy || controller.failed) return@collect
                if (handledTransitionVersion != controller.transitionVersion) return@collect
                if (lastVisible >= total - WINDOW_PREFETCH_ROWS && controller.canNext) {
                    controller.next()
                } else if (firstVisible <= WINDOW_PREFETCH_ROWS && controller.canPrevious) {
                    val anchorRow = firstVisible.coerceIn(0, window.count - 1)
                    pendingPrependAnchor = (window.origin + window.start(anchorRow)) to listState.firstVisibleItemScrollOffset
                    controller.previous()
                }
            }
    }

    val textStyle = documentTextStyle(monospace, fontSizeSp)
    val gutterStyle = remember(textStyle, colors.onSurfaceVariant) {
        textStyle.copy(
            fontFamily = FontFamily.Monospace,
            color = colors.onSurfaceVariant.copy(alpha = 0.55f)
        )
    }
    val textMeasurer = rememberTextMeasurer(cacheSize = 16)
    val lineNumberDigits = (window?.lastLineNumber ?: 1L).toString().length.coerceAtLeast(3)
    val gutterWidth = remember(lineNumberDigits, gutterStyle, density) {
        val sample = "9".repeat(lineNumberDigits)
        val measuredPx = textMeasurer.measure(sample, style = gutterStyle, maxLines = 1).size.width
        with(density) { measuredPx.toDp() + 18.dp }.coerceAtLeast(38.dp)
    }

    val bandColor by animateColorAsState(
        targetValue = if (appearance.barLifted) colors.surfaceContainer else colors.surface,
        animationSpec = if (appearance.microAnimations) tween(BAR_TINT_MILLIS) else snap(),
        label = "pagedTextBarBand"
    )

    Scaffold(
        containerColor = bandColor,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            KtDismissibleSnackbarHost(
                snackbar,
                Modifier.navigationBarsPadding().imePadding()
            )
        },
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = ::handleBack) {
                        Icon(KtIcons.ArrowBack, contentDescription = stringResource(R.string.kt_back))
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = controller.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = controller.format.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.primary
                            )
                            Text(
                                text = "· ${controller.encoding}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            findOpen = !findOpen
                            if (!findOpen) {
                                findQuery = ""
                                activeMatchDocOffset = null
                                selectFirst = null
                            }
                        },
                        enabled = window != null
                    ) {
                        Icon(KtIcons.Search, contentDescription = stringResource(R.string.kt_large_find))
                    }
                    IconButton(onClick = { showToolsSheet = true }) {
                        Icon(KtIcons.MoreVert, contentDescription = stringResource(R.string.kt_tools))
                    }
                }

                AnimatedVisibility(
                    visible = window != null && findOpen,
                    enter = if (appearance.microAnimations) expandVertically(tween(150)) + fadeIn(tween(120)) else EnterTransition.None,
                    exit = if (appearance.microAnimations) shrinkVertically(tween(140)) + fadeOut(tween(100)) else ExitTransition.None
                ) {
                    FindReplaceBar(
                        query = findQuery,
                        onQueryChange = { q ->
                            val bounded = q.take(256)
                            findQuery = bounded
                            activeMatchDocOffset = null
                            selectFirst = if (bounded.isNotEmpty() && window != null) {
                                SearchInput(window.text, bounded, caseSensitive)
                            } else {
                                null
                            }
                        },
                        replaceQuery = "",
                        onReplaceChange = {},
                        caseSensitive = caseSensitive,
                        onToggleCase = {
                            caseSensitive = !caseSensitive
                            activeMatchDocOffset = null
                            selectFirst = if (findQuery.isNotEmpty() && window != null) {
                                SearchInput(window.text, findQuery, caseSensitive)
                            } else {
                                null
                            }
                        },
                        showReplace = false,
                        onToggleReplace = {},
                        matchCount = search?.count ?: 0,
                        currentMatchIndex = currentMatchIndex,
                        onFindPrev = { jumpToMatch(forward = false) },
                        onFindNext = { jumpToMatch(forward = true) },
                        onReplaceOne = {},
                        onReplaceAll = {},
                        onClose = {
                            findOpen = false
                            findQuery = ""
                            activeMatchDocOffset = null
                            selectFirst = null
                        },
                        readOnly = true,
                        hint = stringResource(R.string.kt_large_find_window)
                    )
                }
            }
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
        ) {
            val maxContentWidth: Dp =
                if (maxWidth >= WideScreenThreshold) WideContentMaxWidth else Dp.Unspecified
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = maxContentWidth)
                        .fillMaxSize(),
                    shape = RoundedCornerShape(topStart = TopCornerRadius, topEnd = TopCornerRadius),
                    color = colors.surface
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding()
                            .imePadding()
                    ) {
                        if (controller.failed && window != null) {
                            Surface(
                                color = colors.errorContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = stringResource(R.string.kt_large_read_failed),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onErrorContainer,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                                )
                            }
                        } else if (window?.malformed == true) {
                            Surface(
                                color = colors.secondaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = stringResource(R.string.kt_large_malformed),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                                )
                            }
                        }
                        if (window != null && controller.busy) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            when {
                                window == null && controller.failed -> {
                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.kt_large_read_failed),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = colors.error
                                        )
                                        FilledTonalButton(onClick = onExit) {
                                            Text(stringResource(R.string.kt_cancel))
                                        }
                                    }
                                }
                                window == null -> {
                                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                                }
                                else -> {
                                    val showGutter = showLineNumbers && window.hasLineNumbers
                                    val activeMatchColor = colors.primary
                                    val activeMatchTextColor = colors.onPrimary
                                    val matchColor = colors.primaryContainer
                                    val matchTextColor = colors.onPrimaryContainer
                                    LazyColumn(
                                        state = listState,
                                        contentPadding = PaddingValues(vertical = 12.dp),
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("kt-long-log-list")
                                    ) {
                                        items(
                                            count = window.count,
                                            key = { row -> window.origin + window.start(row) }
                                        ) { row ->
                                            val rowStart = window.start(row)
                                            val rowEnd = window.end(row)
                                            val lineLabel = if (showGutter) window.line(row)?.toString().orEmpty() else ""
                                            val rich = remember(
                                                window,
                                                row,
                                                search,
                                                activeMatchDocOffset,
                                                activeMatchColor,
                                                activeMatchTextColor,
                                                matchColor,
                                                matchTextColor
                                            ) {
                                                val slice = window.rowText(row)
                                                if (search == null || slice.isEmpty()) {
                                                    buildAnnotatedString { append(slice) }
                                                } else {
                                                    buildAnnotatedString {
                                                        append(slice)
                                                        search.visit(rowStart, rowEnd) { s, e ->
                                                            val a = (s - rowStart).coerceAtLeast(0)
                                                            val b = (e - rowStart).coerceAtMost(slice.length)
                                                            if (a < b) {
                                                                val isActive = window.origin + s == activeMatchDocOffset
                                                                addStyle(
                                                                    SpanStyle(
                                                                        background = if (isActive) activeMatchColor else matchColor,
                                                                        color = if (isActive) activeMatchTextColor else matchTextColor
                                                                    ),
                                                                    a,
                                                                    b
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(end = 14.dp)
                                            ) {
                                                if (showGutter) {
                                                    Box(
                                                        modifier = Modifier
                                                            .width(gutterWidth)
                                                            .padding(start = 10.dp, end = 8.dp)
                                                    ) {
                                                        Text(
                                                            text = lineLabel,
                                                            style = gutterStyle,
                                                            maxLines = 1,
                                                            softWrap = false
                                                        )
                                                    }
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .padding(start = if (showGutter) 10.dp else 14.dp)
                                                        .let { if (wordWrap) it else it.horizontalScroll(hScroll) }
                                                ) {
                                                    // Per-row selection avoids fabricating breaks between chunks of
                                                    // a long line. Copy window retains the original decoded text.
                                                    SelectionContainer {
                                                        Text(
                                                            text = rich,
                                                            style = textStyle,
                                                            softWrap = wordWrap
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    KtSmartLazyScrollbar(
                                        listState = listState,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showToolsSheet) {
        val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
        ModalBottomSheet(
            onDismissRequest = { showToolsSheet = false },
            sheetState = sheetState,
            containerColor = colors.surfaceContainerLow,
            modifier = Modifier
                .statusBarsPadding()
                .padding(top = 48.dp)
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text(stringResource(R.string.kt_tools), style = MaterialTheme.typography.titleLarge)
                }
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = colors.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                stringResource(R.string.kt_stats),
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.primary
                            )
                            val totalSize = controller.size
                            val summary = when {
                                window == null -> stringResource(R.string.kt_large_opening)
                                totalSize != null -> stringResource(
                                    R.string.kt_large_range,
                                    window.startByte,
                                    window.endByte,
                                    totalSize
                                )
                                else -> stringResource(
                                    R.string.kt_large_stream_range,
                                    window.startByte,
                                    window.endByte
                                )
                            }
                            Text(summary, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                stringResource(R.string.kt_large_read_only, controller.encoding),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                    }
                }
                if (controller.canSeek) {
                    item {
                        val navEnabled = !controller.busy && !controller.failed
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        sheetState.hide()
                                        showToolsSheet = false
                                        controller.jump(controller.firstOffset, end = false)
                                    }
                                },
                                enabled = navEnabled,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.kt_large_start))
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        sheetState.hide()
                                        showToolsSheet = false
                                        jumpText = controller.window?.startByte?.toString().orEmpty()
                                        jumpOpen = true
                                    }
                                },
                                enabled = navEnabled,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.kt_large_jump))
                            }
                            OutlinedButton(
                                onClick = {
                                    val length = controller.size ?: return@OutlinedButton
                                    scope.launch {
                                        sheetState.hide()
                                        showToolsSheet = false
                                        controller.jump(length, end = true)
                                    }
                                },
                                enabled = navEnabled && controller.size != null,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.kt_large_end))
                            }
                        }
                    }
                }
                item {
                    OutlinedButton(
                        onClick = {
                            val current = controller.window ?: return@OutlinedButton
                            val clip = ClipData.newPlainText("KArchiver Text", current.text)
                            clip.description.extras = PersistableBundle().apply {
                                putBoolean("android.content.extra.IS_SENSITIVE", true)
                            }
                            (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                                ?.setPrimaryClip(clip)
                            scope.launch {
                                sheetState.hide()
                                showToolsSheet = false
                                snackbar.showTonedSnackbar(resources.getString(R.string.kt_copied))
                            }
                        },
                        enabled = window != null && !controller.busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.kt_large_copy_window))
                    }
                }
                item {
                    ToolSwitchRow(stringResource(R.string.kt_line_numbers), showLineNumbers) {
                        showLineNumbers = it
                        prefs.edit { putBoolean(PREF_LINE_NUMBERS, it) }
                    }
                }
                item {
                    ToolSwitchRow(stringResource(R.string.kt_word_wrap), wordWrap) {
                        wordWrap = it
                        prefs.edit { putBoolean(PREF_WORD_WRAP, it) }
                    }
                }
                item {
                    ToolSwitchRow(stringResource(R.string.kt_monospace), monospace) {
                        monospace = it
                        prefs.edit { putBoolean(PREF_MONOSPACE, it) }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "${stringResource(R.string.kt_font_size)}: ${fontSizeSp.roundToInt()}sp",
                            style = MaterialTheme.typography.labelLarge
                        )
                        val sliderState = remember { SliderState(value = fontSizeSp, steps = 10, trackRange = 11f..22f) }
                        Slider(
                            state = sliderState,
                            onValueChange = {
                                sliderState.value = it
                                fontSizeSp = it
                                prefs.edit { putFloat(PREF_FONT_SIZE, it) }
                            }
                        )
                    }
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
            text = {
                OutlinedTextField(
                    value = jumpText,
                    onValueChange = { jumpText = it.filter(Char::isDigit).take(19) },
                    label = { Text(stringResource(R.string.kt_large_byte_offset)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        jumpOpen = false
                        offset?.let { controller.jump(it, end = false) }
                    },
                    enabled = valid
                ) {
                    Text(stringResource(R.string.kt_large_jump))
                }
            },
            dismissButton = {
                TextButton(onClick = { jumpOpen = false }) {
                    Text(stringResource(R.string.kt_cancel))
                }
            }
        )
    }
}
