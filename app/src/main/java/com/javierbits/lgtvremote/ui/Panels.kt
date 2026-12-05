package com.javierbits.lgtvremote.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
fun DpadPanel(onButton: (String) -> Unit) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val padFill = MaterialTheme.colorScheme.surface
    val padStroke = MaterialTheme.colorScheme.outline
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(272.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(color = padFill)
                drawCircle(color = padStroke, style = Stroke(width = 1.dp.toPx()))
            }
            RemoteKey(
                onClick = { onButton("UP") },
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 14.dp),
                size = 54.dp,
                shape = CircleShape,
            ) { Chevron(Direction.Up, onSurface) }

            RemoteKey(
                onClick = { onButton("LEFT") },
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 14.dp),
                size = 54.dp,
                shape = CircleShape,
            ) { Chevron(Direction.Left, onSurface) }

            RemoteKey(
                onClick = { onButton("RIGHT") },
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 14.dp),
                size = 54.dp,
                shape = CircleShape,
            ) { Chevron(Direction.Right, onSurface) }

            RemoteKey(
                onClick = { onButton("DOWN") },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
                size = 54.dp,
                shape = CircleShape,
            ) { Chevron(Direction.Down, onSurface) }

            RemoteKey(
                onClick = { onButton("ENTER") },
                modifier = Modifier.align(Alignment.Center),
                size = 88.dp,
                shape = CircleShape,
                container = MaterialTheme.colorScheme.primaryContainer,
                borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
            ) {
                Text(
                    text = "OK",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                )
            }
        }
        Spacer(Modifier.height(22.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillAction("VOL−") { onButton("VOLUMEDOWN") }
            PillAction("VOL+") { onButton("VOLUMEUP") }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillAction("BACK") { onButton("BACK") }
            PillAction("HOME") { onButton("HOME") }
        }
    }
}

@Composable
private fun PillAction(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
            .clickable { onClick() }
            .padding(horizontal = 26.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
            letterSpacing = 1.5.sp,
        )
    }
}

@Composable
fun InputPanel(
    onButton: (String) -> Unit,
    onInsertText: (String) -> Unit,
    onDelete: (Int) -> Unit,
    onEnter: () -> Unit,
) {
    var keyboardMode by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    LaunchedEffect(keyboardMode) {
        if (keyboardMode) {
            runCatching { focusRequester.requestFocus() }
        } else {
            focusManager.clearFocus()
        }
    }

    Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            RemoteKey(
                onClick = {
                    keyboardMode = !keyboardMode
                    if (!keyboardMode) text = ""
                },
                modifier = Modifier.semantics {
                    contentDescription = if (keyboardMode) "Hide keyboard" else "Show keyboard"
                },
                size = 44.dp,
                shape = CircleShape,
                container = if (keyboardMode) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surface
                },
                borderColor = MaterialTheme.colorScheme.outline,
            ) {
                KeyboardGlyph(
                    color = if (keyboardMode) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
        Spacer(Modifier.height(6.dp))

        if (keyboardMode) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "PHONE KEYBOARD",
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    fontSize = 10.sp,
                    letterSpacing = 2.sp,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { updated ->
                        sendTextDiff(text, updated, onInsertText, onDelete)
                        text = updated
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    textStyle = MaterialTheme.typography.bodyLarge,
                    placeholder = { Text("Type on the TV", fontSize = 15.sp) },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onEnter() }),
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PillAction("ENTER") { onEnter() }
                    PillAction("DISMISS") {
                        keyboardMode = false
                        text = ""
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Text goes to the focused field on the TV.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    fontSize = 11.sp,
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                (1..9).chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { digit ->
                            DigitKey(digit.toString()) { onButton(digit.toString()) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ChannelKey("CH−") { onButton("CHANNELDOWN") }
                    DigitKey("0") { onButton("0") }
                    ChannelKey("CH+") { onButton("CHANNELUP") }
                }
            }
        }
    }
}

/**
 * The TV input field is a remote field: send the minimal insert/delete edits, never the whole text.
 */
