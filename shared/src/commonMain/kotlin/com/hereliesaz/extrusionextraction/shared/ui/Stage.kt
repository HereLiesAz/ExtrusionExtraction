package com.hereliesaz.extrusionextraction.shared

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.alpha
import compose.conveyance.LocalConveyGrammar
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
import kotlinx.coroutines.delay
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

/** True when the system asks for less motion; the wait then fades instead of sweeping. Adapters set it from the OS setting. */
internal val LocalReducedMotion=androidx.compose.runtime.compositionLocalOf { false }

private const val ARROW_RADIANS=.2f
private const val KEY_ZOOM=1.25f
private const val SETTLE_MILLIS=250L
private const val MAX_RENDER=1008

/** Render the selected actual model, lit, with independently controlled display layers.
 * Rasterization and PNG decoding happen off the UI thread; the last frame stays visible during rotation. A frame is drawn
 * quickly while the camera moves and again, supersampled and (when [deviceFrame] is given) at the stage's own pixel size,
 * once it has been still for a moment.
 * Gestures (never narrated on screen): drag orbits and keeps spinning after a flick, a pinch scales, two fingers pan,
 * a double tap magnifies then resets; with a mouse the wheel scales and the right button pans. The same camera answers to
 * the arrow keys and +, - and 0 when the stage has focus, and to named accessibility actions.
 */
