package com.hereliesaz.extrusionextraction.shared

import kotlinx.browser.window
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.js.json

/** What the workspace keeps between visits. Everything is optional: a store that cannot keep something simply returns less. */
internal class Settings(val cells:Int,val mask:Boolean,val template:Boolean,val learned:Boolean,val texture:Boolean,
                        val wire:Boolean,val joints:Boolean,val rig:String,val yaw:Double,val pitch:Double)

internal class StoredWorkspace(val references:List<ViewImage>,val settings:Settings?,val result:ByteArray?)

/** The imported result is kept only when it is small enough to be worth a reload; past this the next visit starts without it. */
internal const val MAX_PERSISTED_RESULT_BYTES=64*1024*1024

/** Persistence is a convenience, never a dependency: every call may throw (no IndexedDB, private window, quota),
 * and the workspace treats a throw as "nothing was saved".
 */
internal interface WorkspaceStore {
    suspend fun load():StoredWorkspace
    suspend fun putReferences(images:List<ViewImage>)
    suspend fun putSettings(settings:Settings)
    suspend fun putResult(bytes:ByteArray?)
}

internal object NoStore:WorkspaceStore {
    override suspend fun load()=StoredWorkspace(emptyList(),null,null)
    override suspend fun putReferences(images:List<ViewImage>) {}
    override suspend fun putSettings(settings:Settings) {}
    override suspend fun putResult(bytes:ByteArray?) {}
}

/** The default store: IndexedDB when the browser offers it, otherwise nothing. Records live under three keys so a
 * result that does not fit never costs the references their place.
 */
internal fun defaultStore():WorkspaceStore =
    try { if(window.asDynamic().indexedDB==null) NoStore else IndexedDbStore() } catch(e:Throwable) { NoStore }

internal class IndexedDbStore(private val name:String="extrusion-workspace"):WorkspaceStore {
    private var opened:dynamic=null

    private suspend fun database():dynamic {
        val existing=opened
        if(existing!=null) return existing
        val db=suspendCancellableCoroutine<dynamic> { cont->
            val request=window.asDynamic().indexedDB.open(name,1)
            request.onupgradeneeded={ request.result.createObjectStore("kv");Unit }
            request.onsuccess={ cont.resume(request.result) }
            request.onerror={ cont.resumeWithException(IllegalStateException("IndexedDB open failed")) }
            request.onblocked={ cont.resumeWithException(IllegalStateException("IndexedDB blocked")) }
        }
        opened=db
        return db
    }

    private suspend fun read(key:String):dynamic {
        val db=database()
        return suspendCancellableCoroutine { cont->
            val tx=db.transaction("kv","readonly")
            val request=tx.objectStore("kv").get(key)
            tx.oncomplete={ cont.resume(request.result) }
            tx.onabort={ cont.resumeWithException(IllegalStateException("IndexedDB read aborted")) }
            tx.onerror={ cont.resumeWithException(IllegalStateException("IndexedDB read failed")) }
        }
    }

    /** Resolves only when the transaction commits, so a quota error surfaces here and not as a silent loss. */
    private suspend fun write(key:String,value:dynamic) {
        val db=database()
        suspendCancellableCoroutine<Unit> { cont->
            val tx=db.transaction("kv","readwrite")
            val store=tx.objectStore("kv")
            if(value==null) store.delete(key) else store.put(value,key)
            tx.oncomplete={ cont.resume(Unit) }
            tx.onabort={ cont.resumeWithException(IllegalStateException("IndexedDB write aborted")) }
            tx.onerror={ cont.resumeWithException(IllegalStateException("IndexedDB write failed")) }
        }
    }

    override suspend fun load():StoredWorkspace {
        val references=ArrayList<ViewImage>()
        val stored=read("references")
        if(stored!=null && stored.items!=null) {
            val items=stored.items.unsafeCast<Array<dynamic>>()
            for(item in items.take(MAX_REFERENCES)) {
                try {
                    val argb=item.argb.unsafeCast<IntArray>()
                    if(argb.size!=IMAGE_SIZE*IMAGE_SIZE) continue
                    references.add(ViewImage(item.name as String,argb,
                        ReferenceBounds(item.left as Int,item.top as Int,item.right as Int,item.bottom as Int),
                        item.mask as Boolean,item.cropped as Boolean))
                } catch(e:Throwable) { /* one unreadable record does not cost the rest */ }
            }
        }
        val s=read("settings")
        val settings=if(s==null) null else try {
            Settings(s.cells as Int,s.mask as Boolean,s.template as Boolean,s.learned as Boolean,s.texture as Boolean,
                s.wire as Boolean,s.joints as Boolean,s.rig as String,s.yaw as Double,s.pitch as Double)
        } catch(e:Throwable) { null }
        val r=read("result")
        val result=if(r==null) null else try { r.unsafeCast<ByteArray>().takeIf { it.size in 1..MAX_PERSISTED_RESULT_BYTES } } catch(e:Throwable) { null }
        return StoredWorkspace(references,settings,result)
    }

    override suspend fun putReferences(images:List<ViewImage>) {
        val items=images.take(MAX_REFERENCES).map {
            json("name" to it.name,"argb" to it.argb,"left" to it.sourceBounds.left,"top" to it.sourceBounds.top,
                "right" to it.sourceBounds.right,"bottom" to it.sourceBounds.bottom,"mask" to it.sourceMask,
                "cropped" to it.croppedForeground)
        }.toTypedArray()
        write("references",json("items" to items))
    }

    override suspend fun putSettings(settings:Settings) {
        write("settings",json("cells" to settings.cells,"mask" to settings.mask,"template" to settings.template,
            "learned" to settings.learned,"texture" to settings.texture,"wire" to settings.wire,
            "joints" to settings.joints,"rig" to settings.rig,"yaw" to settings.yaw,"pitch" to settings.pitch))
    }

    override suspend fun putResult(bytes:ByteArray?) {
        write("result",if(bytes==null || bytes.size>MAX_PERSISTED_RESULT_BYTES) null else bytes)
    }
}
