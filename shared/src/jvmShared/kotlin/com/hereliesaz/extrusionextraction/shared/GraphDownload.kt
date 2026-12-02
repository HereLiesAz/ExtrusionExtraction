package com.hereliesaz.extrusionextraction.shared

import ai.onnxruntime.OrtSession
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import javax.net.ssl.SSLException

private val redirectStatuses=setOf(301,302,303,307,308)
private val graphDownloadLock=Any()

/** Readable text for the connection failures a person can act on; anything else is returned unchanged. */
internal fun friendlyNetworkError(e:IOException,host:String):IOException = when(e) {
    is UnknownHostException -> IOException("Cannot resolve model host $host. Check your internet connection or import the downloaded file.",e)
    is ConnectException -> IOException("Cannot connect to model host $host. Check your connection or import the file.",e)
    is SocketTimeoutException -> IOException("Connection to model host $host timed out. Retry or import the file.",e)
    is SSLException -> IOException("Secure connection to model host $host failed. Check your connection or import the file.",e)
    else -> e
}

/** Open [source] following at most eight redirects by hand, each of which must be https ([requireHttps]
 * false admits plain http for local tests only). With [offset] a `Range: bytes=offset-` request guarded by
 * `If-Range: validator` is sent on every hop. The response status has been read; the caller owns the connection.
 */
internal fun openGraphConnection(source:String,requireHttps:Boolean,guard:ConnectionGuard,offset:Long?,validator:String?):HttpURLConnection {
    var url=URI(source).toURL()
    for(hop in 0 until 8) {
        require(url.protocol=="https" || (!requireHttps && url.protocol=="http")) { "Insecure model redirect rejected." }
        val connection=url.openConnection() as HttpURLConnection
        guard.attach(connection)
        try {
            connection.instanceFollowRedirects=false
            connection.connectTimeout=20_000
            connection.readTimeout=60_000
            connection.setRequestProperty("Accept-Encoding","identity")
            if(offset!=null && validator!=null) {
                connection.setRequestProperty("Range","bytes=$offset-")
                connection.setRequestProperty("If-Range",validator)
            }
            val status=connection.responseCode
            if(status in redirectStatuses) {
                val next=URI(url.toString()).resolve(connection.getHeaderField("Location")
                    ?: error("Missing download redirect.")).toURL()
                connection.disconnect()
                url=next
                continue
            }
            return connection
        } catch(e:IOException) {
            connection.disconnect()
            guard.throwIfTripped()
            throw friendlyNetworkError(e,url.host)
        } catch(e:Throwable) {
            connection.disconnect()
            throw e
        }
    }
    error("Too many model download redirects.")
}

private class ResumeState(val offset:Long,val validator:String)

/** A partial download is resumable only if its record names this source and a validator, and the file is shorter than the cap. */
private fun resumeState(source:String,part:File,meta:File,maxBytes:Long):ResumeState? {
    if(!part.isFile || !meta.isFile) return null
    val lines=try { meta.readLines() } catch(_:IOException) { return null }
    if(lines.size<3 || lines[0]!=source || lines[1].isBlank()) return null
    val offset=part.length()
    return if(offset in 1 until maxBytes) ResumeState(offset,lines[1]) else null
}

/** Parse `bytes start-end/total` (total may be `*`); null when malformed. */
internal fun parseContentRange(header:String?):Triple<Long,Long,Long?>? {
    val match=Regex("""bytes (\d+)-(\d+)/(\d+|\*)""").matchEntire(header?.trim() ?: return null) ?: return null
    val start=match.groupValues[1].toLongOrNull() ?: return null
    val end=match.groupValues[2].toLongOrNull() ?: return null
    if(end<start) return null
    return Triple(start,end,match.groupValues[3].toLongOrNull())
}

/** Download [source] into `<destination>.part`, resuming a previous partial when the server allows it, verify the
 * complete file against [sha256] and atomically install it at [destination] (after [validate], if given).
 *
 * Resume: an interrupted transfer keeps the partial file and a `.part.meta` record (source, strong ETag or
 * Last-Modified, length). The next call asks for the remaining bytes with `Range` and `If-Range`. A server that
 * ignores Range (answers 200), a changed validator, a 416 or a mismatching Content-Range all restart from zero. If
 * a resumed file fails its digest the partial is discarded and the download runs once more from zero; a fresh
 * download that fails its digest is an error and leaves nothing behind. Cancellation (a throwing [checkpoint])
 * or a network failure keeps the partial for resuming.
 */
