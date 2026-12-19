package com.tgwrist.app.ui.message.info

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.tgwrist.app.R
import com.tgwrist.app.data.AlertDialogItem
import com.tgwrist.app.runtime.GlobalEventBus
import com.tgwrist.app.runtime.TgClient
import com.tgwrist.app.ui.Destinations
import com.tgwrist.app.utils.copyToClipboard
import com.tgwrist.app.utils.handleUrlNavigation
import com.tgwrist.app.utils.openInBrowser
import org.drinkless.tdlib.TdApi

private val MAIN_HANDLER = Handler(Looper.getMainLooper())

/**
 * 判断该消息是否包含需要渲染的机器人按钮面板（InlineKeyboard 或 ShowKeyboard）。
 */
fun TdApi.ReplyMarkup?.hasInteractiveButtons(): Boolean = when (this) {
    is TdApi.ReplyMarkupInlineKeyboard -> rows.any { it.isNotEmpty() }
    is TdApi.ReplyMarkupShowKeyboard -> rows.any { it.isNotEmpty() }
    else -> false
}

/**
 * 统一的机器人按钮面板组件（支持多行/多列 InlineKeyboard 与 ShowKeyboard）。
 *
 * - [compact] = true 时用于聊天列表气泡内嵌显示（最多显示 4 行，点击直接触发回调/翻页）；
 * - [compact] = false 时用于消息详情页完整展示全部层级按钮。
 */
