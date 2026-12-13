package com.tgwrist.app.media

import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import kotlin.math.min

/**
 * Media3 DataSource that streams TDLib files using a single non-overlapping sliding
 * cache window.
 *
 * TDLib maintains one active (offset, limit) window per fileId; issuing rapid
 * overlapping lookahead requests cancels in-flight 512KB parts and triggers dropped-packet
 * reconnects. Instead, we declare a 2MB streaming window aligned to the read cursor and only
 * advance it once at least 1MB has been consumed (or on a seek outside the window), waking
 * immediately on UpdateFile events as bytes arrive on disk.
 */
@UnstableApi
class TdlibFileDataSource : BaseDataSource(true) {
    private companion object {
        // 2MB sliding window = 4 TDLib 512KB parts in flight smoothly without cancelling each other.
        const val STREAM_WINDOW_BYTES = 2L * 1024L * 1024L
        // Advance the sliding window only after 1MB of the current window has been consumed.
        const val WINDOW_ADVANCE_THRESHOLD_BYTES = 1024L * 1024L
        // Wait slice per UpdateFile cycle; total stall timeout before surfacing an IOException.
        const val WAIT_SLICE_MS = 350L
        const val REISSUE_WINDOW_STALL_MS = 4_000L
        const val MAX_WAIT_TOTAL_MS = 25_000L
        const val LENGTH_UNSET = -1L
    }

    @Volatile
    private var closed = false
    private var opened = false
    private var dataUri: Uri? = null
    private var fileId = 0
    private var totalSize = 0L
    private var isCompleted = false
    private var isDownloadingActive = false
    private var position = 0L
    private var bytesRemaining: Long = LENGTH_UNSET
    private var availableUntil = 0L
    private var windowStart = -1L
    private var windowEnd = -1L
    private var filePath = ""
    private var randomAccessFile: RandomAccessFile? = null

    override fun open(dataSpec: DataSpec): Long {
        val request = TdlibVideoUri.parse(dataSpec.uri)
            ?: throw IOException("Unsupported TDLib video URI: ${dataSpec.uri}")

        closed = false
        dataUri = dataSpec.uri
        fileId = request.fileId
        totalSize = request.size
        isCompleted = false
        isDownloadingActive = false
        position = dataSpec.position.coerceAtLeast(0L)
        availableUntil = 0L
        windowStart = -1L
        windowEnd = -1L
        transferInitializing(dataSpec)

        TdlibFileStreamingManager.withFileLock(fileId) {
            refreshFileState()
            if (isCompleted) {
                val diskSize = currentFileSize()
                if (diskSize > 0L) totalSize = diskSize
            } else if (totalSize <= 0L) {
                totalSize = currentFileSize()
            }
        }

        if (totalSize > 0L && position > totalSize) {
            throw IOException("Position $position is outside file of size $totalSize")
        }

        bytesRemaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            if (totalSize > 0L) (totalSize - position).coerceAtLeast(0L) else LENGTH_UNSET
        } else {
            dataSpec.length
        }

        // Kick off the initial sliding cache window immediately on open so TDLib starts
        // filling the buffer while ExoPlayer prepares the extractor.
        if (!isCompleted && bytesRemaining != 0L) {
            ensureSlidingWindow(position, force = false)
        }

        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (closed) throw InterruptedIOException("TDLib data source closed")
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val requested = if (bytesRemaining == LENGTH_UNSET) {
            length.toLong()
        } else {
            min(length.toLong(), bytesRemaining)
        }.toInt()
        if (requested <= 0) return C.RESULT_END_OF_INPUT

