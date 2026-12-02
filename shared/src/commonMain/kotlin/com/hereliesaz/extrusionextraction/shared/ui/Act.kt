package com.hereliesaz.extrusionextraction.shared

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import compose.conveyance.ConveyWeight
import compose.conveyance.foundation.ConveyGate
import compose.conveyance.foundation.ConveyOffer
import compose.conveyance.foundation.ConveyOfferPhase

/** A button, as the Conveyance standard has it: never disabled.
 * - A [gate] that is not yet satisfied makes the press shake and escort to the control that satisfies it.
 * - While [busy] a press does nothing; the busy element itself shows the wait.
 * - A control for something that does not exist is not drawn at all, so the caller omits it.
 * It is at least [Touch.target] tall; [filled] picks the emphasised colours.
 * Only the one headline act is [ConveyWeight.Hero]; every other act here is [ConveyWeight.Secondary].
 */
@Composable
internal fun TouchAct(purpose:String,onInvoke:()->Unit,modifier:Modifier=Modifier,gate:ConveyGate?=null,
                      busy:Boolean=false,filled:Boolean=false,label:String) {
    val scheme=MaterialTheme.colorScheme
    ConveyOffer(purpose=purpose,weight=ConveyWeight.Secondary,gate=gate,phase=ConveyOfferPhase.Invite,
        targetHeight=Touch.target,
        targetColor=if(filled) scheme.primary else scheme.surfaceVariant,
        targetContentColor=if(filled) scheme.onPrimary else scheme.onSurfaceVariant,
        modifier=modifier,onInvoke={ if(!busy) onInvoke() }) {
        Text(label,Modifier.padding(horizontal=16.dp),
            style=MaterialTheme.typography.labelLarge)
    }
}
