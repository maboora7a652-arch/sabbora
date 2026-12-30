package com.sabbora.tablet

import android.os.Handler
import android.os.Looper
import java.io.Closeable
import java.util.concurrent.Executors

/** Does slow work in the background and hands the result over on the main thread. After [close] nothing is handed over any more. */
class Worker(threads: Int) : Closeable {
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(threads)

    fun <T> later(work: () -> T, done: (Result<T>) -> Unit) {
        if (pool.isShutdown) return
        pool.execute {
            val result = runCatching(work)
            main.post { if (!pool.isShutdown) done(result) }
        }
    }

    override fun close() = pool.shutdown()
}
