package com.hereliesaz.extrusionextraction.shared

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

/** Touch metrics shared by every control. Android's guideline is 48dp; spacing keeps neighbours apart. */
internal object Touch {
    val target = 48.dp
    val primary = 56.dp
    val spacing = 12.dp
    val thumb = 32.dp
    val handle = 48.dp
    val thumbnail = 112.dp
    val badge = 48.dp
}

/** Button that is at least [Touch.target] tall (or [Touch.primary] when [primary]); the label sets its width. */
@Composable
internal fun TouchButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
                         primary:Boolean=false,filled:Boolean=primary,content:@Composable RowScope.()->Unit) {
    val sized=modifier.heightIn(min=if(primary) Touch.primary else Touch.target)
    if(filled) Button(onClick,sized,enabled,content=content) else OutlinedButton(onClick,sized,enabled,content=content)
}

@Composable
internal fun TouchTextButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
                             content:@Composable RowScope.()->Unit) =
    TextButton(onClick,modifier.heightIn(min=Touch.target),enabled,content=content)

/** Filter chip stretched to the touch target in both dimensions. */
@Composable
internal fun TouchChip(selected:Boolean,onClick:()->Unit,label:String,modifier:Modifier=Modifier,enabled:Boolean=true) =
    FilterChip(selected=selected,onClick=onClick,enabled=enabled,modifier=modifier.heightIn(min=Touch.target).widthIn(min=Touch.target),
        label={Text(label,maxLines=2)})

/** Whole row toggles, not just the 20dp box. */
@Composable
internal fun TouchCheckRow(checked:Boolean,onChange:(Boolean)->Unit,label:String,enabled:Boolean=true,modifier:Modifier=Modifier) =
    Row(modifier.fillMaxWidth().heightIn(min=Touch.target)
            .toggleable(checked,enabled,Role.Checkbox,onValueChange=onChange),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(Touch.spacing)) {
        Checkbox(checked,null,enabled=enabled);Text(label)
    }

@Composable
internal fun TouchSwitchRow(checked:Boolean,onChange:(Boolean)->Unit,label:String,enabled:Boolean=true,modifier:Modifier=Modifier) =
    Row(modifier.fillMaxWidth().heightIn(min=Touch.target)
            .toggleable(checked,enabled,Role.Switch,onValueChange=onChange),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(Touch.spacing)) {
        Switch(checked,null,enabled=enabled);Text(label,Modifier.weight(1f))
    }

/** Slider with a [Touch.thumb] visual thumb inside a [Touch.target] hit area. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TouchSlider(value:Float,onChange:(Float)->Unit,range:ClosedFloatingPointRange<Float>,steps:Int=0,
                         enabled:Boolean=true,onFinished:(()->Unit)?=null,modifier:Modifier=Modifier) {
    val interaction=remember { MutableInteractionSource() }
    Slider(value=value,onValueChange=onChange,modifier=modifier.fillMaxWidth(),enabled=enabled,
        valueRange=range,steps=steps,onValueChangeFinished=onFinished,interactionSource=interaction,
        thumb={
            // Material sizes the slider to its thumb, so the thumb composable carries the 48dp hit area.
            Box(Modifier.size(Touch.target),contentAlignment=Alignment.Center) {
                SliderDefaults.Thumb(interaction,thumbSize=DpSize(Touch.thumb,Touch.thumb),enabled=enabled)
            }
        })
}
