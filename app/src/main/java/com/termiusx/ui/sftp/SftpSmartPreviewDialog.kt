package com.termiusx.ui.sftp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.termiusx.ssh.ArchiveInspectionResult
import com.termiusx.ssh.FilePreviewEngine
import com.termiusx.ssh.FilePreviewKind
import com.termiusx.ui.components.formatByteCount
import com.termiusx.ui.theme.JetBrainsMonoFamily
import com.termiusx.ui.theme.TermiVaultThemeExtras
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Full-screen smart file previewer supporting:
 * - Pinch-zoomable / pannable images
 * - Markdown & pretty-formatted JSON/CSV/YAML/XML with 1-tap "Edit Raw"
 * - Read-only ZIP/JAR/APK/TAR/TAR.GZ Archive Tree Inspector with traversal warning badge
 * - 128 KB Chunked Large-File Reader & 64 KB Hex Dump viewer with paging
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SftpSmartPreviewDialog(
    fileName: String,
    filePath: String,
    fileSizeBytes: Long,
    onLoadLocalFileForPreview: suspend () -> Result<File>,
    onReadChunk: suspend (offset: Long, maxBytes: Int) -> Result<Pair<ByteArray, Long>>,
    onOpenInEditor: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val initialKind = remember(fileName, fileSizeBytes) {
        FilePreviewEngine.classifyFile(fileName, fileSizeBytes)
    }

    var isLoading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    // Mode states
    var decodedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var archiveResult by remember { mutableStateOf<ArchiveInspectionResult?>(null) }
    var formattedText by remember { mutableStateOf<String?>(null) }
    var chunkBytes by remember { mutableStateOf<ByteArray>(ByteArray(0)) }
    var totalFileSize by remember { mutableLongStateOf(fileSizeBytes.coerceAtLeast(0L)) }
    var chunkOffset by remember { mutableLongStateOf(0L) }
    var hexMode by remember { mutableStateOf(initialKind == FilePreviewKind.BINARY) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    val activeWindowSize = if (hexMode) FilePreviewEngine.CHUNK_HEX_BYTES else FilePreviewEngine.CHUNK_TEXT_BYTES

    LaunchedEffect(filePath, initialKind, chunkOffset, hexMode, reloadNonce) {
        isLoading = true
        errorMsg = null
        when (initialKind) {
            FilePreviewKind.IMAGE -> {
                if (fileSizeBytes > FilePreviewEngine.MAX_IMAGE_PREVIEW_BYTES) {
                    errorMsg = "Image is too large for inline preview (${formatByteCount(fileSizeBytes)} > 16 MB)."
                } else {
                    onLoadLocalFileForPreview()
                        .onSuccess { localFile ->
                            val bmp = withContext(Dispatchers.IO) {
                                decodeSampledBitmap(localFile, maxDim = 2048)
                            }
                            if (bmp != null) decodedBitmap = bmp
                            else errorMsg = "Unable to decode image format."
                        }
                        .onFailure { errorMsg = it.message ?: "Failed to load image" }
                }
            }

            FilePreviewKind.ARCHIVE -> {
                if (fileSizeBytes > FilePreviewEngine.MAX_ARCHIVE_PREVIEW_BYTES) {
                    errorMsg = "Archive exceeds 32 MB preview cap (${formatByteCount(fileSizeBytes)})."
                } else {
                    onLoadLocalFileForPreview()
                        .onSuccess { localFile ->
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    FilePreviewEngine.inspectArchiveFile(localFile)
                                }
                            }
                                .onSuccess { archiveResult = it }
                                .onFailure { errorMsg = it.message ?: "Unable to inspect archive" }
                        }
                        .onFailure { errorMsg = it.message ?: "Failed to load archive" }
                }
            }

            FilePreviewKind.MARKDOWN, FilePreviewKind.STRUCTURED, FilePreviewKind.TEXT -> {
                onReadChunk(chunkOffset, activeWindowSize)
                    .onSuccess { (bytes, total) ->
                        totalFileSize = total
                        chunkBytes = bytes
                        if (FilePreviewEngine.looksBinary(bytes)) {
                            hexMode = true
                            formattedText = null
                        } else if (!hexMode) {
                            val raw = String(bytes, Charsets.UTF_8)
                            formattedText = if (initialKind == FilePreviewKind.STRUCTURED && chunkOffset == 0L && total <= activeWindowSize) {
                                FilePreviewEngine.formatStructuredText(fileName, raw)
                            } else {
                                raw
                            }
                        }
                    }
                    .onFailure { errorMsg = it.message ?: "Failed to read file" }
            }

            FilePreviewKind.LARGE_TEXT, FilePreviewKind.BINARY -> {
                onReadChunk(chunkOffset, activeWindowSize)
                    .onSuccess { (bytes, total) ->
                        totalFileSize = total
                        chunkBytes = bytes
                        if (!hexMode) {
                            formattedText = String(bytes, Charsets.UTF_8)
                        }
                    }
                    .onFailure { errorMsg = it.message ?: "Failed to read chunk" }
            }
        }
        isLoading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets.systemBars,
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("btn_preview_close")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Close preview")
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = fileName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${initialKind.label} • ${formatByteCount(totalFileSize.coerceAtLeast(fileSizeBytes))}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    },
                    actions = {
                        if (onOpenInEditor != null &&
                            initialKind in setOf(FilePreviewKind.MARKDOWN, FilePreviewKind.STRUCTURED, FilePreviewKind.TEXT) &&
                            fileSizeBytes <= FilePreviewEngine.INLINE_TEXT_MAX_BYTES
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    onDismiss()
                                    onOpenInEditor()
                                },
                                shape = CircleShape,
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .testTag("btn_preview_edit_raw")
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Edit")
                            }
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                // Text vs Hex toggle bar for text/structured/large/binary files
                val supportsTextHexToggle = initialKind != FilePreviewKind.IMAGE && initialKind != FilePreviewKind.ARCHIVE
                if (supportsTextHexToggle) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        SingleChoiceSegmentedButtonRow {
                            SegmentedButton(
                                selected = !hexMode,
                                onClick = {
                                    if (hexMode) {
                                        hexMode = false
                                        chunkOffset = 0L
                                    }
                                },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                                label = { Text("Text") }
                            )
                            SegmentedButton(
                                selected = hexMode,
                                onClick = {
                                    if (!hexMode) {
                                        hexMode = true
                                        chunkOffset = 0L
                                    }
                                },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                                label = { Text("Hex") }
                            )
                        }

                        if (totalFileSize > activeWindowSize) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                IconButton(
                                    onClick = { chunkOffset = (chunkOffset - activeWindowSize).coerceAtLeast(0L) },
                                    enabled = chunkOffset > 0L
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous chunk")
                                }
                                val endByte = (chunkOffset + chunkBytes.size).coerceAtMost(totalFileSize)
                                Text(
                                    text = "${formatByteCount(chunkOffset)}–${formatByteCount(endByte)}",
                                    fontFamily = JetBrainsMonoFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                IconButton(
                                    onClick = {
                                        val next = chunkOffset + activeWindowSize
                                        if (next < totalFileSize) chunkOffset = next
                                    },
                                    enabled = chunkOffset + activeWindowSize < totalFileSize
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next chunk")
                                }
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when {
                        isLoading -> {
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator()
                                Text(
                                    text = "Loading preview…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        errorMsg != null -> {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = errorMsg.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        initialKind == FilePreviewKind.IMAGE && decodedBitmap != null -> {
                            ZoomableImagePreview(bitmap = decodedBitmap!!, contentDescription = fileName)
                        }

                        initialKind == FilePreviewKind.ARCHIVE && archiveResult != null -> {
                            ArchiveInspectorContent(result = archiveResult!!)
                        }

                        hexMode -> {
                            val hexDump = remember(chunkBytes, chunkOffset) {
                                FilePreviewEngine.formatHexDump(chunkBytes, chunkOffset)
                            }
                            SelectionContainer {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .horizontalScroll(rememberScrollState())
                                        .padding(14.dp)
                                ) {
                                    Text(
                                        text = hexDump,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                }
                            }
                        }

                        else -> {
                            SelectionContainer {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(14.dp)
                                ) {
                                    Text(
                                        text = formattedText.orEmpty(),
                                        fontFamily = if (initialKind == FilePreviewKind.MARKDOWN) {
                                            MaterialTheme.typography.bodyMedium.fontFamily
                                        } else {
                                            JetBrainsMonoFamily
                                        },
                                        fontSize = if (initialKind == FilePreviewKind.MARKDOWN) 14.sp else 12.sp,
                                        lineHeight = if (initialKind == FilePreviewKind.MARKDOWN) 20.sp else 17.sp,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomableImagePreview(bitmap: Bitmap, contentDescription: String) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 6f)
                    offset = if (scale > 1f) offset + pan else Offset.Zero
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                )
        )
    }
}

@Composable
private fun ArchiveInspectorContent(result: ArchiveInspectionResult) {
    val extras = TermiVaultThemeExtras
    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.FolderZip,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "${result.format} • ${result.entries.size} entries • ${formatByteCount(result.totalUncompressedBytes)} uncompressed",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (result.hasUnsafePaths) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Filled.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Warning: archive contains path traversal (.. or absolute) entries.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
                if (result.truncated) {
                    Text(
                        text = "Listing capped for safety (decompression guard active).",
                        style = MaterialTheme.typography.labelSmall,
                        color = extras.statusConnecting
                    )
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(result.entries) { entry ->
                Surface(
                    color = if (entry.hasTraversal) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (entry.isDirectory) Icons.Filled.Folder else Icons.Filled.Description,
                            contentDescription = null,
                            tint = if (entry.hasTraversal) MaterialTheme.colorScheme.error
                            else if (entry.isDirectory) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = entry.path,
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (!entry.isDirectory) {
                            Text(
                                text = formatByteCount(entry.sizeBytes),
                                fontFamily = JetBrainsMonoFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun decodeSampledBitmap(file: File, maxDim: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(file.absolutePath, opts)
}
