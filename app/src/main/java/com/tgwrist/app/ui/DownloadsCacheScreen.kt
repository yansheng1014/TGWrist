package com.tgwrist.app.ui

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.AppCard
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import coil.size.Size
import com.tgwrist.app.R
import com.tgwrist.app.utils.LocalGlobalAppState
import com.tgwrist.app.utils.date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DecimalFormat
import java.util.Locale

private enum class LocalMediaCategory { VIDEO, IMAGE, AUDIO, DOCUMENT }

private enum class LocalFileFilter { ALL, VIDEO, IMAGE, AUDIO_DOC, SAVED }

private data class LocalManagedFile(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val category: LocalMediaCategory,
    val isSavedDownload: Boolean,
    val openTarget: String,
    val mimeType: String,
    val file: File? = null,
    val contentUri: Uri? = null,
    val cacheFolderName: String = "",
)

private data class DownloadsCacheSnapshot(
    val files: List<LocalManagedFile> = emptyList(),
    val totalCacheBytes: Long = 0L,
    val totalSavedBytes: Long = 0L,
    val videoCacheBytes: Long = 0L,
    val imageAndThumbCacheBytes: Long = 0L,
    val otherCacheBytes: Long = 0L,
)

private enum class PendingClearAction {
    ALL_CACHE,
    VIDEO_CACHE,
    IMAGE_CACHE,
    OTHER_CACHE,
}

