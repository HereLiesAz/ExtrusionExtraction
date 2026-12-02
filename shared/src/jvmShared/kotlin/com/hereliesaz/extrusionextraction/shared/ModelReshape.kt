package com.hereliesaz.extrusionextraction.shared

/** Rebuild [model] with its surface smoothed ([amount] > 0) or sharpened ([amount] < 0).
 *
 * Vertex order, topology, colors, UVs, rig weights and the texture atlas are untouched, so the result exports as the same
 * model with moved vertices. The atlas is not re-baked: vertices move at most .02 of the model height (about one fusion
 * voxel), far less than a texel's reach in the photographs it was sampled from. Joint neighborhoods stay fixed on rigged
 * models. The result must pass the same repair and intersection checks as simplification; otherwise [model] is returned.
 * [amount] 0 returns [model] itself.
 */
fun reshapeModel(model:GeneratedModel,amount:Float,checkpoint:()->Unit={}):GeneratedModel {
    val protected=model.rig?.joints?.let(::jointProtection) ?: { _:Vec3 -> false }
    val mesh=smoothSurface(model.mesh,amount,protected=protected,valid={ isCleanSurface(it,checkpoint) },checkpoint=checkpoint)
    if(mesh===model.mesh) return model
    return GeneratedModel(mesh,model.rig,model.atlas,writeGlb(mesh,model.rig,model.atlas))
}
