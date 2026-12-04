@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.dronetrainer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dronetrainer.data.IMAGE_EXTS
import com.dronetrainer.data.IMAGES_DIR
import com.dronetrainer.data.PROJECT_ROOT
import com.dronetrainer.data.VIDEO_EXTS
import com.dronetrainer.data.formatCount
import com.dronetrainer.data.rememberThumbnail
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------
// Request / state
// ---------------------------------------------------------------------------

/** Whether the picker returns existing files or a destination name. */
enum class FilePickerMode { OPEN, SAVE }

/**
 * Everything the in-app file picker needs. The app builds one of these per
 * **Browse files…** click instead of opening a Swing file dialog, so the picker
 * inherits the window's theme, type scale and modal behaviour.
 */
data class FilePickerRequest(
    val title: String,
    val mode: FilePickerMode = FilePickerMode.OPEN,
    val multiSelection: Boolean = true,
    /** Lower-case extensions; empty means "all files". */
    val extensions: List<String> = emptyList(),
    val initialDirectory: File? = null,
    val suggestedName: String = "",
    /** Leading verb on the confirm button, e.g. "Add" -> "Add 3 files". */
    val confirmVerb: String = "Open"
)

/** A picker waiting on the user, plus what to do with the chosen files. */
data class PendingFilePick(
    val request: FilePickerRequest,
    val onPicked: (List<File>) -> Unit
)

// ---------------------------------------------------------------------------
// Directory scanning (pure, unit-tested)
// ---------------------------------------------------------------------------

internal data class PickerEntry(
    val file: File,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val modifiedAt: Long
)

internal fun matchesExtension(file: File, allowedExtensions: Set<String>): Boolean =
    allowedExtensions.isEmpty() || file.extension.lowercase(Locale.US) in allowedExtensions

/**
 * Lists one directory: folders first, then files, alphabetical within each
 * group. Hidden entries are dot-files on Linux; [allowedExtensions] empty means
 * no extension filter. Throws when the directory cannot be read so the overlay
 * can show why it is empty.
 */
internal fun scanDirectory(
    directory: File,
    allowedExtensions: Set<String>,
    showHidden: Boolean
): List<PickerEntry> {
    val children = directory.listFiles()
        ?: throw IllegalStateException("“${directory.name.ifEmpty { directory.path }}” is not readable")
    return children
        .asSequence()
        .filter { child -> showHidden || !child.isHidden }
        .filter { child -> child.isDirectory || matchesExtension(child, allowedExtensions) }
        .map { child ->
            PickerEntry(
                file = child,
                isDirectory = child.isDirectory,
                sizeBytes = if (child.isFile) child.length() else 0L,
                modifiedAt = child.lastModified()
            )
        }
        .sortedWith(compareBy<PickerEntry>({ !it.isDirectory }, { it.file.name.lowercase(Locale.US) }))
        .toList()
}

/**
 * Turns the save field's text into a target file. Rejects blank names and
 * anything that would escape the current folder; appends [defaultExtension]
 * when the user typed a bare name.
 */
internal fun resolveSaveTarget(directory: File, rawName: String, defaultExtension: String): File? {
    val name = rawName.trim()
    if (name.isEmpty() || name == "." || name == "..") return null
    if (name.contains('/') || name.contains('\\')) return null
    val withExtension = if (name.substringAfterLast('.', "").isEmpty() && defaultExtension.isNotBlank()) {
        "$name.$defaultExtension"
    } else {
        name
    }
    val target = File(directory, withExtension)
    // A folder with that name is not a save target; refuse instead of letting
    // the caller hand a directory path to a script.
    return if (target.isDirectory) null else target
}

/** Every ancestor of [directory], outermost first, for the breadcrumb bar. */
internal fun pathSegments(directory: File): List<File> {
    val segments = ArrayDeque<File>()
    var cursor: File? = directory.absoluteFile.normalize()
    while (cursor != null) {
        segments.addFirst(cursor)
        cursor = cursor.parentFile
    }
    return segments.toList()
}

