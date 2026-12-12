package com.tgwrist.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.tgwrist.app.runtime.TgClient
import com.tgwrist.app.ui.isPlayableVideoDocument
import com.tgwrist.app.ui.isStaticImageThumbnail
import org.drinkless.tdlib.TdApi

@Composable
fun DoingOnViewChat(messageList: List<TdApi.Message>, chatObject: TdApi.Chat) {
    LaunchedEffect(messageList) {
        messageList.forEach { message ->
            val fileToPrefetch: TdApi.File? = when (val content = message.content) {
                is TdApi.MessagePhoto -> {
                    content.photo.sizes.minByOrNull { it.width * it.height }?.photo
                }
                is TdApi.MessageVideo -> {
                    content.cover?.sizes?.minByOrNull { it.width * it.height }?.photo
                        ?: content.video.thumbnail?.takeIf { it.isStaticImageThumbnail() }?.file
                }
                is TdApi.MessageVideoNote -> {
                    content.videoNote?.thumbnail?.takeIf { it.isStaticImageThumbnail() }?.file
                }
                is TdApi.MessageDocument -> {
                    val doc = content.document
                    if (isPlayableVideoDocument(doc.mimeType, doc.fileName)) {
                        doc.thumbnail?.takeIf { it.isStaticImageThumbnail() }?.file
                    } else {
                        null
                    }
                }
                else -> null
            }

            fileToPrefetch?.let { file ->
                if (!file.local.isDownloadingCompleted && !file.local.isDownloadingActive) {
                    TgClient.send(
                        TdApi.DownloadFile(
                            file.id,
                            5,
                            0,
                            0,
                            false
                        )
                    )
                }
            }
        }
    }
}
