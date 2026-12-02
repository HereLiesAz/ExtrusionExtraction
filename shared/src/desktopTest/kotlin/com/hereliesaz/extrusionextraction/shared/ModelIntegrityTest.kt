package com.hereliesaz.extrusionextraction.shared

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** The models folder is user-writable, so load-time verification must catch a modified file. */
class ModelIntegrityTest {
    private val abc="ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private lateinit var dir:File

    @BeforeTest fun setUp() { dir=Files.createTempDirectory("ee-integrity").toFile();forgetVerifiedModels() }
    @AfterTest fun tearDown() { dir.deleteRecursively();forgetVerifiedModels() }

    private fun file(text:String,name:String="model.onnx")=File(dir,name).also { it.writeText(text) }

    @Test fun matchingFilePasses() = verifyInstalledModel(file("abc"),abc,"Fixture")

    @Test fun tamperedSameSizeFileIsRejectedWithARecoveryMessage() {
        val f=file("abd")
        val failure=assertFailsWith<ModelChecksumException> { verifyInstalledModel(f,abc,"Fixture") }
        assertTrue(failure.message!!.contains("checksum mismatch") && failure.message!!.contains("again"),failure.message)
        assertTrue(failure.message!!.contains("model.onnx"))
    }

    @Test fun editAfterAVerifiedLoadIsCaughtOnTheNextLoad() {
        val f=file("abc")
        verifyInstalledModel(f,abc,"Fixture")
        f.writeText("abd")                  // same size, different content
        f.setLastModified(f.lastModified()+5_000)
        assertFailsWith<ModelChecksumException> { verifyInstalledModel(f,abc,"Fixture") }
        // A failed check also drops the stale cache entry, so restoring the bytes verifies again.
        f.writeText("abc");f.setLastModified(f.lastModified()+5_000)
        verifyInstalledModel(f,abc,"Fixture")
    }

    @Test fun sizeChangeIsCaught() {
        val f=file("abc")
        verifyInstalledModel(f,abc,"Fixture")
        f.writeText("abcd")
        assertFailsWith<ModelChecksumException> { verifyInstalledModel(f,abc,"Fixture") }
    }

    @Test fun repeatLoadOfAnUnchangedFileDoesNotReadItAgain() {
        val f=file("abc")
        var reads=0
        verifyInstalledModel(f,abc,"Fixture") { reads++ }
        assertTrue(reads>0,"First load must hash the file.")
        val first=reads
        verifyInstalledModel(f,abc,"Fixture") { reads++ }
        assertEquals(first,reads,"An unchanged (size, mtime) file must come from the cache.")
        // A different pinned digest is never satisfied by an entry made for another one.
        assertFailsWith<ModelChecksumException> { verifyInstalledModel(f,"0".repeat(64),"Fixture") }
    }

    @Test fun missingFileIsReportedAsNotInstalled() {
        val failure=assertFailsWith<ModelChecksumException> { verifyInstalledModel(File(dir,"none"),abc,"Fixture") }
        assertTrue(failure.message!!.contains("not installed"))
    }

    @Test fun cancellationDuringHashPropagates() {
        val f=file("abc")
        assertFailsWith<IllegalStateException> { verifyInstalledModel(f,abc,"Fixture") { error("cancel") } }
    }

    private val opaque=List(VIEW_COUNT) { ViewImage("r$it",IntArray(IMAGE_SIZE*IMAGE_SIZE) { 0xff336699.toInt() }) }

    /** Without load-time verification the fake file reached ONNX Runtime and failed there instead. */
    @Test fun generationRefusesATamperedDepthModelBeforeOnnxOpensIt() {
        val fake=file("not the pinned graph")
        val failure=assertFailsWith<ModelChecksumException> {
            runBlocking { generateLocal(fake,opaque,48,false) { } }
        }
        assertTrue(failure.message!!.contains("DA3"),failure.message)
    }

    @Test fun foregroundStageRefusesATamperedSegmentationModel() {
        val fake=file("not the pinned graph","u2netp.onnx")
        assertTrue(opaque.none(::hasForegroundMask))
        val failure=assertFailsWith<ModelChecksumException> {
            runBlocking { segmentForeground(fake,opaque,OnnxDevice.CPU) { } }
        }
        assertTrue(failure.message!!.contains("Foreground"),failure.message)
    }
}
