package com.hereliesaz.extrusionextraction.shared

/** Per-corner UVs and a self-contained sRGB PNG. The original mesh is unchanged.
 * [normalPng] is an optional tangent-space normal map (linear RGB PNG) sharing the same UVs.
 */
class TextureAtlas(val uv:FloatArray,val png:ByteArray,val size:Int,val normalPng:ByteArray?=null)

/** Geometry, optional rig and texture from the same successful GLB export. */
class GeneratedModel(val mesh:Mesh,val rig:Rig?,val atlas:TextureAtlas?,val glb:ByteArray)

/** A validated reconstruction can produce alternate rig variants without another depth pass.
 * [close] releases the platform session when the inputs change or the workspace closes.
 * [notes] lists the adjustments made on the user's behalf (skipped or reordered references, lower mesh detail).
 * [azimuthsDegrees] is each input reference's estimated azimuth from the first, indexed like the inputs; empty when
 * the engine did not estimate viewpoints (four references, or automatic ordering off).
 * [foregroundPreviews] is each input reference's [foregroundPreview], indexed like the inputs; null for a reference that
 * carried no mask. Empty when the engine kept no masks.
 */
class ReconstructionSession(val base:GeneratedModel,
                            val createVariant:suspend (RigMode,(String)->Unit)->GeneratedModel,
                            val close:()->Unit={},
                            val notes:List<String> = emptyList(),
                            val azimuthsDegrees:List<Float> = emptyList(),
                            val foregroundPreviews:List<ByteArray?> = emptyList())
