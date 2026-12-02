package com.hereliesaz.extrusionextraction.shared

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

private const val STORE_MAGIC=0x45455731 // ASCII EEW1
private const val MAX_STORE_VARIANTS=3
private const val MAX_PACKET_BYTES=256L*1024*1024

/** Keeps the workspace on disk so a killed process comes back to the same photographs and model.
 *
 * Written to a sibling temp file and moved over the old one atomically, so a crash mid-write leaves the previous
 * snapshot intact. Reads are bounded and treat anything unexpected as "no snapshot": a corrupt file is deleted rather
 * than allowed to crash the app on every launch. Reference photographs are deflated; model variants reuse the
 * private model packet (GLB-verified on read).
 */
class FileWorkspaceStore(private val file:File):WorkspaceStore {
    override suspend fun save(snapshot:WorkspaceSnapshot) = withContext(Dispatchers.IO) {
        if(snapshot.images.isEmpty() && snapshot.variants.isEmpty()) { file.delete();return@withContext }
        file.absoluteFile.parentFile?.mkdirs()
        val temp=File(file.absolutePath+".tmp")
        DataOutputStream(temp.outputStream().buffered()).use { out -> writeSnapshot(out,snapshot) }
        Files.move(temp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
        Unit
    }

    override suspend fun load():WorkspaceSnapshot? = withContext(Dispatchers.IO) {
        if(!file.isFile) return@withContext null
        try { DataInputStream(file.inputStream().buffered()).use(::readSnapshot) }
        catch(e:Exception) { file.delete();null }
    }
}

internal fun writeSnapshot(out:DataOutputStream,s:WorkspaceSnapshot) {
    out.writeInt(STORE_MAGIC)
    out.writeInt(s.selected);out.writeInt(s.detailCells);out.writeBoolean(s.outlineSubject);out.writeFloat(s.smoothing)
    out.writeInt(s.activeVariant.ordinal);out.writeBoolean(s.colabSource);out.writeBoolean(s.stale)
    out.writeInt(s.images.size)
    for(image in s.images) {
        out.writeUTF(image.name)
        val b=image.sourceBounds
        out.writeInt(b.left);out.writeInt(b.top);out.writeInt(b.right);out.writeInt(b.bottom)
        out.writeBoolean(image.sourceMask);out.writeBoolean(image.croppedForeground)
        val raw=ByteBuffer.allocate(image.argb.size*4).also { it.asIntBuffer().put(image.argb) }.array()
        val packed=ByteArrayOutputStream().also { sink -> DeflaterOutputStream(sink).use { it.write(raw) } }.toByteArray()
        out.writeInt(packed.size);out.write(packed)
    }
    out.writeInt(s.variants.size)
    for((mode,model) in s.variants) {
        out.writeInt(mode.ordinal)
        val packet=ByteArrayOutputStream().also { sink -> DataOutputStream(sink).use { writeModelPacket(it,model) } }.toByteArray()
        out.writeLong(packet.size.toLong());out.write(packet)
    }
}

internal fun readSnapshot(input:DataInputStream):WorkspaceSnapshot {
    require(input.readInt()==STORE_MAGIC) { "Not a workspace snapshot." }
    val selected=input.readInt();val cells=input.readInt();val outline=input.readBoolean();val smoothing=input.readFloat()
    val active=RigMode.entries[input.readInt()];val colab=input.readBoolean();val stale=input.readBoolean()
    val count=input.readInt()
    require(count in 0..MAX_REFERENCES) { "Bad reference count." }
    val pixelBytes=IMAGE_SIZE*IMAGE_SIZE*4
    val images=List(count) {
        val name=input.readUTF()
        val bounds=ReferenceBounds(input.readInt(),input.readInt(),input.readInt(),input.readInt())
        val mask=input.readBoolean();val cropped=input.readBoolean()
        val size=input.readInt()
        require(size in 1..pixelBytes+pixelBytes/100+1024) { "Bad image block." }
        val packed=ByteArray(size).also(input::readFully)
        val raw=InflaterInputStream(ByteArrayInputStream(packed)).use { it.readNBytes(pixelBytes+1) }
        require(raw.size==pixelBytes) { "Bad image size." }
        val argb=IntArray(IMAGE_SIZE*IMAGE_SIZE).also { ByteBuffer.wrap(raw).asIntBuffer().get(it) }
        ViewImage(name,argb,bounds,mask,cropped)
    }
    val variantCount=input.readInt()
    require(variantCount in 0..MAX_STORE_VARIANTS) { "Bad variant count." }
    val variants=LinkedHashMap<RigMode,GeneratedModel>()
    repeat(variantCount) {
        val mode=RigMode.entries[input.readInt()]
        val length=input.readLong()
        require(length in 1..MAX_PACKET_BYTES) { "Bad model size." }
        val packet=ByteArray(length.toInt()).also(input::readFully)
        variants[mode]=readModelPacket(ByteArrayInputStream(packet),length,external=false) // our own private-format snapshot
    }
    return WorkspaceSnapshot(images,selected,cells,outline,smoothing,variants,active,colab,stale)
}
