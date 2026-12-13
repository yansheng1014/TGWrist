package com.tgwrist.app.media

import com.tgwrist.app.runtime.TgClient
import org.drinkless.tdlib.TdApi
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.Condition
import java.util.concurrent.locks.ReentrantLock

/** Serializes range requests and delivers low-latency UpdateFile wakeups for TDLib streaming. */
internal object TdlibFileStreamingManager {
    private const val REQUEST_TIMEOUT_MS = 25_000L
    private class FileWaitSignal {
        val lock = ReentrantLock()
        val condition: Condition = lock.newCondition()

        fun signalAll() {
            lock.lock()
            try {
                condition.signalAll()
            } finally {
                lock.unlock()
            }
        }

        fun awaitMillis(timeoutMs: Long) {
            lock.lock()
            try {
                condition.await(timeoutMs, TimeUnit.MILLISECONDS)
            } finally {
                lock.unlock()
            }
        }
    }

    private val fileLocks = ConcurrentHashMap<Int, Any>()
    private val fileWaitSignals = ConcurrentHashMap<Int, FileWaitSignal>()
    private val updateSubscribed = AtomicBoolean(false)

    private fun ensureUpdateListener() {
        if (updateSubscribed.compareAndSet(false, true)) {
            TgClient.subscribe(
                type = TdApi.UpdateFile::class.java,
                warnIfNoLifecycle = false
            ) { update ->
                fileWaitSignals[update.file.id]?.signalAll()
            }
        }
    }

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

    /**
     * Declares a single sliding streaming-cache window on TDLib without blocking the caller.
     * TDLib keeps only one active (offset, limit) window per fileId, so callers must
     * advance this window sparingly rather than issuing overlapping lookahead calls.
     */
    fun startWindowAsync(fileId: Int, offset: Long, limit: Long) {
        if (fileId <= 0 || offset < 0L || limit <= 0L) return
        ensureUpdateListener()
        runCatching {
            TgClient.send(TdApi.DownloadFile(fileId, 32, offset, limit, false))
        }
    }

    /**
     * Waits briefly for a TDLib UpdateFile wakeup for [fileId] so the reader thread resumes
     * immediately as soon as new bytes hit disk instead of sleeping or polling.
     */
    fun awaitFileUpdate(fileId: Int, timeoutMs: Long) {
        if (timeoutMs <= 0L) return
        ensureUpdateListener()
        val signal = fileWaitSignals.getOrPut(fileId) { FileWaitSignal() }
        try {
            signal.awaitMillis(timeoutMs)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Interrupted while waiting for TDLib file $fileId").apply {
                initCause(interrupted)
            }
        }
    }

    fun wakeWaiters(fileId: Int) {
        fileWaitSignals[fileId]?.signalAll()
    }

    /**
     * Best-effort cancellation of an active streaming cache window so leaving the player
     * stops pulling further chunks in the background.
     */
    fun cancelDownloadAsync(fileId: Int) {
        if (fileId <= 0) return
        wakeWaiters(fileId)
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
