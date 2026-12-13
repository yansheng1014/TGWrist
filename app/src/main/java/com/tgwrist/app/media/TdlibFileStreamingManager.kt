package com.tgwrist.app.media

import com.tgwrist.app.runtime.TgClient
import org.drinkless.tdlib.TdApi
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Serializes range requests for each TDLib file. */
internal object TdlibFileStreamingManager {
    private const val REQUEST_TIMEOUT_MS = 30_000L
    private val fileLocks = ConcurrentHashMap<Int, Any>()

    fun <T> withFileLock(fileId: Int, block: () -> T): T {
        val lock = fileLocks.getOrPut(fileId) { Any() }
        return synchronized(lock) { block() }
    }

    fun getFile(fileId: Int): TdApi.File =
        await(TdApi.GetFile(fileId)) { result -> result as? TdApi.File }

    fun getDownloadedPrefixSize(fileId: Int, offset: Long): Long =
        await(TdApi.GetFileDownloadedPrefixSize(fileId, offset)) { result ->
            (result as? TdApi.FileDownloadedPrefixSize)?.size
        }.coerceAtLeast(0L)

    fun downloadRange(fileId: Int, offset: Long, limit: Long): TdApi.File =
        await(
            query = TdApi.DownloadFile(fileId, 32, offset, limit, true),
            onInterrupt = { cancelDownloadAsync(fileId) }
        ) { result ->
            result as? TdApi.File
        }

    /**
     * Non-blocking lookahead prefetch so TDLib keeps filling the next chunk over
     * high-latency Bluetooth proxy links while ExoPlayer is consuming the current chunk.
     */
    fun prefetchRangeAsync(fileId: Int, offset: Long, limit: Long) {
        if (fileId <= 0 || offset < 0L || limit <= 0L) return
        runCatching {
            TgClient.send(TdApi.DownloadFile(fileId, 24, offset, limit, false))
        }
    }

    /**
     * Best-effort cancellation of an active streaming download so leaving the player
     * or seeking does not keep consuming watch bandwidth in the background.
     */
    fun cancelDownloadAsync(fileId: Int) {
        if (fileId <= 0) return
        runCatching {
            TgClient.send(TdApi.CancelDownloadFile(fileId, false))
        }
    }

    private fun <T> await(
        query: TdApi.Function<*>,
        onInterrupt: (() -> Unit)? = null,
        mapper: (TdApi.Object) -> T?,
    ): T {
        if (Thread.currentThread().isInterrupted) {
            onInterrupt?.invoke()
            throw InterruptedIOException("TDLib request interrupted before dispatch: ${query.javaClass.simpleName}")
        }

        val latch = CountDownLatch(1)
        var value: T? = null
        var error: Throwable? = null

        TgClient.send(query) { result ->
            try {
                if (result is TdApi.Error) {
                    error = IOException("TDLib error ${result.code}: ${result.message}")
                } else {
                    value = mapper(result)
                    if (value == null) {
                        error = IOException("TDLib request failed: ${result.javaClass.simpleName}")
                    }
                }
            } catch (throwable: Throwable) {
                error = throwable
            } finally {
                latch.countDown()
            }
        }

        val completed = try {
            latch.await(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            onInterrupt?.invoke()
            throw InterruptedIOException("TDLib request interrupted: ${query.javaClass.simpleName}").apply {
                initCause(interrupted)
            }
        }

        if (!completed) {
            onInterrupt?.invoke()
            throw IOException("TDLib request timed out: ${query.javaClass.simpleName}")
        }
        error?.let {
            if (it is IOException) throw it
            throw IOException("TDLib request failed: ${query.javaClass.simpleName}", it)
        }
        @Suppress("UNCHECKED_CAST")
        return value as T
    }
}
