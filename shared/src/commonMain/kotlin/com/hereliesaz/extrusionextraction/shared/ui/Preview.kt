package com.hereliesaz.extrusionextraction.shared

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import compose.conveyance.foundation.ConveyYield
import compose.conveyance.foundation.conveyYield
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.exp
import kotlin.math.min

private const val ORBIT_RADIANS_PER_PIXEL = .01f
private const val MAX_SPIN = 12f
private const val WHEEL_ZOOM_PER_NOTCH = .12f

/** Pointer handlers shared by the model and reference viewers.
 * One finger (or the primary mouse button) calls [onOrbit]; two fingers, or the secondary mouse button,
 * zoom and pan through [onTransform]; releasing a one-finger drag reports its velocity to [onFling].
 * Tap handling is added separately so a double tap never competes with a drag.
 */
private fun Modifier.cameraGestures(onTouch:()->Unit,onOrbit:(Offset)->Unit,
                                    onTransform:(zoom:Float,pan:Offset,centroid:Offset)->Unit,
                                    onFling:(Offset)->Unit):Modifier =
    pointerInput(Unit) {
        awaitEachGesture {
            val down=awaitFirstDown(requireUnconsumed=false)
            onTouch()
            val tracker=VelocityTracker();tracker.addPosition(down.uptimeMillis,down.position)
            // Pinching latches `transformed` so lifting one finger cannot jump the camera. A secondary-button drag is a
            // single-pointer pan that must continue every move, so it is tracked apart from that latch.
            var transformed=false;var secondary=false
            do {
                val event=awaitPointerEvent()
                val pressed=event.changes.filter { it.pressed }
                if(pressed.size>=2) {
                    transformed=true
                    onTransform(event.calculateZoom(),event.calculatePan(),event.calculateCentroid())
                    event.changes.forEach { it.consume() }
                } else if(pressed.size==1 && !transformed) {
                    val change=pressed.first()
                    val delta=change.positionChange()
                    if(secondary || event.buttons.isSecondaryPressed) { secondary=true;onTransform(1f,delta,change.position) }
                    else { onOrbit(delta);tracker.addPosition(change.uptimeMillis,change.position) }
                    change.consume()
                }
            } while(event.changes.any { it.pressed })
            if(!transformed && !secondary) {
                val v=tracker.calculateVelocity()
                onFling(Offset(v.x,v.y))
            }
        }
    }.pointerInput(Unit) {
        // Mouse wheel zooms about the cursor; touch screens never produce scroll events.
        awaitPointerEventScope {
            while(true) {
                val event=awaitPointerEvent()
                if(event.type==PointerEventType.Scroll) {
                    val change=event.changes.first()
                    onTransform(exp(-change.scrollDelta.y*WHEEL_ZOOM_PER_NOTCH),Offset.Zero,change.position)
                    event.changes.forEach { it.consume() }
                }
            }
        }
    }

/** Pointer position and pixel delta expressed as fractions of the square the image is fitted into. */
private fun IntSize.side()=min(width,height).coerceAtLeast(1).toFloat()

private fun ViewTransform.applied(zoom:Float,pan:Offset,centroid:Offset,size:IntSize):ViewTransform {
    val side=size.side()
    val focusX=(centroid.x-size.width/2f)/side;val focusY=(centroid.y-size.height/2f)/side
    return zoomedAround(zoom,focusX,focusY).pannedBy(pan.x/side,pan.y/side)
}

/** Render the selected actual model with independently controlled display layers.
 * Rasterization and PNG decoding happen off the UI thread; the last frame stays visible during rotation.
 * Gestures (never narrated on screen): drag orbits and keeps spinning after a flick, a pinch scales, two fingers pan,
 * a double tap magnifies then resets; with a mouse the wheel scales and the right button pans.
 */
