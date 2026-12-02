package com.hereliesaz.extrusionextraction.shared

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.*

class ConnectionGuardTest {
    private val release=CountDownLatch(1)
    private val server=HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(),0),0).apply {
        executor=Executors.newCachedThreadPool { r->Thread(r).apply { isDaemon=true } }
        // One byte every 100 ms for up to 30 s: every individual read succeeds, so no read timeout ever fires.
        createContext("/trickle") { ex->
            ex.sendResponseHeaders(200,300)
            try { val out=ex.responseBody;repeat(300) { out.write(1);out.flush();Thread.sleep(100) } }
            catch(_:IOException) {} catch(_:InterruptedException) {} finally { try { ex.close() } catch(_:IOException) {} }
        }
        createContext("/stall") { ex->
            ex.sendResponseHeaders(200,100)
            try { ex.responseBody.write(1);ex.responseBody.flush();release.await() } catch(_:IOException) {} finally { try { ex.close() } catch(_:IOException) {} }
        }
        start()
    }
    private val base get()="http://127.0.0.1:${server.address.port}"
    @AfterTest fun tearDown() { release.countDown();server.stop(0) }

    private fun drain(guard:ConnectionGuard,path:String):Int = guard.run {
        val c=URL(base+path).openConnection() as HttpURLConnection
        guard.attach(c)
        c.readTimeout=60_000
        try { c.inputStream.use { it.readAllBytes().size } }
        catch(e:IOException) { guard.throwIfTripped();throw e }
        finally { c.disconnect() }
    }

    @Test fun totalTimeBoundEndsATricklingTransferThatNeverTripsTheReadTimeout() {
        val started=System.nanoTime()
        ConnectionGuard("The test transfer",1500).use { guard->
            val failure=assertFailsWith<IOException> { drain(guard,"/trickle") }
            assertTrue(failure.message!!.contains("did not finish within 2 seconds"),failure.message)
        }
        assertTrue((System.nanoTime()-started)/1e9<10.0)
    }

    @Test fun cancellationEndsAStalledReadAtOnce() {
        val cancelled=AtomicBoolean(false)
        Thread { Thread.sleep(400);cancelled.set(true) }.apply { isDaemon=true;start() }
        val started=System.nanoTime()
        ConnectionGuard("x",null) { if(cancelled.get()) throw CancellationException("cancelled") }.use { guard->
            assertFailsWith<CancellationException> { drain(guard,"/stall") }
        }
        assertTrue((System.nanoTime()-started)/1e9<8.0,"took ${(System.nanoTime()-started)/1e9} s")
    }

    @Test fun guardedWorkNeverRunsAfterTheTransferWasAbandoned() {
        val cancelled=AtomicBoolean(false)
        val late=AtomicBoolean(false)
        val ran=CountDownLatch(1)
        Thread { Thread.sleep(300);cancelled.set(true) }.apply { isDaemon=true;start() }
        ConnectionGuard("x",null) { if(cancelled.get()) throw CancellationException("cancelled") }.use { guard->
            assertFailsWith<CancellationException> {
                guard.run {
                    Thread.sleep(1200)   // abandoned by now
                    try { guard.guarded { late.set(true) } } finally { ran.countDown() }
                }
            }
            assertTrue(ran.await(5,java.util.concurrent.TimeUnit.SECONDS))
        }
        assertFalse(late.get(),"a write ran after the caller was told the transfer had ended")
    }

    @Test fun normalCompletionReturnsTheValueAndPropagatesFailures() {
        ConnectionGuard("x").use { guard->
            assertEquals(7,guard.run { 7 })
            assertFailsWith<IllegalStateException> { guard.run<Unit> { error("boom") } }
            assertEquals(3,guard.guarded { 3 })
        }
    }

    /** The request helper the Colab transfer is built on: a trickling server cannot hold it past its total bound. */
    @Test fun colabRequestHelperBoundsTotalTimeAndHonoursCancellation() {
        val started=System.nanoTime()
        val failure=assertFailsWith<IOException> {
            guardedHttpRequest(base+"/trickle",1200,{},prepare={},receive={ it.inputStream.use { s->s.readAllBytes().size } })
        }
        assertTrue(failure.message!!.contains("The Colab transfer did not finish within 2 seconds"),failure.message)
        assertTrue((System.nanoTime()-started)/1e9<10.0)
        val cancelled=AtomicBoolean(false)
        Thread { Thread.sleep(300);cancelled.set(true) }.apply { isDaemon=true;start() }
        assertFailsWith<CancellationException> {
            guardedHttpRequest(base+"/stall",60_000,{ if(cancelled.get()) throw CancellationException("cancelled") },
                prepare={},receive={ it.inputStream.use { s->s.readAllBytes().size } })
        }
    }
}
