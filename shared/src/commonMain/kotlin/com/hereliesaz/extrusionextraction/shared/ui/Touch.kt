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
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import compose.conveyance.foundation.ConveyChip
import compose.conveyance.foundation.ConveySwitch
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

/** Chip stretched to the touch target in both dimensions, in the app's own colours. Never disabled: a chip for
 * something that does not exist is simply not drawn. */
@Composable
internal fun TouchChip(selected:Boolean,onClick:()->Unit,label:String,modifier:Modifier=Modifier) {
    val scheme=MaterialTheme.colorScheme
    ConveyChip(label={Text(label,maxLines=2)},selected=selected,onClick=onClick,
        modifier=modifier.heightIn(min=Touch.target).widthIn(min=Touch.target)
            // ConveyChip draws and presses but publishes no semantics; without these a screen reader and the tests cannot see it.
            .semantics(mergeDescendants=true) { role=Role.Button;this.selected=selected;onClick(label=null) { onClick();true } },
        selectedColor=scheme.primaryContainer,selectedContentColor=scheme.onPrimaryContainer,
        unselectedColor=scheme.surfaceVariant,unselectedContentColor=scheme.onSurfaceVariant)
}

/** Whole row toggles, not just the switch. */
@Composable
internal fun TouchSwitchRow(checked:Boolean,onChange:(Boolean)->Unit,label:String,modifier:Modifier=Modifier) {
    val scheme=MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().heightIn(min=Touch.target).semantics(mergeDescendants=true) {}
            .toggleable(checked,true,Role.Switch,onValueChange=onChange),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(Touch.spacing)) {
        ConveySwitch(checked,onChange,
            checkedTrackColor=scheme.primary,uncheckedTrackColor=scheme.surfaceVariant,
            checkedThumbColor=scheme.onPrimary,uncheckedThumbColor=scheme.onSurfaceVariant)
        Text(label,Modifier.weight(1f))
    }
}

/** Slider with a [Touch.thumb] visual thumb inside a [Touch.target] hit area. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TouchSlider(value:Float,onChange:(Float)->Unit,range:ClosedFloatingPointRange<Float>,steps:Int=0,
                         onFinished:(()->Unit)?=null,modifier:Modifier=Modifier) {
    val interaction=remember { MutableInteractionSource() }
    Slider(value=value,onValueChange=onChange,modifier=modifier.fillMaxWidth(),
        valueRange=range,steps=steps,onValueChangeFinished=onFinished,interactionSource=interaction,
        thumb={
            // Material sizes the slider to its thumb, so the thumb composable carries the 48dp hit area.
            Box(Modifier.size(Touch.target),contentAlignment=Alignment.Center) {
                SliderDefaults.Thumb(interaction,thumbSize=DpSize(Touch.thumb,Touch.thumb))
            }
        })
}
