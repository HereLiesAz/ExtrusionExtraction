package com.hereliesaz.extrusionextraction.shared

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import compose.conveyance.foundation.ConveyGate
import compose.conveyance.foundation.ConveyReversal
import compose.conveyance.foundation.ConveyReversalState
import compose.conveyance.foundation.conveyGateLocation
import kotlin.math.abs

/** What the strip shows beyond the photos themselves. */
internal class StripState(val selected:ViewImage?,val flagged:String?,val fragments:Map<ViewImage,EdgeFragments>,
                          val skipped:Set<String>,val busy:Boolean,
                          /** Estimated azimuth in degrees from the first photo, by file name; empty when none was estimated. */
                          val azimuths:Map<String,Float> = emptyMap(),
                          /** The engine's foreground for each photo, by file name (a [MASK_PREVIEW] grid); empty when none was kept. */
                          val masks:Map<String,ByteArray> = emptyMap())

/** The film strip: [EeSpace.frame] frames in the order the engine will read them. The first is the front and carries a
 * white dot; a frame with detached fragments carries a red one. Tap selects. Press and hold, then drag sideways, reorders.
 * Pull a frame up out of the strip to remove it (the same actions are published for assistive tech, since the gestures
 * are not the only way). Empty slots up to [VIEW_COUNT] are drawn as outlines: the strip says how many photos are owed
 * and the first of them is where a blocked act escorts to.
 * A removed photo leaves a reversible residue in the slot it held ([ConveyReversal]); touching it calls [onRestore], and
 * when its window passes [onSettle] reports the removal as final.
 */
@Composable
internal fun FilmStrip(images:List<ViewImage>,state:StripState,bitmap:(ViewImage)->ImageBitmap,photosGate:ConveyGate,
                       onSelect:(ViewImage)->Unit,onMove:(ViewImage,Int)->Unit,onRemove:(ViewImage)->Unit,onAdd:()->Unit,
                       removed:RemovedReference?,onRestore:()->Unit,onSettle:()->Unit,modifier:Modifier=Modifier) {
    val density=LocalDensity.current
    val slot=with(density){ (EeSpace.frame+EeSpace.tight).toPx() }
    val extent=with(density){ EeSpace.frame.toPx() }
    val current by rememberUpdatedState(images)
    var dragging by remember { mutableStateOf<ViewImage?>(null) }
    var dragX by remember { mutableStateOf(0f) }
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=EeSpace.gutter),
        horizontalArrangement=Arrangement.spacedBy(EeSpace.tight),verticalAlignment=Alignment.Bottom) {
        for((index,image) in images.withIndex()) {
            if(removed!=null && removed.index==index) key(removed) { RemovalResidue(removed,onRestore,onSettle) }
            key(image) {
                var swipe by remember { mutableStateOf(0f) }
                val lifted=dragging===image
                val on=state.selected===image
                val bad=state.flagged==image.name
                val label=Copy.frameLabel(index,images.size,image.name,index==0)
                Box(Modifier.size(EeSpace.frame).zIndex(if(lifted) 1f else 0f)
                    .graphicsLayer {
                        translationX=if(lifted) dragX else 0f;translationY=swipe
                        alpha=1f-(abs(swipe)/extent).coerceIn(0f,.7f)
                    }
                    .semantics {
                        contentDescription=label;selected=on
                        customActions=buildList {
                            if(index>0) add(CustomAccessibilityAction("Move earlier") { onMove(image,-1);true })
                            if(index<images.lastIndex) add(CustomAccessibilityAction("Move later") { onMove(image,1);true })
                            add(CustomAccessibilityAction("Remove") { onRemove(image);true })
                        }
                    }
                    .pointerInput(image,state.busy) {
                        if(!state.busy) detectDragGesturesAfterLongPress(
                            onDragStart={ dragging=image;dragX=0f },
                            onDrag={ change,amount -> change.consume();dragX+=amount.x },
                            onDragEnd={
                                val from=current.indexOf(image)
                                if(from>=0) {
                                    val to=reorderTarget(from,dragX,slot,current.size)
                                    if(to!=from) onMove(image,to-from)
                                }
                                dragging=null;dragX=0f
                            },
                            onDragCancel={ dragging=null;dragX=0f })
                    }
                    .draggable(rememberDraggableState { if(!state.busy && swipe+it<=0f) swipe+=it },Orientation.Vertical,
                        onDragStopped={ if(!state.busy && swipeDismisses(swipe,extent)) onRemove(image);swipe=0f })
                    .clickable(role=Role.Button,onClickLabel="Show $label") { onSelect(image) }
                    .border(if(on || bad) EeSpace.selection else EeSpace.hairline,
                        if(bad) EeColor.Failure else if(on) EeColor.Emphasis else EeColor.Hairline)) {
                    Image(remember(image){ bitmap(image) },null,Modifier.fillMaxSize().padding(2.dp),contentScale=ContentScale.Fit)
                    state.masks[image.name]?.let { MaskVeil(it) }
                    if(index==0) Box(Modifier.align(Alignment.TopStart).padding(5.dp).size(6.dp).background(EeColor.Emphasis,CircleShape))
                    if((state.fragments[image]?.count ?: 0)>0) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(6.dp).background(EeColor.Failure,CircleShape))
                    if(image.name in state.skipped) Text("Skipped",Modifier.align(Alignment.BottomCenter).background(EeColor.Black.copy(alpha=.8f)).fillMaxWidth(),
                        style=MaterialTheme.typography.labelSmall,color=EeColor.Text,maxLines=1,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
        if(removed!=null && removed.index>=images.size) key(removed) { RemovalResidue(removed,onRestore,onSettle) }
        if(state.azimuths.isNotEmpty()) AzimuthRing(images,state)
        val owed=(VIEW_COUNT-images.size).coerceAtLeast(0)
        for(i in 0 until owed) {
            val first=i==0
            Box(Modifier.size(EeSpace.frame).semantics { contentDescription="Add a photograph" }
                .then(if(first) Modifier.conveyGateLocation(photosGate) else Modifier)
                .clickable(role=Role.Button,onClick=onAdd),contentAlignment=Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    drawRect(EeColor.Border,style=Stroke(1.dp.toPx(),pathEffect=PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(),6.dp.toPx()))))
                    val c=Offset(size.width/2,size.height/2);val r=size.minDimension*.14f
                    drawLine(EeColor.Secondary,Offset(c.x-r,c.y),Offset(c.x+r,c.y),1.6.dp.toPx())
                    drawLine(EeColor.Secondary,Offset(c.x,c.y-r),Offset(c.x,c.y+r),1.6.dp.toPx())
                }
            }
        }
        // With four or more photos there is no empty slot to point at; a blocked act still needs somewhere to land.
        if(owed==0) Box(Modifier.size(EeSpace.frame).semantics { contentDescription="Add a photograph" }
            .conveyGateLocation(photosGate).clickable(role=Role.Button,onClick=onAdd),contentAlignment=Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(EeColor.Hairline,style=Stroke(1.dp.toPx()))
                val c=Offset(size.width/2,size.height/2);val r=size.minDimension*.14f
                drawLine(EeColor.Secondary,Offset(c.x-r,c.y),Offset(c.x+r,c.y),1.6.dp.toPx())
                drawLine(EeColor.Secondary,Offset(c.x,c.y-r),Offset(c.x,c.y+r),1.6.dp.toPx())
            }
        }
    }
}

