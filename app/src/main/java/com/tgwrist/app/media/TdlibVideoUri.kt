package com.tgwrist.app.media

import android.net.Uri
import androidx.core.net.toUri
import java.io.File

/** URI used by Media3 to identify a video that is read through TDLib. */
object TdlibVideoUri {
    private const val SCHEME = "tgfile"
    private const val AUTHORITY = "video"

    data class Request(
        val fileId: Int,
        val size: Long,
        val durationSeconds: Int,
        val mimeType: String,
        val startPositionMs: Long = 0L,
    )

    fun build(
        fileId: Int,
        size: Long,
        durationSeconds: Int,
        mimeType: String,
        startPositionMs: Long = 0L,
    ): String =
        Uri.Builder()
            .scheme(SCHEME)
            .authority(AUTHORITY)
            .appendPath(fileId.toString())
            .appendQueryParameter("size", size.coerceAtLeast(0L).toString())
            .appendQueryParameter("duration", durationSeconds.coerceAtLeast(0).toString())
            .appendQueryParameter("mime", mimeType.ifBlank { "video/mp4" })
            .apply {
                if (startPositionMs > 0L) {
                    appendQueryParameter("pos", startPositionMs.toString())
                }
            }
            .build()
            .toString()

    fun parse(uri: Uri): Request? {
        if (uri.scheme != SCHEME || uri.authority != AUTHORITY) return null
        val fileId = uri.pathSegments.lastOrNull()?.toIntOrNull() ?: return null
        return Request(
            fileId = fileId,
            size = uri.getQueryParameter("size")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
            durationSeconds = uri.getQueryParameter("duration")?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            mimeType = uri.getQueryParameter("mime").orEmpty().ifBlank { "video/mp4" },
            startPositionMs = uri.getQueryParameter("pos")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
        )
    }

    /**
     * Safely converts a local filesystem path or URI string into a Media3-compatible [Uri].
     * Raw filesystem paths are converted via [Uri.fromFile] so characters like `#` or spaces
     * are not misinterpreted as URI fragments.
     */
    fun toMediaUri(pathOrUri: String): Uri {
        val trimmed = pathOrUri.trim()
        if (trimmed.startsWith("/")) {
            return Uri.fromFile(File(trimmed))
        }
        val parsed = trimmed.toUri()
        if (parsed.scheme.isNullOrBlank()) {
            return Uri.fromFile(File(trimmed))
        }
        return parsed
    }

    fun isTdlibUri(pathOrUri: String): Boolean =
        parse(pathOrUri.trim().toUri()) != null
}
