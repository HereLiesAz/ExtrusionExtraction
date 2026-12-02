package com.hereliesaz.extrusionextraction.shared

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.*

/** Local HTTP server: range, validator, truncation, stall and trickle behaviour for the model downloader. */
internal class FixtureServer(var content:ByteArray) {
    class Request(val range:String?,val ifRange:String?,val path:String)
    val requests=CopyOnWriteArrayList<Request>()
    @Volatile var honorRange=true
    @Volatile var etag:String?="\"v1\""
    @Volatile var chunkDelayMs=0L
    /** Cut the next response after this many body bytes (a dropped connection). */
    val abortNext=AtomicReference<Int?>(null)
    /** Send this many body bytes of the next response, then block until [release] (a stalled connection). */
    val stallNext=AtomicReference<Int?>(null)
    val release=CountDownLatch(1)
    @Volatile var status:Int?=null
    private val server=HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(),0),0)
    val base:String get()="http://127.0.0.1:${server.address.port}"

    init {
        server.executor=Executors.newCachedThreadPool { r->Thread(r).apply { isDaemon=true } }
        server.createContext("/redirect") { ex->
            requests.add(Request(ex.requestHeaders.getFirst("Range"),ex.requestHeaders.getFirst("If-Range"),"/redirect"))
            ex.responseHeaders.add("Location","/model.onnx")
            ex.sendResponseHeaders(302,-1);ex.close()
        }
        server.createContext("/model.onnx",::serve)
        server.start()
    }

    private fun serve(ex:HttpExchange) {
        val range=ex.requestHeaders.getFirst("Range");val ifRange=ex.requestHeaders.getFirst("If-Range")
        requests.add(Request(range,ifRange,"/model.onnx"))
        try {
            status?.let { ex.sendResponseHeaders(it,-1);return }
            var start=0;var code=200
            if(honorRange && range!=null && (ifRange==null || ifRange==etag)) {
                val s=Regex("bytes=(\\d+)-").matchEntire(range)!!.groupValues[1].toInt()
                if(s>=content.size) { ex.sendResponseHeaders(416,-1);return }
                start=s;code=206
                ex.responseHeaders.add("Content-Range","bytes $s-${content.size-1}/${content.size}")
            }
            etag?.let { ex.responseHeaders.add("ETag",it) }
            val body=content.copyOfRange(start,content.size)
            ex.sendResponseHeaders(code,body.size.toLong())
            val out=ex.responseBody
            val abort=abortNext.getAndSet(null);val stall=stallNext.getAndSet(null)
            when {
                abort!=null -> { out.write(body,0,minOf(abort,body.size));out.flush() }
                stall!=null -> { out.write(body,0,minOf(stall,body.size));out.flush();release.await() }
                chunkDelayMs>0 -> { for(i in body.indices step 10_000) {
                    out.write(body,i,minOf(10_000,body.size-i));out.flush();Thread.sleep(chunkDelayMs) } }
                else -> out.write(body)
            }
        } catch(_:IOException) {} finally { try { ex.close() } catch(_:IOException) {} }
    }

    fun stop() { release.countDown();server.stop(0) }
}

private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

class GraphDownloadTest {
    private val content=ByteArray(300_000) { (it*31+7).toByte() }
    private lateinit var dir:File
    private lateinit var server:FixtureServer
    private val destination get()=File(dir,"model.onnx")
    private val part get()=File(dir,"model.onnx.part")
    private val meta get()=File(dir,"model.onnx.part.meta")

    @BeforeTest fun setUp() { dir=Files.createTempDirectory("ee-download").toFile();server=FixtureServer(content) }
    @AfterTest fun tearDown() { server.stop();dir.deleteRecursively() }

    private fun download(path:String="/model.onnx",sha256:String=sha(content),maxBytes:Long=10_000_000,
                         transfer:(TransferProgress)->Unit={},checkpoint:()->Unit={}) =
        downloadVerifiedGraphResumable(server.base+path,destination,sha256,maxBytes,"Fixture",transfer,checkpoint,requireHttps=false)

    private fun assertInstalledCleanly() {
        assertContentEquals(content,destination.readBytes())
        assertFalse(part.exists(),"partial file left behind");assertFalse(meta.exists(),"resume record left behind")
    }

    @Test fun freshDownloadVerifiesAndInstallsWithProgress() {
        val seen=mutableListOf<TransferProgress>()
        download(transfer={ seen.add(it) })
        assertInstalledCleanly()
        assertEquals(1,server.requests.size);assertNull(server.requests[0].range)
        assertEquals(content.size.toLong(),seen.last().completed);assertEquals(content.size.toLong(),seen.last().total)
    }

    @Test fun interruptedDownloadResumesWithRangeAndIfRange() {
        server.abortNext.set(120_000)
        val failure=assertFailsWith<IOException> { download("/redirect") }
        assertTrue(failure.message!!.contains("resume",ignoreCase=true),failure.message)
        assertTrue(part.length() in 1 until content.size.toLong(),"a partial file must be kept, was ${part.length()}")
        assertTrue(meta.isFile)
        assertFalse(destination.exists())
        val kept=part.length()
        val seen=mutableListOf<TransferProgress>()
        download("/redirect",transfer={ seen.add(it) })
        assertInstalledCleanly()
        val resume=server.requests.last { it.path=="/model.onnx" }
        assertEquals("bytes=$kept-",resume.range);assertEquals("\"v1\"",resume.ifRange)
        assertEquals(kept,seen.first().completed,"progress must include the resumed prefix")
        assertEquals(content.size.toLong(),seen.last().completed)
    }