        var result = C.RESULT_END_OF_INPUT
        TdlibFileStreamingManager.withFileLock(fileId) {
            if (closed) throw InterruptedIOException("TDLib data source closed")

            ensureAtLeastOneByteAvailable()
            if (closed) throw InterruptedIOException("TDLib data source closed")

            val readable = min(requested.toLong(), (availableUntil - position).coerceAtLeast(0L)).toInt()
            if (readable <= 0) {
                val atKnownEnd = (bytesRemaining != LENGTH_UNSET && bytesRemaining <= 0L) ||
                    (isCompleted && position >= currentFileSize()) ||
                    (totalSize > 0L && position >= totalSize)
                if (atKnownEnd) {
                    result = C.RESULT_END_OF_INPUT
                    return@withFileLock
                }
                throw IOException("TDLib did not make bytes available at offset $position")
            }

            val raf = randomAccessFile ?: throw IOException("TDLib video file is not open")
            raf.seek(position)
            val read = raf.read(buffer, offset, readable)
            if (read < 0) {
                if (isCompleted || (totalSize > 0L && position >= totalSize)) {
                    result = C.RESULT_END_OF_INPUT
                    return@withFileLock
                }
                throw IOException("Unable to read TDLib video file at offset $position")
            }

            position += read
            if (bytesRemaining != LENGTH_UNSET) {
                bytesRemaining = (bytesRemaining - read).coerceAtLeast(0L)
            }
            if (!isCompleted) {
                ensureSlidingWindow(position, force = false)
            }
            bytesTransferred(read)
            result = read
        }
        return result
    }

    override fun getUri(): Uri? = dataUri

    override fun close() {
        val currentFileId = fileId
        closed = true
        if (currentFileId > 0) {
            TdlibFileStreamingManager.wakeWaiters(currentFileId)
        }
        runCatching { randomAccessFile?.close() }
        randomAccessFile = null
        if (opened) transferEnded()
        opened = false
        dataUri = null
        filePath = ""
        availableUntil = 0L
        isCompleted = false
        isDownloadingActive = false
        windowStart = -1L
        windowEnd = -1L
    }

    private fun ensureSlidingWindow(cursor: Long, force: Boolean) {
        if (closed || isCompleted) return
        if (totalSize > 0L && cursor >= totalSize) return

        val outsideWindow = windowStart < 0L || cursor < windowStart || cursor >= windowEnd
        val consumedPastThreshold = windowStart >= 0L && (cursor - windowStart) >= WINDOW_ADVANCE_THRESHOLD_BYTES
        val windowAlreadyCoversEnd = totalSize > 0L && windowEnd >= totalSize

        if (!force && !outsideWindow && (!consumedPastThreshold || windowAlreadyCoversEnd)) {
            return
        }

        val limit = if (totalSize > 0L) {
            min(STREAM_WINDOW_BYTES, (totalSize - cursor).coerceAtLeast(0L))
        } else {
            STREAM_WINDOW_BYTES
        }
        if (limit <= 0L) return

        windowStart = cursor
        windowEnd = cursor + limit
        TdlibFileStreamingManager.startWindowAsync(fileId, cursor, limit)
    }

    private fun ensureAtLeastOneByteAvailable() {
        if (position < availableUntil && randomAccessFile != null) {
            ensureSlidingWindow(position, force = false)
            return
        }
        if (closed) return

        val waitStartedAt = SystemClock.elapsedRealtime()
        var lastWindowKickAt = waitStartedAt

        while (!closed) {
            if (Thread.currentThread().isInterrupted) {
                throw InterruptedIOException("TDLib data source read interrupted")
            }

            refreshFileState()
            if (isCompleted) {
                val diskSize = currentFileSize()
                if (diskSize > 0L) {
                    totalSize = diskSize
                    availableUntil = diskSize
                    if (bytesRemaining == LENGTH_UNSET || position + bytesRemaining > diskSize) {
                        bytesRemaining = (diskSize - position).coerceAtLeast(0L)
                    }
                    return
                }
            }

            if (totalSize > 0L && position >= totalSize) {
                availableUntil = position
                return
            }

            val ready = TdlibFileStreamingManager.getDownloadedPrefixSize(fileId, position)
            if (ready > 0L && randomAccessFile != null) {
                availableUntil = position + ready
                if (bytesRemaining == LENGTH_UNSET && totalSize > 0L) {
                    bytesRemaining = (totalSize - position).coerceAtLeast(0L)
                }
                ensureSlidingWindow(position, force = false)
                return
            }

            val now = SystemClock.elapsedRealtime()
            val elapsed = now - waitStartedAt
            if (elapsed >= MAX_WAIT_TOTAL_MS) {
                throw IOException("Timed out waiting for TDLib bytes at offset $position")
            }

            // Ensure a single window covers the current cursor; only re-issue if TDLib
            // stopped downloading (e.g. transient proxy reconnect) after the stall grace period.
            if (windowStart < 0L || position < windowStart || position >= windowEnd) {
                ensureSlidingWindow(position, force = true)
                lastWindowKickAt = now
            } else if (!isDownloadingActive && (now - lastWindowKickAt) >= REISSUE_WINDOW_STALL_MS) {
                ensureSlidingWindow(position, force = true)
                lastWindowKickAt = now
            }

            TdlibFileStreamingManager.awaitFileUpdate(fileId, WAIT_SLICE_MS)
        }
    }

    private fun refreshFileState() {
        updateFileState(TdlibFileStreamingManager.getFile(fileId))
    }

    private fun updateFileState(file: org.drinkless.tdlib.TdApi.File) {
        if (file.size > 0L) {
            totalSize = file.size
        } else if (totalSize <= 0L && file.expectedSize > 0L) {
            totalSize = file.expectedSize
        }
        val local = file.local
        val path = local?.path.orEmpty()
        isDownloadingActive = local?.isDownloadingActive == true
        isCompleted = local?.isDownloadingCompleted == true && path.isNotBlank() && File(path).exists()
        if (path.isNotBlank() && path != filePath && File(path).exists()) {
            runCatching { randomAccessFile?.close() }
            filePath = path
            randomAccessFile = RandomAccessFile(path, "r")
        }
    }

    private fun currentFileSize(): Long =
        if (filePath.isNotBlank()) runCatching { randomAccessFile?.length() ?: 0L }.getOrDefault(0L) else 0L
}
