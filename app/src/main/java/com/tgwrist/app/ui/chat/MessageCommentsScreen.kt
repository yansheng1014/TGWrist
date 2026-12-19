package com.tgwrist.app.ui.chat

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material3.AppScaffold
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
import com.tgwrist.app.R
import com.tgwrist.app.data.SharedMessageInfoData
import com.tgwrist.app.data.SharedMessageInfoKey
import com.tgwrist.app.runtime.ChatsRepository
import com.tgwrist.app.runtime.TgClient
import com.tgwrist.app.ui.Destinations
import com.tgwrist.app.ui.StatusTimeText
import com.tgwrist.app.ui.TextInputChip
import com.tgwrist.app.utils.LocalGlobalAppState
import com.tgwrist.app.utils.copy
import com.tgwrist.app.utils.handleAllMessages
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import org.drinkless.tdlib.TdApi
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds

/**
 * 标准 Wear OS 消息评论区页面（频道帖子讨论串 / 回复线程）。
 *
 * 通过 [TdApi.GetMessageThread] 与 [TdApi.GetMessageThreadHistory] 加载评论列表，
 * 支持目标评论定位高亮、分页加载更早评论、实时接收新评论以及直接发送评论。
 */
@Composable
fun MessageCommentsScreen(
    sourceChatId: Long,
    sourceMessageId: Long,
    targetCommentId: Long = 0L,
) {
    val context = LocalContext.current
    val appState = LocalGlobalAppState.current
    val navController = appState.navController
    val lifecycleOwner = LocalLifecycleOwner.current
    val listState = rememberTransformingLazyColumnState()
    val overscroll = rememberOverscrollEffect()
    val transformationSpec = rememberTransformationSpec()
    val surfaceTransformation = remember(transformationSpec) { SurfaceTransformation(transformationSpec) }

    var loading by remember(sourceChatId, sourceMessageId) { mutableStateOf(true) }
    var loadingMore by remember(sourceChatId, sourceMessageId) { mutableStateOf(false) }
    var errorMessage by remember(sourceChatId, sourceMessageId) { mutableStateOf<String?>(null) }

    var threadChatId by remember(sourceChatId, sourceMessageId) { mutableLongStateOf(sourceChatId) }
    var threadRootId by remember(sourceChatId, sourceMessageId) { mutableLongStateOf(0L) }
    var threadChatObject by remember(sourceChatId, sourceMessageId) { mutableStateOf<TdApi.Chat?>(null) }
    var rootMessage by remember(sourceChatId, sourceMessageId) { mutableStateOf<TdApi.Message?>(null) }
    var replyCount by remember(sourceChatId, sourceMessageId) { mutableIntStateOf(0) }
    var comments by remember(sourceChatId, sourceMessageId) { mutableStateOf<List<TdApi.Message>>(emptyList()) }
    var hasMoreOlder by remember(sourceChatId, sourceMessageId) { mutableStateOf(false) }
    var highlightedCommentId by remember(targetCommentId) { mutableLongStateOf(0L) }
    var hasScrolledToTarget by remember(sourceChatId, sourceMessageId, targetCommentId) { mutableStateOf(false) }
    var commentDraft by remember { mutableStateOf("") }
    var sendingComment by remember { mutableStateOf(false) }

    // 初始加载讨论串与第一页评论
    LaunchedEffect(sourceChatId, sourceMessageId, targetCommentId) {
        loading = true
        errorMessage = null

        val threadRes = suspendCancellableCoroutine<TdApi.Object> { cont ->
            TgClient.send(TdApi.GetMessageThread(sourceChatId, sourceMessageId)) { res ->
                if (cont.isActive) cont.resume(res)
            }
        }

        if (threadRes !is TdApi.MessageThreadInfo) {
            loading = false
            errorMessage = (threadRes as? TdApi.Error)?.message?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.comments_unavailable)
            return@LaunchedEffect
        }

        threadChatId = threadRes.chatId
        threadRootId = threadRes.messageThreadId
        replyCount = threadRes.replyInfo?.replyCount ?: 0
        rootMessage = threadRes.messages?.firstOrNull()

        // 拉取讨论群组元信息，便于渲染发送者与打开评论详情
        val chatObj = ChatsRepository.getChatOnce(threadRes.chatId)
            ?: suspendCancellableCoroutine<TdApi.Chat?> { cont ->
                TgClient.send(TdApi.GetChat(threadRes.chatId)) { res ->
                    if (cont.isActive) cont.resume(res as? TdApi.Chat)
                }
            }?.also { ChatsRepository.upsertChats(listOf(it)) }
        threadChatObject = chatObj

        // 加载最近 30 条评论
        val historyRes = suspendCancellableCoroutine<TdApi.Object> { cont ->
            TgClient.send(TdApi.GetMessageThreadHistory(sourceChatId, sourceMessageId, 0L, 0, 30)) { res ->
                if (cont.isActive) cont.resume(res)
            }
        }
        val merged = LinkedHashMap<Long, TdApi.Message>()
        if (historyRes is TdApi.Messages) {
            historyRes.messages?.filterNotNull()?.forEach { msg ->
                if (msg.id != threadRootId) merged[msg.id] = msg
            }
            hasMoreOlder = (historyRes.messages?.size ?: 0) >= 30
        }

        // 若通过评论链接进入且目标评论不在首页，主动拉取目标评论上下文
        if (targetCommentId > 0L && targetCommentId !in merged) {
            val targetRes = suspendCancellableCoroutine<TdApi.Object> { cont ->
                TgClient.send(TdApi.GetMessageThreadHistory(sourceChatId, sourceMessageId, targetCommentId, -10, 21)) { res ->
                    if (cont.isActive) cont.resume(res)
                }
            }
            if (targetRes is TdApi.Messages) {
                targetRes.messages?.filterNotNull()?.forEach { msg ->
                    if (msg.id != threadRootId) merged[msg.id] = msg
                }
            }
            if (targetCommentId !in merged) {
                val single = suspendCancellableCoroutine<TdApi.Message?> { cont ->
                    TgClient.send(TdApi.GetMessage(threadRes.chatId, targetCommentId)) { res ->
                        if (cont.isActive) cont.resume(res as? TdApi.Message)
                    }
                }
                if (single != null && single.id != threadRootId) {
                    merged[single.id] = single
                }
            }
        }

        comments = merged.values.sortedBy { it.id }
        loading = false
    }

    // 实时监听本评论区新消息与编辑更新
    LaunchedEffect(threadChatId, threadRootId) {
        if (threadRootId <= 0L) return@LaunchedEffect
        TgClient.subscribe(TdApi.UpdateNewMessage::class.java, lifecycleOwner, dispatchOnMain = true) { update ->
            val msg = update.message
            val topic = msg.topicId
            if (msg.chatId == threadChatId && topic is TdApi.MessageTopicThread && topic.messageThreadId == threadRootId) {
                if (msg.id != threadRootId && comments.none { it.id == msg.id }) {
                    comments = (comments + msg).sortedBy { it.id }
                    replyCount = maxOf(replyCount + 1, comments.size)
                }
            }
        }
        TgClient.subscribe(TdApi.UpdateMessageContent::class.java, lifecycleOwner, dispatchOnMain = true) { update ->
            if (update.chatId == threadChatId) {
                comments = comments.map { msg ->
                    if (msg.id == update.messageId) msg.copy(content = update.newContent) else msg
                }
            }
        }
        TgClient.subscribe(TdApi.UpdateMessageEdited::class.java, lifecycleOwner, dispatchOnMain = true) { update ->
            if (update.chatId == threadChatId) {
                comments = comments.map { msg ->
                    if (msg.id == update.messageId) msg.copy(editDate = update.editDate, replyMarkup = update.replyMarkup) else msg
                }
            }
        }
    }

    // 定位并高亮目标评论
    LaunchedEffect(loading, comments.size, targetCommentId) {
        if (!loading && targetCommentId > 0L && !hasScrolledToTarget && comments.isNotEmpty()) {
            val idxInComments = comments.indexOfFirst { it.id == targetCommentId }
            if (idxInComments >= 0) {
                hasScrolledToTarget = true
                delay(120.milliseconds)
                // 计算 item 偏移：header(1) + rootPost(0/1) + loadMore(0/1)
                val prefixCount = 1 + (if (rootMessage != null) 1 else 0) + (if (hasMoreOlder) 1 else 0)
                val totalItems = listState.layoutInfo.totalItemsCount
                if (totalItems > 0) {
                    listState.scrollToItem((prefixCount + idxInComments).coerceIn(0, totalItems - 1))
                }
                highlightedCommentId = targetCommentId
                delay(2400.milliseconds)
                highlightedCommentId = 0L
            }
        }
    }

    fun loadOlderComments() {
        if (loadingMore || comments.isEmpty()) return
        val oldestId = comments.first().id
        loadingMore = true
        TgClient.send(TdApi.GetMessageThreadHistory(sourceChatId, sourceMessageId, oldestId, 0, 30)) { res ->
            Handler(Looper.getMainLooper()).post {
                loadingMore = false
                if (res is TdApi.Messages) {
                    val fetched = res.messages?.filterNotNull().orEmpty().filter { it.id != threadRootId && it.id < oldestId }
                    if (fetched.isEmpty()) {
                        hasMoreOlder = false
                    } else {
                        val merged = LinkedHashMap<Long, TdApi.Message>()
                        fetched.forEach { merged[it.id] = it }
                        comments.forEach { merged[it.id] = it }
                        comments = merged.values.sortedBy { it.id }
                        hasMoreOlder = (res.messages?.size ?: 0) >= 30
                    }
                }
            }
        }
    }

    fun sendComment(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || sendingComment || threadRootId <= 0L) return
        sendingComment = true
        TgClient.send(
            TdApi.SendMessage(
                threadChatId,
                TdApi.MessageTopicThread(threadRootId),
                TdApi.InputMessageReplyToMessage(threadRootId, null, 0, null),
                null,
                null,
                TdApi.InputMessageText().apply {
                    this.text = TdApi.FormattedText(trimmed, null)
                    this.clearDraft = false
                }
            )
        ) { res ->
            Handler(Looper.getMainLooper()).post {
                sendingComment = false
                if (res is TdApi.Message) {
                    commentDraft = ""
                    if (comments.none { it.id == res.id }) {
                        comments = (comments + res).sortedBy { it.id }
                        replyCount = maxOf(replyCount + 1, comments.size)
                    }
                } else if (res is TdApi.Error && res.message.isNotBlank()) {
                    Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    AppScaffold(timeText = { StatusTimeText() }) {
        ScreenScaffold(
            scrollState = listState,
            overscrollEffect = overscroll,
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
                item(key = "comments_header") {
                    ListHeader {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.comments_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                            if (replyCount > 0) {
                                Text(
                                    text = stringResource(R.string.comments_count, replyCount),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }

                // 原消息摘要卡
                rootMessage?.let { post ->
                    item(key = "comments_root_post") {
                        TitleCard(
                            onClick = {
                                val key = System.currentTimeMillis()
                                appState.sharedMessageInfo[SharedMessageInfoKey(sourceChatId, key)] =
                                    SharedMessageInfoData(listOf(sourceMessageId))
                                navController?.navigate(Destinations.messageInfo(sourceChatId, key))
                            },
                            title = {
                                Text(
                                    text = stringResource(R.string.comments_original_post),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            },
                            transformation = surfaceTransformation,
                            modifier = Modifier
                                .fillMaxWidth()
                                .transformedHeight(this, transformationSpec)
                        ) {
                            val previewText = remember(context, post.id, post.editDate, post.content) {
                                handleAllMessages(context, post, maxText = 120).text
                            }
                            Text(
                                text = previewText,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (loading) {
                    item(key = "comments_loading") {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(vertical = 20.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.comments_loading),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else if (errorMessage != null) {
                    item(key = "comments_error") {
                        Text(
                            text = errorMessage ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                        )
                    }
                } else {
                    if (hasMoreOlder) {
                        item(key = "comments_load_more") {
                            FilledTonalButton(
                                onClick = { loadOlderComments() },
                                enabled = !loadingMore,
                                label = {
                                    Text(
                                        text = if (loadingMore) stringResource(R.string.comments_loading)
                                        else stringResource(R.string.comments_load_more),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                transformation = surfaceTransformation,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .transformedHeight(this, transformationSpec)
                            )
                        }
                    }

                    if (comments.isEmpty()) {
                        item(key = "comments_empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 18.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        imageVector = Icons.Rounded.ChatBubbleOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = stringResource(R.string.comments_empty),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        items(
                            items = comments,
                            key = { comment -> "comment_${comment.id}" },
                            contentType = { "comment" }
                        ) { comment ->
                            val chatObj = threadChatObject
                            if (chatObj != null) {
                                val singleMsgList = remember(comment) { listOf(comment) }
                                MessageView(
                                    msgList = singleMsgList,
                                    chatObject = chatObj,
                                    transformation = surfaceTransformation,
                                    highlighted = highlightedCommentId == comment.id,
                                    onClick = {
                                        val key = System.currentTimeMillis()
                                        appState.sharedMessageInfo[SharedMessageInfoKey(threadChatId, key)] =
                                            SharedMessageInfoData(listOf(comment.id))
                                        navController?.navigate(Destinations.messageInfo(threadChatId, key))
                                    },
                                    onDirectPlayVideo = { target, startPos ->
                                        navController?.navigate(Destinations.videoView(target, startPos))
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .transformedHeight(this, transformationSpec)
                                )
                            }
                        }
                    }

                    // 评论输入发送栏（复用 Wear OS 全屏 IME TextInputChip）
                    if (threadRootId > 0L) {
                        item(key = "comments_input") {
                            TextInputChip(
                                value = commentDraft,
                                placeholder = stringResource(R.string.comments_send_hint),
                                onTextUpdated = { text ->
                                    commentDraft = text
                                    sendComment(text)
                                },
                                transformationSpec = surfaceTransformation,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .transformedHeight(this, transformationSpec)
                            )
                        }
                    }
                }

                item(key = "comments_bottom_spacer") {
                    Spacer(modifier = Modifier.height(20.dp))
                }
            }
        }
    }
}
