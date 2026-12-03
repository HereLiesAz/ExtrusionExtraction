package com.hereliesaz.extrusionextraction.shared

/** Side length of the coarse foreground grid the film strip draws; a frame is far smaller than a DA3 grid. */
const val MASK_PREVIEW=48

/** A reference's foreground as a [MASK_PREVIEW] square grid, row-major, 1 where at least half of a cell's pixels are
 * foreground (alpha ≥ 128, the engine's own threshold) and 0 elsewhere. Pixels outside the original photograph
 * ([ViewImage.observed]) count as background. Null when the image carries no mask: there is nothing to show.
 */
fun foregroundPreview(image:ViewImage):ByteArray? {
    if(!hasForegroundMask(image)) return null
    val n=MASK_PREVIEW
    val out=ByteArray(n*n)
    for(cy in 0 until n) for(cx in 0 until n) {
        val x0=cx*IMAGE_SIZE/n;val x1=(cx+1)*IMAGE_SIZE/n
        val y0=cy*IMAGE_SIZE/n;val y1=(cy+1)*IMAGE_SIZE/n
        var inside=0
        for(y in y0 until y1) for(x in x0 until x1) {
            val i=y*IMAGE_SIZE+x
            if(image.observed(i) && image.argb[i].ushr(24)>=128) inside++
        }
        if(inside*2>=(x1-x0)*(y1-y0)) out[cy*n+cx]=1
    }
    return out
}

/** The background cells of a [foregroundPreview] grid as horizontal runs `[row, firstColumn, endColumnExclusive]`,
 * so a frame is dimmed with a few rectangles instead of one per cell.
 */
fun backgroundRuns(preview:ByteArray,size:Int=MASK_PREVIEW):List<IntArray> {
    require(preview.size==size*size) { "Mask preview must be $size by $size." }
    val runs=ArrayList<IntArray>()
    for(row in 0 until size) {
        var start=-1
        for(col in 0..size) {
            val background=col<size && preview[row*size+col].toInt()==0
            if(background && start<0) start=col
            if(!background && start>=0) { runs+=intArrayOf(row,start,col); start=-1 }
        }
    }
    return runs
}
