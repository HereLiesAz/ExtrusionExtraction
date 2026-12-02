package com.hereliesaz.extrusionextraction.shared

import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.*
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.parsing.DOMParser
import kotlin.js.Promise

/** Run a suspending body as the Promise kotlin-test-js waits on. */
internal fun runAsync(block:suspend CoroutineScope.()->Unit):Promise<Unit> = GlobalScope.promise { block() }

internal suspend fun fetchText(path:String):String {
    val response=(window.asDynamic().fetch(path) as Promise<dynamic>).await()
    require(response.ok as Boolean) { "Cannot read $path" }
    return (response.text() as Promise<String>).await()
}

/** The workspace's own sources: index.html, workspace.css and every Kotlin file, keyed by path under jsMain. */
internal suspend fun workspaceSources():Map<String,String> {
    val names=JSON.parse<Array<String>>(fetchText("/workspace-sources.json"))
    return names.associateWith { fetchText("/workspace-source/$it") }
}

internal suspend fun waitUntil(what:String,timeoutMillis:Long=4000,condition:()->Boolean) {
    val end=window.performance.now()+timeoutMillis
    while(!condition()) {
        check(window.performance.now()<end) { "Timed out waiting for $what" }
        delay(20)
    }
}

/** An in-memory store that records what the workspace asked it to keep. */
internal class MemoryStore(var references:List<ViewImage> = emptyList(),var settings:Settings?=null,var result:ByteArray?=null):WorkspaceStore {
    var writes=0
    override suspend fun load()=StoredWorkspace(references,settings,result)
    override suspend fun putReferences(images:List<ViewImage>) { references=images;writes++ }
    override suspend fun putSettings(settings:Settings) { this.settings=settings;writes++ }
    override suspend fun putResult(bytes:ByteArray?) { result=bytes;writes++ }
}

/** A store that fails every call, the way a private window or a full disk does. */
internal class BrokenStore(private val failure:Throwable=IllegalStateException("QuotaExceededError")):WorkspaceStore {
    var attempts=0
    override suspend fun load():StoredWorkspace { attempts++;throw failure }
    override suspend fun putReferences(images:List<ViewImage>) { attempts++;throw failure }
    override suspend fun putSettings(settings:Settings) { attempts++;throw failure }
    override suspend fun putResult(bytes:ByteArray?) { attempts++;throw failure }
}

/** A store whose read never answers. */
internal class HangingStore:WorkspaceStore {
    override suspend fun load():StoredWorkspace { awaitCancellation() }
    override suspend fun putReferences(images:List<ViewImage>) {}
    override suspend fun putSettings(settings:Settings) {}
    override suspend fun putResult(bytes:ByteArray?) {}
}

internal object Page {
    private const val STYLE="workspace-css-under-test"

    /** Put the real index.html and workspace.css on the test page, then start the workspace against [store]. */
    suspend fun mount(store:WorkspaceStore=MemoryStore(),undoMillis:Int=UNDO_MILLIS,awaitReady:Boolean=true):Workspace {
        val html=fetchText("/workspace-source/resources/index.html")
        val css=fetchText("/workspace-source/resources/workspace.css")
        clear()
        val style=document.createElement("style")
        style.id=STYLE;style.textContent=css
        document.head!!.appendChild(style)
        val parsed=DOMParser().parseFromString(html,"text/html")
        val host=document.createElement("div") as HTMLElement
        host.id="page-under-test"
        host.innerHTML=(parsed.body as HTMLElement).innerHTML
        for(tag in listOf("script","noscript")) {
            val nodes=host.querySelectorAll(tag)
            for(i in nodes.length-1 downTo 0) nodes.item(i)!!.parentNode!!.removeChild(nodes.item(i)!!)
        }
        document.body!!.appendChild(host)
        val workspace=startWorkspace(store,undoMillis)
        if(awaitReady) workspace.ready.join()
        return workspace
    }

    fun clear() {
        document.getElementById(STYLE)?.let { it.parentNode?.removeChild(it) }
        for(id in listOf("page-under-test","viewer")) document.getElementById(id)?.let { it.parentNode?.removeChild(it) }
    }

    fun element(id:String)=document.getElementById(id) as HTMLElement
    fun input(id:String)=document.getElementById(id) as HTMLInputElement
    fun all(selector:String):List<HTMLElement> {
        val nodes=document.querySelectorAll(selector)
        return List(nodes.length){ nodes.item(it) as HTMLElement }
    }
    fun button(kind:String,name:String)=all("#referenceList button[data-kind=\"$kind\"]").firstOrNull { it.getAttribute("aria-label")==name }
    fun drawn(e:HTMLElement?)=e!=null && e.getBoundingClientRect().let { it.width>0 && it.height>0 }
    fun names()=all("#referenceList li.reference .name").map { it.textContent!! }
}