private fun sendTextDiff(old: String, new: String, onInsert: (String) -> Unit, onDelete: (Int) -> Unit) {
    if (old == new) return
    var prefix = 0
    while (prefix < old.length && prefix < new.length && old[prefix] == new[prefix]) prefix++
    var suffix = 0
    while (
        suffix < old.length - prefix &&
        suffix < new.length - prefix &&
        old[old.length - 1 - suffix] == new[new.length - 1 - suffix]
    ) {
        suffix++
    }
    val removed = old.length - prefix - suffix
    if (removed > 0) onDelete(removed)
    val inserted = new.substring(prefix, new.length - suffix)
    if (inserted.isNotEmpty()) onInsert(inserted)
}

@Composable
private fun DigitKey(label: String, onClick: () -> Unit) {
    RemoteKey(
        onClick = onClick,
        size = 74.dp,
        shape = RoundedCornerShape(24.dp),
        borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 28.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ChannelKey(label: String, onClick: () -> Unit) {
    RemoteKey(
        onClick = onClick,
        size = 74.dp,
        shape = RoundedCornerShape(24.dp),
        container = MaterialTheme.colorScheme.surface,
        borderColor = MaterialTheme.colorScheme.outline,
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            letterSpacing = 0.5.sp,
        )
    }
}

@Composable
fun TouchPanel(
    onMove: (Int, Int) -> Unit,
    onClick: () -> Unit,
    onScroll: (Int) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
    var cursor by remember { mutableStateOf<Offset?>(null) }

    Column(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, outline, RoundedCornerShape(28.dp))
                .pointerInput(Unit) {
                    var last: Offset? = null
                    var start: Offset? = null
                    var travelled = 0f
                    var scrolling = false
                    var scrollAccum = 0f
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) {
                                if (!scrolling && start != null && travelled < viewConfiguration.touchSlop) {
                                    onClick()
                                }
                                last = null
                                start = null
                                travelled = 0f
                                scrolling = false
                                scrollAccum = 0f
                                cursor = null
                                continue
                            }
                            if (pressed.size >= 2) {
                                val center = centroid(pressed)
                                cursor = center
                                if (!scrolling) {
                                    scrolling = true
                                    scrollAccum = 0f
                                    last = center
                                } else {
                                    val previous = last
                                    if (previous != null) {
                                        scrollAccum += center.y - previous.y
                                        val step = 26.dp.toPx()
                                        val steps = (scrollAccum / step).roundToInt()
                                        if (steps != 0) {
                                            onScroll(steps)
                                            scrollAccum -= steps * step
                                        }
                                    }
                                    last = center
                                }
                            } else if (!scrolling) {
                                val position = pressed.first().position
                                cursor = position
                                if (start == null) start = position
                                val previous = last
                                if (previous != null) {
                                    val delta = position - previous
                                    travelled += delta.getDistance()
                                    val dx = (delta.x * 1.7f).roundToInt()
                                    val dy = (delta.y * 1.7f).roundToInt()
                                    if (dx != 0 || dy != 0) onMove(dx, dy)
                                }
                                last = position
                            }
                            event.changes.forEach { it.consume() }
                        }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                cursor?.let { point ->
                    drawCircle(color = accent.copy(alpha = 0.14f), radius = 30.dp.toPx(), center = point)
                    drawCircle(color = accent.copy(alpha = 0.9f), radius = 4.dp.toPx(), center = point)
                }
            }
            if (cursor == null) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "TOUCHPAD",
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        fontSize = 11.sp,
                        letterSpacing = 2.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Drag to move the pointer",
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        fontSize = 12.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = "Tap to click · two fingers to scroll",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
            )
            Spacer(Modifier.width(0.dp))
        }
    }
}

private fun centroid(changes: List<PointerInputChange>): Offset {
    var x = 0f
    var y = 0f
    changes.forEach {
        x += it.position.x
        y += it.position.y
    }
    return Offset(x / changes.size, y / changes.size)
}
