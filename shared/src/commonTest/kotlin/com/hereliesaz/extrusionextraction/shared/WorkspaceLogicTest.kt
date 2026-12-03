package com.hereliesaz.extrusionextraction.shared

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private val triangle=GeneratedModel(Mesh(listOf(Vec3(-1f,-1f,0f),Vec3(1f,-1f,0f),Vec3(0f,1f,0f)),
    List(3){ Vec3(.5f,.5f,.5f) },intArrayOf(0,1,2)),null,null,byteArrayOf(1,2,3,4,5,6,7,8))
private fun session()=ReconstructionSession(triangle,{ _,_ -> triangle })

/** The workspace rules that used to live inside App's composition: inputs never delete a finished model, a stop is
 * safe at any moment, one bad photograph does not discard the batch, and the Hero follows all of it.
 */
class WorkspaceLogicTest {
    private class Rig {
        var installed=true
        val working=mutableListOf<Boolean>()
        var saved:ByteArray?=null
        var generate:suspend (List<ViewImage>,Int,Boolean,(String)->Unit)->ReconstructionSession={ _,_,_,_ -> session() }
        var picked:List<ViewImage> = emptyList()
    }

    private fun image(name:String)=ViewImage(name,IntArray(IMAGE_SIZE*IMAGE_SIZE){0xff808080.toInt()})
    private fun photos(n:Int)=List(n){ image("p$it") }

    private fun workspace(rig:Rig=Rig()):Pair<Workspace,Rig> {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val platform=Platform(
            modelInstalled={ rig.installed },selectModel={_,_->},download={ rig.installed=true },
            segmentationInstalled={true},downloadForeground={},selectForeground={_,_->},
            learnedAvailable={false},learnedRuntimeIssue={null},learnedInstalled={false},downloadLearned={},selectLearned={_,_->},
            selectImages={ done -> done(Result.success(rig.picked)) },
            save={ bytes,done -> rig.saved=bytes;done(Result.success(Unit)) },saveColabJob={_,done -> done(Result.success(Unit)) },
            importColabResult={},openColab={error("no browser")},authorizeColab={},
            generate={ a,b,c,d -> rig.generate(a,b,c,d) },reshape={ model,_ -> model },
            onWorking={ rig.working+=it },metered={true})
        return Workspace(scope,platform) to rig
    }

    private fun generated(n:Int=VIEW_COUNT):Workspace {
        val (ws,_)=workspace()
        ws.accept(photos(n)); ws.generate()
        assertNotNull(ws.model,"the fake engine finishes at once")
        return ws
    }

    @Test fun generateRunsOnlyWithEnoughPhotographs() {
        val (ws,rig)=workspace()
        ws.accept(photos(VIEW_COUNT-1)); ws.generate()
        assertNull(ws.model); assertTrue(rig.working.isEmpty())
        assertEquals(HeroKind.ADD_MORE,ws.hero)
    }

    @Test fun finishedGenerationShowsTheModelAndOffersExport() {
        val ws=generated()
        assertTrue(ws.showMesh); assertFalse(ws.stale)
        assertEquals(HeroKind.EXPORT,ws.hero)
        assertEquals(Activity.IDLE,ws.activity)
    }

    @Test fun removingAPhotographKeepsTheModelAndMarksItOutOfDate() {
        val ws=generated()
        val model=ws.model
        ws.remove(ws.images.last())
        assertSame(model,ws.model,"the finished model is never deleted by an input change")
        assertTrue(ws.stale)
        assertEquals(HeroKind.GENERATE,ws.hero)
    }

    @Test fun everyInputMarksStaleAndNoneDeletes() {
        val inputs:List<(Workspace)->Unit> = listOf(
            { it.accept(photos(1)) },{ it.move(it.images[1],-1) },{ it.chooseDetail(MeshDetail.entries.first { d -> d!=it.detail }) },
            { it.chooseOutline(!it.outlineSubject) })
        for(change in inputs) {
            val ws=generated(); val model=ws.model
            change(ws)
            assertTrue(ws.stale,"stale after an input change")
            assertSame(model,ws.model)
        }
    }

