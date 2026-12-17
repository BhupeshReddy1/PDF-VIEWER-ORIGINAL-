package app.pdflite.reader

import android.content.ComponentName
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

private val StarGold = Color(0xFFF5B301)

private val InvertFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
)

@Composable
fun PdfApp(vm: PdfViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val entries by vm.store.entries.collectAsStateWithLifecycle()
    val theme by vm.prefs.theme.collectAsStateWithLifecycle()
    val invert by vm.prefs.invert.collectAsStateWithLifecycle()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::open)
    }
    val openPicker = { picker.launch(arrayOf("application/pdf")) }

    val context = LocalContext.current
    // "Save a copy": the system "Save to" screen, so the user can pick any folder or Drive.
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let {
            vm.saveCopy(it) { ok ->
                Toast.makeText(context, if (ok) "Saved" else "Couldn't save the file", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val saveCopy = { saver.launch(vm.suggestedFileName()) }
    // "Share": the Android share sheet (WhatsApp, Gmail, Drive, Bluetooth, ...).
    val share = {
        vm.prepareShare { uri ->
            if (uri == null) {
                Toast.makeText(context, "Couldn't share the file", Toast.LENGTH_SHORT).show()
                return@prepareShare
            }
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = android.content.ClipData.newRawUri(vm.suggestedFileName(), uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "Share PDF").apply {
                // Don't offer this app itself in its own share sheet.
                putExtra(
                    Intent.EXTRA_EXCLUDE_COMPONENTS,
                    arrayOf(ComponentName(context, MainActivity::class.java)),
                )
            }
            context.startActivity(chooser)
        }
    }

    val s = state
    if (s is PdfUiState.Empty) {
        TabsScreen(
            entries = entries,
            theme = theme,
            onCycleTheme = vm.prefs::cycleTheme,
            onOpenPicker = openPicker,
            onOpenEntry = vm::openEntry,
            onUnstar = vm::unstar,
            onRemove = vm::removeFromHistory,
            onClearHistory = vm::clearHistory,
        )
    } else {
        val id = (s as? PdfUiState.Ready)?.id
        ViewerScreen(
            state = s,
            starred = entries.any { it.id == id && it.starred },
            invert = invert,
            onBack = vm::close,
            onStar = vm::toggleStar,
            onSaveCopy = saveCopy,
            onShare = share,
            onToggleInvert = vm.prefs::toggleInvert,
            onSubmitPassword = vm::submitPassword,
            onCancelPassword = vm::cancelPassword,
        )
    }
}

// ---------- Tabs (Home / Starred / History) ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TabsScreen(
    entries: List<LibraryEntry>,
    theme: ThemeMode,
    onCycleTheme: () -> Unit,
    onOpenPicker: () -> Unit,
    onOpenEntry: (LibraryEntry) -> Unit,
    onUnstar: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(0) }
    val tabs = listOf("Home" to Icons.Filled.Home, "Starred" to Icons.Filled.Star, "History" to Icons.Filled.DateRange)
    val themeLabel = when (theme) {
        ThemeMode.SYSTEM -> "Auto"
        ThemeMode.LIGHT -> "Light"
        ThemeMode.DARK -> "Dark"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("PDF Viewer") },
                actions = { TextButton(onClick = onCycleTheme) { Text("Theme: $themeLabel") } },
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                0 -> Message("No PDF open", "Open a file", onOpenPicker)
                1 -> StarredTab(entries, onOpenEntry, onUnstar)
                else -> HistoryTab(entries, onOpenEntry, onRemove, onClearHistory)
            }
        }
    }
}

@Composable
private fun StarredTab(
    entries: List<LibraryEntry>,
    onOpen: (LibraryEntry) -> Unit,
    onUnstar: (String) -> Unit,
) {
    val items = entries.filter { it.starred }.sortedBy { it.name.lowercase() }
    if (items.isEmpty()) {
        EmptyHint("No starred files yet.\nOpen a PDF and tap the star at the top to keep it here.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(items, key = { it.id }) { e ->
            ListItem(
                headlineContent = { Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = { Text(formatSize(e.size)) },
                trailingContent = {
                    IconButton(onClick = { onUnstar(e.id) }) {
                        Icon(Icons.Filled.Star, contentDescription = "Remove star", tint = StarGold)
                    }
                },
                modifier = Modifier.clickable { onOpen(e) },
            )
            HorizontalDivider()
        }
    }
}

@Composable
private fun HistoryTab(
    entries: List<LibraryEntry>,
    onOpen: (LibraryEntry) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
) {
    val items = entries.filter { it.lastOpened > 0 }
    if (items.isEmpty()) {
        EmptyHint("Nothing opened yet.\nFiles you open will show up here.")
        return
    }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Recently opened", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onClear) { Text("Clear all") }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(items, key = { it.id }) { e ->
                ListItem(
                    headlineContent = { Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text("${fmt.format(Date(e.lastOpened))}  •  ${formatSize(e.size)}") },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (e.starred) Icon(Icons.Filled.Star, contentDescription = "Starred", tint = StarGold)
                            IconButton(onClick = { onRemove(e.id) }) {
                                Icon(Icons.Filled.Close, contentDescription = "Remove from history")
                            }
                        }
                    },
                    modifier = Modifier.clickable { onOpen(e) },
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
    }
}