/** Dims what the engine treated as background, over the photo it sits on: the part left bright is the part that was
 * modelled. Decoration only; the frame's own description carries the meaning.
 */
@Composable
private fun MaskVeil(preview:ByteArray) {
    val runs=remember(preview) { backgroundRuns(preview) }
    Canvas(Modifier.fillMaxSize().padding(2.dp)) {
        val cell=size.minDimension/MASK_PREVIEW
        val left=(size.width-cell*MASK_PREVIEW)/2;val top=(size.height-cell*MASK_PREVIEW)/2
        for(run in runs) drawRect(EeColor.Black.copy(alpha=.62f),Offset(left+run[1]*cell,top+run[0]*cell),
            androidx.compose.ui.geometry.Size((run[2]-run[1])*cell,cell))
    }
}

/** Where the engine believes each photo was taken from: a ring seen from above, the first photo at the top, one dot per
 * photo at its estimated azimuth. The chosen photo's dot is white and larger; a photo the engine skipped as a duplicate
 * viewpoint is a hollow dot. It is read by assistive tech as the list of angles.
 */
@Composable
private fun AzimuthRing(images:List<ViewImage>,state:StripState) {
    val known=images.mapNotNull { image -> state.azimuths[image.name]?.let { image to it } }
    if(known.isEmpty()) return
    Canvas(Modifier.size(EeSpace.frame).semantics {
        contentDescription="Estimated viewpoints: "+known.joinToString(", ") { (image,deg) -> "${image.name} ${deg.toInt()} degrees" }
    }) {
        val c=Offset(size.width/2,size.height/2);val r=size.minDimension*.38f
        drawCircle(EeColor.Hairline,r,c,style=Stroke(1.dp.toPx()))
        for((image,deg) in known) {
            val at=ringPoint(deg,r,c.x,c.y)
            val chosen=state.selected===image
            val hollow=image.name in state.skipped
            val dot=Offset(at.first,at.second)
            val radius=(if(chosen) 4.5.dp else 3.dp).toPx()
            if(hollow) drawCircle(EeColor.Secondary,radius,dot,style=Stroke(1.2.dp.toPx()))
            else drawCircle(if(chosen) EeColor.Emphasis else EeColor.Secondary,radius,dot)
        }
    }
}

/** The point on a ring of [radius] about ([cx],[cy]) for an azimuth in degrees, 0 at the top and increasing clockwise. */
internal fun ringPoint(degrees:Float,radius:Float,cx:Float,cy:Float):Pair<Float,Float> {
    val a=degrees*kotlin.math.PI.toFloat()/180f
    return (cx+radius*kotlin.math.sin(a)) to (cy-radius*kotlin.math.cos(a))
}

/** The collapsed remains of a removed photo. It holds its slot for [REMOVAL_WINDOW_MILLIS]; a touch restores it. */
@Composable
private fun RemovalResidue(removed:RemovedReference,onRestore:()->Unit,onSettle:()->Unit) {
    val state=remember(removed) { ConveyReversalState(listOf(removed)).also { it.destroy(removed) } }
    // The reversal state only knows pending and committed; translate its two exits into the app's restore and settle.
    LaunchedEffect(state.pending,state.items) {
        if(state.pending==null) { if(removed in state.items) onRestore() else onSettle() }
    }
    ConveyReversal(item=removed,state=state,windowMillis=REMOVAL_WINDOW_MILLIS,residueHeight=Touch.target,
        modifier=Modifier.width(EeSpace.frame).semantics { contentDescription="Restore ${removed.image.name}" },
        residueContent={
            Box(Modifier.fillMaxSize().background(EeColor.Raised).border(EeSpace.hairline,EeColor.Border),contentAlignment=Alignment.Center) {
                Text(Copy.UNDO,color=EeColor.Text,style=MaterialTheme.typography.labelSmall)
            }
        }) {}
}

internal const val REMOVAL_WINDOW_MILLIS=4000L
