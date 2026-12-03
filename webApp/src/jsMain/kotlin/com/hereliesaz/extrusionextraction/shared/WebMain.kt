package com.hereliesaz.extrusionextraction.shared

import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.*
import kotlin.js.Promise
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.HTMLCanvasElement

/** How long a removed reference stays as an Undo residue before the removal is final. */
internal const val UNDO_MILLIS=4000
private const val SAVE_DELAY_MILLIS=250L
private const val RESTORE_TIMEOUT_MILLIS=3000L
private val ROLES=listOf("front","left","back","right")
/** The preview renderer clears to this colour; the page's own black replaces it when painting. */
private const val PREVIEW_CLEAR=0xff202428.toInt()

/** Static browser workspace; no credentials, server, local inference or hidden Colab runtime. */
fun main() { startWorkspace() }

internal fun startWorkspace(store:WorkspaceStore=defaultStore(),undoMillis:Int=UNDO_MILLIS)=Workspace(store,undoMillis)

/** One reference. Its canvas is painted once and moved into the list each time the list is rebuilt. */
internal class Held(val id:Int,val image:ViewImage,val thumb:HTMLCanvasElement)
internal class Slot(val ref:Held) { var removed=false;var timer=0 }
private class Focus(val id:Int,val kind:String,val near:Int)

private class PreviewStage(val canvas:HTMLCanvasElement,val yaw:HTMLInputElement,val pitch:HTMLInputElement,val texture:HTMLInputElement,
                    val wire:HTMLInputElement,val joints:HTMLInputElement,val jointsRow:HTMLElement,val variant:HTMLSelectElement)

internal class Workspace(private val store:WorkspaceStore,private val undoMillis:Int) {
    private val scope=MainScope()
    private val slots=mutableListOf<Slot>()
    private var nextId=1
    private var selectedId=0
    private var models=emptyMap<RigMode,GeneratedModel>()
    private var selected=RigMode.NONE
    private var resultBytes:ByteArray?=null
    private var texturePixels:IntArray?=null
    private var previewJob:Job?=null
    private var view=ViewTransform()
    private var busy=false
    private var stage:PreviewStage?=null
    private var remembered:Settings?=null
    private var saver:Job?=null
    private var dirtyReferences=false
    private var dirtyResult=false
    private var dirtySettings=false

    private fun element(id:String)=document.getElementById(id) as HTMLElement
    private fun input(id:String)=element(id) as HTMLInputElement
    private val app=element("app")
    private val list=element("referenceList")
    private val viewer=ReferenceViewer(app)
    private val held get()=slots.filter { !it.removed }.map { it.ref }

    /** Completes when saved state has been read back (or given up on). Tests wait on it; the page never does. */
    val ready:Job

    init {
        element("notebook").setAttribute("href",COLAB_NOTEBOOK_URL)
        list.addEventListener("click",{ event->
            val button=(event.target as? HTMLElement)?.closest("button[data-kind]") as? HTMLElement
            if(button!=null) press(button.getAttribute("data-id")!!.toInt(),button.getAttribute("data-kind")!!)
        })
        input("references").addEventListener("change",{ chosenReferences() })
        input("result").addEventListener("change",{ chosenResult() })
        element("exportJob").addEventListener("click",{ exportJob() })
        element("exportGlb").addEventListener("click",{ exportGlb() })
        element("cells").addEventListener("input",{ element("detail").textContent=input("cells").value;persist(settings=true) })
        for(id in listOf("mask","template","learned")) element(id).addEventListener("change",{ persist(settings=true) })
        renderReferences(null)
        ready=scope.launch { restore() }
    }

    fun status(message:String,failed:Boolean=false) {
        val target=element("status")
        target.textContent=message
        if(failed) target.classList.add("fail") else target.classList.remove("fail")
    }

    // ---- references -------------------------------------------------------------------------------------------

    internal fun addImages(images:List<ViewImage>) {
        for(image in images) slots.add(Slot(hold(image)))
        if(selectedId==0) held.firstOrNull()?.let { selectedId=it.id }
        renderReferences(captureFocus())
        persist(references=true)
    }

