package com.hereliesaz.extrusionextraction.shared

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import compose.conveyance.ConveyWeight
import compose.conveyance.foundation.ConveyGate
import compose.conveyance.foundation.ConveyOffer
import compose.conveyance.foundation.ConveyOfferPhase
import compose.conveyance.foundation.ConveySwitch
import compose.conveyance.foundation.ConveyYield
import compose.conveyance.foundation.conveyYield

/** Touch metrics shared by every control. Android's guideline is 48dp; spacing keeps neighbours apart. */
internal object Touch {
    val target = 48.dp
    val primary = EeSpace.hero
    val spacing = EeSpace.gap
    val thumb = 32.dp
    val corner = 4.dp
}

private val ActShape = RoundedCornerShape(Touch.corner)

/** The one headline act. Full width, [Touch.primary] tall, [EeColor.Hero] fill with a black label; it is the only
 * [ConveyWeight.Hero] in the app, and it changes its word and its work as the state of the work changes.
 * While [phase] is [ConveyOfferPhase.Progress] a press calls [onInterrupt]; nothing is ever disabled.
 * [progress] fills the element itself (null while the wait has no measure), so the wait is the Hero, not a spinner beside it.
 */
@Composable
internal fun HeroAct(purpose:String,label:String,phase:ConveyOfferPhase,onInvoke:()->Unit,modifier:Modifier=Modifier,
                     gate:ConveyGate?=null,onInterrupt:(()->Unit)?=null,progress:Float?=null,detail:String?=null) {
    val working=phase==ConveyOfferPhase.Progress
    val yield=if(!working) ConveyYield.Idle else if(progress==null) ConveyYield.Indeterminate() else ConveyYield.Determinate(progress)
    ConveyOffer(purpose=purpose,weight=ConveyWeight.Hero,gate=gate,phase=phase,onInvoke=onInvoke,onInterrupt=onInterrupt,
        targetShape=ActShape,targetHeight=Touch.primary,targetColor=EeColor.Hero,targetContentColor=EeColor.Black,
        modifier=modifier.heightIn(min=Touch.primary).conveyYield(yield,EeColor.Black.copy(alpha=.18f))) {
        Column(Modifier.fillMaxSize().padding(horizontal=EeSpace.gutter),horizontalAlignment=Alignment.CenterHorizontally,
            verticalArrangement=Arrangement.Center) {
            Text(label,style=MaterialTheme.typography.labelLarge,color=EeColor.Black,maxLines=1,textAlign=TextAlign.Center)
            if(detail!=null) Text(detail,style=MaterialTheme.typography.labelSmall,color=EeColor.Black.copy(alpha=.7f),maxLines=1)
        }
    }
}

/** Every other act: quiet, [Touch.target] tall, a hairline edge, [ConveyWeight.Secondary]. A [gate] not yet satisfied
 * makes the press shake and escort to what satisfies it; while [busy] a press does nothing. Never disabled.
 */
@Composable
internal fun QuietAct(purpose:String,label:String,onInvoke:()->Unit,modifier:Modifier=Modifier,gate:ConveyGate?=null,busy:Boolean=false) {
    ConveyOffer(purpose=purpose,weight=ConveyWeight.Secondary,gate=gate,phase=ConveyOfferPhase.Invite,
        targetShape=ActShape,targetHeight=Touch.target,targetColor=EeColor.Raised,targetContentColor=EeColor.Text,
        modifier=modifier.heightIn(min=Touch.target).border(BorderStroke(EeSpace.hairline,EeColor.Border),ActShape),
        onInvoke={ if(!busy) onInvoke() }) {
        Text(label,Modifier.padding(horizontal=EeSpace.gutter,vertical=EeSpace.tight),style=MaterialTheme.typography.labelMedium,
            textAlign=TextAlign.Center)
    }
}

/** Drawn glyphs for the stage's controls: no emoji, no font symbols, nothing that depends on the platform's glyph set. */
internal enum class Glyph { MODEL,TEXTURE,WIRE,RIG,MENU,CLOSE }

