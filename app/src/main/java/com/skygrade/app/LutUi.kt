package com.skygrade.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.skygrade.app.grade.LutEntry
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The line between before (left) and after (right). The GPU does the split; this draws the line on the same spot.
 * The position is only read while placing and drawing, so moving it never builds the screen again.
 */
@Composable
fun CompareSlider(vm: PlayerViewModel, showLabels: Boolean, onDragging: (Boolean) -> Unit) {
    val split = vm.split.collectAsStateWithLifecycle()
    val dragging by rememberUpdatedState(onDragging)
    var held by remember { mutableStateOf(false) }
    val grown = animateFloatAsState(if (held) 1.22f else 1f, Motion.bouncy(), label = "handle")
    BoxWithConstraints(
        Modifier.fillMaxSize().pointerInput(vm) {
            awaitEachGesture {
                val down = awaitFirstDown()
                // Only grab touches near the line. Anywhere else still shows or hides the controls.
                val line = vm.split.value * size.width
                val handle = line.coerceIn(HandleReach.toPx() / 2, size.width - HandleReach.toPx() / 2)
                if (abs(down.position.x - handle) > HandleReach.toPx()) return@awaitEachGesture
                down.consume()
                // Takes over if the line was still moving by itself.
                vm.setSplit(vm.split.value)
                val grab = line - down.position.x
                held = true
                dragging(true)
                try {
                    horizontalDrag(down.id) {
                        vm.setSplit((it.position.x + grab) / size.width)
                        it.consume()
                    }
                } finally {
                    held = false
                    dragging(false)
                }
            }
        },
    ) {
        val width = constraints.maxWidth
        val handle = with(LocalDensity.current) { HandleSize.roundToPx() }
        fun x() = (split.value * width).roundToInt()
        Box(
            Modifier.offset { IntOffset((x() - 1.dp.roundToPx()).coerceIn(0, width - 2.dp.roundToPx()), 0) }
                .width(2.dp).fillMaxHeight().background(Color.White.copy(alpha = 0.9f)),
        )
        Box(
            Modifier.align(BiasAlignment(-1f, HandleBias))
                .offset { IntOffset((x() - handle / 2).coerceIn(0, width - handle), 0) }
                .size(HandleSize)
                .systemGestureExclusion()
                .semantics {
                    contentDescription = "Before and after slider"
                    stateDescription = "${(split.value * 100).roundToInt()}% before"
                    progressBarRangeInfo = ProgressBarRangeInfo(split.value, 0f..1f)
                    setProgress { vm.setSplit(it); true }
                }
                .graphicsLayer { scaleX = grown.value; scaleY = grown.value }
                .shadow(6.dp, CircleShape)
                .background(Color.White, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(painterResource(R.drawable.ic_compare), null, Modifier.size(26.dp), tint = Ink) }

        // A label needs room on its own side of the line.
        val room = with(LocalDensity.current) { 84.dp.roundToPx() }
        val before by remember(width) { derivedStateOf { x() > room } }
        val after by remember(width) { derivedStateOf { width - x() > room } }
        val label = Modifier.padding(12.dp)
        AnimatedVisibility(showLabels && before, label.align(BiasAlignment(-1f, HandleBias)), Motion.popIn, Motion.popOut) { SideLabel("Before") }
        AnimatedVisibility(showLabels && after, label.align(BiasAlignment(1f, HandleBias)), Motion.popIn, Motion.popOut) { SideLabel("After") }
    }
}

private val HandleSize = 44.dp
private val HandleReach = 36.dp

/** A little above the middle, so the controls never cover it in landscape. */
private const val HandleBias = -0.35f

@Composable
private fun SideLabel(text: String) = Text(
    text, Modifier.background(Color.Black.copy(alpha = 0.5f), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
    color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
)

/** One tap to try each look. */
@Composable
fun LutBar(luts: LutState, hdr: Boolean, onSelect: (LutEntry?) -> Unit, onImport: () -> Unit, onLibrary: () -> Unit) {
    if (hdr) {
        Text(
            "This is an HDR clip, so LUTs and colour sliders are off. You can still trim and export it.",
            Modifier.padding(horizontal = 24.dp, vertical = 10.dp), color = Mist, fontSize = 14.sp,
        )
        return
    }
    val list = rememberLazyListState()
    LaunchedEffect(luts.active?.id, luts.library) {
        val i = luts.library.indexOfFirst { it.id == luts.active?.id }
        // "No LUT" comes before the first LUT.
        if (i >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == i + 1 && it.offset >= 0 }) list.animateScrollToItem(i)
    }
    Row(Modifier.fillMaxWidth().padding(start = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        // Stays put while the looks scroll, so the library is always one tap away.
        if (luts.library.isEmpty()) Chip("Import a LUT", R.drawable.ic_add, busy = luts.busy, onClick = onImport)
        else {
            Chip("LUT library", R.drawable.ic_library, busy = luts.busy, onClick = onLibrary)
            LazyRow(
                Modifier.weight(1f), list,
                contentPadding = PaddingValues(start = 8.dp, end = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item("none") { Chip("No LUT", selected = luts.active == null) { onSelect(null) } }
                items(luts.library, { it.id }) { lut -> Chip(lut.name, selected = luts.active?.id == lut.id) { onSelect(lut) } }
            }
        }
    }
}

/** [leading] draws its own icon, and shows by itself when the chip is [busy]. */
@Composable
fun Chip(
    text: String, icon: Int? = null, selected: Boolean = false, busy: Boolean = false,
    leading: (@Composable (tint: Color) -> Unit)? = null, onClick: () -> Unit,
) {
    val content by animateColorAsState(if (selected) Ink else Color.White, Motion.quick(), label = "text")
    // The highlight springs out from the middle, and gives the whole chip a little bounce when it lands.
    val picked = animateFloatAsState(if (selected) 1f else 0f, Motion.bouncy(), label = "picked")
    val touch = remember { MutableInteractionSource() }
    Row(
        Modifier.height(44.dp).pressable(touch).graphicsLayer {
            val bounce = 1f + 0.5f * (picked.value - 1f).coerceAtLeast(0f)
            scaleX = bounce; scaleY = bounce
        }.clip(CircleShape).drawBehind {
            drawRect(Color(0xFF2A2D32).copy(alpha = 0.85f))
            val part = picked.value.coerceIn(0f, 1f)
            if (part > 0f) {
                val filled = Size(size.width * (0.6f + 0.4f * part), size.height * (0.6f + 0.4f * part))
                drawRoundRect(Amber, Offset((size.width - filled.width) / 2, (size.height - filled.height) / 2), filled,
                    CornerRadius(filled.height / 2), alpha = part)
            }
        }
            .clickable(touch, ripple(), enabled = !busy, role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) leading(content)
        else if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Amber, strokeWidth = 2.dp)
        else if (icon != null) Icon(painterResource(icon), null, Modifier.size(20.dp), tint = content)
        if (busy || icon != null || leading != null) Spacer(Modifier.width(8.dp))
        Text(text, Modifier.widthIn(max = 180.dp), color = content, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A sheet that also slides away when the app closes it, instead of just vanishing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(open: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    var shown by remember { mutableStateOf(open) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    LaunchedEffect(open) {
        if (open) shown = true
        else if (shown) {
            state.hide()
            shown = false
        }
    }
    if (shown || open) ModalBottomSheet(onClose, containerColor = Panel, sheetState = state, content = content)
}

@Composable
fun LutLibrarySheet(
    open: Boolean, luts: LutState, onSelect: (LutEntry?) -> Unit, onDelete: (LutEntry) -> Unit, onImport: () -> Unit, onClose: () -> Unit,
) {
    var deleting by remember { mutableStateOf<LutEntry?>(null) }
    Sheet(open, onClose) {
        Text("LUT library", Modifier.padding(horizontal = 24.dp), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.weight(1f, fill = false)) {
            items(luts.library, { it.id }) { lut ->
                val active = lut.id == luts.active?.id
                Row(
                    Modifier.animateItem(Motion.quick(), Motion.soft(), Motion.quick()).fillMaxWidth().clickable { onSelect(lut) }.padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(lut.name, color = if (active) Amber else Color.White, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${lut.size} point", color = Mist, fontSize = 13.sp)
                    }
                    AnimatedVisibility(active, enter = Motion.popIn, exit = Motion.popOut) {
                        Icon(painterResource(R.drawable.ic_check), "In use", Modifier.padding(horizontal = 8.dp).size(22.dp), tint = Amber)
                    }
                    IconButton({ deleting = lut }) {
                        Icon(painterResource(R.drawable.ic_delete), "Delete ${lut.name}", Modifier.size(22.dp), tint = Mist)
                    }
                }
            }
        }
        Button(
            onImport, Modifier.padding(horizontal = 24.dp, vertical = 16.dp).fillMaxWidth().height(54.dp),
            enabled = !luts.busy, shape = RoundedCornerShape(16.dp),
        ) {
            Icon(painterResource(R.drawable.ic_add), null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Import LUTs", fontSize = 16.sp)
        }
    }
    deleting?.let { lut ->
        AlertDialog(
            onDismissRequest = { deleting = null }, containerColor = Panel,
            title = { Text("Delete this LUT?") },
            text = { Text("\u201c${lut.name}\u201d will be removed from the app. The file you imported it from stays on your phone.") },
            confirmButton = {
                TextButton({
                    deleting = null
                    onDelete(lut)
                    if (luts.library.size == 1) onClose()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Keep it") } },
        )
    }
}

@Composable
fun LutProblemDialog(text: String, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose, containerColor = Panel,
    title = { Text("Couldn't add that LUT") },
    text = { Text(text) },
    confirmButton = { TextButton(onClose) { Text("OK") } },
)