    internal val referenceNames:List<String> get()=held.map { it.image.name }

    private fun hold(image:ViewImage):Held {
        val thumb=document.createElement("canvas") as HTMLCanvasElement
        thumb.width=IMAGE_SIZE;thumb.height=IMAGE_SIZE
        paint(thumb,image)
        return Held(nextId++,image,thumb)
    }

    private fun label(position:Int,total:Int)="Reference ${position+1} of $total, ${ROLES.getOrElse(position){"extra"}}"

    private fun renderReferences(focus:Focus?) {
        list.textContent=""
        val total=held.size
        var position=0
        for(slot in slots) {
            if(slot.removed) { list.appendChild(residue(slot.ref));continue }
            list.appendChild(item(slot.ref,position,total))
            position++
        }
        element("addLabel").textContent="Add $total/$MAX_REFERENCES"
        restoreFocus(focus)
    }

    private fun action(kind:String,id:Int,text:String,name:String,cls:String="mini"):HTMLElement {
        val b=document.createElement("button") as HTMLElement
        b.setAttribute("type","button");b.className=cls
        b.setAttribute("data-kind",kind);b.setAttribute("data-id",id.toString());b.setAttribute("aria-label",name)
        b.textContent=text
        return b
    }

    private fun item(ref:Held,position:Int,total:Int):HTMLElement {
        val name=ref.image.name
        val li=document.createElement("li") as HTMLElement
        li.className=if(ref.id==selectedId) "reference selected" else "reference"
        li.setAttribute("data-id",ref.id.toString())
        val frame=action("open",ref.id,"","Enlarge "+label(position,total).replaceFirstChar { it.lowercase() },"frame")
        ref.thumb.setAttribute("role","img");ref.thumb.setAttribute("aria-label",label(position,total))
        frame.appendChild(ref.thumb)
        li.appendChild(frame)
        val text=document.createElement("span") as HTMLElement
        text.className="name";text.textContent=name
        li.appendChild(text)
        // An act that cannot do anything is not drawn: the first has no Up, the last no Down.
        if(position>0) li.appendChild(action("up",ref.id,"Up","Move $name up"))
        if(position<total-1) li.appendChild(action("down",ref.id,"Down","Move $name down"))
        li.appendChild(action("remove",ref.id,"Remove","Remove $name"))
        return li
    }

    private fun residue(ref:Held):HTMLElement {
        val li=document.createElement("li") as HTMLElement
        li.className="residue";li.setAttribute("data-id",ref.id.toString())
        li.appendChild(action("undo",ref.id,"Undo","Undo remove ${ref.image.name}","undo"))
        return li
    }

    private fun slotOf(id:Int)=slots.firstOrNull { it.ref.id==id }

    private fun press(id:Int,kind:String) {
        val slot=slotOf(id) ?: return
        when(kind) {
            "open"->open(slot)
            "up"->move(slot,-1)
            "down"->move(slot,1)
            "remove"->remove(slot)
            "undo"->undo(slot)
        }
    }

    private fun open(slot:Slot) {
        val position=held.indexOf(slot.ref)
        selectedId=slot.ref.id
        for(i in 0 until list.children.length) {
            val li=list.children.item(i) as HTMLElement
            if(li.getAttribute("data-id")==selectedId.toString()) li.classList.add("selected") else li.classList.remove("selected")
        }
        viewer.open(slot.ref.thumb,label(position,held.size)) { focusControl(slot.ref.id,"open") }
    }

    private fun move(slot:Slot,delta:Int) {
        if(busy) return
        val focus=captureFocus()
        val from=slots.indexOf(slot)
        var to=from+delta
        while(to in slots.indices && slots[to].removed) to+=delta
        if(to !in slots.indices) return
        slots.add(to,slots.removeAt(from))
        renderReferences(focus)
        val position=held.indexOf(slot.ref)+1
        status("${slot.ref.image.name}, $position of ${held.size}")
        persist(references=true)
    }