// ---------- Viewer ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewerScreen(
    state: PdfUiState,
    starred: Boolean,
    invert: Boolean,
    onBack: () -> Unit,
    onStar: () -> Unit,
    onSaveCopy: () -> Unit,
    onShare: () -> Unit,
    onToggleInvert: () -> Unit,
    onSubmitPassword: (String) -> Unit,
    onCancelPassword: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val title = when (state) {
        is PdfUiState.Ready -> state.name
        is PdfUiState.Loading -> state.name
        is PdfUiState.NeedsPassword -> state.name
        else -> "PDF Viewer"
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (state is PdfUiState.Ready) {
                        IconButton(onClick = onStar) {
                            Icon(
                                Icons.Filled.Star,
                                contentDescription = if (starred) "Remove star" else "Star this file",
                                tint = if (starred) StarGold else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = onShare) {
                            Icon(Icons.Filled.Share, contentDescription = "Share")
                        }
                        var menuOpen by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { menuOpen = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Save a copy…") },
                                    onClick = { menuOpen = false; onSaveCopy() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Share…") },
                                    onClick = { menuOpen = false; onShare() },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (state) {
                is PdfUiState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is PdfUiState.NeedsPassword -> PasswordDialog(state.wrong, onSubmitPassword, onCancelPassword)
                is PdfUiState.Failed -> Message(state.message, "Back", onBack)
                is PdfUiState.Ready -> PdfPages(state.engine, invert, onToggleInvert)
                PdfUiState.Empty -> Unit
            }
        }
    }
}

@Composable
private fun Message(text: String, button: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onClick) { Text(button) }
    }
}

@Composable
private fun PasswordDialog(wrong: Boolean, onSubmit: (String) -> Unit, onCancel: () -> Unit) {
    var pw by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Password required") },
        text = {
            OutlinedTextField(
                value = pw,
                onValueChange = { pw = it },
                singleLine = true,
                label = { Text("Password") },
                isError = wrong,
                supportingText = { if (wrong) Text("Incorrect password, try again") },
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (pw.isNotEmpty()) onSubmit(pw) }),
                trailingIcon = { TextButton(onClick = { visible = !visible }) { Text(if (visible) "Hide" else "Show") } },
            )
        },
        confirmButton = { TextButton(onClick = { onSubmit(pw) }, enabled = pw.isNotEmpty()) { Text("Unlock") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun PdfPages(engine: PdfEngine, invert: Boolean, onToggleInvert: () -> Unit) {
    val listState = rememberLazyListState()
    var zoom by remember(engine) { mutableFloatStateOf(1f) }
    val currentPage by remember { derivedStateOf { listState.firstVisibleItemIndex + 1 } }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) {
        val viewportWidth = maxWidth
        val renderWidthPx = with(LocalDensity.current) { (viewportWidth * 2f).roundToPx() }.coerceAtMost(2000)

        Box(
            Modifier.fillMaxSize()
                .horizontalScroll(rememberScrollState())
                .pinchZoom { zoom = applyZoom(zoom, it) },
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.width(viewportWidth * zoom).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                items(List(engine.pageCount) { it }, key = { it }) { index ->
                    PdfPage(engine, index, renderWidthPx, invert)
                }
            }
        }

        Surface(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            shadowElevation = 4.dp,
        ) {
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { zoom = applyZoom(zoom, 1f / 1.25f) }) { Text("−") }
                Text("$currentPage / ${engine.pageCount}  •  ${(zoom * 100).roundToInt()}%")
                TextButton(onClick = { zoom = applyZoom(zoom, 1.25f) }) { Text("+") }
                TextButton(onClick = onToggleInvert) {
                    Text("Invert", fontWeight = if (invert) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
private fun PdfPage(engine: PdfEngine, index: Int, renderWidthPx: Int, invert: Boolean) {
    val size = engine.pageSizes[index]
    var bitmap by remember(engine, index) { mutableStateOf(engine.cached(index)) }
    var failed by remember(engine, index) { mutableStateOf(false) }

    LaunchedEffect(engine, index, renderWidthPx) {
        if (bitmap == null) {
            bitmap = engine.render(index, renderWidthPx)
            failed = bitmap == null
        }
    }

    Box(
        Modifier.fillMaxWidth().aspectRatio(size.width / size.height)
            .background(if (invert) Color.Black else Color.White),
    ) {
        val bmp = bitmap
        when {
            bmp != null -> Image(
                bmp.asImageBitmap(), "Page ${index + 1}",
                Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
                colorFilter = if (invert) InvertFilter else null,
            )
            failed -> Text(
                "Couldn't render page ${index + 1}\n${engine.lastError ?: ""}",
                Modifier.align(Alignment.Center).padding(16.dp),
                color = Color.Gray,
            )
            else -> CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
    }
}

/** Two-finger pinch only; single-finger drags still reach the scroll containers. */
private fun Modifier.pinchZoom(onZoom: (Float) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.size > 1) {
                val z = event.calculateZoom()
                if (z != 1f) {
                    onZoom(z)
                    event.changes.forEach { it.consume() }
                }
            }
        } while (event.changes.any { it.pressed })
    }
}
