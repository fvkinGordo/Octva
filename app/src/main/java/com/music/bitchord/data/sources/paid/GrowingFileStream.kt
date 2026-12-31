package com.music.bitchord.data.sources.paid

import com.music.bitchord.data.NativeStreamRegistry
import okio.Buffer
import okio.Source
import okio.Timeout
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Progressive temp-file stream provider for [NativeStreamRegistry].
 *
 * A producer writes bytes sequentially into a temp file under `cacheDir/native_streams/`
 * while ExoPlayer / OkHttp reads from offset 0 (or any Range offset) immediately once the
 * expected total size is published. No permanent double cache on disk: temp files are
 * cleaned up when evicted or on app startup.
 */
internal class GrowingFileStream(
    override val contentType: String,
    private val file: File,
    initialTotalBytes: Long = -1L,
) : NativeStreamRegistry.StreamProvider {

    private val lock = ReentrantLock()
    private val progressed = lock.newCondition()

    @Volatile
    private var totalBytes: Long = initialTotalBytes
    private val writtenBytes = AtomicLong(0L)
    private val finished = AtomicBoolean(false)

    @Volatile
    private var failure: Throwable? = null

    @Volatile
    private var producerFuture: Future<*>? = null

    fun setExpectedTotal(total: Long) {
        if (total <= 0L) return
        lock.withLock {
            totalBytes = total
            progressed.signalAll()
        }
    }

    fun onBytesWritten(newTotalWritten: Long) {
        writtenBytes.set(newTotalWritten)
        lock.withLock {
            progressed.signalAll()
        }
    }

    fun markCompleted(finalSize: Long) {
        writtenBytes.set(finalSize)
        lock.withLock {
            totalBytes = finalSize
            finished.set(true)
            progressed.signalAll()
        }
    }

    fun markFailed(error: Throwable) {
        lock.withLock {
            failure = error
            finished.set(true)
            progressed.signalAll()
        }
    }

    fun startProducer(task: (GrowingFileStream) -> Unit) {
        producerFuture = executor.submit {
            try {
                task(this)
            } catch (e: Throwable) {
                markFailed(e)
            }
        }
    }

    /** Blocks briefly until either totalBytes is known or the producer completes/fails. */
    fun awaitHeader(timeoutMs: Long = 12_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        lock.withLock {
            while (totalBytes <= 0L && !finished.get()) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0L) break
                progressed.awaitNanos(left * 1_000_000L)
            }
            return failure == null && (totalBytes > 0L || writtenBytes.get() > 0L)
        }
    }

    override fun totalLength(): Long = totalBytes

    override fun open(startOffset: Long, length: Long): Source {
        val raf = RandomAccessFile(file, "r")
        return object : Source {
            private var pos = startOffset
            private var remaining = length
            private val buf = ByteArray(64 * 1024)

            override fun read(sink: Buffer, byteCount: Long): Long {
                if (remaining == 0L) return -1L
                val maxWant = if (remaining > 0L) minOf(byteCount, remaining) else byteCount
                val want = minOf(maxWant, buf.size.toLong()).toInt()
                if (want <= 0) return -1L

                while (true) {
                    val avail = writtenBytes.get() - pos
                    if (avail > 0L) {
                        val toRead = minOf(avail, want.toLong()).toInt()
                        raf.seek(pos)
                        val n = raf.read(buf, 0, toRead)
                        if (n > 0) {
                            sink.write(buf, 0, n)
                            pos += n
                            if (remaining > 0L) remaining -= n
                            return n.toLong()
                        }
                    }
                    if (finished.get()) {
                        failure?.let { throw IOException("Native stream failed: ${it.message}", it) }
                        if (writtenBytes.get() <= pos) return -1L
                    }
                    lock.withLock {
                        if (writtenBytes.get() <= pos && !finished.get()) {
                            progressed.awaitNanos(100_000_000L)
                        }
                    }
                }
            }

            override fun timeout(): Timeout = Timeout.NONE

            override fun close() {
                runCatching { raf.close() }
            }
        }
    }

    override fun dispose() {
        producerFuture?.cancel(true)
        lock.withLock {
            finished.set(true)
            progressed.signalAll()
        }
        runCatching { file.delete() }
    }

    companion object {
        private val executor = Executors.newCachedThreadPool { r ->
            Thread(r, "BitChord-native-stream").apply { isDaemon = true }
        }

        @Volatile
        private var cacheRoot: File? = null

        fun init(cacheDir: File) {
            val dir = File(cacheDir, "native_streams")
            dir.mkdirs()
            cacheRoot = dir
            // Clean any leftover temp files from previous runs.
            dir.listFiles()?.forEach { runCatching { it.delete() } }
        }

        fun createTempFile(extension: String): File {
            val dir = cacheRoot ?: File(System.getProperty("java.io.tmpdir"), "bitchord_native_streams").apply { mkdirs() }
            return File(dir, "${UUID.randomUUID()}.$extension")
        }
    }
}
