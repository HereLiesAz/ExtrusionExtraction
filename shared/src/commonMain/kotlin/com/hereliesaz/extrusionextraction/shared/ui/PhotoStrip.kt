package com.hereliesaz.extrusionextraction.shared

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import compose.conveyance.foundation.ConveyReversal
import compose.conveyance.foundation.ConveyReversalState
import androidx.compose.ui.zIndex
import kotlin.math.abs

/** Reference thumbnails. Tap selects; press and hold, then drag sideways, reorders; swipe a thumbnail up or down,
 * or tap its corner badge, removes it. Every target is at least [Touch.target] wide and tall.
 * A removed photo leaves a compact reversible residue in the slot it held ([ConveyReversal]); tapping it calls
 * [onRestore], and when its window elapses [onSettle] reports that the removal is final.
 */
@Composable
internal fun PhotoStrip(images:List<ViewImage>,selected:ViewImage?,busy:Boolean,bitmap:(ViewImage)->ImageBitmap,
                        onSelect:(ViewImage)->Unit,onMove:(ViewImage,Int)->Unit,onRemove:(ViewImage)->Unit,
                        removed:RemovedReference?,onRestore:()->Unit,onSettle:()->Unit,modifier:Modifier=Modifier) {
    val density=LocalDensity.current
    val slot=with(density){ (Touch.thumbnail+8.dp).toPx() }
    val extent=with(density){ Touch.thumbnail.toPx() }
    val current by rememberUpdatedState(images)
    var dragging by remember { mutableStateOf<ViewImage?>(null) }
    var dragX by remember { mutableStateOf(0f) }
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        for((index,image) in images.withIndex()) {
            if(removed!=null && removed.index==index) key(removed) { RemovalResidue(removed,onRestore,onSettle) }
            key(image) {
            var swipe by remember { mutableStateOf(0f) }
            val lifted=dragging===image
            Column(Modifier.width(Touch.thumbnail).zIndex(if(lifted) 1f else 0f)
                .graphicsLayer {
                    translationX=if(lifted) dragX else 0f;translationY=swipe
                    val scale=if(lifted) 1.06f else 1f;scaleX=scale;scaleY=scale
                    alpha=1f-(abs(swipe)/extent).coerceIn(0f,.6f)
                }
                .pointerInput(image,busy) {
                    if(!busy) detectDragGesturesAfterLongPress(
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
                .draggable(rememberDraggableState { if(!busy) swipe+=it },Orientation.Vertical,
                    onDragStopped={ if(!busy && swipeDismisses(swipe,extent)) onRemove(image);swipe=0f }),
                horizontalAlignment=Alignment.CenterHorizontally) {
                Box {
                    Image(remember(image){bitmap(image)},image.name,
                        Modifier.size(Touch.thumbnail)
                            .border(3.dp,if(selected===image) MaterialTheme.colorScheme.primary else Color.Transparent)
                            .clickable(role=Role.Button,onClickLabel="Show ${image.name}") { onSelect(image) },
                        contentScale=ContentScale.Fit)
                    Box(Modifier.align(Alignment.TopEnd).size(Touch.badge)
                        .clickable(role=Role.Button,onClickLabel="Remove ${image.name}") { if(!busy) onRemove(image) },
                        contentAlignment=Alignment.Center) {
                        Box(Modifier.size(28.dp).clip(CircleShape).background(Color(0xCC000000)),contentAlignment=Alignment.Center) {
                            Text("✕",color=Color.White,style=MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                Text("${index+1}. ${image.name}",maxLines=1,overflow=TextOverflow.Ellipsis,
                    style=MaterialTheme.typography.labelSmall)
            }
            }
        }
        if(removed!=null && removed.index>=images.size) key(removed) { RemovalResidue(removed,onRestore,onSettle) }
    }
}

/** The collapsed remains of a removed photo. It holds its slot for [REMOVAL_WINDOW_MILLIS]; a tap restores it. */
@Composable
private fun RemovalResidue(removed:RemovedReference,onRestore:()->Unit,onSettle:()->Unit) {
    val state=remember(removed) { ConveyReversalState(listOf(removed)).also { it.destroy(removed) } }
    // The reversal state only knows pending and committed; translate its two exits into the app's restore and settle.
    LaunchedEffect(state.pending,state.items) {
        if(state.pending==null) { if(removed in state.items) onRestore() else onSettle() }
    }
    ConveyReversal(item=removed,state=state,windowMillis=REMOVAL_WINDOW_MILLIS,residueHeight=Touch.target,
        modifier=Modifier.width(Touch.thumbnail).semantics { contentDescription="Restore ${removed.image.name}" },
        residueContent={
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant),contentAlignment=Alignment.Center) {
                Text("Undo",color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelLarge)
            }
        }) {}
}

private const val REMOVAL_WINDOW_MILLIS=4000L
