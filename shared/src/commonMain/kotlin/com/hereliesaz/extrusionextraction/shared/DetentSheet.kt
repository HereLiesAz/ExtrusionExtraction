package com.hereliesaz.extrusionextraction.shared

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Bottom sheet with discrete detents (peek, half, full).
 * Only the handle and [header] drag the sheet, so the [content] below can scroll freely; releasing snaps to the
 * detent the flick velocity points at ([snapDetent]). Tapping the handle toggles peek and half.
 */
@Composable
internal fun DetentSheet(heights:List<Dp>,detent:Int,onDetent:(Int)->Unit,modifier:Modifier=Modifier,
                         header:@Composable ColumnScope.()->Unit,content:@Composable ColumnScope.()->Unit) {
    require(heights.size>=2)
    val density=LocalDensity.current
    val px=heights.map { with(density){ it.toPx() } }
    val scope=rememberCoroutineScope()
    val height=remember { Animatable(px[detent.coerceIn(px.indices)]) }
    LaunchedEffect(detent,px) { height.animateTo(px[detent.coerceIn(px.indices)],spring(stiffness=Spring.StiffnessMediumLow)) }
    val drag=rememberDraggableState { delta ->
        scope.launch { height.snapTo((height.value-delta).coerceIn(px.min(),px.max())) }
    }
    Surface(modifier.fillMaxWidth().height(with(density){ height.value.toDp() }),
        shape=RoundedCornerShape(topStart=24.dp,topEnd=24.dp),tonalElevation=6.dp,shadowElevation=12.dp) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.draggable(drag,Orientation.Vertical,onDragStopped={ velocity ->
                val target=snapDetent(height.value,-velocity,px)
                onDetent(target)
                height.animateTo(px[target],spring(stiffness=Spring.StiffnessMediumLow))
            })) {
                Box(Modifier.fillMaxWidth().height(Touch.handle)
                    .clickable(role=Role.Button,onClickLabel="Expand or collapse panel"){ onDetent(if(detent==0) 1 else 0) },
                    contentAlignment=Alignment.Center) {
                    Box(Modifier.width(40.dp).height(4.dp).background(MaterialTheme.colorScheme.outline,RoundedCornerShape(2.dp)))
                }
                Column(Modifier.padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(Touch.spacing),content=header)
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement=Arrangement.spacedBy(Touch.spacing),content=content)
        }
    }
}