    @Test fun exportSavesWhatIsOnScreenEvenWhenOutOfDate() {
        val (ws,rig)=workspace()
        ws.accept(photos(VIEW_COUNT)); ws.generate(); ws.remove(ws.images.first())
        assertTrue(ws.stale)
        ws.export()
        assertContentEquals(triangle.glb,rig.saved)
        assertEquals(Copy.SAVED,ws.notice)
    }

    @Test fun regeneratingClearsTheStaleMarker() {
        val ws=generated()
        ws.accept(photos(1)); assertTrue(ws.stale)
        ws.generate()
        assertFalse(ws.stale)
        assertEquals(HeroKind.EXPORT,ws.hero)
    }

    @Test fun theEnginesForegroundsReachTheWorkspaceByFileName() {
        val (ws,rig)=workspace()
        val grid=ByteArray(MASK_PREVIEW*MASK_PREVIEW){ 1 }
        rig.generate={ _,_,_,_ -> ReconstructionSession(triangle,{ _,_ -> triangle },foregroundPreviews=listOf(grid,null,grid,null)) }
        ws.accept(photos(VIEW_COUNT)); ws.generate()
        assertEquals(setOf("p0","p2"),ws.viewMasks.keys,"a photo without a mask has none")
        assertSame(grid,ws.viewMasks["p0"])
    }

    @Test fun masksOfTheWrongCountAreDroppedNotMisassigned() {
        val (ws,rig)=workspace()
        rig.generate={ _,_,_,_ -> ReconstructionSession(triangle,{ _,_ -> triangle },foregroundPreviews=listOf(ByteArray(MASK_PREVIEW*MASK_PREVIEW))) }
        ws.accept(photos(VIEW_COUNT)); ws.generate()
        assertTrue(ws.viewMasks.isEmpty())
    }

    @Test fun importingAModelDropsTheMasksOfTheLastGeneration() {
        val (ws,rig)=workspace()
        rig.generate={ _,_,_,_ -> ReconstructionSession(triangle,{ _,_ -> triangle },foregroundPreviews=List(VIEW_COUNT){ ByteArray(MASK_PREVIEW*MASK_PREVIEW) }) }
        ws.accept(photos(VIEW_COUNT)); ws.generate()
        assertEquals(VIEW_COUNT,ws.viewMasks.size)
        ws.acceptColab(mapOf(RigMode.NONE to triangle))
        assertTrue(ws.viewMasks.isEmpty())
    }

    @Test fun removalIsReversibleInPlace() {
        val (ws,_)=workspace()
        ws.accept(photos(VIEW_COUNT))
        val second=ws.images[1]
        ws.remove(second)
        assertEquals(VIEW_COUNT-1,ws.images.size)
        ws.undoRemove()
        assertEquals(VIEW_COUNT,ws.images.size)
        assertSame(second,ws.images[1],"restored to the slot it left")
        assertNull(ws.removed)
    }

    @Test fun settlingMakesARemovalFinal() {
        val (ws,_)=workspace()
        ws.accept(photos(VIEW_COUNT))
        ws.remove(ws.images[0]); ws.settleRemoval(); ws.undoRemove()
        assertEquals(VIEW_COUNT-1,ws.images.size)
    }

    @Test fun anOverfullBatchIsAcceptedUpToTheLimitAndSaysSo() {
        val (ws,_)=workspace()
        ws.accept(photos(MAX_REFERENCES+6))
        assertEquals(MAX_REFERENCES,ws.images.size)
        assertEquals("Took $MAX_REFERENCES of ${MAX_REFERENCES+6}. $MAX_REFERENCES is the limit.",ws.notice)
        ws.accept(photos(2))
        assertEquals(MAX_REFERENCES,ws.images.size)
        assertEquals("$MAX_REFERENCES is the limit.",ws.notice)
    }