private fun DrawScope.drawGlyph(glyph:Glyph,color:Color) {
    val w=size.width;val h=size.height;val s=Stroke(width=1.6.dp.toPx(),cap=StrokeCap.Round)
    fun line(x1:Float,y1:Float,x2:Float,y2:Float)=drawLine(color,Offset(w*x1,h*y1),Offset(w*x2,h*y2),strokeWidth=s.width,cap=StrokeCap.Round)
    when(glyph) {
        Glyph.MODEL -> { line(.5f,.12f,.88f,.32f);line(.88f,.32f,.88f,.68f);line(.88f,.68f,.5f,.88f);line(.5f,.88f,.12f,.68f)
            line(.12f,.68f,.12f,.32f);line(.12f,.32f,.5f,.12f);line(.12f,.32f,.5f,.52f);line(.88f,.32f,.5f,.52f);line(.5f,.52f,.5f,.88f) }
        Glyph.TEXTURE -> { drawRect(color,Offset(w*.14f,h*.14f),androidx.compose.ui.geometry.Size(w*.72f,h*.72f),style=s)
            drawRect(color,Offset(w*.14f,h*.14f),androidx.compose.ui.geometry.Size(w*.36f,h*.36f))
            drawRect(color,Offset(w*.5f,h*.5f),androidx.compose.ui.geometry.Size(w*.36f,h*.36f)) }
        Glyph.WIRE -> { line(.14f,.14f,.86f,.14f);line(.14f,.5f,.86f,.5f);line(.14f,.86f,.86f,.86f)
            line(.14f,.14f,.14f,.86f);line(.5f,.14f,.5f,.86f);line(.86f,.14f,.86f,.86f) }
        Glyph.RIG -> { drawCircle(color,w*.08f,Offset(w*.5f,h*.2f));line(.5f,.28f,.5f,.62f);line(.5f,.4f,.24f,.54f);line(.5f,.4f,.76f,.54f)
            line(.5f,.62f,.32f,.88f);line(.5f,.62f,.68f,.88f) }
        Glyph.MENU -> { line(.18f,.28f,.82f,.28f);line(.18f,.5f,.82f,.5f);line(.18f,.72f,.82f,.72f) }
        Glyph.CLOSE -> { line(.22f,.22f,.78f,.78f);line(.78f,.22f,.22f,.78f) }
    }
}

/** A [Touch.target] square that shows a [glyph], named for assistive tech by [description], with its state published
 * as on/off and drawn as more than hue: the on state has a filled ground and a rule under the glyph.
 */
@Composable
internal fun GlyphToggle(glyph:Glyph,checked:Boolean,onChange:(Boolean)->Unit,description:String,modifier:Modifier=Modifier) {
    Box(modifier.size(Touch.target).semantics { contentDescription=description;stateDescription=if(checked) "On" else "Off" }
        .toggleable(checked,true,Role.Switch,onValueChange=onChange)
        .background(if(checked) EeColor.Raised else Color.Transparent,ActShape),contentAlignment=Alignment.Center) {
        Canvas(Modifier.size(24.dp)) { drawGlyph(glyph,if(checked) EeColor.Emphasis else EeColor.Secondary) }
        if(checked) Box(Modifier.align(Alignment.BottomCenter).padding(bottom=6.dp).width(16.dp).height(EeSpace.selection).background(EeColor.Emphasis))
    }
}

/** A one-shot glyph button (not a toggle): menu, close. */
@Composable
internal fun GlyphButton(glyph:Glyph,onClick:()->Unit,description:String,modifier:Modifier=Modifier,badge:Boolean=false) {
    Box(modifier.size(Touch.target).semantics { contentDescription=description }
        .clickable(role=Role.Button,onClick=onClick),contentAlignment=Alignment.Center) {
        Canvas(Modifier.size(24.dp)) { drawGlyph(glyph,EeColor.Text) }
        if(badge) Box(Modifier.align(Alignment.TopEnd).padding(10.dp).size(6.dp).background(EeColor.Emphasis,androidx.compose.foundation.shape.CircleShape))
    }
}

/** Equal-width, mutually exclusive choices, each a [Touch.target] tall radio. The chosen one is a filled [EeColor.Hero]
 * block with a black word and published as selected, so state is carried by fill and weight, never by hue alone.
 * Convey's own segmented control draws in fixed colours and publishes no semantics, so the app uses this.
 * [onBusyPress] runs instead of [onSelect] while [busy]: the control stays live and answers (it is never greyed).
 */