    private fun remove(slot:Slot) {
        if(busy) return
        val focus=captureFocus()
        slot.removed=true
        slot.timer=window.setTimeout({ finalise(slot) },undoMillis)
        renderReferences(focus)
        status("Removed ${slot.ref.image.name}")
        persist(references=true)
    }

    private fun undo(slot:Slot) {
        if(!slot.removed) return
        val focus=captureFocus()
        window.clearTimeout(slot.timer)
        slot.removed=false
        renderReferences(focus)
        status("Restored ${slot.ref.image.name}")
        persist(references=true)
    }

    private fun finalise(slot:Slot) {
        if(!slot.removed) return
        val focus=captureFocus()
        val near=slots.take(slots.indexOf(slot)).count { !it.removed }
        slots.remove(slot)
        if(selectedId==slot.ref.id) selectedId=held.firstOrNull()?.id ?: 0
        renderReferences(focus?.let { Focus(it.id,it.kind,near) })
    }

    private fun captureFocus():Focus? {
        val active=document.activeElement as? HTMLElement ?: return null
        if(!list.contains(active)) return null
        val id=active.getAttribute("data-id")?.toIntOrNull() ?: return null
        val kind=active.getAttribute("data-kind") ?: return null
        val near=slots.take(slots.indexOfFirst { it.ref.id==id }.coerceAtLeast(0)).count { !it.removed }
        return Focus(id,kind,near)
    }

    private fun find(id:Int,kind:String)=list.querySelector("[data-id=\"$id\"][data-kind=\"$kind\"]") as? HTMLElement

    private fun focusControl(id:Int,kind:String) { (find(id,kind) ?: find(id,"open") ?: input("references")).focus() }

    /** Rebuilding the list must not drop the person's place: focus goes to the equivalent control. */
    private fun restoreFocus(focus:Focus?) {
        if(focus==null) return
        val target=find(focus.id,focus.kind) ?: when(focus.kind) {
            "up"->find(focus.id,"down")
            "down"->find(focus.id,"up")
            "undo"->find(focus.id,"open")
            else->null
        } ?: find(focus.id,"open") ?: find(focus.id,"undo") ?: run {
            val opens=list.querySelectorAll("[data-kind=\"open\"]")
            if(opens.length==0) input("references") else opens.item(minOf(focus.near,opens.length-1)) as HTMLElement
        }
        target.focus()
    }

    // ---- acts -------------------------------------------------------------------------------------------------

    /** One operation at a time. A press while another runs does nothing; the element that began it shows the wait. */
    private fun operation(label:String,source:HTMLElement?,action:suspend ()->Unit) {
        if(busy) return
        busy=true
        source?.setAttribute("data-busy","true");app.setAttribute("aria-busy","true")
        status(label)
        scope.launch {
            try { action() }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { status("Failed: "+(e.message ?: "Operation failed."),true) }
            finally { busy=false;source?.removeAttribute("data-busy");app.removeAttribute("aria-busy") }
        }
    }

    private fun chosenReferences() {
        val files=input("references").asDynamic().files
        val count=files.length as Int
        if(count==0) return
        val chosen=List<dynamic>(count){files.item(it)}
        input("references").value=""
        operation("Decoding",element("addAct")) {
            require(held.size+count<=MAX_REFERENCES) { "Too many references." }
            val added=mutableListOf<ViewImage>()
            for(file in chosen) {
                require((file.size as Double) in 1.0..64.0*1024*1024) { "Reference file exceeds size limit." }
                val (width,height,pixels)=decodePixels(file)
                added.add(fitReferenceImage(file.name as String,width,height,pixels))
            }
            addImages(added)
            status("Added ${added.size}")
        }
    }

    private fun exportJob() {
        if(busy) return
        if(held.size !in VIEW_COUNT..MAX_REFERENCES) {
            status("$VIEW_COUNT references needed")
            escort(element("exportJob"),element("addAct"),input("references"))
            return
        }
        operation("Preparing",element("exportJob")) {
            val job=ColabJob(held.map { it.image },input("cells").value.toInt(),input("mask").checked,
                input("template").checked,input("learned").checked)
            download(encodeColabJob(job),"reconstruction.eejob","application/octet-stream")
            status("Job saved")
        }
    }

