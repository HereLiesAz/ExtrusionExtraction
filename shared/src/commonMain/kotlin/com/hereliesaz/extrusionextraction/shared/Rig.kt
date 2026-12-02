package com.hereliesaz.extrusionextraction.shared

/** Joint position in model coordinates, with parent index preceding each child. */
data class Joint(val name:String,val parent:Int,val position:Vec3)
/** Four joint indices and normalized weights per vertex. */
class Rig(val joints:List<Joint>,val indices:IntArray,val weights:FloatArray)

/** Experimental humanoid T-pose template (the [RigMode.TEMPLATE] path): fixed joint heights for a unit-height mesh, with lateral positions scaled
 * by the mesh's half-width. Learned rigging is a separate path ([RigMode.LEARNED], [decodeLearnedRig]) and never falls back to this one.
 * The first reference must face an upright subject with extended arms.
 */
fun humanoidJoints(mesh:Mesh):List<Joint> {
    val half=(mesh.vertices.maxOf { it.x }-mesh.vertices.minOf { it.x })/2
    require(half>.05f) { "Mesh too narrow for T-pose rig." }
    val j=mutableListOf<Joint>()
    fun add(name:String,parent:Int,x:Float,y:Float) { j.add(Joint(name,parent,Vec3(x*half,y,0f))) }
    add("hips",-1,0f,.52f);add("spine",0,0f,.65f);add("chest",1,0f,.76f)
    add("neck",2,0f,.86f);add("head",3,0f,.94f)
    for(s in listOf(-1f,1f)) {
        val side=if(s<0) "R" else "L"; val start=j.size
        add(side+"_shoulder",2,s*.30f,.78f);add(side+"_elbow",start,s*.63f,.77f)
        add(side+"_wrist",start+1,s*.90f,.76f);add(side+"_hand",start+2,s*.98f,.76f)
        add(side+"_hip",0,s*.22f,.49f);add(side+"_knee",start+4,s*.22f,.25f)
        add(side+"_ankle",start+5,s*.22f,.05f)
    }
    return j
}

/** Bind a fixed skeleton using surface distances; topology changes do not move joints. */
fun humanoidRig(mesh:Mesh,j:List<Joint> = humanoidJoints(mesh),checkpoint:()->Unit={}):Rig =
    surfaceSkin(mesh,j,checkpoint)

/** Protect a bounded neighborhood around each provisional joint. Radius is based
 * on adjacent bone lengths in the normalized mesh frame, not a learned bend region.
 */
fun jointProtection(joints:List<Joint>):(Vec3)->Boolean {
    val radius=FloatArray(joints.size){.035f}
    for((i,joint) in joints.withIndex()) {
        if(joint.parent<0) continue
        require(joint.parent<i)
        val d=joint.position-joints[joint.parent].position
        val r=(kotlin.math.sqrt(d.dot(d))*.65f).coerceIn(.035f,.10f)
        radius[i]=maxOf(radius[i],r);radius[joint.parent]=maxOf(radius[joint.parent],r)
    }
    return { p -> joints.indices.any { i ->
        val d=p-joints[i].position
        d.dot(d)<=radius[i]*radius[i]
    } }
}
