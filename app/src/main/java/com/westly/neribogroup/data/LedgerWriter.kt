package com.westly.neribogroup.data

import android.content.Context
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * The one ordered background writer for ledger.json.
 *
 * - [save] never touches the disk on the caller's thread: it remembers the newest ledger and returns at once.
 * - One single thread turns it into JSON and writes it, so saves can never collide or land out of order.
 * - Every save holds the whole ledger, so when several saves arrive close together only the newest is written.
 * - Nothing is written before [open] (start-up has not finished loading the real company yet), so an empty
 *   placeholder can never replace the real data.
 * - [flush] waits until everything saved so far is really on the disk. Claude's rolls use it, so a roll is
 *   always saved before its job is marked applied.
 */
class LedgerWriter(private val context: Context) {

    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "ledger-writer").apply { isDaemon = false }
    }
    private val lock = Any()
    private var pending: Ledger? = null
    private var scheduled = false
    private var opened = false

    /** True when the last attempt to write failed (the newest ledger is kept and tried again at the next save or flush). */
    @Volatile
    var lastWriteFailed = false
        private set

    /** Called once, after the real ledger has been loaded. */
    fun open() {
        synchronized(lock) { opened = true }
    }

    /** Remembers [ledger] to be written. Safe to call from any thread, including the main thread. */
    fun save(ledger: Ledger) {
        synchronized(lock) {
            if (!opened) return
            pending = ledger
            if (!scheduled) {
                scheduled = true
                // A short wait, so a burst of edits is written once (turning the whole company into text uses a lot of memory).
                executor.schedule({ drain() }, WRITE_DELAY_MILLIS, TimeUnit.MILLISECONDS)
            }
        }
    }

    /** Writes what is waiting right now, without waiting. Used when the app goes to the background. */
    fun writeNow() {
        synchronized(lock) {
            if (!opened || pending == null) return
        }
        executor.execute { drain() }
    }

    /**
     * Waits (never call this on the main thread) until every save made before this call is on the disk.
     * True when the disk holds the newest ledger.
     */
    fun flush(timeoutSeconds: Long = 30L): Boolean {
        val done = CountDownLatch(1)
        executor.execute {
            drain()
            done.countDown()
        }
        val finished = try {
            done.await(timeoutSeconds, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            false
        }
        return finished && !lastWriteFailed
    }

    private companion object {
        const val WRITE_DELAY_MILLIS = 1500L
    }

    private fun drain() {
        while (true) {
            val job: Ledger
            synchronized(lock) {
                val next = pending
                if (next == null) {
                    scheduled = false
                    return
                }
                pending = null
                job = next
            }
            val ok = runCatching { LedgerStorage.saveOrThrow(context, job) }.isSuccess
            lastWriteFailed = !ok
            if (!ok) {
                // Keep it, so the next save or flush tries again. A newer save simply replaces it.
                synchronized(lock) {
                    if (pending == null) pending = job
                    scheduled = false
                }
                return
            }
        }
    }
}
