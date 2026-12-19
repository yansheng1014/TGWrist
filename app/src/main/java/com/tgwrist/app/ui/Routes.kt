package com.tgwrist.app.ui

import android.net.Uri

/*sealed interface Screen {
    @Serializable object Home : Screen
    @Serializable object Settings : Screen
    @Serializable object Login : Screen
    @Serializable data class Chat(val chatId: String) : Screen
}*/

object Destinations {
    const val HOME = "home"
    const val CHAT = "chat/{chatId}?messageId={messageId}"
    const val SETTINGS = "settings/{index}"
    const val ABOUT = "about"
    const val LOGIN = "login"
    const val CALL = "call"
    const val IMG_VIEW = "IMGView/{path}"
    const val VIDEO_VIEW = "VideoView/{path}?pos={pos}"
    const val TEXT_VIEW = "TextView?text={text}&textId={textId}"
    const val MESSAGE_INFO = "messageInfo/{chatId}/{key}/{showMsgsInfo}"
    const val MEDIA_PICKER = "mediaPicker"
    const val NETWORK = "network"
    const val ADD_PROXY = "addProxy"
    const val PASSCODE_SETTINGS = "passcodeSettings"
    const val DOWNLOADS_CACHE = "downloadsCache"
    const val MESSAGE_COMMENTS = "comments/{chatId}/{messageId}?targetCommentId={targetCommentId}"
    const val TEST = "test"
    // 方便跳转的辅助函数
    fun chat(id: Long, messageId: Long = 0L) =
        if (messageId > 0L) "chat/$id?messageId=$messageId" else "chat/$id"
    fun messageComments(chatId: Long, messageId: Long, targetCommentId: Long = 0L): String =
        if (targetCommentId > 0L) "comments/$chatId/$messageId?targetCommentId=$targetCommentId"
        else "comments/$chatId/$messageId"
    fun messageInfo(chatId: Long, key: Long, showMsgsInfo: Boolean = true): String {
        return "messageInfo/$chatId/$key/$showMsgsInfo"
    }
    fun imgView(path: String?): String {
        val encoded = path?.let { Uri.encode(it) } ?: ""
        return "IMGView/$encoded"
    }
    fun videoView(path: String?, startPositionMs: Long = 0L): String {
        val encoded = path?.let { Uri.encode(it) } ?: ""
        return if (startPositionMs > 0L) {
            "VideoView/$encoded?pos=$startPositionMs"
        } else {
            "VideoView/$encoded"
        }
    }
    fun textView(text: String): String {
        val encoded = Uri.encode(text)
        return "TextView?text=$encoded"
    }
    fun textView(textId: Long): String {
        return "TextView?textId=$textId"
    }
    fun settings(index: Int) = "settings/$index"
}