    @Test fun serverThatIgnoresRangeRestartsFromZero() {
        server.abortNext.set(50_000)
        assertFailsWith<IOException> { download() }
        server.honorRange=false
        download()
        assertInstalledCleanly()
        assertNotNull(server.requests.last().range,"the resume was attempted")
    }

    @Test fun changedValidatorRestartsFromZero() {
        server.abortNext.set(50_000)
        assertFailsWith<IOException> { download() }
        server.etag="\"v2\""   // If-Range no longer matches, so the server sends the whole file with 200
        download()
        assertInstalledCleanly()
    }

    @Test fun partialLongerThanTheFileGets416AndRestarts() {
        part.writeBytes(ByteArray(content.size+100))
        meta.writeText(listOf(server.base+"/model.onnx","\"v1\"",content.size).joinToString("\n"))
        download()
        assertInstalledCleanly()
        assertEquals(2,server.requests.size);assertNull(server.requests[1].range)
    }

    @Test fun corruptResumedPrefixIsDiscardedAndRetriedOnceFromZero() {
        part.writeBytes(ByteArray(50_000) { 9 })    // wrong bytes behind a matching validator
        meta.writeText(listOf(server.base+"/model.onnx","\"v1\"",content.size).joinToString("\n"))
        download()
        assertInstalledCleanly()
        assertEquals("bytes=50000-",server.requests[0].range)
        assertNull(server.requests[1].range)
    }

    @Test fun recordForAnotherSourceIsNotResumed() {
        part.writeBytes(ByteArray(50_000) { 9 })
        meta.writeText(listOf("http://elsewhere.invalid/model.onnx","\"v1\"",content.size).joinToString("\n"))
        download()
        assertInstalledCleanly()
        assertEquals(1,server.requests.size);assertNull(server.requests[0].range)
    }

    @Test fun wrongContentIsRejectedAndLeavesNothingAndKeepsTheInstalledModel() {
        destination.writeText("previous")
        val failure=assertFailsWith<IllegalArgumentException> { download(sha256=sha(byteArrayOf(1))) }
        assertTrue(failure.message!!.contains("checksum mismatch"),failure.message)
        assertEquals("previous",destination.readText())
        assertFalse(part.exists());assertFalse(meta.exists())
    }

    @Test fun sizeCapIsEnforced() {
        val failure=assertFailsWith<IllegalArgumentException> { download(maxBytes=1000) }
        assertTrue(failure.message!!.contains("size limit"),failure.message)
        assertFalse(part.exists());assertFalse(destination.exists())
    }

    @Test fun httpErrorIsReported() {
        server.status=404
        val failure=assertFailsWith<IllegalStateException> { download() }
        assertTrue(failure.message!!.contains("HTTP 404"),failure.message)
    }

    @Test fun plainHttpIsRefusedByDefault() {
        val failure=assertFailsWith<IllegalArgumentException> {
            downloadVerifiedGraphResumable(server.base+"/model.onnx",destination,sha(content),1_000_000,"Fixture")
        }
        assertTrue(failure.message!!.contains("Insecure"),failure.message)
        assertTrue(server.requests.isEmpty())
    }

    @Test fun cancellationBetweenBlocksKeepsThePartialForResuming() {
        server.chunkDelayMs=30
        val failure=assertFailsWith<CancellationException> {
            download(checkpoint={ if(part.length()>=30_000) throw CancellationException("cancelled") })
        }
        assertEquals("cancelled",failure.message)
        assertTrue(part.length() in 30_000 until content.size.toLong(),"partial ${part.length()}")
        assertTrue(meta.isFile);assertFalse(destination.exists())
        server.chunkDelayMs=0
        download()
        assertInstalledCleanly()
        assertNotNull(server.requests.last().range)
    }

    /** A blocked read ignores checkpoints and the 60 s read timeout; cancellation must close the socket. */
    @Test fun cancellationDuringAStalledReadClosesTheConnectionPromptly() {
        server.stallNext.set(1000)
        val cancelled=java.util.concurrent.atomic.AtomicBoolean(false)
        Thread { Thread.sleep(500);cancelled.set(true) }.apply { isDaemon=true;start() }
        val started=System.nanoTime()
        assertFailsWith<CancellationException> { download(checkpoint={ if(cancelled.get()) throw CancellationException("cancelled") }) }
        val seconds=(System.nanoTime()-started)/1e9
        assertTrue(seconds<8.0,"cancellation took $seconds s; the blocked read was not interrupted")
        assertTrue(part.length()<content.size,"partial ${part.length()}")
    }

    @Test fun contentRangeParsing() {
        assertEquals(Triple(100L,999L,1000L),parseContentRange("bytes 100-999/1000"))
        assertEquals(Triple(0L,9L,null),parseContentRange("bytes 0-9/*"))
        for(bad in listOf(null,"","bytes */1000","bytes 5-1/10","items 0-1/2","bytes 1-2")) assertNull(parseContentRange(bad),bad)
    }

    @Test fun nonResumableDownloaderHonoursCancellationAndStalls() {
        server.stallNext.set(1000)
        val cancelled=java.util.concurrent.atomic.AtomicBoolean(false)
        Thread { Thread.sleep(400);cancelled.set(true) }.apply { isDaemon=true;start() }
        val started=System.nanoTime()
        assertFailsWith<CancellationException> {
            downloadVerifiedGraph(server.base+"/model.onnx",checkpoint={ if(cancelled.get()) throw CancellationException("x") },requireHttps=false) { input->
                input.readAllBytes()
            }
        }
        assertTrue((System.nanoTime()-started)/1e9<8.0)
    }
}
