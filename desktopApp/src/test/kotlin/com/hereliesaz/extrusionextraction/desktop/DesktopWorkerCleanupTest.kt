package com.hereliesaz.extrusionextraction.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.*

/** Exchange-folder lifecycle for the local reconstruction worker. */
class DesktopWorkerCleanupTest {
    private lateinit var root:File
    @BeforeTest fun setUp() { root=Files.createTempDirectory("ee-worker-cleanup").toFile() }
    @AfterTest fun tearDown() { root.deleteRecursively() }

    private fun sleeper(dir:File):Process {
        val source=File(root,"Sleep.java").also { it.writeText("public class Sleep{public static void main(String[] a)throws Exception{Thread.sleep(120000);}}") }
        val java=File(System.getProperty("java.home"),"bin/java").path
        return ProcessBuilder(java,source.path).redirectErrorStream(true).redirectOutput(File(root,"sleeper.log")).start()
    }

    /** The shutdown hook used to destroy the child only, leaving the user's reference pixels in the temp folder. */
    @Test fun shutdownHookStopsTheChildAndDeletesTheExchangeFolder() {
        val dir=createPrivateWorkFolder(root,"ee-reconstruction-")
        File(dir,"references").writeBytes(ByteArray(100))
        File(dir,"result-0").writeBytes(ByteArray(100))
        val process=sleeper(dir)
        val worker=LocalWorker(dir,process)
        try {
            assertTrue(process.isAlive)
            worker.shutdownCleanup()
            assertFalse(process.isAlive,"child still running")
            assertFalse(dir.exists(),"exchange folder survived shutdown")
        } finally { worker.close();process.destroyForcibly() }
    }

    @Test fun aResumableDownloadFolderIsNotDeletedByTheHook() {
        val dir=File(root,".ee-acquire-download-da3.onnx").also { it.mkdirs() }
        File(dir,"graph.onnx.part").writeBytes(ByteArray(100))
        val process=sleeper(dir)
        val worker=LocalWorker(dir,process,deleteDir=false)
        try {
            worker.shutdownCleanup()
            assertFalse(process.isAlive)
            assertTrue(File(dir,"graph.onnx.part").isFile,"the resumable partial must survive")
        } finally { worker.close();process.destroyForcibly() }
    }

    @Test fun workFoldersAreOwnerOnlyAndRecordTheirOwner() {
        val dir=createPrivateWorkFolder(root,".ee-acquire-")
        assertEquals("rwx------",PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.toPath())))
        assertEquals(ProcessHandle.current().pid().toString(),File(dir,"owner").readText())
        assertTrue(ownedByLiveProcess(dir))
        File(dir,"owner").writeText("999999999")
        assertFalse(ownedByLiveProcess(dir),"a dead owner must not protect a folder")
        File(dir,"owner").delete()
        assertFalse(ownedByLiveProcess(dir))
    }

    @Test fun reusedDownloadFolderKeepsItsPartialButLosesStaleControlFiles() {
        val dir=File(root,"stage").also { it.mkdirs() }
        for(name in listOf("progress","worker.log","owner","result-0","error-0","request-1")) File(dir,name).writeText("x")
        File(dir,"graph.onnx.part").writeText("partial");File(dir,"graph.onnx.part.meta").writeText("meta")
        clearWorkerControlFiles(dir)
        assertEquals(setOf("graph.onnx.part","graph.onnx.part.meta"),dir.list()!!.toSet())
    }

    @Test fun startupSweepRemovesStaleFoldersButSparesALiveOwner() {
        val models=File(root,"models").also { it.mkdirs() }
        val stale=File(models,"skintokens-1234").also { it.mkdirs() }
        File(stale,"x").writeText("x")
        val liveOwned=File(models,".ee-acquire-77").also { it.mkdirs() }
        File(liveOwned,"owner").writeText(ProcessHandle.current().pid().toString())
        for(f in listOf(stale,File(stale,"x"),liveOwned,File(liveOwned,"owner"))) f.setLastModified(1)
        sweepDesktopTemporaryFiles(models,once=false,tempDir=File(root,"tmp"))
        assertFalse(stale.exists());assertTrue(liveOwned.exists())
    }
}