@Composable
fun ReplyMarkupPanel(
    chatId: Long,
    messageId: Long,
    replyMarkup: TdApi.ReplyMarkup?,
    navController: NavController?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    enabled: Boolean = true,
    maxCompactRows: Int = 4,
    useDialog: ((AlertDialogItem) -> Unit)? = null,
) {
    if (replyMarkup == null || !replyMarkup.hasInteractiveButtons()) return

    val context = LocalContext.current
    var loadingButtonKey by remember(messageId) { mutableStateOf<String?>(null) }

    when (replyMarkup) {
        is TdApi.ReplyMarkupInlineKeyboard -> {
            val nonEmptyRows = remember(replyMarkup) {
                replyMarkup.rows.filter { it.isNotEmpty() }
            }
            if (nonEmptyRows.isEmpty()) return

            val visibleRows = if (compact && nonEmptyRows.size > maxCompactRows) {
                nonEmptyRows.take(maxCompactRows)
            } else {
                nonEmptyRows
            }
            val hiddenRowCount = (nonEmptyRows.size - visibleRows.size).coerceAtLeast(0)

            Column(
                modifier = modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                visibleRows.forEachIndexed { rowIdx, row ->
                    InlineKeyboardButtonRow(
                        row = row,
                        rowIdx = rowIdx,
                        compact = compact,
                        enabled = enabled,
                        loadingButtonKey = loadingButtonKey,
                        onButtonClick = { key, button ->
                            handleInlineKeyboardButtonClick(
                                button = button,
                                buttonKey = key,
                                chatId = chatId,
                                messageId = messageId,
                                context = context,
                                navController = navController,
                                useDialog = useDialog,
                                onLoadingChange = { loadingButtonKey = it }
                            )
                        }
                    )
                }
                if (hiddenRowCount > 0) {
                    Text(
                        text = "+$hiddenRowCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }
            }
        }

        is TdApi.ReplyMarkupShowKeyboard -> {
            if (compact) return // 普通回复键盘只在详情/面板页展示，避免撑高聊天气泡
            val nonEmptyRows = remember(replyMarkup) {
                replyMarkup.rows.filter { it.isNotEmpty() }
            }
            if (nonEmptyRows.isEmpty()) return

            Column(
                modifier = modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                nonEmptyRows.forEachIndexed { rowIdx, row ->
                    ReplyKeyboardButtonRow(
                        row = row,
                        rowIdx = rowIdx,
                        enabled = enabled,
                        onButtonClick = { button ->
                            handleReplyKeyboardButtonClick(
                                button = button,
                                chatId = chatId,
                                context = context
                            )
                        }
                    )
                }
            }
        }
    }
}

/**
 * 专门用于非文本媒体消息（图片/视频/文件/音频等）在 MessageInfo 中左右切换的独立 Wear OS 机器人面板页。
 */
@Composable
fun BotKeyboardPage(
    chatId: Long,
    messageId: Long,
    replyMarkup: TdApi.ReplyMarkup?,
    navController: NavController?,
    useDialog: ((AlertDialogItem) -> Unit)? = null,
) {
    val listState = rememberTransformingLazyColumnState()
    val overscroll = rememberOverscrollEffect()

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
            item(key = "bot_panel_header") {
                ListHeader {
                    Text(
                        text = stringResource(R.string.bot_panel_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            item(key = "bot_panel_content") {
                ReplyMarkupPanel(
                    chatId = chatId,
                    messageId = messageId,
                    replyMarkup = replyMarkup,
                    navController = navController,
                    compact = false,
                    useDialog = useDialog,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
            }
            item(key = "bot_panel_spacer") {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun InlineKeyboardButtonRow(
    row: Array<TdApi.InlineKeyboardButton>,
    rowIdx: Int,
    compact: Boolean,
    enabled: Boolean,
    loadingButtonKey: String?,
    onButtonClick: (buttonKey: String, button: TdApi.InlineKeyboardButton) -> Unit,
) {
    val totalChars = remember(row) { row.sumOf { it.text.length } }
    // 智能排版：按钮少或短标签（例如 ◀  1/5  ▶）直接等宽铺满，避免与 HorizontalPager 手势冲突
    val canFitInline = row.size <= 2 ||
        (row.size == 3 && totalChars <= 14) ||
        (row.size == 4 && totalChars <= 12)

    if (canFitInline) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            row.forEachIndexed { colIdx, button ->
                val key = "${rowIdx}_$colIdx"
                InlineButtonPill(
                    button = button,
                    compact = compact,
                    enabled = enabled,
                    isLoading = loadingButtonKey == key,
                    modifier = Modifier.weight(1f),
                    onClick = { onButtonClick(key, button) }
                )
            }
        }
    } else if (compact) {
        // 气泡内紧凑多列行支持横向滑动查看所有选项
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            row.forEachIndexed { colIdx, button ->
                val key = "${rowIdx}_$colIdx"
                InlineButtonPill(
                    button = button,
                    compact = true,
                    enabled = enabled,
                    isLoading = loadingButtonKey == key,
                    modifier = Modifier.defaultMinSize(minWidth = 54.dp),
                    onClick = { onButtonClick(key, button) }
                )
            }
        }
    } else {
        // 详情页中超宽行自动按 2 个一组折行，避免和左右翻页 HorizontalPager 冲突
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val chunks = remember(row) { row.toList().chunked(2) }
            chunks.forEachIndexed { chunkIdx, chunk ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    chunk.forEachIndexed { innerIdx, button ->
                        val colIdx = chunkIdx * 2 + innerIdx
                        val key = "${rowIdx}_$colIdx"
                        InlineButtonPill(
                            button = button,
                            compact = false,
                            enabled = enabled,
                            isLoading = loadingButtonKey == key,
                            modifier = Modifier.weight(1f),
                            onClick = { onButtonClick(key, button) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineButtonPill(
    button: TdApi.InlineKeyboardButton,
    compact: Boolean,
    enabled: Boolean,
    isLoading: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = if (compact) 0.78f else 0.92f)
    val contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    val shape = RoundedCornerShape(if (compact) 10.dp else 14.dp)

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = if (compact) 28.dp else 36.dp)
            .clip(shape)
            .background(containerColor)
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled && !isLoading, onClick = onClick)
            .padding(
                horizontal = if (compact) 6.dp else 8.dp,
                vertical = if (compact) 4.dp else 6.dp
            ),
        contentAlignment = Alignment.Center
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                indicatorColor = contentColor,
                modifier = Modifier.size(if (compact) 14.dp else 16.dp)
            )
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = button.text.ifBlank { "…" },
                    color = contentColor,
                    fontSize = if (compact) 11.sp else 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = if (compact) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f, fill = false)
                )
                when (button.type) {
                    is TdApi.InlineKeyboardButtonTypeUrl,
                    is TdApi.InlineKeyboardButtonTypeLoginUrl,
                    is TdApi.InlineKeyboardButtonTypeWebApp -> {
                        Spacer(modifier = Modifier.width(2.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            tint = contentColor.copy(alpha = 0.8f),
                            modifier = Modifier.size(11.dp)
                        )
                    }
                    is TdApi.InlineKeyboardButtonTypeCopyText -> {
                        Spacer(modifier = Modifier.width(2.dp))
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            tint = contentColor.copy(alpha = 0.8f),
                            modifier = Modifier.size(11.dp)
                        )
                    }
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun ReplyKeyboardButtonRow(
    row: Array<TdApi.KeyboardButton>,
    rowIdx: Int,
    enabled: Boolean,
    onButtonClick: (TdApi.KeyboardButton) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        val chunks = remember(row) {
            if (row.size <= 2) listOf(row.toList()) else row.toList().chunked(2)
        }
        chunks.forEach { chunk ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                chunk.forEach { button ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 36.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .alpha(if (enabled) 1f else 0.5f)
                            .clickable(enabled = enabled) { onButtonClick(button) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = button.text,
                            color = Color.White,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

private fun handleInlineKeyboardButtonClick(
    button: TdApi.InlineKeyboardButton,
    buttonKey: String,
    chatId: Long,
    messageId: Long,
    context: Context,
    navController: NavController?,
    useDialog: ((AlertDialogItem) -> Unit)?,
    onLoadingChange: (String?) -> Unit,
) {
    val notSupportedText = context.getString(R.string.button_action_not_supported)

    when (val type = button.type) {
        is TdApi.InlineKeyboardButtonTypeCallback -> {
            onLoadingChange(buttonKey)
            TgClient.send(
                TdApi.GetCallbackQueryAnswer(
                    chatId,
                    messageId,
                    TdApi.CallbackQueryPayloadData(type.data)
                )
            ) { result ->
                MAIN_HANDLER.post {
                    onLoadingChange(null)
                    when (result) {
                        is TdApi.CallbackQueryAnswer -> {
                            if (result.url.isNotBlank()) {
                                if (navController != null) {
                                    handleUrlNavigation(result.url, context, navController)
                                } else {
                                    openInBrowser(context, result.url)
                                }
                            }
                            if (result.text.isNotBlank()) {
                                if (result.showAlert) {
                                    val dialogItem = AlertDialogItem(
                                        title = {
                                            Text(
                                                text = button.text.ifBlank { context.getString(R.string.Info) },
                                                textAlign = TextAlign.Center,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        text = { Text(text = result.text) }
                                    )
                                    if (useDialog != null) {
                                        useDialog(dialogItem)
                                    } else {
                                        GlobalEventBus.send(dialogItem)
                                    }
                                } else {
                                    Toast.makeText(context, result.text, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        is TdApi.Error -> {
                            if (result.message.isNotBlank()) {
                                Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        }

        is TdApi.InlineKeyboardButtonTypeUrl -> {
            if (navController != null) {
                handleUrlNavigation(type.url, context, navController)
            } else {
                openInBrowser(context, type.url)
            }
        }

        is TdApi.InlineKeyboardButtonTypeLoginUrl -> {
            if (navController != null) {
                handleUrlNavigation(type.url, context, navController)
            } else {
                openInBrowser(context, type.url)
            }
        }

        is TdApi.InlineKeyboardButtonTypeWebApp -> {
            openInBrowser(context, type.url)
        }

        is TdApi.InlineKeyboardButtonTypeCopyText -> {
            copyToClipboard(type.text)
        }

        is TdApi.InlineKeyboardButtonTypeUser -> {
            if (navController == null) {
                Toast.makeText(context, notSupportedText, Toast.LENGTH_SHORT).show()
                return
            }
            TgClient.send(TdApi.CreatePrivateChat(type.userId, false)) { res ->
                MAIN_HANDLER.post {
                    if (res is TdApi.Chat) {
                        navController.navigate(Destinations.chat(res.id))
                    } else {
                        Toast.makeText(context, notSupportedText, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        else -> {
            Toast.makeText(context, notSupportedText, Toast.LENGTH_SHORT).show()
        }
    }
}

private fun handleReplyKeyboardButtonClick(
    button: TdApi.KeyboardButton,
    chatId: Long,
    context: Context,
) {
    when (button.type) {
        is TdApi.KeyboardButtonTypeText -> {
            TgClient.send(
                TdApi.SendMessage(
                    chatId,
                    null,
                    null,
                    null,
                    null,
                    TdApi.InputMessageText().apply {
                        this.text = TdApi.FormattedText(button.text, null)
                        this.clearDraft = false
                    }
                )
            ) { result ->
                if (result is TdApi.Error && result.message.isNotBlank()) {
                    MAIN_HANDLER.post {
                        Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        else -> {
            Toast.makeText(context, context.getString(R.string.button_action_not_supported), Toast.LENGTH_SHORT).show()
        }
    }
}