    @Test fun addingThroughThePlatformPickerAcceptsThePickedPhotographs() {
        val (ws,rig)=workspace()
        rig.picked=photos(VIEW_COUNT)
        ws.add()
        assertEquals(VIEW_COUNT,ws.images.size)
        assertEquals(Activity.IDLE,ws.activity)
        assertSame(ws.images.first(),ws.selected)
    }

    @Test fun stoppingMidGenerationIsSafeAndSaysSo() {
        val rig=Rig(); val gate=CompletableDeferred<ReconstructionSession>()
        rig.generate={ _,_,_,_ -> gate.await() }
        val (ws,_)=workspace(rig)
        ws.accept(photos(VIEW_COUNT)); ws.generate()
        assertEquals(Activity.GENERATING,ws.activity); assertEquals(HeroKind.WORKING,ws.hero)
        ws.cancel()
        assertEquals(Activity.IDLE,ws.activity)
        assertEquals(Copy.CANCELLED,ws.notice)
        assertNull(ws.model); assertEquals(listOf(true,false),rig.working,"the platform is told the work started and stopped")
        assertEquals(VIEW_COUNT,ws.images.size,"nothing is lost by stopping")
        ws.cancel()                       // a second stop is harmless
    }

    @Test fun aBadPhotographEscortsToItAndKeepsTheBatch() {
        val rig=Rig(); rig.generate={ _,_,_,_ -> throw IllegalStateException("No reliable foreground in p2.") }
        val (ws,_)=workspace(rig)
        ws.accept(photos(VIEW_COUNT)); ws.generate()
        assertEquals("p2",ws.flagged)
        assertEquals("p2",ws.selected?.name,"the strip selects the photograph at fault")
        assertEquals(VIEW_COUNT,ws.images.size,"the batch is kept")
        assertEquals(HeroKind.AGAIN,ws.hero)
        assertEquals("No outline found in p2.",ws.failure?.short)
        assertEquals(Activity.IDLE,ws.activity); assertEquals(listOf(true,false),rig.working)
    }

    @Test fun anInputChangeClearsAFailureAndTheHeroOffersGenerateAgain() {
        val rig=Rig(); rig.generate={ _,_,_,_ -> error("boom") }
        val (ws,_)=workspace(rig)
        ws.accept(photos(VIEW_COUNT)); ws.generate()
        assertEquals(HeroKind.AGAIN,ws.hero)
        ws.remove(ws.images[0]); ws.undoRemove()
        assertNull(ws.failure); assertEquals(HeroKind.GENERATE,ws.hero)
    }

    @Test fun theFirstGenerateStatesWhatItWillDownload() {
        val rig=Rig(); rig.installed=false
        val (ws,_)=workspace(rig)
        ws.accept(photos(VIEW_COUNT))
        assertEquals(413,ws.pendingMegabytes)
        rig.installed=true; ws.refresh()
        assertEquals(0,ws.pendingMegabytes)
    }

    @Test fun inputsAreIgnoredWhileWorking() {
        val rig=Rig(); val gate=CompletableDeferred<ReconstructionSession>()
        rig.generate={ _,_,_,_ -> gate.await() }
        val (ws,_)=workspace(rig)
        ws.accept(photos(VIEW_COUNT)); ws.generate()
        val before=ws.images
        ws.remove(before[0]); ws.move(before[1],1); ws.chooseDetail(MeshDetail.entries.first { it!=ws.detail })
        assertSame(before,ws.images)
        ws.generate()                    // a second Generate does not start a second job
        assertEquals(listOf(true),rig.working)
        gate.cancel(CancellationException("test over"))
    }

    @Test fun snapshotRoundTripsTheWorkspace() {
        val ws=generated()
        ws.smoothing=.5f
        val snapshot=ws.snapshot()
        val (other,_)=workspace()
        other.restore(snapshot)
        assertEquals(ws.images.size,other.images.size)
        assertEquals(.5f,other.smoothing)
        assertNotNull(other.model)
    }
}
