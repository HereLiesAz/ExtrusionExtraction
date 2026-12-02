package com.hereliesaz.extrusionextraction.shared

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.*

class TempSweepTest {
    private val now=1_800_000_000_000L
    private val old=now-2*STALE_TEMP_MILLIS
    private lateinit var models:File
    private lateinit var temp:File

    @BeforeTest fun setUp() {
        models=Files.createTempDirectory("ee-sweep-models").toFile();temp=Files.createTempDirectory("ee-sweep-tmp").toFile()
        resetSweepOnce()
    }
    @AfterTest fun tearDown() { models.deleteRecursively();temp.deleteRecursively();resetSweepOnce() }

    private fun file(dir:File,name:String,ageMillis:Long,bytes:Int=10)=File(dir,name).also {
        it.writeBytes(ByteArray(bytes));it.setLastModified(now-ageMillis)
    }
    private fun folder(dir:File,name:String,ageMillis:Long,withChild:Boolean=true)=File(dir,name).also { d->
        d.mkdirs()
        if(withChild) File(d,"data").also { it.writeBytes(ByteArray(10));it.setLastModified(now-ageMillis) }
        d.setLastModified(now-ageMillis)
    }
    private val hour=STALE_TEMP_MILLIS

    @Test fun removesStaleTemporaryDataAndKeepsEverythingElse() {
        val stalePart=file(models,"model-123456.part",2*hour,5000)
        val freshPart=file(models,"model-777.part",hour/2)
        val staleStaging=folder(models,"skintokens-98765",3*hour)
        val staleBackup=folder(models,"skintokens-backup-4242",3*hour)
        val staleAcquire=folder(models,".ee-acquire-555",3*hour)
        val staleWork=folder(temp,"ee-reconstruction-31337",3*hour)
        val freshWork=folder(temp,"ee-reconstruction-31338",hour/10)
        // Never matched: the installed models and bundle, even when ancient, and unrelated names.
        val bundle=folder(models,"skintokens-f16",400*24*hour)
        val da3=file(models,"da3.onnx",400*24*hour)
        val seg=file(models,"u2netp.onnx",400*24*hour)
        val unrelated=file(models,"notes.txt",400*24*hour)
        val lookalike=file(models,"model-final.part",400*24*hour)
        val otherTemp=folder(temp,"somebody-elses-dir",400*24*hour)
        val report=sweepStaleTemporaryFiles(models,temp,now)
        for(gone in listOf(stalePart,staleStaging,staleBackup,staleAcquire,staleWork)) assertFalse(gone.exists(),gone.name)
        for(kept in listOf(freshPart,freshWork,bundle,da3,seg,unrelated,lookalike,otherTemp)) assertTrue(kept.exists(),kept.name)
        assertEquals(5,report.removed.size);assertTrue(report.failed.isEmpty())
    }

    @Test fun aFolderWithRecentActivityInsideIsNotStaleEvenIfItsOwnTimestampIsOld() {
        val live=folder(temp,"ee-reconstruction-1",3*hour)
        File(live,"progress").also { it.writeBytes(ByteArray(1));it.setLastModified(now-hour/20) }
        live.setLastModified(now-3*hour)
        sweepStaleTemporaryFiles(models,temp,now)
        assertTrue(live.exists())
    }

    @Test fun keepPredicateSparesAFolderOwnedByALiveProcess() {
        val live=folder(temp,"ee-reconstruction-2",3*hour)
        val dead=folder(temp,"ee-reconstruction-3",3*hour)
        val report=sweepStaleTemporaryFiles(models,temp,now,keep={ it.name=="ee-reconstruction-2" })
        assertTrue(live.exists());assertFalse(dead.exists());assertEquals(1,report.removed.size)
    }

    @Test fun resumablePartialsSurviveAnHourButNotAWeek() {
        val dayOld=file(models,"da3.onnx.part",24*hour);val dayMeta=file(models,"da3.onnx.part.meta",24*hour)
        val weekOld=file(models,"u2netp.onnx.part",8*24*hour);val weekMeta=file(models,"u2netp.onnx.part.meta",8*24*hour)
        val dayDir=folder(models,".ee-acquire-download-da3.onnx",24*hour)
        val weekDir=folder(models,".ee-acquire-download-u2netp.onnx",8*24*hour)
        sweepStaleTemporaryFiles(models,temp,now)
        assertTrue(dayOld.exists() && dayMeta.exists() && dayDir.exists())
        assertFalse(weekOld.exists() || weekMeta.exists() || weekDir.exists())
    }

    @Test fun aSymbolicLinkIsRemovedNeverFollowed() {
        val outside=Files.createTempDirectory("ee-sweep-outside").toFile()
        try {
            val precious=file(outside,"precious.bin",3*hour)
            outside.setLastModified(now-3*hour)
            val link=File(models,"skintokens-5150")
            try { Files.createSymbolicLink(link.toPath(),outside.toPath()) } catch(e:Exception) { return }   // no symlink support
            sweepStaleTemporaryFiles(models,temp,now)
            assertFalse(Files.exists(link.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS),"the link itself must go")
            assertTrue(precious.exists(),"the link's target must be left alone")
        } finally { outside.deleteRecursively() }
    }

    @Test fun aFileWhereAFolderIsExpectedIsIgnored() {
        val impostor=file(models,"skintokens-99",3*hour)
        sweepStaleTemporaryFiles(models,temp,now)
        assertTrue(impostor.exists())
    }

    @Test fun missingFoldersAreFine() {
        val report=sweepStaleTemporaryFiles(File(models,"nope"),null,now)
        assertTrue(report.removed.isEmpty() && report.failed.isEmpty())
        sweepStaleTemporaryFiles(null,null,now)
    }

    @Test fun onceMeansOncePerProcess() {
        val stale=folder(temp,"ee-reconstruction-8",3*hour)
        stale.setLastModified(1);File(stale,"data").setLastModified(1)
        assertNotNull(sweepStaleTemporaryFilesOnce(models,temp))
        assertFalse(stale.exists())
        val another=folder(temp,"ee-reconstruction-9",3*hour)
        another.setLastModified(1);File(another,"data").setLastModified(1)
        assertNull(sweepStaleTemporaryFilesOnce(models,temp))
        assertTrue(another.exists())
    }

    @Test fun workFoldersAreOwnerOnly() {
        val dir=Files.createTempDirectory("ee-perm").toFile()
        try {
            Files.setPosixFilePermissions(dir.toPath(),PosixFilePermissions.fromString("rwxr-xr-x"))
            assertTrue(restrictToOwner(dir))
            assertEquals("rwx------",PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.toPath())))
            // The portable fallback used where POSIX permissions are unavailable (for example Windows).
            Files.setPosixFilePermissions(dir.toPath(),PosixFilePermissions.fromString("rwxrwxrwx"))
            assertTrue(restrictToOwnerBestEffort(dir))
            assertEquals("rwx------",PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.toPath())))
        } finally { dir.deleteRecursively() }
    }
}
