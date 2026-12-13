package com.tgwrist.app.media

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import kotlin.math.min

/** Media3 DataSource that turns TDLib range downloads into a random-access stream. */
@UnstableApi
class TdlibFileDataSource : BaseDataSource(true) {
    private companion object {
        // Keep synchronous blocking chunks small for fast start and quick recovery on
        // Bluetooth proxy links, while asynchronously prefetching ahead in the background.
        const val INITIAL_SYNC_BYTES = 128L * 1024L
        const val SEQUENTIAL_SYNC_BYTES = 256L * 1024L
        const val ASYNC_LOOKAHEAD_BYTES = 768L * 1024L
        const val LOOKAHEAD_TRIGGER_BYTES = 384L * 1024L
        const val LENGTH_UNSET = -1L
    }

    @Volatile
    private var closed = false
    private var opened = false
    private var dataUri: Uri? = null
    private var fileId = 0
    private var totalSize = 0L
    private var isCompleted = false
    private var position = 0L
    private var bytesRemaining: Long = LENGTH_UNSET
    private var availableUntil = 0L
    private var sequentialFetches = 0
    private var lastPrefetchEnd = 0L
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
        position = dataSpec.position.coerceAtLeast(0L)
        availableUntil = 0L
        sequentialFetches = 0
        lastPrefetchEnd = position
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

            ensureAvailable(requested.toLong())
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
            scheduleLookaheadIfNeeded()
            bytesTransferred(read)
            result = read
        }
        return result
    }

    override fun getUri(): Uri? = dataUri

    override fun close() {
        closed = true
        runCatching { randomAccessFile?.close() }
        randomAccessFile = null
        if (opened) transferEnded()
        opened = false
        dataUri = null
        filePath = ""
        availableUntil = 0L
        isCompleted = false
        sequentialFetches = 0
        lastPrefetchEnd = 0L
    }

    private fun scheduleLookaheadIfNeeded() {
        if (closed || isCompleted) return
        val remainingBuffered = (availableUntil - position).coerceAtLeast(0L)
        if (remainingBuffered >= LOOKAHEAD_TRIGGER_BYTES) return
        val prefetchStart = maxOf(availableUntil, lastPrefetchEnd)
        if (totalSize > 0L && prefetchStart >= totalSize) return
        val limit = if (totalSize > 0L) {
            min(ASYNC_LOOKAHEAD_BYTES, (totalSize - prefetchStart).coerceAtLeast(0L))
        } else {
            ASYNC_LOOKAHEAD_BYTES
        }
        if (limit <= 0L) return
        lastPrefetchEnd = prefetchStart + limit
        TdlibFileStreamingManager.prefetchRangeAsync(fileId, prefetchStart, limit)
    }

    private fun ensureAvailable(minimumBytes: Long) {
        if (position < availableUntil && availableUntil - position >= minimumBytes) {
            scheduleLookaheadIfNeeded()
            return
        }
        if (closed) return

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

        var ready = TdlibFileStreamingManager.getDownloadedPrefixSize(fileId, position)
        if (ready < minimumBytes) {
            val prefetchWindow = if (sequentialFetches > 0) {
                SEQUENTIAL_SYNC_BYTES
            } else {
                INITIAL_SYNC_BYTES
            }
            val desired = prefetchWindow.coerceAtLeast(minimumBytes)
            val requestedLimit = if (totalSize > 0L) {
                min(desired, (totalSize - position).coerceAtLeast(0L))
            } else {
                desired
            }
            if (requestedLimit <= 0L) {
                availableUntil = position
                return
            }
            val downloaded = TdlibFileStreamingManager.downloadRange(fileId, position, requestedLimit)
            sequentialFetches++
            updateFileState(downloaded)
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
            ready = TdlibFileStreamingManager.getDownloadedPrefixSize(fileId, position)
            if (ready == 0L && downloaded.local.isDownloadingCompleted) {
                val size = currentFileSize()
                if (size > position) ready = size - position
            }
        }

        availableUntil = position + ready
        if (lastPrefetchEnd < availableUntil) {
            lastPrefetchEnd = availableUntil
        }
        scheduleLookaheadIfNeeded()
        if (totalSize <= 0L && ready == 0L && currentFileSize() > 0L) {
            totalSize = currentFileSize()
        }
        if (bytesRemaining == LENGTH_UNSET && totalSize > 0L) {
            bytesRemaining = (totalSize - position).coerceAtLeast(0L)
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
