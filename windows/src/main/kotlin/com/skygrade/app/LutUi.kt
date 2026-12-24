package com.skygrade.app

import com.skygrade.app.res.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import kotlinx.coroutines.launch
import java.awt.Cursor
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.collectAsState
import com.skygrade.app.grade.LutEntry
import com.skygrade.app.grade.LutPreviews
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The line between before (left) and after (right). The GPU does the split; this draws the line on the same spot.
 * The position is only read while placing and drawing, so moving it never builds the screen again.
 */
@Composable
fun CompareSlider(vm: AppModel, showLabels: Boolean, onDragging: (Boolean) -> Unit) {
    val split = vm.split.collectAsState()
    val dragging by rememberUpdatedState(onDragging)
    var held by remember { mutableStateOf(false) }
    val grown = animateFloatAsState(if (held) 1.22f else 1f, Motion.bouncy(), label = "handle")
    BoxWithConstraints(
        Modifier.fillMaxSize().pointerInput(vm) {
            awaitEachGesture {
                val down = awaitFirstDown()
                if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                // Only near the line. A click anywhere else still shows or hides the controls.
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
                .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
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
        ) { Icon(painterResource(Res.drawable.ic_compare), null, Modifier.size(26.dp), tint = Ink) }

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
fun LutBar(
    luts: LutState, previews: LutPreviews, hdr: Boolean, landscape: Boolean,
    onSelect: (LutEntry?) -> Unit, onDelete: (LutEntry) -> Unit, onImport: () -> Unit, onLibrary: () -> Unit,
) {
    if (hdr) {
        Text(
            "This is an HDR clip, so LUTs and colour sliders are off. You can still trim and export it.",
            Modifier.padding(horizontal = 24.dp, vertical = 10.dp), color = Mist, fontSize = 14.sp,
        )
        return
    }
    val list = rememberLazyListState()
    LaunchedEffect(luts.active?.id, luts.library) {
        // "No LUT" comes before the first LUT.
        val index = luts.library.indexOfFirst { it.id == luts.active?.id } + 1
        val view = snapshotFlow { list.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        val whole = view.visibleItemsInfo.any { it.index == index && it.offset >= 0 && it.offset + it.size <= view.viewportEndOffset }
        // In the middle, so the looks on both sides peek out.
        if (!whole) list.animateScrollToItem(index, (view.visibleItemsInfo[0].size - view.viewportEndOffset) / 2)
    }
    Row(Modifier.fillMaxWidth().padding(start = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        // Stays put while the looks scroll, so the library is always one tap away.
        if (luts.library.isEmpty()) Chip("Import a LUT", Res.drawable.ic_add, busy = luts.busy, onClick = onImport)
        else {
            Tip("See all your LUTs, or add more. You can also drop .cube files in the window.") { LibraryButton(luts.busy, landscape, onLibrary) }
            val scope = rememberCoroutineScope()
            LazyRow(
                Modifier.weight(1f).onWheel { way, _ -> scope.launch { list.animateScrollBy(-way * 340f) } }, list,
                contentPadding = PaddingValues(start = 8.dp, end = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item("none") { LutCard("No LUT", null, previews, landscape, luts.active == null) { onSelect(null) } }
                items(luts.library, { it.id }) { lut ->
                    RightClick({ listOfNotNull(
                        if (luts.active?.id == lut.id) MenuItem("Take this LUT off") { onSelect(null) } else MenuItem("Use this LUT") { onSelect(lut) },
                        MenuItem("Delete from the library\u2026") { onDelete(lut) },
                    ) }) { Tip(lut.name) { LutCard(lut.name, lut, previews, landscape, luts.active?.id == lut.id) { onSelect(lut) } } }
                }
            }
        }
    }
}

/** As tall as the cards next to it, and narrow to leave them room. */
@Composable
private fun LibraryButton(busy: Boolean, landscape: Boolean, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Column(
        Modifier.height(if (landscape) 62.dp else 80.dp).pressable(touch).clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF2A2D32).copy(alpha = 0.85f))
            .clickable(touch, ripple(), enabled = !busy, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        Arrangement.spacedBy(if (landscape) 2.dp else 6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(24.dp).padding(2.dp), color = Amber, strokeWidth = 2.dp)
        else Icon(painterResource(Res.drawable.ic_library), null, Modifier.size(24.dp), tint = Color.White)
        Text("LUT library", color = Color.White, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** A look to pick, with small pictures of what it does. */
@Composable
private fun LutCard(name: String, lut: LutEntry?, previews: LutPreviews, landscape: Boolean, selected: Boolean, onClick: () -> Unit) {
    val text by animateColorAsState(if (selected) Ink else Color.White, Motion.quick(), label = "text")
    // The highlight springs out from the pictures, and gives the whole card a little bounce when it lands.
    val picked = animateFloatAsState(if (selected) 1f else 0f, Motion.bouncy(), label = "picked")
    val touch = remember { MutableInteractionSource() }
    Column(
        Modifier.width(52.dp * LutPreviews.SCENES + 6.dp).pressable(touch).graphicsLayer {
            val bounce = 1f + 0.5f * (picked.value - 1f).coerceAtLeast(0f)
            scaleX = bounce; scaleY = bounce
        }.clip(RoundedCornerShape(14.dp)).drawBehind {
            drawRect(Color(0xFF2A2D32).copy(alpha = 0.85f))
            val part = picked.value.coerceIn(0f, 1f)
            if (part > 0f) {
                val filled = Size(size.width * (0.8f + 0.2f * part), size.height * (0.8f + 0.2f * part))
                drawRoundRect(Amber, Offset((size.width - filled.width) / 2, (size.height - filled.height) / 2), filled,
                    CornerRadius(14.dp.toPx()), alpha = part)
            }
        }
            .clickable(touch, ripple(), role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Slimmer in landscape, where it covers the video.
        LutScenes(lut, previews, Modifier.fillMaxWidth().height(if (landscape) 34.dp else 52.dp).clip(RoundedCornerShape(11.dp)))
        Text(
            name, Modifier.padding(horizontal = 3.dp, vertical = 3.dp), color = text, fontSize = 12.sp, lineHeight = 16.sp,
            // Names from the same pack often only differ at the end.
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
        )
    }
}

/** The example photos with this LUT on them, or as they came out of the camera for null. */
@Composable
private fun LutScenes(lut: LutEntry?, previews: LutPreviews, modifier: Modifier, gap: Dp = 0.dp, corner: Dp = 0.dp) {
    val picture by produceState(previews.readyNow(lut), lut?.id) { value = previews.load(lut) }
    // Fades in when it had to be made first. One that's ready is just there, so scrolling stays calm.
    val shown = animateFloatAsState(if (picture == null) 0f else 1f, Motion.medium(), label = "preview")
    Canvas(modifier) {
        val count = LutPreviews.SCENES
        val cell = Size((size.width - gap.toPx() * (count - 1)) / count, size.height)
        for (n in 0 until count) {
            val left = n * (cell.width + gap.toPx())
            val place = Path().apply { addRoundRect(RoundRect(Rect(Offset(left, 0f), cell), CornerRadius(corner.toPx()))) }
            clipPath(place) {
                drawRect(Color.White.copy(alpha = 0.06f), Offset(left, 0f), cell)
                val image = picture ?: return@clipPath
                // The middle of the photo, as much as fits this shape.
                val photo = image.width / count
                val scale = minOf(photo / cell.width, image.height / cell.height)
                val cut = IntSize((cell.width * scale).toInt(), (cell.height * scale).toInt())
                // Rounded outwards, so no thin line shows between two photos.
                val from = floor(left).toInt()
                drawImage(
                    image, IntOffset(n * photo + (photo - cut.width) / 2, (image.height - cut.height) / 2), cut,
                    IntOffset(from, 0), IntSize(ceil(left + cell.width).toInt() - from, ceil(cell.height).toInt()),
                    alpha = shown.value, filterQuality = FilterQuality.Medium,
                )
            }
        }
    }
}

/** [leading] draws its own icon, and shows by itself when the chip is [busy]. */
@Composable
fun Chip(
    text: String, icon: DrawableResource? = null, selected: Boolean = false, busy: Boolean = false,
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
    OnEsc(open, onClose)
    if (shown || open) ModalBottomSheet(onClose, containerColor = Panel, sheetState = state, content = content)
}

@Composable
fun LutLibrarySheet(
    open: Boolean, luts: LutState, previews: LutPreviews, onSelect: (LutEntry?) -> Unit, onDelete: (LutEntry) -> Unit, onImport: () -> Unit, onClose: () -> Unit,
) {
    var deleting by remember { mutableStateOf<LutEntry?>(null) }
    Sheet(open, onClose) {
        Text("LUT library", Modifier.padding(horizontal = 24.dp), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.weight(1f, fill = false)) {
            item("none") {
                LibraryRow("No LUT", "Straight from the camera", null, previews, luts.active == null, Modifier, { onSelect(null) })
            }
            items(luts.library, { it.id }) { lut ->
                RightClick({ listOf(MenuItem("Use this LUT") { onSelect(lut) }, MenuItem("Delete\u2026") { deleting = lut }) }) { LibraryRow(
                    lut.name, "${lut.size} point", lut, previews, lut.id == luts.active?.id,
                    Modifier.animateItem(Motion.quick(), Motion.soft(), Motion.quick()), { onSelect(lut) },
                ) {
                    Tip("Delete this LUT") { IconButton({ deleting = lut }) {
                        Icon(painterResource(Res.drawable.ic_delete), "Delete ${lut.name}", Modifier.size(22.dp), tint = Mist)
                    } }
                } }
            }
        }
        Button(
            onImport, Modifier.padding(horizontal = 24.dp, vertical = 16.dp).fillMaxWidth().height(54.dp),
            enabled = !luts.busy, shape = RoundedCornerShape(16.dp),
        ) {
            Icon(painterResource(Res.drawable.ic_add), null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Import LUTs", fontSize = 16.sp)
        }
    }
    deleting?.let { lut -> DeleteLutDialog(lut, { deleting = null }) { onDelete(lut); if (luts.library.size == 1) onClose() } }
}

@Composable
fun DeleteLutDialog(lut: LutEntry, onClose: () -> Unit, onDelete: () -> Unit) = AlertDialog(
    onDismissRequest = onClose, containerColor = Panel,
    title = { Text("Delete this LUT?") },
    text = { Text("\u201c${lut.name}\u201d will be removed from the app. The file you imported it from stays on your PC.") },
    confirmButton = { TextButton({ onClose(); onDelete() }) { Text("Delete") } },
    dismissButton = { TextButton(onClose) { Text("Keep it") } },
)

@Composable
private fun LibraryRow(
    name: String, detail: String, lut: LutEntry?, previews: LutPreviews, active: Boolean, modifier: Modifier,
    onClick: () -> Unit, action: @Composable () -> Unit = {},
) = Column(modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
    Row(Modifier.heightIn(min = 48.dp).padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, color = if (active) Amber else Color.White, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, color = Mist, fontSize = 13.sp)
        }
        AnimatedVisibility(active, enter = Motion.popIn, exit = Motion.popOut) {
            Icon(painterResource(Res.drawable.ic_check), "In use", Modifier.padding(horizontal = 8.dp).size(22.dp), tint = Amber)
        }
        action()
    }
    // Three photos of 4:3 next to each other.
    LutScenes(lut, previews, Modifier.padding(horizontal = 24.dp).widthIn(max = 560.dp).fillMaxWidth().aspectRatio(4.1f), gap = 6.dp, corner = 10.dp)
}

@Composable
fun LutProblemDialog(text: String, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose, containerColor = Panel,
    title = { Text("Couldn't add that LUT") },
    text = { Text(text) },
    confirmButton = { TextButton(onClose) { Text("OK") } },
)