internal fun downloadVerifiedGraphResumable(source:String,destination:File,sha256:String,maxBytes:Long,label:String,
                                            transfer:(TransferProgress)->Unit={},checkpoint:()->Unit={},
                                            requireHttps:Boolean=true,validate:((OrtSession)->Unit)?=null) {
    synchronized(graphDownloadLock) {
        val folder=destination.absoluteFile.parentFile
        folder.mkdirs()
        val part=File(folder,destination.name+".part")
        val meta=File(folder,destination.name+".part.meta")
        var allowResume=true
        for(attempt in 0..1) {
            val resumed=ConnectionGuard(label,null,checkpoint).use { guard ->
                guard.run { fetchGraph(source,part,meta,label,maxBytes,transfer,guard,requireHttps,allowResume) }
            }
            if(sha256Of(part,checkpoint)==sha256) {
                try { publishVerifiedGraph(part,destination,validate) }
                catch(e:Exception) { part.delete();meta.delete();throw e }
                meta.delete()
                return
            }
            part.delete();meta.delete()
            require(resumed) { "Model checksum mismatch. Use the pinned graph." }
            allowResume=false
        }
    }
}

/** One fetch into [part]. Returns whether it continued an earlier partial file. */
private fun fetchGraph(source:String,part:File,meta:File,label:String,maxBytes:Long,transfer:(TransferProgress)->Unit,
                       guard:ConnectionGuard,requireHttps:Boolean,allowResume:Boolean):Boolean {
    var resume=allowResume
    while(true) {
        val state=if(resume) resumeState(source,part,meta,maxBytes) else null
        if(state==null) guard.guarded { part.delete();meta.delete() }
        val offset=state?.offset ?: 0L
        guard.check()
        val connection=openGraphConnection(source,requireHttps,guard,state?.offset,state?.validator)
        try {
            val status=connection.responseCode
            if(status==416 && state!=null) { resume=false;continue }
            val resumed:Boolean
            val total:Long?
            if(status==206 && state!=null) {
                val range=parseContentRange(connection.getHeaderField("Content-Range"))
                if(range==null || range.first!=offset) { resume=false;continue }
                resumed=true;total=range.third
            } else if(status==200) {
                resumed=false;total=connection.contentLengthLong.takeIf { it>0 }
            } else throw IllegalStateException("Model download failed: HTTP $status")
            if(total!=null) require(total<=maxBytes) { "ONNX graph exceeds size limit." }
            val validator=connection.getHeaderField("ETag")?.takeIf { it.isNotBlank() && !it.startsWith("W/") }
                ?: connection.getHeaderField("Last-Modified")?.takeIf { it.isNotBlank() } ?: state?.validator
            // Record how to resume before any byte is written, so a failure at any point can continue later.
            guard.guarded {
                if(validator!=null) meta.writeText(listOf(source,validator,total ?: -1L).joinToString("\n"))
                else meta.delete()
            }
            var done=if(resumed) offset else 0L
            var reported=done
            guard.guarded { transfer(TransferProgress(label,done,total)) }
            try {
                guard.guarded { FileOutputStream(part,resumed) }.use { out ->
                    connection.inputStream.use { input ->
                        val buffer=ByteArray(64*1024)
                        while(true) {
                            guard.check()
                            val n=input.read(buffer)
                            if(n<0) break
                            done+=n
                            require(done<=maxBytes) { "ONNX graph exceeds size limit." }
                            guard.guarded {
                                out.write(buffer,0,n)
                                if(done-reported>=1024*1024) { transfer(TransferProgress(label,done,total));reported=done }
                            }
                        }
                    }
                }
            } catch(e:IOException) {
                guard.throwIfTripped()
                throw friendlyNetworkError(e,connection.url.host).let {
                    if(it===e) IOException((e.message ?: e.javaClass.simpleName)+". Run the download again to resume.",e) else it
                }
            } catch(e:IllegalArgumentException) {
                guard.guarded { part.delete();meta.delete() }
                throw e
            }
            guard.guarded { transfer(TransferProgress(label,done,total)) }
            if(done==0L) { guard.guarded { part.delete();meta.delete() };throw IllegalArgumentException("Empty model.") }
            if(total!=null && done!=total) throw IOException("Download interrupted at $done of $total bytes. Run it again to resume.")
            return resumed
        } finally { connection.disconnect() }
    }
}
