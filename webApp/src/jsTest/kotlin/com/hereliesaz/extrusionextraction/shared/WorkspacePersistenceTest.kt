package com.hereliesaz.extrusionextraction.shared

import kotlinx.browser.document
import kotlinx.coroutines.delay
import org.w3c.dom.HTMLElement
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkspacePersistenceTest {
    private val four=listOf("front.jpg","left.jpg","back.jpg","right.jpg")
    private fun settings(rig:String="NONE")=Settings(48,false,true,true,false,true,false,rig,1.25,-.5)

    @Test fun indexedDbKeepsReferencesSettingsAndResultAcrossAnotherConnection()=runAsync {
        val name="extrusion-test-"+js("Math.random().toString(36).slice(2)")
        val first=IndexedDbStore(name)
        val marked=ViewImage("marked.png",IntArray(IMAGE_SIZE*IMAGE_SIZE){it or (0xff shl 24)},ReferenceBounds(4,5,100,120),true,true)
        first.putReferences(listOf(solid("a.png",0xff112233.toInt()),marked))
        first.putSettings(settings("TEMPLATE"))
        val bytes=triangleResultBytes()
        first.putResult(bytes)
        val loaded=IndexedDbStore(name).load()
        assertEquals(listOf("a.png","marked.png"),loaded.references.map { it.name })
        assertEquals(0xff112233.toInt(),loaded.references[0].argb[17])
        assertContentEquals(marked.argb,loaded.references[1].argb)
        assertEquals(ReferenceBounds(4,5,100,120),loaded.references[1].sourceBounds)
        assertTrue(loaded.references[1].sourceMask && loaded.references[1].croppedForeground)
        val s=loaded.settings!!
        assertEquals(48,s.cells);assertEquals("TEMPLATE",s.rig);assertEquals(1.25,s.yaw);assertEquals(-.5,s.pitch)
        assertEquals(false,s.mask);assertEquals(true,s.template);assertEquals(true,s.wire);assertEquals(false,s.texture)
        assertContentEquals(bytes,loaded.result)
        IndexedDbStore(name).putResult(null)
        assertNull(IndexedDbStore(name).load().result)
    }

    @Test fun referencesOrderAndSettingsSurviveAReload()=runAsync {
        val store=MemoryStore()
        val first=Page.mount(store)
        first.addImages(four.map { solid(it) })
        Page.button("down","Move front.jpg down")!!.click()
        Page.input("cells").value="40"
        Page.input("cells").dispatchEvent(js("new Event('input',{bubbles:true})").unsafeCast<org.w3c.dom.events.Event>())
        Page.input("template").click()
        waitUntil("saved") { store.references.map { it.name }==listOf("left.jpg","front.jpg","back.jpg","right.jpg") && store.settings?.cells==40 && store.settings?.template==true }
        val again=Page.mount(store)
        assertEquals(listOf("left.jpg","front.jpg","back.jpg","right.jpg"),Page.names())
        assertEquals("40",Page.input("cells").value)
        assertEquals("40",Page.element("detail").textContent)
        assertTrue(Page.input("template").checked)
        assertEquals("Add 4/24",Page.element("addLabel").textContent)
        assertEquals(4,again.referenceNames.size)
    }

    @Test fun removalThatWasUndoneIsKeptAndRemovalThatStoodIsNot()=runAsync {
        val store=MemoryStore()
        val workspace=Page.mount(store,undoMillis=60)
        workspace.addImages(four.map { solid(it) })
        Page.button("remove","Remove left.jpg")!!.click()
        waitUntil("residue gone") { Page.all("#referenceList li.residue").isEmpty() }
        waitUntil("saved") { store.references.map { it.name }==listOf("front.jpg","back.jpg","right.jpg") }
    }

    @Test fun theImportedResultSurvivesAReloadAndIsRevalidated()=runAsync {
        val store=MemoryStore()
        val first=Page.mount(store)
        first.importResult(triangleResultBytes(),true)
        waitUntil("result saved") { store.result!=null }
        Page.mount(store)
        assertNotNull(document.getElementById("variant"))
        assertTrue(Page.element("app").classList.contains("has-model"))
        // A stored result that no longer validates is dropped rather than shown.
        val corrupt=MemoryStore(result=triangleResultBytes().also { it[it.size-3]=(it[it.size-3]+1).toByte() })
        Page.mount(corrupt)
        assertNull(document.getElementById("variant"))
        waitUntil("corrupt result discarded") { corrupt.result==null }
    }

    /** No IndexedDB, a private window, a full disk: the workspace works the same and shows nothing about it. */
    @Test fun aStoreThatFailsEverywhereCostsOnlyThePersistence()=runAsync {
        val store=BrokenStore()
        val workspace=Page.mount(store)
        workspace.addImages(four.map { solid(it) })
        Page.button("remove","Remove front.jpg")!!.click()
        workspace.importResult(triangleResultBytes(),true)
        waitUntil("saves attempted") { store.attempts>=3 }
        delay(400)
        assertEquals("",Page.element("status").textContent,"nothing about the failure is shown")
        assertTrue(!Page.element("status").classList.contains("fail"))
        assertEquals(0,Page.all("[disabled]").size)
        Page.element("exportJob").click()
        assertEquals(listOf("left.jpg","back.jpg","right.jpg"),Page.names(),"the list is still live")
    }

    @Test fun aStoreThatNeverAnswersDoesNotHoldTheInterfaceHostage()=runAsync {
        val workspace=Page.mount(HangingStore(),awaitReady=false)
        workspace.addImages(four.map { solid(it) })
        assertEquals(four,Page.names())
        Page.element("exportJob").click()
        waitUntil("job saved while the store hangs") { Page.element("status").textContent=="Job saved" }
    }

    @Test fun noStoreAtAllIsFine()=runAsync {
        val workspace=Page.mount(NoStore)
        workspace.addImages(four.map { solid(it) })
        assertEquals(four,Page.names())
    }
}