@Composable
internal fun SurfacePreview(model:GeneratedModel,colour:Boolean,wire:Boolean,skeleton:Boolean,
                            bitmap:(ViewImage)->ImageBitmap,deviceFrame:((IntArray,Int,Int)->ImageBitmap)?,
                            decodeTexture:(ByteArray)->IntArray,description:String,modifier:Modifier) {
    var yaw by remember { mutableStateOf(0.35f) }
    var pitch by remember { mutableStateOf(0.15f) }
    var view by remember { mutableStateOf(ViewTransform()) }
    var spin by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var frame by remember(model) { mutableStateOf<ImageBitmap?>(null) }
    var pixels by remember(model) { mutableStateOf<IntArray?>(null) }
    var relief by remember(model) { mutableStateOf<IntArray?>(null) }
    var decoded by remember(model) { mutableStateOf(false) }
    var failed by remember(model) { mutableStateOf<String?>(null) }
    LaunchedEffect(model) {
        try {
            withContext(Dispatchers.Default) {
                pixels=model.atlas?.let { decodeTexture(it.png) }
                relief=model.atlas?.normalPng?.let { decodeTexture(it) }
            }
            decoded=true
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { failed=failureOf(e).short; decoded=true }
        catch(e:OutOfMemoryError) { failed=failureOf(e).short; decoded=true }
    }
    LaunchedEffect(model,decoded,pixels,relief,yaw,pitch,view,colour,wire,skeleton,size) {
        if(!decoded) return@LaunchedEffect
        suspend fun draw(w:Int,h:Int,supersample:Int) {
            val image=withContext(Dispatchers.Default) {
                val context=currentCoroutineContext()
                renderLitPreview(model,pixels,relief,yaw,pitch,colour,wire,skeleton,view,w,h,supersample) { context.ensureActive() }
            }
            frame=if(image.width==IMAGE_SIZE && image.height==IMAGE_SIZE) bitmap(ViewImage("Model preview",image.argb))
                  else deviceFrame?.invoke(image.argb,image.width,image.height) ?: bitmap(ViewImage("Model preview",image.argb))
            failed=null
        }
        try {
            // With a device-frame converter the render takes the stage's own shape; without one it stays on the square grid.
            val fit=if(deviceFrame!=null && size.width>0 && size.height>0) size else IntSize(1,1)
            fun scaled(longSide:Int):IntSize {
                val k=longSide.toFloat()/maxOf(fit.width,fit.height)
                return IntSize((fit.width*k).toInt().coerceAtLeast(1),(fit.height*k).toInt().coerceAtLeast(1))
            }
            val quick=scaled(IMAGE_SIZE)
            draw(quick.width,quick.height,1)
            delay(SETTLE_MILLIS)
            val settled=scaled(if(deviceFrame!=null) maxOf(size.width,size.height).coerceIn(IMAGE_SIZE,MAX_RENDER) else IMAGE_SIZE)
            draw(settled.width,settled.height,2)
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { failed=failureOf(e).short }
        catch(e:OutOfMemoryError) { failed=failureOf(e).short }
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
    fun turn(dyaw:Float,dpitch:Float) { spin=Offset.Zero;yaw+=dyaw;pitch=(pitch+dpitch).coerceIn(-1.55f,1.55f) }
    fun zoom(f:Float) { view=view.zoomedAround(f,0f,0f) }
    Box(modifier.clipToBounds().onSizeChanged { size=it }
        .semantics {
            contentDescription=description
            customActions=listOf(
                CustomAccessibilityAction("Turn left") { turn(-ARROW_RADIANS,0f);true },
                CustomAccessibilityAction("Turn right") { turn(ARROW_RADIANS,0f);true },
                CustomAccessibilityAction("Tilt up") { turn(0f,-ARROW_RADIANS);true },
                CustomAccessibilityAction("Tilt down") { turn(0f,ARROW_RADIANS);true },
                CustomAccessibilityAction("Zoom in") { zoom(KEY_ZOOM);true },
                CustomAccessibilityAction("Zoom out") { zoom(1f/KEY_ZOOM);true },
                CustomAccessibilityAction("Reset view") { view=ViewTransform();true })
        }
        .onPreviewKeyEvent { e ->
            if(e.type!=KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when(e.key) {
                Key.DirectionLeft -> { turn(-ARROW_RADIANS,0f);true }
                Key.DirectionRight -> { turn(ARROW_RADIANS,0f);true }
                Key.DirectionUp -> { turn(0f,-ARROW_RADIANS);true }
                Key.DirectionDown -> { turn(0f,ARROW_RADIANS);true }
                Key.Plus,Key.Equals,Key.NumPadAdd -> { zoom(KEY_ZOOM);true }
                Key.Minus,Key.NumPadSubtract -> { zoom(1f/KEY_ZOOM);true }
                Key.Zero,Key.NumPad0 -> { view=ViewTransform();true }
                else -> false
            }
        }.focusable()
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
        frame?.let { Image(it,null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) }
        // The wait is the element itself deforming, not a spinner that appears beside it.
        if(frame==null && failed==null)
            Box(Modifier.size(96.dp).clip(RoundedCornerShape(Touch.corner)).background(EeColor.Raised)
                .conveyYield(ConveyYield.Indeterminate(),EeColor.Emphasis.copy(alpha=.2f)))
        failed?.let { Text(it,Modifier.align(Alignment.BottomCenter).padding(EeSpace.gutter),color=EeColor.FailureText,style=MaterialTheme.typography.labelMedium) }
    }
}

/** A reference photo with pinch zoom, two-finger pan and double-tap reset, so detail can be checked before generating.
 * Its name sits on a scrim so it reads over any photograph.
 */
@Composable
internal fun ReferenceViewer(image:ViewImage,bitmap:(ViewImage)->ImageBitmap,description:String,modifier:Modifier) {
    var view by remember(image) { mutableStateOf(ViewTransform()) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(modifier.clipToBounds().onSizeChanged { size=it }
        .semantics {
            contentDescription=description
            customActions=listOf(
                CustomAccessibilityAction("Zoom in") { view=view.zoomedAround(KEY_ZOOM,0f,0f);true },
                CustomAccessibilityAction("Zoom out") { view=view.zoomedAround(1f/KEY_ZOOM,0f,0f);true },
                CustomAccessibilityAction("Reset view") { view=ViewTransform();true })
        }
        .onPreviewKeyEvent { e ->
            if(e.type!=KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when(e.key) {
                Key.Plus,Key.Equals,Key.NumPadAdd -> { view=view.zoomedAround(KEY_ZOOM,0f,0f);true }
                Key.Minus,Key.NumPadSubtract -> { view=view.zoomedAround(1f/KEY_ZOOM,0f,0f);true }
                Key.Zero,Key.NumPad0 -> { view=ViewTransform();true }
                Key.DirectionLeft -> { view=view.pannedBy(.05f,0f);true }
                Key.DirectionRight -> { view=view.pannedBy(-.05f,0f);true }
                Key.DirectionUp -> { view=view.pannedBy(0f,.05f);true }
                Key.DirectionDown -> { view=view.pannedBy(0f,-.05f);true }
                else -> false
            }
        }.focusable()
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
        Image(remember(image){bitmap(image)},null,
            Modifier.fillMaxSize().graphicsLayer {
                scaleX=view.zoom;scaleY=view.zoom;translationX=view.panX*side;translationY=view.panY*side
            },contentScale=ContentScale.Fit)
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent,EeColor.Black.copy(alpha=.8f))))
            .padding(top=EeSpace.gutter,bottom=EeSpace.tight),contentAlignment=Alignment.Center) {
            Text(image.name,color=EeColor.Text,style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

/** The empty stage: a floor grid with one faint rise in it, the shape of what is about to be made. */
@Composable
internal fun StageGrid(modifier:Modifier=Modifier) {
    Canvas(modifier.background(EeColor.Stage)) {
        val w=size.width;val h=size.height
        val lines=14;val steps=48
        val cx=w/2f;val cy=h*.52f;val sigma=w*.12f;val amp=h*.07f
        fun bump(x:Float,y:Float):Float {
            val dx=(x-cx)/sigma;val dy=(y-cy)/(sigma*.9f)
            return amp*kotlin.math.exp(-(dx*dx+dy*dy)/2f)
        }
        val gx=w*.8f;val gy=h*.42f
        val left=(w-gx)/2f;val top=cy-gy/2f
        for(row in 0..lines) {
            val y=top+gy*row/lines
            val path=Path()
            for(s in 0..steps) {
                val x=left+gx*s/steps;val yy=y-bump(x,y)
                if(s==0) path.moveTo(x,yy) else path.lineTo(x,yy)
            }
            drawPath(path,EeColor.Hairline,style=Stroke(1.dp.toPx()))
        }
        for(col in 0..lines) {
            val x=left+gx*col/lines
            val path=Path()
            for(s in 0..steps) {
                val y=top+gy*s/steps;val yy=y-bump(x,y)
                if(s==0) path.moveTo(x,yy) else path.lineTo(x,yy)
            }
            drawPath(path,EeColor.Hairline,style=Stroke(1.dp.toPx()))
        }
    }
}

/** The wait, drawn on the stage: the photograph dims, a line sweeps down it at the pace of the grammar's `sweep`, and the
 * stage's own word names where the work is. Under reduced motion the sweep is a slow fade of the same dimming.
 * [stage] is the tracked-caps position, e.g. "FUSING 2/6".
 */
@Composable
internal fun StageWait(stage:String,modifier:Modifier=Modifier) {
    val reduced=LocalReducedMotion.current
    val grammar=LocalConveyGrammar.current
    val sweep=remember { Animatable(0f) }
    val pulse=remember { Animatable(0f) }
    LaunchedEffect(reduced) {
        if(reduced) while(true) { pulse.animateTo(1f,grammar[EeMotion.ARRIVE]);pulse.animateTo(0f,grammar[EeMotion.DISMISS]) }
        else while(true) { sweep.snapTo(0f);sweep.animateTo(1f,grammar[EeMotion.SWEEP]) }
    }
    Box(modifier.fillMaxSize().background(EeColor.Black.copy(alpha=if(reduced) .55f+.15f*pulse.value else .62f))) {
        if(!reduced) Canvas(Modifier.fillMaxSize()) {
            val y=size.height*sweep.value
            val band=size.height*.18f
            drawRect(Brush.verticalGradient(listOf(Color.Transparent,EeColor.Emphasis.copy(alpha=.16f)),startY=y-band,endY=y),Offset(0f,y-band),androidx.compose.ui.geometry.Size(size.width,band))
            drawLine(EeColor.Emphasis,Offset(0f,y),Offset(size.width,y),1.dp.toPx())
        }
        Text(stage.uppercase(),Modifier.align(Alignment.Center).semantics { liveRegion=LiveRegionMode.Polite },
            color=EeColor.Text,style=MaterialTheme.typography.labelSmall)
    }
}

/** A failed generation: the stage goes black and says one thing. A long press carries the full reason to [onCopy]. */
@Composable
internal fun StageFailure(short:String,detail:String,onCopy:(String)->Unit,modifier:Modifier=Modifier) {
    Box(modifier.fillMaxSize().background(EeColor.Black.copy(alpha=.94f))
        .pointerInput(detail) { detectTapGestures(onLongPress={ onCopy(detail) }) }
        .semantics {
            liveRegion=LiveRegionMode.Assertive
            onLongClick("Copy reason") { onCopy(detail);true }
        },contentAlignment=Alignment.Center) {
        Text(short,Modifier.padding(horizontal=EeSpace.gutter*2),color=EeColor.FailureText,style=MaterialTheme.typography.bodyMedium,
            textAlign=androidx.compose.ui.text.style.TextAlign.Center)
    }
}