    private fun exportGlb() {
        if(busy) return
        val model=models[selected]
        if(model==null) {
            status("Result needed")
            escort(element("exportGlb"),element("importAct"),input("result"))
            return
        }
        download(model.glb,selected.name.lowercase()+".glb","model/gltf-binary")
        status("GLB saved")
    }

    private fun chosenResult() {
        val file=input("result").asDynamic().files.item(0)
        if(file==null) return
        input("result").value=""
        operation("Checking",element("importAct")) {
            // Browser reads the file in memory. Keep an explicit lower budget than JVM streams.
            require((file.size as Double) in 1.0..128.0*1024*1024) { "Browser result limit is 128 MiB. Use the desktop app for larger bundles." }
            val buffer=(file.arrayBuffer() as Promise<dynamic>).await()
            val raw=js("new Int8Array(buffer)")
            val bytes=ByteArray(raw.length as Int){(raw[it] as Int).toByte()}
            importResult(bytes,true)
        }
    }

    // ---- model ------------------------------------------------------------------------------------------------

    internal suspend fun importResult(bytes:ByteArray,keep:Boolean) {
        val imported=readColabResultBytes(bytes,::validateBrowserGlb)
        models=imported;resultBytes=bytes
        val stage=ensureStage()
        stage.variant.textContent=""
        for(mode in RigMode.entries) if(mode in models) {
            val option=document.createElement("option")
            option.setAttribute("value",mode.name)
            option.textContent=when(mode){RigMode.NONE->"Unrigged";RigMode.TEMPLATE->"Humanoid T-pose";RigMode.LEARNED->"SkinTokens"}
            stage.variant.appendChild(option)
        }
        val wanted=remembered?.rig?.let { name->RigMode.entries.firstOrNull { it.name==name } }?.takeIf { it in models }
        status("")
        chooseVariant(wanted ?: RigMode.NONE)
        if(keep) persist(result=true)
    }

    private fun ensureStage():PreviewStage {
        stage?.let { return it }
        val host=element("stage")
        host.innerHTML="""
<canvas id="preview" width="$IMAGE_SIZE" height="$IMAGE_SIZE" role="img" aria-label="Model preview"></canvas>
<div class="stage-controls">
<label class="range" for="yaw"><span>Rotation</span></label><input id="yaw" type="range" min="-3.14" max="3.14" step="0.02" value="0.35">
<label class="range" for="pitch"><span>Tilt</span></label><input id="pitch" type="range" min="-1.55" max="1.55" step="0.02" value="0.15">
<div class="chips">
<label class="switch"><input id="texture" type="checkbox" checked><span>Texture</span></label>
<label class="switch"><input id="wire" type="checkbox"><span>Wireframe</span></label>
<label class="switch" id="jointsRow"><input id="joints" type="checkbox" checked><span>Joints</span></label>
</div>
<label class="select"><span>Rig</span><select id="variant"></select></label>
</div>"""
        val s=PreviewStage(element("preview") as HTMLCanvasElement,input("yaw"),input("pitch"),input("texture"),input("wire"),
            input("joints"),element("jointsRow"),element("variant") as HTMLSelectElement)
        remembered?.let {
            s.yaw.value=it.yaw.toString();s.pitch.value=it.pitch.toString()
            s.texture.checked=it.texture;s.wire.checked=it.wire;s.joints.checked=it.joints
        }
        stage=s
        app.classList.add("has-model")
        for(control in listOf(s.texture,s.wire,s.joints,s.yaw,s.pitch)) control.addEventListener("input",{ preview();persist(settings=true) })
        s.variant.addEventListener("change",{
            val mode=RigMode.entries.firstOrNull { it.name==s.variant.value }
            if(mode!=null) operation("Loading",s.variant.parentElement as HTMLElement) { chooseVariant(mode) }
        })
        PointerGestures(s.canvas,
            onDrag={ dx,dy->
                s.yaw.value=(s.yaw.value.toDouble()+dx*.01).coerceIn(-3.14,3.14).toString()
                s.pitch.value=(s.pitch.value.toDouble()+dy*.01).coerceIn(-1.55,1.55).toString()
                preview();persist(settings=true)
            },
            onPinch={ factor,cx,cy,dx,dy->
                val (fx,fy)=fractionFromCenter(s.canvas,cx,cy)
                val box=s.canvas.getBoundingClientRect()
                view=view.zoomedAround(factor.toFloat(),fx,fy).pannedBy((dx/box.width).toFloat(),(dy/box.height).toFloat());preview()
            },
            onWheel={ factor,x,y-> val (fx,fy)=fractionFromCenter(s.canvas,x,y);view=view.zoomedAround(factor.toFloat(),fx,fy);preview() },
            onDoubleClick={ x,y-> val (fx,fy)=fractionFromCenter(s.canvas,x,y);view=view.doubleTapped(fx,fy);preview() })
        return s
    }

