package app.pdflite.reader

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfApp(vm: PdfViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::open)
    }
    val openPicker = { picker.launch(arrayOf("application/pdf")) }

    val title = when (val s = state) {
        is PdfUiState.Ready -> s.name
        is PdfUiState.Loading -> s.name
        is PdfUiState.NeedsPassword -> s.name
        else -> "PdfLite"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = { TextButton(onClick = openPicker) { Text("Open") } },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val s = state) {
                is PdfUiState.Empty -> Message("No PDF open", "Open a file") { openPicker() }
                is PdfUiState.Failed -> Message(s.message, "Open another file") { openPicker() }
                is PdfUiState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is PdfUiState.NeedsPassword -> {
                    Message("This PDF is password protected", "Open another file") { openPicker() }
                    PasswordDialog(s.wrong, vm::submitPassword, vm::cancelPassword)
                }
                is PdfUiState.Ready -> PdfPages(s.engine)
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
        Text(text, style = MaterialTheme.typography.bodyLarge)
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
private fun PdfPages(engine: PdfEngine) {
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
                    PdfPage(engine, index, renderWidthPx)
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
            }
        }
    }
}

@Composable
private fun PdfPage(engine: PdfEngine, index: Int, renderWidthPx: Int) {
    val size = engine.pageSizes[index]
    var bitmap by remember(engine, index) { mutableStateOf(engine.cached(index)) }
    var failed by remember(engine, index) { mutableStateOf(false) }

    LaunchedEffect(engine, index, renderWidthPx) {
        if (bitmap == null) {
            bitmap = engine.render(index, renderWidthPx)
            failed = bitmap == null
        }
    }

    Box(Modifier.fillMaxWidth().aspectRatio(size.width / size.height).background(Color.White)) {
        val bmp = bitmap
        when {
            bmp != null -> Image(
                bmp.asImageBitmap(), "Page ${index + 1}",
                Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
            )
            failed -> Text("Couldn't render page ${index + 1}\n${engine.lastError ?: ""}", Modifier.align(Alignment.Center).padding(16.dp), color = Color.Gray)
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