@Composable
fun DownloadsCacheScreen() {
    val context = LocalContext.current
    val navController = LocalGlobalAppState.current.navController
    val listState = rememberTransformingLazyColumnState()
    val overscroll = rememberOverscrollEffect()
    val transformationSpec = rememberTransformationSpec()
    val surfaceTransformation = remember(transformationSpec) { SurfaceTransformation(transformationSpec) }
    val scope = rememberCoroutineScope()

    var refreshTick by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var snapshot by remember { mutableStateOf(DownloadsCacheSnapshot()) }
    var selectedFilter by remember { mutableStateOf(LocalFileFilter.ALL) }

    var pendingDeleteFile by remember { mutableStateOf<LocalManagedFile?>(null) }
    var pendingClearAction by remember { mutableStateOf<PendingClearAction?>(null) }

    LaunchedEffect(refreshTick) {
        loading = true
        snapshot = withContext(Dispatchers.IO) {
            scanDownloadsAndCache(context)
        }
        loading = false
    }

    val filteredFiles = remember(snapshot.files, selectedFilter) {
        when (selectedFilter) {
            LocalFileFilter.ALL -> snapshot.files
            LocalFileFilter.VIDEO -> snapshot.files.filter { it.category == LocalMediaCategory.VIDEO }
            LocalFileFilter.IMAGE -> snapshot.files.filter { it.category == LocalMediaCategory.IMAGE }
            LocalFileFilter.AUDIO_DOC -> snapshot.files.filter {
                it.category == LocalMediaCategory.AUDIO || it.category == LocalMediaCategory.DOCUMENT
            }
            LocalFileFilter.SAVED -> snapshot.files.filter { it.isSavedDownload }
        }
    }

    // 单文件删除确认弹窗
    pendingDeleteFile?.let { target ->
        AlertDialog(
            visible = true,
            onDismissRequest = { pendingDeleteFile = null },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(28.dp)
                )
            },
            title = {
                Text(
                    text = stringResource(R.string.downloads_delete_confirm_title),
                    textAlign = TextAlign.Center
                )
            },
            text = {
                Text(
                    text = "${target.name}\n${formatBytes(target.sizeBytes)}",
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            },
            confirmButton = {
                AlertDialogDefaults.ConfirmButton(
                    onClick = {
                        pendingDeleteFile = null
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                deleteManagedFile(context, target)
                            }
                            Toast.makeText(
                                context,
                                context.getString(
                                    if (ok) R.string.downloads_deleted_toast
                                    else R.string.downloads_delete_failed_toast
                                ),
                                Toast.LENGTH_SHORT
                            ).show()
                            if (ok) refreshTick++
                        }
                    }
                )
            },
            dismissButton = {
                AlertDialogDefaults.DismissButton(onClick = { pendingDeleteFile = null })
            }
        )
    }

    // 批量清理缓存确认弹窗
    pendingClearAction?.let { action ->
        val (title, body, bytesToClear) = when (action) {
            PendingClearAction.ALL_CACHE -> Triple(
                stringResource(R.string.downloads_clear_all_confirm_title),
                stringResource(R.string.downloads_clear_all_confirm_body, formatBytes(snapshot.totalCacheBytes)),
                snapshot.totalCacheBytes
            )
            PendingClearAction.VIDEO_CACHE -> {
                val label = stringResource(R.string.downloads_clear_video_cache)
                Triple(
                    stringResource(R.string.downloads_clear_cat_confirm_title, label),
                    stringResource(R.string.downloads_clear_cat_confirm_body, formatBytes(snapshot.videoCacheBytes)),
                    snapshot.videoCacheBytes
                )
            }
            PendingClearAction.IMAGE_CACHE -> {
                val label = stringResource(R.string.downloads_clear_image_cache)
                Triple(
                    stringResource(R.string.downloads_clear_cat_confirm_title, label),
                    stringResource(R.string.downloads_clear_cat_confirm_body, formatBytes(snapshot.imageAndThumbCacheBytes)),
                    snapshot.imageAndThumbCacheBytes
                )
            }
            PendingClearAction.OTHER_CACHE -> {
                val label = stringResource(R.string.downloads_clear_other_cache)
                Triple(
                    stringResource(R.string.downloads_clear_cat_confirm_title, label),
                    stringResource(R.string.downloads_clear_cat_confirm_body, formatBytes(snapshot.otherCacheBytes)),
                    snapshot.otherCacheBytes
                )
            }
        }
        AlertDialog(
            visible = true,
            onDismissRequest = { pendingClearAction = null },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteSweep,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(28.dp)
                )
            },
            title = { Text(text = title, textAlign = TextAlign.Center) },
            text = { Text(text = body, textAlign = TextAlign.Center) },
            confirmButton = {
                AlertDialogDefaults.ConfirmButton(
                    onClick = {
                        pendingClearAction = null
                        scope.launch {
                            val freed = withContext(Dispatchers.IO) {
                                clearCacheByAction(context, action)
                            }
                            Toast.makeText(
                                context,
                                context.getString(R.string.downloads_cleared_toast, formatBytes(if (freed > 0L) freed else bytesToClear)),
                                Toast.LENGTH_SHORT
                            ).show()
                            refreshTick++
                        }
                    }
                )
            },
            dismissButton = {
                AlertDialogDefaults.DismissButton(onClick = { pendingClearAction = null })
            }
        )
    }

    AppScaffold(timeText = { StatusTimeText() }) {
        ScreenScaffold(
            scrollState = listState,
            overscrollEffect = overscroll,
            edgeButton = {
                EdgeButton(
                    onClick = {
                        if (snapshot.totalCacheBytes > 0L) {
                            pendingClearAction = PendingClearAction.ALL_CACHE
                        }
                    },
                    enabled = snapshot.totalCacheBytes > 0L,
                    buttonSize = EdgeButtonSize.Medium,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (snapshot.totalCacheBytes > 0L) Color(0xFFB3261E) else Color(0xFF3A3A3C),
                        contentColor = Color.White
                    ),
                    modifier = Modifier.scrollable(
                        listState,
                        orientation = Orientation.Vertical,
                        reverseDirection = true,
                        overscrollEffect = overscroll
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = stringResource(R.string.downloads_clear_cache)
                    )
                }
            },
            modifier = Modifier.fillMaxSize()
        ) { contentPadding ->
            TransformingLazyColumn(
                state = listState,
                overscrollEffect = overscroll,
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxSize()
            ) {
                item(key = "downloads_header") {
                    ListHeader {
                        Text(
                            text = stringResource(R.string.downloads_and_cache),
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // 存储空间总览卡片
                item(key = "downloads_summary") {
                    TitleCard(
                        onClick = {},
                        title = {
                            Text(
                                text = stringResource(
                                    R.string.downloads_cache_summary,
                                    formatBytes(snapshot.totalCacheBytes),
                                    formatBytes(snapshot.totalSavedBytes)
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        },
                        transformation = surfaceTransformation,
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.downloads_cache_count, snapshot.files.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val totalBytes = (snapshot.totalCacheBytes + snapshot.totalSavedBytes).coerceAtLeast(1L)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(Color.White.copy(alpha = 0.12f))
                            ) {
                                val videoFrac = (snapshot.videoCacheBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                                val imageFrac = (snapshot.imageAndThumbCacheBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                                val otherFrac = (snapshot.otherCacheBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                                val savedFrac = (snapshot.totalSavedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                                if (videoFrac > 0f) Box(Modifier.weight(videoFrac).height(6.dp).background(Color(0xFF64B5F6)))
                                if (imageFrac > 0f) Box(Modifier.weight(imageFrac).height(6.dp).background(Color(0xFF81C784)))
                                if (otherFrac > 0f) Box(Modifier.weight(otherFrac).height(6.dp).background(Color(0xFFFFB74D)))
                                if (savedFrac > 0f) Box(Modifier.weight(savedFrac).height(6.dp).background(Color(0xFFBA68C8)))
                            }
                        }
                    }
                }

                // 分类筛选胶囊行
                item(key = "downloads_filters") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FILE_FILTERS.forEach { (filter, labelRes) ->
                            val selected = selectedFilter == filter
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHigh
                                    )
                                    .clickable { selectedFilter = filter }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(labelRes),
                                    color = if (selected) MaterialTheme.colorScheme.onPrimary else Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                if (loading) {
                    item(key = "downloads_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        }
                    }
                } else if (filteredFiles.isEmpty()) {
                    item(key = "downloads_empty") {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(vertical = 20.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.downloads_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    items(
                        items = filteredFiles,
                        key = { it.id },
                        contentType = { it.category }
                    ) { item ->
                        ManagedFileCard(
                            item = item,
                            transformation = surfaceTransformation,
                            onClick = {
                                when (item.category) {
                                    LocalMediaCategory.VIDEO -> {
                                        navController?.navigate(Destinations.videoView(item.openTarget))
                                    }
                                    LocalMediaCategory.IMAGE -> {
                                        navController?.navigate(Destinations.imgView(item.openTarget))
                                    }
                                    LocalMediaCategory.AUDIO,
                                    LocalMediaCategory.DOCUMENT -> {
                                        openExternalFile(context, item)
                                    }
                                }
                            },
                            onLongClick = { pendingDeleteFile = item },
                            modifier = Modifier
                                .fillMaxWidth()
                                .transformedHeight(this, transformationSpec)
                        )
                    }
                }

                // 分类清理缓存快捷按钮
                if (snapshot.videoCacheBytes > 0L) {
                    item(key = "clear_video_cache") {
                        FilledTonalButton(
                            onClick = { pendingClearAction = PendingClearAction.VIDEO_CACHE },
                            icon = { Icon(Icons.Rounded.VideoFile, contentDescription = null) },
                            label = {
                                Text(
                                    text = stringResource(R.string.downloads_clear_video_cache),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            secondaryLabel = { Text(formatBytes(snapshot.videoCacheBytes)) },
                            transformation = surfaceTransformation,
                            modifier = Modifier
                                .fillMaxWidth()
                                .transformedHeight(this, transformationSpec)
                        )
                    }
                }

                if (snapshot.imageAndThumbCacheBytes > 0L) {
                    item(key = "clear_image_cache") {
                        FilledTonalButton(
                            onClick = { pendingClearAction = PendingClearAction.IMAGE_CACHE },
                            icon = { Icon(Icons.Rounded.Image, contentDescription = null) },
                            label = {
                                Text(
                                    text = stringResource(R.string.downloads_clear_image_cache),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            secondaryLabel = { Text(formatBytes(snapshot.imageAndThumbCacheBytes)) },
                            transformation = surfaceTransformation,
                            modifier = Modifier
                                .fillMaxWidth()
                                .transformedHeight(this, transformationSpec)
                        )
                    }
                }

                if (snapshot.otherCacheBytes > 0L) {
                    item(key = "clear_other_cache") {
                        FilledTonalButton(
                            onClick = { pendingClearAction = PendingClearAction.OTHER_CACHE },
                            icon = { Icon(Icons.AutoMirrored.Rounded.InsertDriveFile, contentDescription = null) },
                            label = {
                                Text(
                                    text = stringResource(R.string.downloads_clear_other_cache),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            secondaryLabel = { Text(formatBytes(snapshot.otherCacheBytes)) },
                            transformation = surfaceTransformation,
                            modifier = Modifier
                                .fillMaxWidth()
                                .transformedHeight(this, transformationSpec)
                        )
                    }
                }

                item(key = "downloads_bottom_spacer") {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun ManagedFileCard(
    item: LocalManagedFile,
    transformation: SurfaceTransformation,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val sourceLabel = stringResource(
        if (item.isSavedDownload) R.string.downloads_source_saved
        else R.string.downloads_source_cached
    )

    AppCard(
        onClick = onClick,
        onLongClick = onLongClick,
        transformation = transformation,
        appImage = {
            when (item.category) {
                LocalMediaCategory.IMAGE -> {
                    val imageRequest = remember(context, item.id, item.lastModifiedMs) {
                        ImageRequest.Builder(context)
                            .data(item.contentUri ?: item.file ?: item.openTarget)
                            .size(Size(84, 84))
                            .crossfade(false)
                            .build()
                    }
                    Image(
                        painter = rememberAsyncImagePainter(
                            model = imageRequest
                        ),
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(6.dp))
                    )
                }
                LocalMediaCategory.VIDEO -> {
                    Icon(
                        imageVector = Icons.Rounded.PlayCircle,
                        contentDescription = item.name,
                        tint = Color(0xFF64B5F6),
                        modifier = Modifier.size(24.dp)
                    )
                }
                LocalMediaCategory.AUDIO -> {
                    Icon(
                        imageVector = Icons.Rounded.AudioFile,
                        contentDescription = item.name,
                        tint = Color(0xFFFFB74D),
                        modifier = Modifier.size(24.dp)
                    )
                }
                LocalMediaCategory.DOCUMENT -> {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.InsertDriveFile,
                        contentDescription = item.name,
                        tint = Color(0xFFC9C3CF),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        },
        appName = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.isSavedDownload) {
                    Icon(
                        imageVector = Icons.Rounded.DownloadDone,
                        contentDescription = null,
                        tint = Color(0xFF81C784),
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                }
                Text(
                    text = sourceLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        time = {
            val formattedSize = remember(item.sizeBytes) { formatBytes(item.sizeBytes) }
            Text(
                text = formattedSize,
                maxLines = 1
            )
        },
        title = {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        modifier = modifier
    ) {
        if (item.lastModifiedMs > 0L) {
            val formattedDate = remember(context, item.lastModifiedMs) { date(context, item.lastModifiedMs) }
            Text(
                text = formattedDate,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

private val FILE_FILTERS = listOf(
    LocalFileFilter.ALL to R.string.downloads_filter_all,
    LocalFileFilter.VIDEO to R.string.downloads_filter_video,
    LocalFileFilter.IMAGE to R.string.downloads_filter_image,
    LocalFileFilter.AUDIO_DOC to R.string.downloads_filter_audio_doc,
    LocalFileFilter.SAVED to R.string.downloads_filter_saved,
)

private val VIDEO_CACHE_FOLDERS = listOf("videos", "video_notes", "animations")
private val IMAGE_CACHE_FOLDERS = listOf("photos", "thumbnails")
private val OTHER_CACHE_FOLDERS = listOf("documents", "voice", "music", "temp")
private val ALL_CACHE_FOLDERS = VIDEO_CACHE_FOLDERS + IMAGE_CACHE_FOLDERS + OTHER_CACHE_FOLDERS
private val VIDEO_CACHE_FOLDER_SET = VIDEO_CACHE_FOLDERS.toHashSet()
private val IMAGE_CACHE_FOLDER_SET = IMAGE_CACHE_FOLDERS.toHashSet()
private val VIDEO_EXTENSIONS = hashSetOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "3gp", "ts")
private val IMAGE_EXTENSIONS = hashSetOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic")
private val AUDIO_EXTENSIONS = hashSetOf("mp3", "m4a", "ogg", "oga", "opus", "flac", "wav", "aac")
private val BYTE_UNITS = arrayOf("B", "KB", "MB", "GB", "TB")
private val BYTE_FORMATTER = ThreadLocal.withInitial { DecimalFormat("0.##") }

private fun scanDownloadsAndCache(context: Context): DownloadsCacheSnapshot {
    val externalBase = context.getExternalFilesDir(null)
    val files = mutableListOf<LocalManagedFile>()

    var videoCacheBytes = 0L
    var imageAndThumbCacheBytes = 0L
    var otherCacheBytes = 0L

    if (externalBase != null) {
        // 扫描 TDLib 媒体缓存目录
        ALL_CACHE_FOLDERS.forEach { folderName ->
            val dir = File(externalBase, folderName)
            if (!dir.exists()) return@forEach
            // 缩略图数量通常极多且无单独浏览意义，只计入缓存体积
            val skipListing = folderName == "thumbnails"
            var folderBytes = 0L

            dir.walkTopDown().forEach { file ->
                if (!file.isFile) return@forEach
                val size = file.length()
                if (size <= 0L) return@forEach
                folderBytes += size
                if (skipListing) return@forEach
                val name = file.name
                val category = classifyFile(name, folderName)
                files += LocalManagedFile(
                    id = "cache_${file.absolutePath}",
                    name = name,
                    sizeBytes = size,
                    lastModifiedMs = file.lastModified(),
                    category = category,
                    isSavedDownload = false,
                    openTarget = file.absolutePath,
                    mimeType = guessMimeType(name, category),
                    file = file,
                    cacheFolderName = folderName,
                )
            }

            when (folderName) {
                in VIDEO_CACHE_FOLDER_SET -> videoCacheBytes += folderBytes
                in IMAGE_CACHE_FOLDER_SET -> imageAndThumbCacheBytes += folderBytes
                else -> otherCacheBytes += folderBytes
            }
        }
    }

    // 计入 Coil 图片缓存与媒体选择器临时缓存体积
    imageAndThumbCacheBytes += directorySizeBytes(File(context.cacheDir, "image_cache"))
    otherCacheBytes += directorySizeBytes(File(context.cacheDir, "picker_share"))

    // 扫描用户主动保存到系统公共目录 */TGWrist 的已下载文件
    val savedFiles = scanSavedMediaFiles(context)
    val totalSavedBytes = savedFiles.sumOf { it.sizeBytes }
    files += savedFiles

    val sorted = files.sortedByDescending { it.lastModifiedMs }.take(250)
    return DownloadsCacheSnapshot(
        files = sorted,
        totalCacheBytes = videoCacheBytes + imageAndThumbCacheBytes + otherCacheBytes,
        totalSavedBytes = totalSavedBytes,
        videoCacheBytes = videoCacheBytes,
        imageAndThumbCacheBytes = imageAndThumbCacheBytes,
        otherCacheBytes = otherCacheBytes,
    )
}

private fun scanSavedMediaFiles(context: Context): List<LocalManagedFile> {
    val result = mutableListOf<LocalManagedFile>()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        data class CollectionSpec(val uri: Uri, val category: LocalMediaCategory)
        val specs = listOf(
            CollectionSpec(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, LocalMediaCategory.VIDEO),
            CollectionSpec(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, LocalMediaCategory.IMAGE),
            CollectionSpec(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, LocalMediaCategory.AUDIO),
            CollectionSpec(MediaStore.Downloads.EXTERNAL_CONTENT_URI, LocalMediaCategory.DOCUMENT),
        )
        specs.forEach { spec ->
            runCatching {
                val projection = arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.DATE_MODIFIED,
                    MediaStore.MediaColumns.MIME_TYPE,
                    MediaStore.MediaColumns.RELATIVE_PATH,
                )
                val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
                val selectionArgs = arrayOf("%TGWrist%")
                context.contentResolver.query(
                    spec.uri,
                    projection,
                    selection,
                    selectionArgs,
                    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                    val modIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                    val mimeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idIdx)
                        val name = cursor.getString(nameIdx) ?: continue
                        val size = cursor.getLong(sizeIdx)
                        val modMs = cursor.getLong(modIdx) * 1000L
                        val mime = cursor.getString(mimeIdx).orEmpty()
                        val itemUri = ContentUris.withAppendedId(spec.uri, id)
                        val finalCategory = if (spec.category == LocalMediaCategory.DOCUMENT) {
                            classifyFile(name, "documents", mime)
                        } else {
                            spec.category
                        }
                        result += LocalManagedFile(
                            id = "saved_$itemUri",
                            name = name,
                            sizeBytes = size,
                            lastModifiedMs = modMs,
                            category = finalCategory,
                            isSavedDownload = true,
                            openTarget = itemUri.toString(),
                            mimeType = mime.ifBlank { guessMimeType(name, finalCategory) },
                            contentUri = itemUri,
                        )
                    }
                }
            }
        }
    } else {
        @Suppress("DEPRECATION")
        val publicDirs = listOf(
            Environment.DIRECTORY_MOVIES to LocalMediaCategory.VIDEO,
            Environment.DIRECTORY_PICTURES to LocalMediaCategory.IMAGE,
            Environment.DIRECTORY_MUSIC to LocalMediaCategory.AUDIO,
            Environment.DIRECTORY_DOWNLOADS to LocalMediaCategory.DOCUMENT,
        )
        publicDirs.forEach { (dirType, defaultCat) ->
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(dirType), "TGWrist")
            if (!dir.exists()) return@forEach
            dir.listFiles()?.filter { it.isFile && it.length() > 0L }?.forEach { file ->
                val cat = if (defaultCat == LocalMediaCategory.DOCUMENT) classifyFile(file.name, "documents") else defaultCat
                result += LocalManagedFile(
                    id = "saved_${file.absolutePath}",
                    name = file.name,
                    sizeBytes = file.length(),
                    lastModifiedMs = file.lastModified(),
                    category = cat,
                    isSavedDownload = true,
                    openTarget = file.absolutePath,
                    mimeType = guessMimeType(file.name, cat),
                    file = file,
                )
            }
        }
    }
    return result
}

private fun deleteManagedFile(context: Context, item: LocalManagedFile): Boolean = runCatching {
    when {
        item.contentUri != null -> context.contentResolver.delete(item.contentUri, null, null) > 0
        item.file != null -> item.file.delete()
        else -> false
    }
}.getOrDefault(false)

private fun clearCacheByAction(context: Context, action: PendingClearAction): Long {
    val externalBase = context.getExternalFilesDir(null)
    var freed = 0L

    fun clearDir(dir: File?) {
        if (dir == null || !dir.exists()) return
        freed += directorySizeBytes(dir)
        dir.listFiles()?.forEach { it.deleteRecursively() }
    }

    when (action) {
        PendingClearAction.ALL_CACHE -> {
            if (externalBase != null) {
                ALL_CACHE_FOLDERS.forEach {
                    clearDir(File(externalBase, it))
                }
            }
            clearDir(File(context.cacheDir, "image_cache"))
            clearDir(File(context.cacheDir, "picker_share"))
        }
        PendingClearAction.VIDEO_CACHE -> {
            if (externalBase != null) {
                VIDEO_CACHE_FOLDERS.forEach { clearDir(File(externalBase, it)) }
            }
        }
        PendingClearAction.IMAGE_CACHE -> {
            if (externalBase != null) {
                IMAGE_CACHE_FOLDERS.forEach { clearDir(File(externalBase, it)) }
            }
            clearDir(File(context.cacheDir, "image_cache"))
        }
        PendingClearAction.OTHER_CACHE -> {
            if (externalBase != null) {
                OTHER_CACHE_FOLDERS.forEach { clearDir(File(externalBase, it)) }
            }
            clearDir(File(context.cacheDir, "picker_share"))
        }
    }
    return freed
}

private fun openExternalFile(context: Context, item: LocalManagedFile) {
    runCatching {
        val uri = item.contentUri ?: item.file?.let { file ->
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } ?: return
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(context.packageManager) != null) {
            context.startActivity(intent)
        } else {
            Toast.makeText(context, context.getString(R.string.downloads_no_app_to_open), Toast.LENGTH_SHORT).show()
        }
    }.onFailure {
        Toast.makeText(context, context.getString(R.string.downloads_no_app_to_open), Toast.LENGTH_SHORT).show()
    }
}

private fun classifyFile(name: String, folderName: String, mimeType: String = ""): LocalMediaCategory {
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val mime = mimeType.lowercase(Locale.ROOT)
    return when {
        mime.startsWith("video/") || ext in VIDEO_EXTENSIONS ->
            LocalMediaCategory.VIDEO
        mime.startsWith("image/") || ext in IMAGE_EXTENSIONS ->
            LocalMediaCategory.IMAGE
        mime.startsWith("audio/") || ext in AUDIO_EXTENSIONS ->
            LocalMediaCategory.AUDIO
        folderName in VIDEO_CACHE_FOLDER_SET -> LocalMediaCategory.VIDEO
        folderName in IMAGE_CACHE_FOLDER_SET -> LocalMediaCategory.IMAGE
        folderName == "voice" || folderName == "music" -> LocalMediaCategory.AUDIO
        else -> LocalMediaCategory.DOCUMENT
    }
}

private fun guessMimeType(name: String, category: LocalMediaCategory): String {
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    if (ext.isNotEmpty()) {
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
    }
    return when (category) {
        LocalMediaCategory.VIDEO -> "video/mp4"
        LocalMediaCategory.IMAGE -> "image/*"
        LocalMediaCategory.AUDIO -> "audio/*"
        LocalMediaCategory.DOCUMENT -> "*/*"
    }
}

private fun directorySizeBytes(dir: File?): Long {
    if (dir == null || !dir.exists()) return 0L
    if (dir.isFile) return dir.length()
    return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}

private fun formatBytes(sizeBytes: Long): String {
    if (sizeBytes <= 0L) return "0B"
    var value = sizeBytes.toDouble()
    var unitIdx = 0
    while (value >= 1024.0 && unitIdx < BYTE_UNITS.lastIndex) {
        value /= 1024.0
        unitIdx++
    }
    return if (unitIdx == 0) "${sizeBytes}B"
    else "${(BYTE_FORMATTER.get() ?: DecimalFormat("0.##")).format(value)}${BYTE_UNITS[unitIdx]}"
}