    private suspend fun chooseVariant(mode:RigMode) {
        val model=models[mode] ?: return
        val s=stage ?: return
        selected=mode;s.variant.value=mode.name;texturePixels=null
        s.jointsRow.hidden=model.rig==null
        var textureError:String?=null
        model.atlas?.let { atlas->
            try {
                texturePixels=decodePixels(blob(atlas.png,"image/png"),atlas.size,atlas.size).third
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { textureError="Texture unavailable: "+(e.message ?: "Invalid PNG.") }
        }
        status(textureError ?: "",textureError!=null)
        preview();persist(settings=true)
    }

    private fun preview() {
        previewJob?.cancel()
        val model=models[selected] ?: return
        val s=stage ?: return
        val texture=texturePixels
        previewJob=scope.launch {
            try {
                // JS runs on the browser event loop; coalesce consecutive slider/drag events.
                delay(40)
                val frame=renderModelPreview(model,texture,s.yaw.value.toFloat(),s.pitch.value.toFloat(),
                    s.texture.checked,s.wire.checked,s.joints.checked && model.rig!=null,view)
                paint(s.canvas,frame,PREVIEW_CLEAR)
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { status("Preview failed: "+(e.message ?: "Unable to render model."),true) }
        }
    }

    private fun paint(target:HTMLCanvasElement,image:ViewImage,clear:Int?=null) {
        val context=target.asDynamic().getContext("2d")
        val frame=context.createImageData(IMAGE_SIZE,IMAGE_SIZE)
        for(i in image.argb.indices) {
            var p=image.argb[i];val offset=i*4
            if(clear!=null && p==clear) p=0xff000000.toInt()
            frame.data[offset]=p.ushr(16) and 255
            frame.data[offset+1]=p.ushr(8) and 255
            frame.data[offset+2]=p and 255
            frame.data[offset+3]=p.ushr(24)
        }
        context.putImageData(frame,0,0)
    }

    // ---- persistence ------------------------------------------------------------------------------------------

    private fun currentSettings():Settings {
        val s=stage;val r=remembered
        return Settings(input("cells").value.toInt(),input("mask").checked,input("template").checked,input("learned").checked,
            s?.texture?.checked ?: r?.texture ?: true,s?.wire?.checked ?: r?.wire ?: false,s?.joints?.checked ?: r?.joints ?: true,
            if(stage!=null) selected.name else r?.rig ?: RigMode.NONE.name,
            s?.yaw?.value?.toDoubleOrNull() ?: r?.yaw ?: .35,s?.pitch?.value?.toDoubleOrNull() ?: r?.pitch ?: .15)
    }

    /** Saving trails the change by a moment and never reports back: a store that fails costs the next visit its
     * memory and nothing else.
     */
    private fun persist(references:Boolean=false,result:Boolean=false,settings:Boolean=false) {
        dirtyReferences=dirtyReferences || references
        dirtyResult=dirtyResult || result
        dirtySettings=dirtySettings || settings || references || result
        if(saver?.isActive==true) return
        saver=scope.launch {
            do {
                delay(SAVE_DELAY_MILLIS)
                val saveReferences=dirtyReferences;val saveResult=dirtyResult;val saveSettings=dirtySettings
                dirtyReferences=false;dirtyResult=false;dirtySettings=false
                if(saveReferences) quietly { store.putReferences(held.map { it.image }) }
                if(saveResult) quietly { store.putResult(resultBytes) }
                if(saveSettings) quietly { store.putSettings(currentSettings()) }
            } while(dirtyReferences || dirtyResult || dirtySettings)
        }
    }

    private suspend fun quietly(block:suspend ()->Unit) {
        try { block() } catch(e:CancellationException) { throw e } catch(e:Throwable) { /* nothing was saved; nothing else changes */ }
    }

    /** Reads saved state back without blocking anything: whatever the person has already done wins over it. */
    private suspend fun restore() {
        try {
            val saved=withTimeoutOrNull(RESTORE_TIMEOUT_MILLIS) { store.load() } ?: return
            saved.settings?.let { s->
                remembered=s
                input("cells").value=s.cells.coerceIn(32,96).toString();element("detail").textContent=input("cells").value
                input("mask").checked=s.mask;input("template").checked=s.template;input("learned").checked=s.learned
            }
            if(held.isEmpty() && saved.references.isNotEmpty()) {
                for(image in saved.references) slots.add(Slot(hold(image)))
                held.firstOrNull()?.let { selectedId=it.id }
                renderReferences(null)
            }
            saved.result?.takeIf { models.isEmpty() }?.let { bytes->
                try { importResult(bytes,false) }
                catch(e:CancellationException) { throw e }
                catch(e:Exception) { resultBytes=null;quietly { store.putResult(null) } }
            }
        } catch(e:CancellationException) { throw e }
        catch(e:Throwable) { /* unreadable store: start empty */ }
    }
}

/** Decode in the user's browser. Reference images are downsampled before shared framing;
 * atlas dimensions must match the validated packet exactly.
 */
private suspend fun decodePixels(file:dynamic,expectedWidth:Int?=null,expectedHeight:Int?=null):Triple<Int,Int,IntArray> {
    val image=(window.asDynamic().createImageBitmap(file) as Promise<dynamic>).await()
    try {
        val originalWidth=image.width as Int;val originalHeight=image.height as Int
        require(originalWidth>0 && originalHeight>0 && originalWidth.toLong()*originalHeight<=40_000_000) { "Invalid or oversized image." }
        if(expectedWidth!=null) require(originalWidth==expectedWidth && originalHeight==expectedHeight) { "Texture dimensions changed." }
        val scale=if(expectedWidth==null) minOf(1.0,IMAGE_SIZE*2.0/maxOf(originalWidth,originalHeight)) else 1.0
        val width=(originalWidth*scale).toInt().coerceAtLeast(1);val height=(originalHeight*scale).toInt().coerceAtLeast(1)
        val surface=document.createElement("canvas").asDynamic()
        surface.width=width;surface.height=height
        val context=surface.getContext("2d")
        context.drawImage(image,0,0,width,height)
        val data=context.getImageData(0,0,width,height).data
        val pixels=IntArray(width*height){i->
            val p=i*4
            ((data[p+3] as Int) shl 24) or ((data[p] as Int) shl 16) or
                ((data[p+1] as Int) shl 8) or (data[p+2] as Int)
        }
        return Triple(width,height,pixels)
    } finally {image.close()}
}

private fun blob(bytes:ByteArray,mime:String):dynamic {
    val length=bytes.size
    val data=js("new Uint8Array(length)")
    for(i in bytes.indices) data[i]=bytes[i].toInt() and 255
    val parts=arrayOf(data)
    val options=js("({})");options.type=mime
    return js("new Blob(parts, options)")
}
private fun download(bytes:ByteArray,name:String,mime:String) {
    val url=window.asDynamic().URL.createObjectURL(blob(bytes,mime)) as String
    val anchor=document.createElement("a") as HTMLElement
    anchor.setAttribute("href",url);anchor.setAttribute("download",name)
    document.body!!.appendChild(anchor)
    try { anchor.click() } finally {
        anchor.parentNode?.removeChild(anchor)
        window.setTimeout({window.asDynamic().URL.revokeObjectURL(url)},60_000)
    }
}