@Composable
internal fun <T> Segments(options:List<T>,selected:T?,onSelect:(T)->Unit,label:(T)->String,description:String,
                          modifier:Modifier=Modifier,busy:Boolean=false,onBusyPress:()->Unit={}) {
    Row(modifier.fillMaxWidth().semantics { contentDescription=description }.border(BorderStroke(EeSpace.hairline,EeColor.Border),ActShape)) {
        for(option in options) {
            val on=option==selected
            Box(Modifier.weight(1f).heightIn(min=Touch.target)
                .selectable(on,true,Role.RadioButton,onClick={ if(busy) onBusyPress() else onSelect(option) })
                .background(if(on) EeColor.Hero else Color.Transparent,ActShape),contentAlignment=Alignment.Center) {
                Text(label(option),Modifier.padding(horizontal=EeSpace.tight,vertical=EeSpace.tight),maxLines=2,textAlign=TextAlign.Center,
                    style=MaterialTheme.typography.labelMedium,color=if(on) EeColor.Black else EeColor.Text)
            }
        }
    }
}

/** Whole row toggles, not just the switch. */
@Composable
internal fun TouchSwitchRow(checked:Boolean,onChange:(Boolean)->Unit,label:String,modifier:Modifier=Modifier) {
    Row(modifier.fillMaxWidth().heightIn(min=Touch.target).semantics(mergeDescendants=true) {}
            .toggleable(checked,true,Role.Switch,onValueChange=onChange),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(Touch.spacing)) {
        ConveySwitch(checked,onChange,
            checkedTrackColor=EeColor.Hero,uncheckedTrackColor=EeColor.Raised,
            checkedThumbColor=EeColor.Black,uncheckedThumbColor=EeColor.Secondary)
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
    }
}

/** Slider with a [Touch.thumb] visual thumb inside a [Touch.target] hit area, named and valued for assistive tech. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TouchSlider(value:Float,onChange:(Float)->Unit,range:ClosedFloatingPointRange<Float>,description:String,
                         valueText:String,steps:Int=0,onFinished:(()->Unit)?=null,modifier:Modifier=Modifier) {
    val interaction=remember { MutableInteractionSource() }
    Slider(value=value,onValueChange=onChange,modifier=modifier.fillMaxWidth()
        .semantics { contentDescription=description;stateDescription=valueText },
        valueRange=range,steps=steps,onValueChangeFinished=onFinished,interactionSource=interaction,
        colors=SliderDefaults.colors(thumbColor=EeColor.Emphasis,activeTrackColor=EeColor.Emphasis,inactiveTrackColor=EeColor.Hairline,
            activeTickColor=EeColor.Black,inactiveTickColor=EeColor.Border),
        thumb={
            // Material sizes the slider to its thumb, so the thumb composable carries the 48dp hit area.
            Box(Modifier.size(Touch.target),contentAlignment=Alignment.Center) {
                SliderDefaults.Thumb(interaction,thumbSize=DpSize(Touch.thumb/2,Touch.thumb/2),
                    colors=SliderDefaults.colors(thumbColor=EeColor.Emphasis))
            }
        })
}

/** The same slider stood on end: its minimum at the bottom, its maximum at the top, [length] tall. */
@Composable
internal fun VerticalTouchSlider(value:Float,onChange:(Float)->Unit,range:ClosedFloatingPointRange<Float>,description:String,
                                 valueText:String,length:androidx.compose.ui.unit.Dp,steps:Int=0,onFinished:(()->Unit)?=null,modifier:Modifier=Modifier) {
    Box(modifier.width(Touch.target).height(length)) {
        TouchSlider(value,onChange,range,description,valueText,steps,onFinished,
            Modifier.layout { measurable,c ->
                val p=measurable.measure(Constraints(minWidth=c.maxHeight,maxWidth=c.maxHeight,minHeight=c.minWidth,maxHeight=c.maxWidth))
                layout(p.height,p.width) { p.place(-(p.width-p.height)/2,(p.width-p.height)/2) }
            }.rotate(-90f))
    }
}

/** A single line the screen reader announces when it changes: the workspace's status. */
@Composable
internal fun LiveLine(text:String,modifier:Modifier=Modifier,color:Color=EeColor.Secondary,
                      style:androidx.compose.ui.text.TextStyle=MaterialTheme.typography.labelMedium) {
    Text(text,modifier.semantics { liveRegion=LiveRegionMode.Polite },color=color,style=style,maxLines=2,
        overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}