private fun startDirectory(request: FilePickerRequest): File {
    val candidates = listOfNotNull(
        request.initialDirectory,
        File(System.getProperty("user.home") ?: "/"),
        PROJECT_ROOT
    )
    // A save target may start at a file's folder; anything else falls back home.
    val directory = candidates
        .map { it.absoluteFile.normalize() }
        .map { if (it.isFile) it.parentFile ?: it else it }
        .firstOrNull { it.isDirectory }
    return directory ?: File("/")
}

// ---------------------------------------------------------------------------
// Overlay
// ---------------------------------------------------------------------------

/**
 * A full in-window file chooser: places sidebar, breadcrumb path, type filters,
 * a lazy file list with thumbnails, multi-select for open mode and a name field
 * for save mode. Everything is Material 3 from [Theme] so it matches the app.
 */
@Composable
fun FilePickerOverlay(
    request: FilePickerRequest,
    onPicked: (List<File>) -> Unit,
    onCancel: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val requestedExtensions = remember(request) {
        request.extensions.map { it.lowercase(Locale.US) }.filter { it.isNotBlank() }.toSet()
    }
    val imageExtensions = remember(requestedExtensions) { requestedExtensions intersect IMAGE_EXTS }
    val videoExtensions = remember(requestedExtensions) { requestedExtensions intersect VIDEO_EXTS }
    val filters = remember(requestedExtensions, imageExtensions, videoExtensions) {
        buildList {
            if (requestedExtensions.isNotEmpty()) add(PickerFilter.SUPPORTED)
            if (imageExtensions.isNotEmpty()) add(PickerFilter.IMAGES)
            if (videoExtensions.isNotEmpty()) add(PickerFilter.VIDEOS)
            if (requestedExtensions.isNotEmpty()) add(PickerFilter.ALL)
        }
    }

    var filter by remember(request) {
        mutableStateOf(if (requestedExtensions.isEmpty()) PickerFilter.ALL else PickerFilter.SUPPORTED)
    }
    var directory by remember(request) { mutableStateOf(startDirectory(request)) }
    var entries by remember(request) { mutableStateOf<List<PickerEntry>>(emptyList()) }
    var scanning by remember(request) { mutableStateOf(true) }
    var scanError by remember(request) { mutableStateOf<String?>(null) }
    var refreshTick by remember(request) { mutableStateOf(0) }
    var selected by remember(request) { mutableStateOf<Set<File>>(emptySet()) }
    var showHidden by remember(request) { mutableStateOf(false) }
    var fileName by remember(request) { mutableStateOf(request.suggestedName) }
    var nameError by remember(request) { mutableStateOf(false) }

    val allowedExtensions = remember(filter, requestedExtensions, imageExtensions, videoExtensions) {
        when (filter) {
            PickerFilter.SUPPORTED -> requestedExtensions
            PickerFilter.IMAGES -> imageExtensions
            PickerFilter.VIDEOS -> videoExtensions
            PickerFilter.ALL -> emptySet()
        }
    }

    val defaultExtension = remember(request) {
        request.suggestedName.substringAfterLast('.', "")
            .ifBlank { request.extensions.firstOrNull() ?: "" }
            .lowercase(Locale.US)
    }

    LaunchedEffect(directory, allowedExtensions, showHidden, refreshTick) {
        scanning = true
        scanError = null
        val outcome = withContext(Dispatchers.IO) {
            runCatching { scanDirectory(directory, allowedExtensions, showHidden) }
        }
        entries = outcome.getOrDefault(emptyList())
        scanError = outcome.exceptionOrNull()?.let { error ->
            error.message ?: "This folder could not be read."
        }
        // A filter or folder change can leave files selected that are no longer
        // visible; drop those so the confirm button never adds unseen files.
        val visible = entries.asSequence().filter { !it.isDirectory }.map { it.file }.toHashSet()
        selected = selected.filter { it in visible }.toSet()
        scanning = false
    }

    val saveTarget = if (request.mode == FilePickerMode.SAVE) {
        resolveSaveTarget(directory, fileName, defaultExtension)
    } else {
        null
    }
    val canConfirm = when (request.mode) {
        FilePickerMode.OPEN -> selected.isNotEmpty()
        FilePickerMode.SAVE -> saveTarget != null
    }

    fun openDirectory(target: File) {
        val normalized = target.absoluteFile.normalize()
        if (!normalized.isDirectory || normalized == directory) return
        directory = normalized
        selected = emptySet()
        nameError = false
    }

    fun commit() {
        when (request.mode) {
            FilePickerMode.OPEN -> {
                if (selected.isNotEmpty()) onPicked(selected.toList())
            }
            FilePickerMode.SAVE -> {
                val target = resolveSaveTarget(directory, fileName, defaultExtension)
                if (target == null) {
                    nameError = true
                } else {
                    onPicked(listOf(target))
                }
            }
        }
    }

    val fileCount = entries.count { !it.isDirectory }
    val folderCount = entries.size - fileCount
    val summary = buildString {
        if (folderCount > 0) {
            append(formatCount(folderCount))
            append(if (folderCount == 1) " folder · " else " folders · ")
        }
        append(formatCount(fileCount))
        append(if (fileCount == 1) " file" else " files")
        if (scanError != null) append(" · unreadable")
    }

    val confirmLabel = when (request.mode) {
        FilePickerMode.SAVE -> "Save"
        FilePickerMode.OPEN -> when (selected.size) {
            0 -> request.confirmVerb
            1 -> "${request.confirmVerb} file"
            else -> "${request.confirmVerb} ${selected.size} files"
        }
    }

    ModalOverlay(onDismiss = onCancel) { blocker ->
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val wide = maxWidth >= 720.dp
            val compactHeight = maxHeight < 620.dp

            Surface(
                modifier = blocker
                    .fillMaxWidth(0.97f)
                    .widthIn(max = 1060.dp)
                    .heightIn(min = 360.dp, max = 820.dp)
                    .fillMaxHeight(0.94f),
                shape = MaterialTheme.shapes.extraLarge,
                color = scheme.surface,
                shadowElevation = 12.dp
            ) {
                Column(Modifier.fillMaxSize().padding(18.dp)) {
                    PickerHeader(
                        title = request.title,
                        subtitle = if (request.extensions.isEmpty()) {
                            "All file types"
                        } else {
                            request.extensions.take(9).joinToString(" · ") { it.uppercase(Locale.US) } +
                                if (request.extensions.size > 9) " · …" else ""
                        },
                        compact = compactHeight,
                        onClose = onCancel
                    )

                    Spacer(Modifier.height(10.dp))

                    PickerPathBar(
                        directory = directory,
                        showHidden = showHidden,
                        onToggleHidden = { showHidden = !showHidden },
                        onUp = { directory.parentFile?.let(::openDirectory) },
                        onNavigate = ::openDirectory,
                        onRefresh = { refreshTick++ }
                    )

                    Spacer(Modifier.height(8.dp))
                    PickerFilters(
                        filter = filter,
                        filters = filters,
                        onFilter = { filter = it }
                    )

                    Spacer(Modifier.height(8.dp))

                    Row(Modifier.fillMaxWidth().weight(1f)) {
                        if (wide) {
                            PickerPlaces(directory = directory, onSelect = ::openDirectory)
                            Box(
                                Modifier
                                    .width(1.dp)
                                    .fillMaxHeight()
                                    .background(scheme.outlineVariant.copy(alpha = 0.6f))
                            )
                            Spacer(Modifier.width(12.dp))
                        }
                        PickerFileList(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            entries = entries,
                            scanning = scanning,
                            error = scanError,
                            selected = selected,
                            mode = request.mode,
                            wide = wide,
                            onFolder = ::openDirectory,
                            onFileClick = { file ->
                                when (request.mode) {
                                    FilePickerMode.OPEN -> {
                                        selected = if (request.multiSelection) {
                                            if (file in selected) selected - file else selected + file
                                        } else {
                                            if (file in selected) emptySet() else setOf(file)
                                        }
                                    }
                                    FilePickerMode.SAVE -> {
                                        fileName = file.name
                                        nameError = false
                                    }
                                }
                            },
                            onFileDoubleClick = { file ->
                                when (request.mode) {
                                    FilePickerMode.OPEN -> onPicked(listOf(file))
                                    // Saving over an existing name is deliberate:
                                    // fill the field and let the user press Save.
                                    FilePickerMode.SAVE -> {
                                        fileName = file.name
                                        nameError = false
                                    }
                                }
                            }
                        )
                    }

                    if (request.mode == FilePickerMode.SAVE) {
                        Spacer(Modifier.height(8.dp))
                        SaveNameField(
                            value = fileName,
                            isError = nameError,
                            target = saveTarget,
                            targetExists = saveTarget?.exists() == true,
                            onValueChange = {
                                fileName = it
                                nameError = false
                            },
                            onDone = ::commit
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                summary,
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (selected.isNotEmpty()) {
                                Text(
                                    "${selected.size} selected",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.primary,
                                    maxLines = 1
                                )
                            }
                        }
                        TextButton(onClick = onCancel) {
                            Text("Cancel")
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = ::commit, enabled = canConfirm) {
                            Text(confirmLabel)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Header, path bar, filters, places
// ---------------------------------------------------------------------------

@Composable
private fun PickerHeader(
    title: String,
    subtitle: String,
    compact: Boolean,
    onClose: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = scheme.primaryContainer,
            contentColor = scheme.onPrimaryContainer
        ) {
            Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                EntryGlyph(FileKind.FOLDER, Modifier.size(19.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!compact) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(onClick = onClose) {
            Icon(Icons.Outlined.Close, contentDescription = "Close file picker")
        }
    }
}

@Composable
private fun PickerPathBar(
    directory: File,
    showHidden: Boolean,
    onToggleHidden: () -> Unit,
    onUp: () -> Unit,
    onNavigate: (File) -> Unit,
    onRefresh: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val segments = remember(directory) { pathSegments(directory) }
    val scroll = rememberScrollState()

    // Keep the deepest folder (the one the user is in) visible on the right.
    LaunchedEffect(directory, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = scheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onUp, enabled = directory.parentFile != null) {
                Icon(
                    Icons.Outlined.KeyboardArrowUp,
                    contentDescription = "Parent folder",
                    modifier = Modifier.size(20.dp)
                )
            }
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(scroll),
                verticalAlignment = Alignment.CenterVertically
            ) {
                segments.forEachIndexed { index, segment ->
                    val isRoot = segment.parentFile == null
                    // The root is drawn as "/", so the usual separator after it
                    // would read "/ / home".
                    if (index > 0 && !(index == 1 && segments[0].parentFile == null)) {
                        Text(
                            "/",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = { onNavigate(segment) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text(
                            if (isRoot) "/" else segment.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (segment == directory) scheme.primary else scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            HiddenToggleButton(showHidden = showHidden, onToggle = onToggleHidden)
            IconButton(onClick = onRefresh) {
                Icon(
                    Icons.Outlined.Refresh,
                    contentDescription = "Refresh folder",
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
private fun PickerFilters(
    filter: PickerFilter,
    filters: List<PickerFilter>,
    onFilter: (PickerFilter) -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        filters.forEach { candidate ->
            val selected = filter == candidate
            FilterChip(
                selected = selected,
                onClick = { onFilter(candidate) },
                label = { Text(candidate.label, style = MaterialTheme.typography.labelMedium) },
                leadingIcon = if (selected) {
                    { Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(15.dp)) }
                } else {
                    null
                }
            )
        }
    }
}

/** Eye toggle for dot-files, drawn by hand like the other small glyphs. */
@Composable
private fun HiddenToggleButton(showHidden: Boolean, onToggle: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    IconButton(
        onClick = onToggle,
        modifier = Modifier.semantics {
            contentDescription = if (showHidden) "Hide hidden files" else "Show hidden files"
        }
    ) {
        Canvas(Modifier.size(20.dp)) {
            val color = if (showHidden) scheme.primary else scheme.onSurfaceVariant
            val width = size.width
            val height = size.height
            val stroke = 1.5.dp.toPx()
            val eye = Path().apply {
                moveTo(width * 0.08f, height * 0.50f)
                quadraticTo(width * 0.28f, height * 0.16f, width * 0.50f, height * 0.16f)
                quadraticTo(width * 0.72f, height * 0.16f, width * 0.92f, height * 0.50f)
                quadraticTo(width * 0.72f, height * 0.84f, width * 0.50f, height * 0.84f)
                quadraticTo(width * 0.28f, height * 0.84f, width * 0.08f, height * 0.50f)
                close()
            }
            drawPath(eye, color, style = Stroke(width = stroke))
            drawCircle(color, radius = height * 0.115f, center = Offset(width * 0.50f, height * 0.50f))
            if (!showHidden) {
                drawLine(
                    color = color,
                    start = Offset(width * 0.16f, height * 0.86f),
                    end = Offset(width * 0.84f, height * 0.14f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

private data class PickerPlace(
    val label: String,
    val directory: File,
    val icon: ImageVector? = null
)

private fun pickerPlaces(): List<PickerPlace> {
    val home = File(System.getProperty("user.home") ?: "/")
    return listOf(
        PickerPlace("Home", home, Icons.Outlined.Home),
        PickerPlace("Dataset images", IMAGES_DIR),
        PickerPlace("Project", PROJECT_ROOT),
        PickerPlace("Downloads", File(home, "Downloads")),
        PickerPlace("Pictures", File(home, "Pictures")),
        PickerPlace("Videos", File(home, "Videos")),
        PickerPlace("Documents", File(home, "Documents"))
    ).filter { it.directory.isDirectory }
        .distinctBy { it.directory.absolutePath }
}

@Composable
private fun PickerPlaces(directory: File, onSelect: (File) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val places = remember { pickerPlaces() }
    Column(
        modifier = Modifier
            .width(188.dp)
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            "PLACES",
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 10.dp, top = 2.dp, bottom = 6.dp)
        )
        places.forEach { place ->
            val active = place.directory.absoluteFile.normalize() == directory
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelect(place.directory) },
                shape = RoundedCornerShape(10.dp),
                color = if (active) scheme.primaryContainer else Color.Transparent,
                contentColor = if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (place.icon != null) {
                        Icon(place.icon, contentDescription = null, modifier = Modifier.size(17.dp))
                    } else {
                        EntryGlyph(FileKind.FOLDER, Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(9.dp))
                    Text(
                        place.label,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// File list
// ---------------------------------------------------------------------------

@Composable
private fun PickerFileList(
    entries: List<PickerEntry>,
    scanning: Boolean,
    error: String?,
    selected: Set<File>,
    mode: FilePickerMode,
    wide: Boolean,
    onFolder: (File) -> Unit,
    onFileClick: (File) -> Unit,
    onFileDoubleClick: (File) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = scheme.surfaceVariant.copy(alpha = 0.28f),
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Box(Modifier.fillMaxSize()) {
            when {
                error != null -> PickerMessage(
                    kind = FileKind.FOLDER,
                    title = "This folder cannot be read",
                    body = error,
                    tint = scheme.error
                )

                scanning && entries.isEmpty() -> Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Reading folder…",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant
                    )
                }

                entries.isEmpty() -> PickerMessage(
                    kind = FileKind.FOLDER,
                    title = "Nothing here",
                    body = "No folders or files match the current filter.",
                    tint = scheme.onSurfaceVariant
                )

                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(items = entries, key = { it.file.absolutePath }) { entry ->
                        PickerRow(
                            entry = entry,
                            isSelected = mode == FilePickerMode.OPEN && entry.file in selected,
                            mode = mode,
                            wide = wide,
                            onClick = {
                                if (entry.isDirectory) onFolder(entry.file) else onFileClick(entry.file)
                            },
                            onDoubleClick = {
                                if (entry.isDirectory) onFolder(entry.file) else onFileDoubleClick(entry.file)
                            }
                        )
                    }
                }
            }

            if (scanning && entries.isNotEmpty()) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).size(16.dp),
                    strokeWidth = 2.dp
                )
            }
        }
    }
}

@Composable
private fun PickerRow(
    entry: PickerEntry,
    isSelected: Boolean,
    mode: FilePickerMode,
    wide: Boolean,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (isSelected) scheme.primaryContainer.copy(alpha = 0.55f) else Color.Transparent)
            .then(
                if (isSelected) {
                    Modifier.border(1.dp, scheme.primary.copy(alpha = 0.55f), shape)
                } else {
                    Modifier
                }
            )
            .combinedClickable(onClick = onClick, onDoubleClick = onDoubleClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EntryTile(entry)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.file.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                entrySubtitle(entry),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (entry.isDirectory) {
            Text(
                "›",
                style = MaterialTheme.typography.titleMedium,
                color = scheme.onSurfaceVariant
            )
        } else if (wide && entry.modifiedAt > 0) {
            Text(
                pickerDate(entry.modifiedAt),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.width(92.dp)
            )
        }
        if (isSelected && mode == FilePickerMode.OPEN) {
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.Outlined.Check,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun EntryTile(entry: PickerEntry) {
    val kind = fileKind(entry.file)
    val scheme = MaterialTheme.colorScheme
    val container = when (kind) {
        FileKind.FOLDER -> scheme.primaryContainer
        FileKind.IMAGE -> scheme.tertiaryContainer
        FileKind.VIDEO -> scheme.secondaryContainer
        FileKind.OTHER -> scheme.surfaceVariant
    }
    val content = when (kind) {
        FileKind.FOLDER -> scheme.onPrimaryContainer
        FileKind.IMAGE -> scheme.onTertiaryContainer
        FileKind.VIDEO -> scheme.onSecondaryContainer
        FileKind.OTHER -> scheme.onSurfaceVariant
    }
    val shape = RoundedCornerShape(9.dp)
    val thumbnail = if (kind == FileKind.IMAGE) rememberThumbnail(entry.file, maxDim = 96) else null

    Surface(
        modifier = Modifier.size(34.dp),
        shape = shape,
        color = if (thumbnail != null) scheme.surfaceVariant else container,
        contentColor = content
    ) {
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(shape)
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EntryGlyph(kind, Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun PickerMessage(
    kind: FileKind,
    title: String,
    body: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(shape = CircleShape, color = tint.copy(alpha = 0.14f), contentColor = tint) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                EntryGlyph(kind, Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

// ---------------------------------------------------------------------------
// Save-mode name field
// ---------------------------------------------------------------------------

@Composable
private fun SaveNameField(
    value: String,
    isError: Boolean,
    target: File?,
    targetExists: Boolean,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text("File name") },
            singleLine = true,
            isError = isError,
            supportingText = {
                Text(
                    text = when {
                        isError -> "Enter a file name without “/”."
                        target != null -> "Saves to ${target.absolutePath}"
                        else -> "Enter a file name."
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Enter) {
                        onDone()
                        true
                    } else {
                        false
                    }
                }
        )
        if (targetExists) {
            InlineWarning("“${target?.name}” already exists and will be replaced.")
        }
    }
}

// ---------------------------------------------------------------------------
// Small pieces: filter enum, entry kinds, hand-drawn glyphs
// ---------------------------------------------------------------------------

private enum class PickerFilter(val label: String) {
    SUPPORTED("Supported"),
    IMAGES("Images"),
    VIDEOS("Videos"),
    ALL("All files")
}

private enum class FileKind { FOLDER, IMAGE, VIDEO, OTHER }

private fun fileKind(file: File): FileKind = when (file.extension.lowercase(Locale.US)) {
    in IMAGE_EXTS -> FileKind.IMAGE
    in VIDEO_EXTS -> FileKind.VIDEO
    else -> FileKind.OTHER
}

private fun entrySubtitle(entry: PickerEntry): String {
    if (entry.isDirectory) return "Folder"
    val kind = fileKind(entry.file)
    val label = when (kind) {
        FileKind.IMAGE -> "Image"
        FileKind.VIDEO -> "Video"
        FileKind.FOLDER -> "Folder"
        FileKind.OTHER -> entry.file.extension.lowercase(Locale.US)
            .takeIf { it.isNotEmpty() }
            ?.let { "${it.uppercase(Locale.US)} file" }
            ?: "File"
    }
    return "$label · ${formatBytes(entry.sizeBytes)}"
}

private val pickerDateFormat = SimpleDateFormat("d MMM yyyy", Locale.getDefault())

private fun pickerDate(epochMillis: Long): String = pickerDateFormat.format(Date(epochMillis))

/**
 * Icons drawn with Canvas, like the drone mark and theme toggle: the app has no
 * icon-font dependency, and material-icons-core has no folder/file glyphs.
 */
@Composable
private fun EntryGlyph(
    kind: FileKind,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current
) {
    Canvas(modifier) {
        when (kind) {
            FileKind.FOLDER -> drawFolder(tint)
            FileKind.IMAGE -> drawImageFile(tint)
            FileKind.VIDEO -> drawVideoFile(tint)
            FileKind.OTHER -> drawDocument(tint)
        }
    }
}

private fun DrawScope.drawFolder(color: Color) {
    val width = size.width
    val height = size.height
    val corner = CornerRadius(height * 0.10f)
    // Back tab first, dimmed, so the body reads as a folder even at 18 dp.
    drawRoundRect(
        color = color.copy(alpha = 0.55f),
        topLeft = Offset(width * 0.10f, height * 0.17f),
        size = Size(width * 0.46f, height * 0.28f),
        cornerRadius = corner
    )
    drawRoundRect(
        color = color,
        topLeft = Offset(width * 0.08f, height * 0.33f),
        size = Size(width * 0.84f, height * 0.55f),
        cornerRadius = corner
    )
}

private fun DrawScope.drawImageFile(color: Color) {
    val width = size.width
    val height = size.height
    val stroke = Stroke(width = (width * 0.085f).coerceAtLeast(1.1f))
    drawRoundRect(
        color = color,
        topLeft = Offset(width * 0.12f, height * 0.15f),
        size = Size(width * 0.76f, height * 0.70f),
        cornerRadius = CornerRadius(height * 0.12f),
        style = stroke
    )
    drawCircle(color, radius = height * 0.075f, center = Offset(width * 0.34f, height * 0.36f))
    val mountains = Path().apply {
        moveTo(width * 0.18f, height * 0.78f)
        lineTo(width * 0.41f, height * 0.50f)
        lineTo(width * 0.56f, height * 0.66f)
        lineTo(width * 0.66f, height * 0.56f)
        lineTo(width * 0.82f, height * 0.78f)
        close()
    }
    drawPath(mountains, color)
}

private fun DrawScope.drawVideoFile(color: Color) {
    val width = size.width
    val height = size.height
    val stroke = Stroke(width = (width * 0.085f).coerceAtLeast(1.1f))
    drawRoundRect(
        color = color,
        topLeft = Offset(width * 0.12f, height * 0.16f),
        size = Size(width * 0.76f, height * 0.68f),
        cornerRadius = CornerRadius(height * 0.14f),
        style = stroke
    )
    val play = Path().apply {
        moveTo(width * 0.42f, height * 0.34f)
        lineTo(width * 0.66f, height * 0.50f)
        lineTo(width * 0.42f, height * 0.66f)
        close()
    }
    drawPath(play, color)
}

private fun DrawScope.drawDocument(color: Color) {
    val width = size.width
    val height = size.height
    val stroke = Stroke(width = (width * 0.085f).coerceAtLeast(1.1f))
    val outline = Path().apply {
        moveTo(width * 0.24f, height * 0.10f)
        lineTo(width * 0.60f, height * 0.10f)
        lineTo(width * 0.80f, height * 0.30f)
        lineTo(width * 0.80f, height * 0.90f)
        lineTo(width * 0.24f, height * 0.90f)
        close()
    }
    drawPath(outline, color, style = stroke)
    drawLine(
        color,
        start = Offset(width * 0.60f, height * 0.10f),
        end = Offset(width * 0.60f, height * 0.30f),
        strokeWidth = stroke.width
    )
    drawLine(
        color,
        start = Offset(width * 0.60f, height * 0.30f),
        end = Offset(width * 0.80f, height * 0.30f),
        strokeWidth = stroke.width
    )
}
