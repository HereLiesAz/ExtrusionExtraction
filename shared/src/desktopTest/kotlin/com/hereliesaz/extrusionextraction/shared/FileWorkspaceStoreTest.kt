package com.hereliesaz.extrusionextraction.shared

import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileWorkspaceStoreTest {
    private fun image(name:String,seed:Int,masked:Boolean=false)=
        ViewImage(name,IntArray(IMAGE_SIZE*IMAGE_SIZE){ i -> (0xff shl 24) or ((i*seed) and 0xffffff) },
            ReferenceBounds(10,20,IMAGE_SIZE-30,IMAGE_SIZE-40),masked,true)
    private fun model()=GeneratedModel(Mesh(listOf(Vec3(-1f,-1f,0f),Vec3(1f,-1f,0f),Vec3(0f,1f,0f)),
        List(3){ Vec3(.5f,.5f,.5f) },intArrayOf(0,1,2)),null,null,
        writeGlb(Mesh(listOf(Vec3(-1f,-1f,0f),Vec3(1f,-1f,0f),Vec3(0f,1f,0f)),List(3){ Vec3(.5f,.5f,.5f) },intArrayOf(0,1,2)),null,null))
    private fun snapshot(stale:Boolean=true)=WorkspaceSnapshot(listOf(image("front",7,true),image("left",13),image("back",31),image("right",57)),
        2,72,false,.4f,mapOf(RigMode.NONE to model()),RigMode.NONE,false,stale)
    private fun temp()=Files.createTempDirectory("ee-store").toFile().let { File(it,"workspace.eew") }

    @Test fun roundTripsPhotographsSettingsAndModel() = runBlocking {
        val store=FileWorkspaceStore(temp())
        val original=snapshot()
        store.save(original)
        val back=assertNotNull(store.load())
        assertEquals(original.images.size,back.images.size)
        for((a,b) in original.images.zip(back.images)) {
            assertEquals(a.name,b.name); assertContentEquals(a.argb,b.argb)
            assertEquals(a.sourceBounds,b.sourceBounds); assertEquals(a.sourceMask,b.sourceMask); assertEquals(a.croppedForeground,b.croppedForeground)
        }
        assertEquals(2,back.selected); assertEquals(72,back.detailCells); assertFalse(back.outlineSubject)
        assertEquals(.4f,back.smoothing); assertTrue(back.stale); assertEquals(RigMode.NONE,back.activeVariant)
        assertContentEquals(original.variants.getValue(RigMode.NONE).glb,back.variants.getValue(RigMode.NONE).glb)
    }

    @Test fun nothingToKeepRemovesTheFile() = runBlocking {
        val file=temp(); val store=FileWorkspaceStore(file)
        store.save(snapshot()); assertTrue(file.isFile)
        store.save(WorkspaceSnapshot(emptyList(),0,48,true,0f,emptyMap(),RigMode.NONE,false,false))
        assertFalse(file.exists()); assertNull(store.load())
    }

    @Test fun aMissingFileIsNoSnapshot() = runBlocking { assertNull(FileWorkspaceStore(temp()).load()) }

    @Test fun aCorruptFileIsDroppedNotCrashed() = runBlocking {
        val file=temp(); val store=FileWorkspaceStore(file)
        store.save(snapshot())
        file.writeBytes(file.readBytes().copyOf(200))          // truncated mid-image
        assertNull(store.load()); assertFalse(file.exists(),"a corrupt snapshot is deleted so it cannot fail every launch")
        file.writeBytes(ByteArray(64){ it.toByte() })
        assertNull(store.load())
    }

    @Test fun hostileCountsAreRefusedBeforeAllocation() = runBlocking {
        val file=temp()
        val out=java.io.DataOutputStream(file.outputStream())
        out.writeInt(0x45455731);out.writeInt(0);out.writeInt(72);out.writeBoolean(true);out.writeFloat(0f)
        out.writeInt(0);out.writeBoolean(false);out.writeBoolean(false);out.writeInt(Int.MAX_VALUE);out.close()
        assertNull(FileWorkspaceStore(file).load())
    }

    @Test fun savingNeverLeavesAHalfWrittenFileBehind() = runBlocking {
        val file=temp(); val store=FileWorkspaceStore(file)
        store.save(snapshot()); store.save(snapshot(stale=false))
        assertFalse(File(file.absolutePath+".tmp").exists())
        assertFalse(assertNotNull(store.load()).stale)
    }
}
