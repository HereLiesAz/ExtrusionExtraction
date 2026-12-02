package com.hereliesaz.extrusionextraction.shared

import kotlin.math.exp
import kotlin.math.sqrt

/** Fine and coarse Gaussian scales (pixels) of the depth-normal detail band.
 * Offline results recorded in tasks/todo.md (a Python experiment outside this repository, not reproducible from here): on a
 * synthetic figure with known relief, depth gradients at 3px recover the relief signal at +0.56..+0.73 correlation
 * (10-13 degrees of angle error under 0-0.4% depth noise), and on the real view sets they explain more band-pass photo
 * shading than mesh-scale normals (R2 0.082 against 0.022 on one set, 0.030 against 0.011 on the other).
 * The coarse scale is what the mesh already carries; only the difference is baked.
 */
internal const val DETAIL_FINE_SIGMA = 3f
internal const val DETAIL_COARSE_SIGMA = 12f

/** Separable Gaussian blur of [src] (IMAGE_SIZE square), edge-clamped. */
internal fun gaussianBlur(src:FloatArray,sigma:Float):FloatArray {
    require(src.size == IMAGE_SIZE*IMAGE_SIZE && sigma>0f)
    val radius=(sigma*3f).toInt().coerceAtLeast(1)
    val kernel=FloatArray(2*radius+1){ exp(-((it-radius)*(it-radius))/(2f*sigma*sigma)) }
    val total=kernel.sum();for(i in kernel.indices) kernel[i]/=total
    val n=IMAGE_SIZE
    val tmp=FloatArray(src.size);val out=FloatArray(src.size)
    for(y in 0 until n) for(x in 0 until n) {
        var s=0f
        for(k in -radius..radius) s+=kernel[k+radius]*src[y*n+(x+k).coerceIn(0,n-1)]
        tmp[y*n+x]=s
    }
    for(y in 0 until n) for(x in 0 until n) {
        var s=0f
        for(k in -radius..radius) s+=kernel[k+radius]*tmp[(y+k).coerceIn(0,n-1)*n+x]
        out[y*n+x]=s
    }
    return out
}

/** Camera-space unit normals (toward the camera, z<0) of the depth surface smoothed at [sigma].
 * Unreliable pixels are excluded by normalized convolution so silhouettes do not ring.
 * Returns x,y,z triples; zero where less than half of the kernel support is reliable.
 */
internal fun depthNormals(view:CameraView,sigma:Float):FloatArray {
    val n=IMAGE_SIZE;val size=n*n
    val mask=FloatArray(size){ if(view.reliable(it)) 1f else 0f }
    val weighted=FloatArray(size){ if(mask[it]>0f) view.depth[it] else 0f }
    val support=gaussianBlur(mask,sigma)
    val smooth=gaussianBlur(weighted,sigma)
    val depth=FloatArray(size){ if(support[it]>1e-4f) smooth[it]/support[it] else 0f }
    val out=FloatArray(size*3)
    val fx=view.k[0];val fy=view.k[4]
    for(y in 1 until n-1) for(x in 1 until n-1) {
        val i=y*n+x
        if(support[i]<.5f) continue
        val l=i-1;val r=i+1;val u=i-n;val d=i+n
        if(support[l]<.5f || support[r]<.5f || support[u]<.5f || support[d]<.5f) continue
        val z=depth[i]
        // Metres per pixel at this depth are z/f, so dz/dX = dz/dpixel * f/z.
        val gx=(depth[r]-depth[l])*.5f*fx/z
        val gy=(depth[d]-depth[u])*.5f*fy/z
        val norm=sqrt(gx*gx+gy*gy+1f)
        out[i*3]=gx/norm;out[i*3+1]=gy/norm;out[i*3+2]=-1f/norm
    }
    return out
}

/** Camera-space detail delta per pixel: fine-scale depth normal minus coarse-scale depth normal.
 * It is zero wherever either scale is unsupported, so unobserved regions add no relief.
 */
internal fun detailNormalDelta(view:CameraView,fine:Float=DETAIL_FINE_SIGMA,
                               coarse:Float=DETAIL_COARSE_SIGMA):FloatArray {
    require(fine<coarse)
    val a=depthNormals(view,fine);val b=depthNormals(view,coarse)
    val out=FloatArray(a.size)
    for(p in 0 until a.size/3) {
        val i=p*3
        if(b[i+2]==0f || a[i+2]==0f) continue
        out[i]=a[i]-b[i];out[i+1]=a[i+1]-b[i+1];out[i+2]=a[i+2]-b[i+2]
    }
    return out
}
