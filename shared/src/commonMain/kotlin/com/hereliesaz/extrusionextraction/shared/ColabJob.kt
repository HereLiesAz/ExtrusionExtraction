package com.hereliesaz.extrusionextraction.shared

/** The job format name (the four ASCII bytes of the job magic) that the Colab worker archive declares in its
 * `worker-format.txt` and the notebook requires. `scripts/package_colab_worker.sh` writes it from this constant and
 * `scripts/test_colab_notebook.py` checks the notebook's `SUPPORTED_WORKER_FORMAT` against it, so the notebook refuses a
 * worker that does not speak the format the app exports. Change it together with `JOB_MAGIC`.
 */
const val COLAB_JOB_FORMAT="EEJ2"
private const val JOB_MAGIC=0x45454a32 // ASCII EEJ2
private const val LEGACY_JOB_MAGIC=0x45454a31 // ASCII EEJ1: ARGB only, no bounds or mask flags; no longer accepted.
private const val HEADER_BYTES=16
/** Per image: left, top, right, bottom and a flags word, each a big-endian 32-bit integer. */
private const val IMAGE_META_BYTES=20
private const val IMAGE_BYTES=IMAGE_META_BYTES+IMAGE_SIZE*IMAGE_SIZE*4
/** Maximum serialized size, enforced before allocating untrusted reference arrays. */
const val MAX_COLAB_JOB_BYTES=HEADER_BYTES+MAX_REFERENCES*IMAGE_BYTES

/** Immutable job settings and ordered inference-grid references. No account data or original filenames. */
class ColabJob(val images:List<ViewImage>,val cells:Int,val mask:Boolean,val template:Boolean,val learned:Boolean) {
    init {
        require(images.size in VIEW_COUNT..MAX_REFERENCES) { "Invalid reference count." }
        require(cells in 32..96) { "Invalid mesh detail." }
    }
}

/** EEJ2 wire format: big-endian magic, cells, flags, count, then per reference its observed-area bounds
 * (left, top, right, bottom), an image flags word and the exact ARGB32 pixels, in reference order.
 * Job flags: 1=automatic foreground, 2=template rig, 4=learned rig. Image flags: 1=source mask (a supplied
 * or inferred silhouette, as opposed to transparent padding), 2=foreground cropped by the source edge.
 * Carrying these makes the decoded [ViewImage] identical to the one the app exported, so transparent
 * padding around a non-square photo is never mistaken for a hand-made cutout. No executable content.
 * The superseded EEJ1 layout (ARGB only) is rejected, not guessed at.
 */
fun encodeColabJob(job:ColabJob):ByteArray {
    val result=ByteArray(HEADER_BYTES+job.images.size*IMAGE_BYTES)
    var offset=0
    fun write(value:Int) {
        for(shift in 24 downTo 0 step 8) result[offset++]=(value ushr shift).toByte()
    }
    write(JOB_MAGIC);write(job.cells)
    write((if(job.mask)1 else 0) or (if(job.template)2 else 0) or (if(job.learned)4 else 0))
    write(job.images.size)
    for(image in job.images) {
        val b=image.sourceBounds
        write(b.left);write(b.top);write(b.right);write(b.bottom)
        write((if(image.sourceMask)1 else 0) or (if(image.croppedForeground)2 else 0))
        for(pixel in image.argb) write(pixel)
    }
    return result
}

/** Reject unknown versions, flag bits, out-of-range settings and truncated/trailing data before decoding. */
fun decodeColabJob(bytes:ByteArray):ColabJob {
    require(bytes.size in HEADER_BYTES..MAX_COLAB_JOB_BYTES) { "Invalid job size." }
    var offset=0
    fun read():Int {
        var result=0
        repeat(4){ result=(result shl 8) or (bytes[offset++].toInt() and 255) }
        return result
    }
    val magic=read()
    require(magic!=LEGACY_JOB_MAGIC) {
        "Job format EEJ1 is no longer supported: it lacks reference bounds and mask flags. Export the job again from a current app."
    }
    require(magic==JOB_MAGIC) { "Unsupported job format." }
    val cells=read();val flags=read();val count=read()
    require(cells in 32..96 && flags in 0..7 && count in VIEW_COUNT..MAX_REFERENCES) { "Invalid job header." }
    require(bytes.size==HEADER_BYTES+count*IMAGE_BYTES) { "Job length mismatch." }
    val images=List(count){i->
        val left=read();val top=read();val right=read();val bottom=read();val imageFlags=read()
        require(left>=0 && top>=0 && right in left+1..IMAGE_SIZE && bottom in top+1..IMAGE_SIZE) {
            "Invalid bounds for reference ${i+1}."
        }
        require(imageFlags in 0..3) { "Invalid flags for reference ${i+1}." }
        ViewImage("Reference ${i+1}",IntArray(IMAGE_SIZE*IMAGE_SIZE){read()},
            ReferenceBounds(left,top,right,bottom),imageFlags and 1!=0,imageFlags and 2!=0)
    }
    return ColabJob(images,cells,flags and 1!=0,flags and 2!=0,flags and 4!=0)
}
