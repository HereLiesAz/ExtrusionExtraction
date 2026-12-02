package com.hereliesaz.extrusionextraction.shared

import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Makes a blocking [HttpURLConnection] transfer cancellable and time-bounded.
 *
 * A blocking socket read cannot be interrupted by a coroutine or by a checkpoint between reads: it waits for
 * data or the socket's read timeout (60 to 120 s here), and a trickling server defeats that timeout entirely.
 * Closing the connection from another thread is not enough on the desktop JDK either: its input stream's
 * `close` is synchronized with the blocked `read`, so `disconnect()` itself waits for the read to end.
 *
 * So the blocking work runs through [run], which executes it on a daemon thread while the caller waits and
 * polls. A watcher thread polls [checkpoint] every [POLL_MILLIS] ms and enforces an optional total deadline;
 * when either trips it records the cause, tries to close the attached connection, and [run] throws that cause
 * to the caller at once. The abandoned thread ends when its read fails (immediately where `disconnect` works,
 * as on Android; at the socket's read timeout otherwise). Everything such a thread does that outlives the call
 * (file writes, progress callbacks) must go through [guarded], which refuses to run once the guard has tripped
 * and cannot overlap a trip, so nothing is written after the caller has been told the transfer ended.
 *
 * [checkpoint] is invoked from the watcher's and the transfer's threads as well as the caller's, so it must be
 * safe to call from any thread (for example `{ job.ensureActive() }`). Throwing from it cancels. Close the guard
 * when the transfer ends.
 */
internal class ConnectionGuard(private val what:String,deadlineMillis:Long?=null,private val checkpoint:()->Unit={}):AutoCloseable {
    private val lock=Any()
    @Volatile private var connection:HttpURLConnection?=null
    @Volatile private var cause:Throwable?=null
    private val done=CountDownLatch(1)
    private val deadline=deadlineMillis?.let { System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(it) }
    private val limitSeconds=deadlineMillis?.let { (it+999)/1000 }

    init {
        Thread({
            while(!done.await(POLL_MILLIS,TimeUnit.MILLISECONDS)) {
                if(deadline!=null && System.nanoTime()-deadline>=0) {
                    trip(IOException("$what did not finish within $limitSeconds seconds. Check the connection and try again."))
                    return@Thread
                }
                try { checkpoint() } catch(t:Throwable) { trip(t);return@Thread }
            }
        },"ee-connection-guard").apply { isDaemon=true;start() }
    }

    private fun trip(t:Throwable) {
        synchronized(lock) { if(cause==null) cause=t }
        // May wait for a blocked read on the desktop JDK; callers do not wait for it.
        try { connection?.disconnect() } catch(_:Exception) {}
    }

    /** Guard [c] from now on; a connection opened after the guard tripped is closed immediately. */
    fun attach(c:HttpURLConnection) { connection=c;if(cause!=null) c.disconnect() }

    /** Rethrow the cancellation or timeout that tripped the guard, if one did. */
    fun throwIfTripped() { cause?.let { throw it } }

    /** Run the caller's own checkpoint now, then surface a trip; call between blocks. */
    fun check() { throwIfTripped();checkpoint();throwIfTripped() }

    /** Run [block] only while the guard has not tripped, and keep a trip from landing mid-block. */
    fun <T> guarded(block:()->T):T = synchronized(lock) { cause?.let { throw it };block() }

    /** Execute blocking [block] on a daemon thread and return its result, or throw as soon as the guard trips
     * (the cause, not a socket error) even though [block] may still be blocked in a read.
     */
    fun <T> run(block:()->T):T {
        val result=CompletableFuture<T>()
        Thread({
            try { result.complete(block()) } catch(t:Throwable) { result.completeExceptionally(t) }
        },"ee-transfer").apply { isDaemon=true;start() }
        while(true) {
            cause?.let { throw it }
            try { return result.get(POLL_MILLIS,TimeUnit.MILLISECONDS) }
            catch(_:TimeoutException) { continue }
            catch(e:ExecutionException) { throw cause ?: e.cause ?: e }
        }
    }

    override fun close() { done.countDown() }

    companion object { const val POLL_MILLIS=50L }
}

/** One bounded, abandonable HTTP request, shared by the Colab transfer and its tests: no redirects are followed,
 * [totalMillis] caps the whole request (not each read), and [check] (throw to cancel) is honoured even while a read
 * is blocked. [prepare] sets method, headers and body; [receive] reads the response and runs on the transfer thread.
 */
internal fun <T> guardedHttpRequest(url:String,totalMillis:Long,check:()->Unit,connectTimeoutMillis:Int=20_000,
                                    readTimeoutMillis:Int=120_000,prepare:(HttpURLConnection)->Unit,
                                    receive:(HttpURLConnection)->T):T =
    ConnectionGuard("The Colab transfer",totalMillis,check).use { guard ->
        guard.run {
            val connection=java.net.URL(url).openConnection() as HttpURLConnection
            guard.attach(connection)
            try {
                connection.instanceFollowRedirects=false
                connection.connectTimeout=connectTimeoutMillis;connection.readTimeout=readTimeoutMillis
                prepare(connection)
                receive(connection)
            } catch(e:IOException) {
                guard.throwIfTripped()
                throw e
            } finally { connection.disconnect() }
        }
    }