@Composable
internal fun SurfacePreview(model:GeneratedModel,texture:Boolean,wire:Boolean,skeleton:Boolean,
                            bitmap:(ViewImage)->ImageBitmap,decodeTexture:(ByteArray)->IntArray,modifier:Modifier) {
    var yaw by remember { mutableStateOf(0.35f) }
    var pitch by remember { mutableStateOf(0.15f) }
    var view by remember { mutableStateOf(ViewTransform()) }
    var spin by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var frame by remember(model) { mutableStateOf<ImageBitmap?>(null) }
    var pixels by remember(model) { mutableStateOf<IntArray?>(null) }
    var decoded by remember(model) { mutableStateOf(false) }
    var error by remember(model) { mutableStateOf<String?>(null) }
    LaunchedEffect(model) {
        try {
            pixels=withContext(Dispatchers.Default) { model.atlas?.let { decodeTexture(it.png) } }
            decoded=true
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { error="Texture preview failed: ${e.message ?: "Unable to decode atlas"}"; decoded=true }
        catch(e:OutOfMemoryError) { error="Texture preview exceeds available memory."; decoded=true }
    }
    LaunchedEffect(model,decoded,pixels,yaw,pitch,view,texture,wire,skeleton) {
        if(!decoded) return@LaunchedEffect
        try {
            val image=withContext(Dispatchers.Default) {
                val context=currentCoroutineContext()
                renderModelPreview(model,pixels,yaw,pitch,texture,wire,skeleton,view) { context.ensureActive() }
            }
            frame=bitmap(image)
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { error="Preview failed: ${e.message ?: "Unknown error"}" }
        catch(e:OutOfMemoryError) { error="Preview exceeds available memory." }
    }
    LaunchedEffect(spin) {
        var velocity=spin
        if(velocity==Offset.Zero) return@LaunchedEffect
        var last=0L
        while(velocity!=Offset.Zero) {
            withFrameNanos { now ->
                val dt=if(last==0L) 1f/60f else ((now-last)/1e9f).coerceAtMost(.05f)
                last=now
                yaw+=velocity.x*dt;pitch=(pitch+velocity.y*dt).coerceIn(-1.55f,1.55f)
                velocity=Offset(decayedVelocity(velocity.x,dt),decayedVelocity(velocity.y,dt))
            }
        }
    }
    Box(modifier.clipToBounds().onSizeChanged { size=it }
        .pointerInput(model) { detectTapGestures(onDoubleTap={ at ->
            val side=size.side()
            view=view.doubleTapped((at.x-size.width/2f)/side,(at.y-size.height/2f)/side)
        }) }
        .cameraGestures(onTouch={ spin=Offset.Zero },
            onOrbit={ d -> yaw+=d.x*ORBIT_RADIANS_PER_PIXEL;pitch=(pitch+d.y*ORBIT_RADIANS_PER_PIXEL).coerceIn(-1.55f,1.55f) },
            onTransform={ zoom,pan,centroid -> view=view.applied(zoom,pan,centroid,size) },
            onFling={ v -> spin=Offset((v.x*ORBIT_RADIANS_PER_PIXEL).coerceIn(-MAX_SPIN,MAX_SPIN),
                (v.y*ORBIT_RADIANS_PER_PIXEL).coerceIn(-MAX_SPIN,MAX_SPIN)) }),
        contentAlignment=Alignment.Center) {
        frame?.let { Image(it,"Generated model",Modifier.fillMaxSize(),contentScale=ContentScale.Fit) }
        // The wait is the element itself deforming, not a spinner that appears beside it.
        if(frame==null && error==null)
            Box(Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                .conveyYield(ConveyYield.Indeterminate(),MaterialTheme.colorScheme.primary.copy(alpha=.35f)))
        error?.let { Text(it,Modifier.align(Alignment.BottomCenter),color=MaterialTheme.colorScheme.error) }
    }
}

/** A reference photo with pinch zoom, two-finger pan and double-tap reset, so detail can be checked before generating. */
@Composable
internal fun ReferenceViewer(image:ViewImage,bitmap:(ViewImage)->ImageBitmap,modifier:Modifier) {
    var view by remember(image) { mutableStateOf(ViewTransform()) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(modifier.clipToBounds().onSizeChanged { size=it }
        .pointerInput(image) { detectTapGestures(onDoubleTap={ at ->
            val side=size.side()
            view=view.doubleTapped((at.x-size.width/2f)/side,(at.y-size.height/2f)/side)
        }) }
        .pointerInput(image) {
            detectTransformGestures { centroid,pan,zoom,_ -> view=view.applied(zoom,pan,centroid,size) }
        }
        .pointerInput(image) {
            awaitPointerEventScope {
                while(true) {
                    val event=awaitPointerEvent()
                    if(event.type==PointerEventType.Scroll) {
                        val change=event.changes.first()
                        view=view.applied(exp(-change.scrollDelta.y*WHEEL_ZOOM_PER_NOTCH),Offset.Zero,change.position,size)
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        },contentAlignment=Alignment.Center) {
        val side=size.side()
        Image(remember(image){bitmap(image)},image.name,
            Modifier.fillMaxSize().graphicsLayer {
                scaleX=view.zoom;scaleY=view.zoom;translationX=view.panX*side;translationY=view.panY*side
            },contentScale=ContentScale.Fit)
    }
}
