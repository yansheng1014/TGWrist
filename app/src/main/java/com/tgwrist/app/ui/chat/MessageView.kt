package com.tgwrist.app.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.HistoryToggleOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.AppCard
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import coil.size.Size
import com.tgwrist.app.R
import com.tgwrist.app.media.TdlibVideoUri
import com.tgwrist.app.runtime.Config
import com.tgwrist.app.runtime.TgClient
import com.tgwrist.app.ui.Destinations
import com.tgwrist.app.ui.ThumbnailChatPhoto
import com.tgwrist.app.ui.formatVideoPreviewDuration
import com.tgwrist.app.ui.isPlayableVideoDocument
import com.tgwrist.app.ui.isStaticImageThumbnail
import com.tgwrist.app.ui.message.info.ReplyMarkupPanel
import com.tgwrist.app.utils.LocalGlobalAppState
import com.tgwrist.app.utils.handleAllMessages
import com.tgwrist.app.utils.time
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi
import java.io.File
import kotlin.coroutines.resume

@Composable
fun MessageView(
    modifier: Modifier = Modifier,
    msgList: List<TdApi.Message>,
    chatObject: TdApi.Chat,
    lastReadOutboxMessageId: Long = 0L,
    transformation: SurfaceTransformation?,
    selected: Boolean = false,
    isSelectionMode: Boolean = false,
    highlighted: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onDirectPlayVideo: ((target: String, startPositionMs: Long) -> Unit)? = null
) {
    val context = LocalContext.current
    val navController = LocalGlobalAppState.current.navController
    val youString = stringResource(id = R.string.You)

    // State 初始化优化：
    // 1. 直接使用 chatObject 的数据作为默认值，防止异步加载失败或未执行时显示空白
    // 2. 对于私聊，这直接就是正确答案；对于群聊，这会先显示群头像，等异步加载完发送者后自动跳变（这是符合逻辑的）
    val senderName = remember { mutableStateOf(chatObject.title) }
    val accentColorId = remember { mutableIntStateOf(chatObject.accentColorId) }
    val chatPhoto = remember { mutableStateOf(chatObject.photo?.small) }
    var isYou by remember { mutableStateOf(false) }

    // 缓存
    val nameCache = remember { mutableMapOf<Long, String>() }
    val chatTitleCache = remember { mutableMapOf<Long, String>() }

    // 获取用于判断发送者的消息
    val representMessage = remember(msgList) { msgList.firstOrNull() }

    LaunchedEffect(representMessage, chatObject) {
        if (representMessage == null) {
            // 回退到 Chat 自身信息
            senderName.value = chatObject.title
            chatPhoto.value = chatObject.photo?.small
            return@LaunchedEffect
        }

        // 定义获取用户名的挂起函数
        suspend fun getUserName(userId: Long): String {
            if (userId == Config.currentUser.value?.id) {
                // 如果是自己，不需要头像（或者你可以设置为当前用户的头像）
                chatPhoto.value = null
                isYou = true
                return youString
            }
            nameCache[userId]?.let { return it }
            return suspendCancellableCoroutine { cont ->
                TgClient.send(TdApi.GetUser(userId)) { res ->
                    val name = if (res is TdApi.User) {
                        listOfNotNull(res.firstName, res.lastName).filter { it.isNotBlank() }.joinToString(" ")
                    } else ""

                    if (name.isNotEmpty()) nameCache[userId] = name

                    // 【关键点】在这里更新 State，确保 UI 刷新
                    if (res is TdApi.User) {
                        accentColorId.intValue = res.accentColorId
                        chatPhoto.value = res.profilePhoto?.small
                    }
                    cont.resume(name)
                }
            }
        }

        // 定义获取群/频道信息的挂起函数
        suspend fun getChatTitle(chatId: Long): String {
            chatTitleCache[chatId]?.let { return it }
            return suspendCancellableCoroutine { cont ->
                TgClient.send(TdApi.GetChat(chatId)) { res ->
                    val title = (res as? TdApi.Chat)?.title ?: ""
                    if (title.isNotEmpty()) chatTitleCache[chatId] = title

                    // 【关键点】更新 State
                    if (res is TdApi.Chat) {
                        accentColorId.intValue = res.accentColorId
                        chatPhoto.value = res.photo?.small
                    }
                    cont.resume(title)
                }
            }
        }

        // 解析逻辑
        val resolvedName = when {
            // 1. Saved Messages 或 自己发的消息
            chatObject.id == Config.currentUser.value?.id -> {
                val forwardInfo = representMessage.forwardInfo
                if (forwardInfo == null) {
                    // 只有这里特殊：显示“你”
                    chatPhoto.value = null
                    isYou = true
                    youString
                } else when (val origin = forwardInfo.origin) {
                    is TdApi.MessageOriginUser -> getUserName(origin.senderUserId)
                    is TdApi.MessageOriginChannel -> getChatTitle(origin.chatId)
                    is TdApi.MessageOriginHiddenUser -> forwardInfo.source?.senderName ?: ""
                    is TdApi.MessageOriginChat -> getChatTitle(origin.senderChatId)
                    else -> ""
                }
            }
            // 2. 群组/超级群
            chatObject.type is TdApi.ChatTypeBasicGroup || chatObject.type is TdApi.ChatTypeSupergroup -> {
                when (val senderId = representMessage.senderId) {
                    is TdApi.MessageSenderUser -> getUserName(senderId.userId)
                    is TdApi.MessageSenderChat -> {
                        if (senderId.chatId != chatObject.id) getChatTitle(senderId.chatId)
                        else {
                            // Channel身份发送，重置回 Chat 的信息
                            accentColorId.intValue = chatObject.accentColorId
                            chatPhoto.value = chatObject.photo?.small
                            chatObject.title
                        }
                    }
                    else -> chatObject.title
                }
            }
            // 3. 普通私聊 (Private)
            else -> {
                // 【致命问题修复】
                // 之前这里只返回了 title，导致 private chat 的头像一直是初始值 null
                // 现在我们显式重置回 chatObject 的数据
                accentColorId.intValue = chatObject.accentColorId
                chatPhoto.value = chatObject.photo?.small
                when (val senderId = representMessage.senderId) {
                    is TdApi.MessageSenderUser -> {
                        if (senderId.userId != chatObject.id) getUserName(senderId.userId)
                        else chatObject.title
                    }
                    is TdApi.MessageSenderChat -> {
                        if (senderId.chatId != chatObject.id) getChatTitle(senderId.chatId)
                        else {
                            // Channel身份发送，重置回 Chat 的信息
                            accentColorId.intValue = chatObject.accentColorId
                            chatPhoto.value = chatObject.photo?.small
                            chatObject.title
                        }
                    }
                    else -> chatObject.title
                }
            }
        }

        senderName.value = resolvedName
    }

    val messageText = buildAnnotatedString {
        // 是否是回复消息
        if (representMessage?.replyTo != null) {
            withStyle(style = SpanStyle(color = colorResource(id = R.color.blue))) {
                append(stringResource(R.string.Reply))
            }
            append(" ")
        }

        // 是否是转发消息
        if (representMessage?.forwardInfo != null) {
            withStyle(style = SpanStyle(color = colorResource(id = R.color.blue))) {
                append(stringResource(R.string.Forwarded))
            }
            append(" ")
        }

        if (msgList.size <= 1) {
            // 单条消息：直接输出（含描述）
            msgList.firstOrNull()?.let {
                append(handleAllMessages(context = context, message = it, maxText = 128))
            }
        } else {
            // 多条消息（相册）：先按升序输出所有媒体标签，再追加描述文字
            // 例如 [Photo+描述(100), Video(200)] → "Photo Video 描述"
            msgList.forEachIndexed { index, msg ->
                if (index > 0) append(" ")
                append(handleAllMessages(context = context, message = msg, maxText = 128, includeCaption = false))
            }
            // 收集所有描述文字，追加到末尾
            for (msg in msgList) {
                val caption = when (val c = msg.content) {
                    is TdApi.MessagePhoto -> c.caption.text
                    is TdApi.MessageVideo -> c.caption.text
                    is TdApi.MessageVoiceNote -> c.caption.text
                    is TdApi.MessageAnimation -> c.caption.text
                    is TdApi.MessageDocument -> c.caption.text
                    is TdApi.MessageText -> c.text.text
                    else -> null
                }?.replace('\n', ' ')?.trim()
                if (!caption.isNullOrEmpty()) {
                    append(" ")
                    append(if (caption.length > 128) caption.take(128) + "..." else caption)
                    break // 相册通常只有一条消息带描述
                }
            }
        }
    }

    val highlightBorderColor by animateColorAsState(
        targetValue = if (highlighted && !selected) {
            MaterialTheme.colorScheme.primary
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 350),
        label = "message_highlight_border"
    )

    AppCard(
        onClick = { onClick.invoke() },
        onLongClick = onLongClick,
        onLongClickLabel = "Select",
        transformation = transformation,
        colors = if (selected) {
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                appNameColor = MaterialTheme.colorScheme.onPrimaryContainer,
                titleColor = MaterialTheme.colorScheme.onPrimaryContainer,
                timeColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
        } else if (highlighted) {
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
            )
        } else {
            CardDefaults.cardColors()
        },
        border = when {
            selected -> BorderStroke(width = 1.dp, color = MaterialTheme.colorScheme.primary)
            highlighted -> BorderStroke(width = 1.5.dp, color = highlightBorderColor)
            else -> null
        },
        appName = {
            if (isYou || representMessage?.isOutgoing == true) {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = senderName.value,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    // 自己发的消息是否已读指示器
                    // 取代表消息（最新的一条）判断发送/已读状态
                    val statusIcon = when {
                        // 消息尚未发送成功（sendingState != null）
                        representMessage?.sendingState != null -> Icons.Rounded.HistoryToggleOff
                        // 消息已发送且对方已读（id <= lastReadOutboxMessageId）
                        representMessage != null && representMessage.id <= lastReadOutboxMessageId -> Icons.Rounded.DoneAll
                        // 消息已发送但对方未读
                        else -> Icons.Rounded.Check
                    }
                    val textStyle = MaterialTheme.typography.labelMedium
                    val iconSize = with(LocalDensity.current) { (textStyle.fontSize * 1.25f).toDp() }
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = statusIcon,
                        contentDescription = "",
                        modifier = Modifier.size(iconSize)
                    )
                }
            } else {
                Text(
                    // 此时 senderName 已经有了默认值（chatObject.title），几乎不会为空
                    text = senderName.value,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        appImage = {
            if (isYou) {
                AnimatedVisibility(
                    visible = selected,
                    enter = fadeIn(animationSpec = spring()),
                    exit = fadeOut(animationSpec = spring()),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Selected",
                        modifier = Modifier.size(CardDefaults.AppImageSize)
                    )
                }
            } else {
                AnimatedContent(
                    targetState = selected,
                    transitionSpec = {
                        fadeIn(animationSpec = spring()) togetherWith
                                fadeOut(animationSpec = spring())
                    },
                    label = "avatar_selection_animation"
                ) { selected ->
                    if (selected) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(CardDefaults.AppImageSize)
                        )
                    } else {
                        ThumbnailChatPhoto(
                            thumbnail = chatPhoto.value, // 这里传入的是 State 的当前值
                            title = senderName.value,
                            accentColorId = accentColorId.intValue,
                            contentDescription = "Chat Photo",
                            modifier = Modifier
                                .size(CardDefaults.AppImageSize)
                                .clip(CircleShape)
                                .wrapContentSize(align = Alignment.Center)
                        )
                    }
                }
            }
        },
        title = {
            Text(
                text = messageText,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        },
        time = {
            val date = msgList.firstOrNull()?.date ?: 0
            val timeText = remember(context, date) { time(context, date.toLong() * 1000) }
            Text(timeText)
        },
        modifier = modifier
    ) {
        val singleVideoMsg = remember(msgList) {
            msgList.singleOrNull()?.takeIf { msg ->
                when (val content = msg.content) {
                    is TdApi.MessageVideo -> true
                    is TdApi.MessageVideoNote -> content.videoNote != null
                    is TdApi.MessageDocument -> isPlayableVideoDocument(
                        content.document.mimeType,
                        content.document.fileName
                    )
                    else -> false
                }
            }
        }
        if (singleVideoMsg != null) {
            InlineChatVideoPreview(
                message = singleVideoMsg,
                chatId = chatObject.id,
                isSelectionMode = isSelectionMode,
                onFallbackClick = onClick,
                onDirectPlayVideo = onDirectPlayVideo,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        val inlineKeyboardMsg = remember(msgList) {
            msgList.singleOrNull()?.takeIf { it.replyMarkup is TdApi.ReplyMarkupInlineKeyboard }
        }
        if (inlineKeyboardMsg != null) {
            ReplyMarkupPanel(
                chatId = chatObject.id,
                messageId = inlineKeyboardMsg.id,
                replyMarkup = inlineKeyboardMsg.replyMarkup,
                navController = navController,
                compact = true,
                enabled = !isSelectionMode,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        val commentsMsg = remember(msgList) {
            msgList.singleOrNull()?.takeIf { msg ->
                val replyInfo = msg.interactionInfo?.replyInfo
                replyInfo != null && (msg.isChannelPost || replyInfo.replyCount > 0)
            }
        }
        if (commentsMsg != null) {
            val replyCount = commentsMsg.interactionInfo?.replyInfo?.replyCount ?: 0
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(top = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f))
                    .clickable(enabled = !isSelectionMode) {
                        navController?.navigate(Destinations.messageComments(chatObject.id, commentsMsg.id))
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ChatBubbleOutline,
                    contentDescription = stringResource(R.string.comments_title),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (replyCount > 0) {
                        stringResource(R.string.comments_count, replyCount)
                    } else {
                        stringResource(R.string.comments_open)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private data class ChatVideoPreviewMeta(
    val thumbnailFile: TdApi.File?,
    val minithumbnailBytes: ByteArray?,
    val videoFile: TdApi.File?,
    val mimeType: String,
    val durationSeconds: Int,
    val startPositionMs: Long,
    val isCircular: Boolean,
    val isHidden: Boolean,
    val isUnviewedVideoNote: Boolean,
)

@Composable
private fun InlineChatVideoPreview(
    message: TdApi.Message,
    chatId: Long,
    isSelectionMode: Boolean,
    onFallbackClick: () -> Unit,
    onDirectPlayVideo: ((target: String, startPositionMs: Long) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val onlinePlaybackEnabled by Config.isOnlineVideoPlaybackEnabledFlow.collectAsState()

    val meta = remember(message.id, message.content) {
        when (val content = message.content) {
            is TdApi.MessageVideo -> ChatVideoPreviewMeta(
                thumbnailFile = content.cover?.sizes?.maxByOrNull { it.width * it.height }?.photo
                    ?: content.video.thumbnail?.takeIf { it.isStaticImageThumbnail() }?.file,
                minithumbnailBytes = content.video.minithumbnail?.data,
                videoFile = content.video.video,
                mimeType = content.video.mimeType.ifBlank { "video/mp4" },
                durationSeconds = content.video.duration,
                startPositionMs = content.startTimestamp.coerceAtLeast(0) * 1000L,
                isCircular = false,
                isHidden = content.hasSpoiler || content.isSecret,
                isUnviewedVideoNote = false,
            )
            is TdApi.MessageVideoNote -> {
                val note = content.videoNote
                ChatVideoPreviewMeta(
                    thumbnailFile = note?.thumbnail?.takeIf { it.isStaticImageThumbnail() }?.file,
                    minithumbnailBytes = note?.minithumbnail?.data,
                    videoFile = note?.video,
                    mimeType = "video/mp4",
                    durationSeconds = note?.duration ?: 0,
                    startPositionMs = 0L,
                    isCircular = true,
                    isHidden = content.isSecret,
                    isUnviewedVideoNote = !content.isViewed,
                )
            }
            is TdApi.MessageDocument -> {
                val doc = content.document
                ChatVideoPreviewMeta(
                    thumbnailFile = doc.thumbnail?.takeIf { it.isStaticImageThumbnail() }?.file,
                    minithumbnailBytes = doc.minithumbnail?.data,
                    videoFile = doc.document,
                    mimeType = doc.mimeType.takeIf { it.startsWith("video/", ignoreCase = true) } ?: "video/mp4",
                    durationSeconds = 0,
                    startPositionMs = 0L,
                    isCircular = false,
                    isHidden = false,
                    isUnviewedVideoNote = false,
                )
            }
            else -> null
        }
    } ?: return

    val miniBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = meta.minithumbnailBytes) {
        val bytes = meta.minithumbnailBytes
        value = if (bytes != null && bytes.isNotEmpty()) {
            withContext(Dispatchers.Default) {
                runCatching {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
        } else {
            null
        }
    }

    var thumbnailPath by remember(meta.thumbnailFile?.id) {
        mutableStateOf(
            meta.thumbnailFile?.local
                ?.takeIf { it.isDownloadingCompleted && it.path.isNotBlank() }
                ?.path
                .orEmpty()
        )
    }

    LaunchedEffect(meta.thumbnailFile?.id) {
        val file = meta.thumbnailFile ?: return@LaunchedEffect
        if (file.local.isDownloadingCompleted && file.local.path.isNotBlank()) {
            thumbnailPath = file.local.path
            return@LaunchedEffect
        }
        val downloaded = suspendCancellableCoroutine<String?> { cont ->
            TgClient.send(TdApi.DownloadFile(file.id, 10, 0, 0, true)) { res ->
                if (!cont.isActive) return@send
                val path = (res as? TdApi.File)?.local
                    ?.takeIf { it.isDownloadingCompleted && it.path.isNotBlank() }
                    ?.path
                cont.resume(path)
            }
        }
        if (!downloaded.isNullOrBlank()) {
            thumbnailPath = downloaded
        }
    }

    val playbackTarget = remember(meta.videoFile, onlinePlaybackEnabled, meta.durationSeconds, meta.mimeType, meta.startPositionMs) {
        val file = meta.videoFile ?: return@remember null
        val localPath = file.local?.takeIf { it.isDownloadingCompleted && it.path.isNotBlank() }?.path
        when {
            localPath != null && File(localPath).exists() -> localPath
            onlinePlaybackEnabled -> {
                val size = file.size.takeIf { it > 0L } ?: file.expectedSize
                TdlibVideoUri.build(
                    fileId = file.id,
                    size = size,
                    durationSeconds = meta.durationSeconds,
                    mimeType = meta.mimeType,
                    startPositionMs = meta.startPositionMs,
                )
            }
            else -> null
        }
    }

    val canDirectPlay = !isSelectionMode && !meta.isHidden && playbackTarget != null && onDirectPlayVideo != null
    val containerShape = if (meta.isCircular) CircleShape else RoundedCornerShape(12.dp)

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = (if (meta.isCircular) {
                Modifier.size(84.dp)
            } else {
                Modifier
                    .fillMaxWidth()
                    .height(84.dp)
            })
                .clip(containerShape)
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable {
                    if (canDirectPlay) {
                        if (meta.isUnviewedVideoNote) {
                            TgClient.send(TdApi.OpenMessageContent(chatId, message.id))
                        }
                        onDirectPlayVideo?.invoke(playbackTarget!!, meta.startPositionMs)
                    } else {
                        onFallbackClick()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (miniBitmap != null) {
                Image(
                    bitmap = miniBitmap!!,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (thumbnailPath.isNotBlank()) {
                val density = LocalDensity.current
                val thumbRequest = remember(context, thumbnailPath, meta.isCircular, density) {
                    val targetH = with(density) { 84.dp.roundToPx() }.coerceAtLeast(96)
                    val targetW = if (meta.isCircular) targetH else (targetH * 2).coerceAtMost(384)
                    ImageRequest.Builder(context)
                        .data(thumbnailPath)
                        // 按 Wear OS 缩略图显示尺寸下采样，避免解码原图造成内存暴涨与滚动掉帧
                        .size(Size(targetW, targetH))
                        .crossfade(false)
                        .build()
                }
                Image(
                    painter = rememberAsyncImagePainter(
                        model = thumbRequest
                    ),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (meta.isHidden) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.72f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Visibility,
                        contentDescription = stringResource(R.string.video_reveal_spoiler),
                        tint = Color.White,
                        modifier = Modifier.size(26.dp),
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.56f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(R.string.video_preview_play),
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            if (meta.durationSeconds > 0 && !meta.isHidden) {
                Text(
                    text = formatVideoPreviewDuration(meta.durationSeconds),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    modifier = Modifier
                        .align(if (meta.isCircular) Alignment.BottomCenter else Alignment.BottomEnd)
                        .padding(
                            horizontal = 6.dp,
                            vertical = if (meta.isCircular) 4.dp else 5.dp
                        )
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.58f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
    }
}
