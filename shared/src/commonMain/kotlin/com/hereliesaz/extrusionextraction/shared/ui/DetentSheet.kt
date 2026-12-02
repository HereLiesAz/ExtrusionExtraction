package com.hereliesaz.extrusionextraction.shared

import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import compose.conveyance.LocalConveyGrammar
import kotlinx.coroutines.launch

/** Bottom sheet with discrete detents: the peek (exactly the handle and [header]), then each of [expanded].
 * Only the handle and [header] drag the sheet, so the [content] below can scroll freely; releasing snaps to the
 * detent the flick velocity points at ([snapDetent]). Tapping the handle toggles peek and the first expanded detent.
 * [onHeight] reports the live sheet height so the preview behind it can keep the model in the visible area.
 */
@Composable
internal fun DetentSheet(expanded:List<Dp>,detent:Int,onDetent:(Int)->Unit,onHeight:(Dp)->Unit,modifier:Modifier=Modifier,
                         header:@Composable ColumnScope.()->Unit,content:@Composable ColumnScope.()->Unit) {
    require(expanded.isNotEmpty())
    val density=LocalDensity.current
    var headerPx by remember { mutableStateOf(0) }
    val px=listOf(with(density){ Touch.handle.toPx() }+headerPx)+expanded.map { with(density){ it.toPx() } }
    val scope=rememberCoroutineScope()
    // The sheet's motion means "reveal": it is declared once in the grammar, not tuned here.
    val reveal=LocalConveyGrammar.current["reveal"]
    val height=remember { Animatable(px[detent.coerceIn(px.indices)]) }
    LaunchedEffect(detent,px) { height.animateTo(px[detent.coerceIn(px.indices)],reveal) }
    // The state is remembered once, so it must read the current detent heights (the peek grows once the header is measured).
    val bounds by rememberUpdatedState(px)
    val drag=rememberDraggableState { delta ->
        scope.launch { height.snapTo((height.value-delta).coerceIn(bounds.min(),bounds.max())) }
    }
    val shown=with(density){ height.value.toDp() }
    LaunchedEffect(shown) { onHeight(shown) }
    Surface(modifier.fillMaxWidth().height(shown),
        shape=RoundedCornerShape(topStart=24.dp,topEnd=24.dp),tonalElevation=6.dp,shadowElevation=12.dp) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.draggable(drag,Orientation.Vertical,onDragStopped={ velocity ->
                val target=snapDetent(height.value,-velocity,px)
                onDetent(target)
                height.animateTo(px[target],reveal)
            })) {
                Box(Modifier.fillMaxWidth().height(Touch.handle)
                    .clickable(role=Role.Button,onClickLabel="Expand or collapse panel"){ onDetent(if(detent==0) 1 else 0) },
                    contentAlignment=Alignment.Center) {
                    Box(Modifier.width(40.dp).height(4.dp).background(MaterialTheme.colorScheme.outline,RoundedCornerShape(2.dp)))
                }
                Column(Modifier.onSizeChanged { headerPx=it.height }.padding(start=16.dp,end=16.dp,bottom=Touch.spacing),
                    verticalArrangement=Arrangement.spacedBy(Touch.spacing),content=header)
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement=Arrangement.spacedBy(Touch.spacing),content=content)
        }
    }
}
