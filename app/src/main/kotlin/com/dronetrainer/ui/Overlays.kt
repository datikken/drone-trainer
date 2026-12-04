package com.dronetrainer.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.dronetrainer.PendingConfirm
import com.dronetrainer.data.rememberFileBitmap
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A scrim + centered content window. The whole overlay lives inside the app
 * window (no separate OS dialog), so it reflows with the window and stays out
 * of the window manager's way.
 */
@Composable
fun ModalOverlay(
    onDismiss: () -> Unit,
    content: @Composable (blocker: Modifier) -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.62f))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } }
        )
        Box(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            // Consume taps inside the card so clicking content never dismisses.
            content(Modifier.pointerInput(Unit) { detectTapGestures { /* swallow */ } })
        }
    }
}

// ---------------------------------------------------------------------------
// Has-drone? decision
// ---------------------------------------------------------------------------

@Composable
fun DecisionOverlay(
    imageFile: File,
    onNo: () -> Unit,
    onYes: () -> Unit
) {
    val bitmap = rememberFileBitmap(imageFile)
    val scheme = MaterialTheme.colorScheme

    ModalOverlay(onDismiss = {}) { blocker ->
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            // Keep the preview usable on a short window: header + text +
            // buttons have to fit next to the image.
            val previewMaxHeight = (maxHeight - 250.dp).coerceIn(120.dp, 300.dp)
            Surface(
                modifier = blocker.widthIn(max = 560.dp).fillMaxWidth(0.94f),
                shape = MaterialTheme.shapes.extraLarge,
                color = scheme.surface,
                shadowElevation = 12.dp
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column {
                        Text("Does this contain a drone?", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            imageFile.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = scheme.surfaceVariant.copy(alpha = 0.5f)
                    ) {
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = "Preview of ${imageFile.name}",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp, max = previewMaxHeight)
                            )
                        } else {
                            Box(
                                Modifier.fillMaxWidth().height(160.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "Could not preview this image",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.error
                                )
                            }
                        }
                    }

                    Text(
                        "“Yes” opens the box editor. “No drone” stores the image as a background " +
                            "(negative) sample, which teaches the model what a drone is not.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onNo) {
                            Text("No drone")
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = onYes) {
                            Text("Yes — annotate")
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Box annotation
// ---------------------------------------------------------------------------

@Composable
fun AnnotationOverlay(
    imageFile: File,
    initialBox: FloatArray?,
    onSave: (FloatArray) -> Unit,
    onCancel: () -> Unit
) {
    val bitmap = rememberFileBitmap(imageFile)
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current

    var boxPx by remember(imageFile) { mutableStateOf(IntSize.Zero) }
    var dragStart by remember(imageFile) { mutableStateOf<Offset?>(null) }
    var dragEnd by remember(imageFile) { mutableStateOf<Offset?>(null) }
    var initializedFromLabel by remember(imageFile) { mutableStateOf(false) }

    LaunchedEffect(boxPx, initialBox) {
        if (!initializedFromLabel && initialBox != null && initialBox.size >= 4 &&
            boxPx.width > 0 && boxPx.height > 0
        ) {
            val (xc, yc, w, h) = listOf(initialBox[0], initialBox[1], initialBox[2], initialBox[3])
            val left = (xc - w / 2f) * boxPx.width
            val top = (yc - h / 2f) * boxPx.height
            val right = (xc + w / 2f) * boxPx.width
            val bottom = (yc + h / 2f) * boxPx.height
            dragStart = Offset(left, top)
            dragEnd = Offset(right, bottom)
            initializedFromLabel = true
        }
    }

    fun normalizedBox(): FloatArray? {
        val start = dragStart ?: return null
        val end = dragEnd ?: return null
        if (boxPx.width == 0 || boxPx.height == 0) return null
        val x1 = min(start.x, end.x).coerceIn(0f, boxPx.width.toFloat())
        val x2 = max(start.x, end.x).coerceIn(0f, boxPx.width.toFloat())
        val y1 = min(start.y, end.y).coerceIn(0f, boxPx.height.toFloat())
        val y2 = max(start.y, end.y).coerceIn(0f, boxPx.height.toFloat())
        val w = x2 - x1
        val h = y2 - y1
        if (w < 2f || h < 2f) return null
        return floatArrayOf(
            ((x1 + x2) / 2f / boxPx.width).coerceIn(0f, 1f),
            ((y1 + y2) / 2f / boxPx.height).coerceIn(0f, 1f),
            (w / boxPx.width).coerceIn(0.001f, 1f),
            (h / boxPx.height).coerceIn(0.001f, 1f)
        )
    }

    val box = normalizedBox()
    val canSave = box != null

    ModalOverlay(onDismiss = onCancel) { blocker ->
        Surface(
            modifier = blocker
                .widthIn(max = 1100.dp)
                .fillMaxWidth(0.96f)
                .heightIn(max = 920.dp)
                .fillMaxHeight(0.94f),
            shape = MaterialTheme.shapes.extraLarge,
            color = scheme.surface,
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Drag a box around the drone", style = MaterialTheme.typography.titleLarge)
                        Text(
                            imageFile.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Outlined.Close, contentDescription = "Cancel annotation")
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(MaterialTheme.shapes.medium)
                        .background(Color(0xFF07090B)),
                    contentAlignment = Alignment.Center
                ) {
                    val maxWidthPx = constraints.maxWidth.toFloat()
                    val maxHeightPx = constraints.maxHeight.toFloat()
                    if (bitmap != null && maxWidthPx > 0f && maxHeightPx > 0f) {
                        val scale = min(
                            maxWidthPx / bitmap.width.toFloat(),
                            maxHeightPx / bitmap.height.toFloat()
                        )
                        val displayWidth = with(density) { (bitmap.width * scale).toDp() }
                        val displayHeight = with(density) { (bitmap.height * scale).toDp() }

                        Box(
                            modifier = Modifier
                                .size(displayWidth, displayHeight)
                                .onSizeChanged { boxPx = it }
                                .pointerInput(bitmap) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown()
                                        dragStart = down.position
                                        dragEnd = down.position
                                        var released = false
                                        while (!released) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id }
                                            if (change != null) {
                                                dragEnd = change.position
                                                change.consume()
                                                if (!change.pressed) released = true
                                            }
                                        }
                                    }
                                }
                        ) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                            val start = dragStart
                            val end = dragEnd
                            if (start != null && end != null) {
                                val left = min(start.x, end.x)
                                val top = min(start.y, end.y)
                                val width = abs(end.x - start.x)
                                val height = abs(end.y - start.y)
                                if (width > 1f && height > 1f) {
                                    Box(
                                        Modifier
                                            .offset { IntOffset(left.roundToInt(), top.roundToInt()) }
                                            .size(
                                                with(density) { width.toDp() },
                                                with(density) { height.toDp() }
                                            )
                                            .background(Color(0x33FF5252))
                                            .border(2.dp, Color(0xFFFF5252))
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            "Could not load this image",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.error
                        )
                    }
                }

                Text(
                    "The box is stored as normalized YOLO coordinates, so it is independent " +
                        "of the preview size. Draw a new box to replace the existing one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { dragStart = null; dragEnd = null },
                        enabled = dragStart != null,
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Text("Reset box")
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onCancel) {
                        Text("Cancel")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { box?.let(onSave) },
                        enabled = canSave
                    ) {
                        Text("Save box")
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Confirmation
// ---------------------------------------------------------------------------

@Composable
fun ConfirmOverlay(
    confirm: PendingConfirm,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    ModalOverlay(onDismiss = onDismiss) { blocker ->
        Surface(
            modifier = blocker.widthIn(max = 480.dp).fillMaxWidth(0.94f),
            shape = MaterialTheme.shapes.extraLarge,
            color = scheme.surface,
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = CircleShape,
                        color = scheme.errorContainer,
                        contentColor = scheme.onErrorContainer
                    ) {
                        Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Outlined.Warning,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(confirm.title, style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    confirm.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            onDismiss()
                            confirm.action()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = scheme.error,
                            contentColor = scheme.onError
                        )
                    ) {
                        Text(confirm.confirmLabel)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Dataset name / description editor
// ---------------------------------------------------------------------------

@Composable
fun DatasetEditorOverlay(
    title: String,
    confirmLabel: String,
    initialName: String = "",
    initialDescription: String = "",
    onCancel: () -> Unit,
    onConfirm: (name: String, description: String) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var description by remember { mutableStateOf(initialDescription) }
    val focusRequester = remember { FocusRequester() }
    val scheme = MaterialTheme.colorScheme

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    ModalOverlay(onDismiss = onCancel) { blocker ->
        Surface(
            modifier = blocker.widthIn(max = 520.dp).fillMaxWidth(0.94f),
            shape = MaterialTheme.shapes.extraLarge,
            color = scheme.surface,
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description (optional)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onCancel) {
                        Text("Cancel")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { onConfirm(name.trim(), description.trim()) },
                        enabled = name.isNotBlank()
                    ) {
                        Text(confirmLabel)
                    }
                }
            }
        }
    }
}
