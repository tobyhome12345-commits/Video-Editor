package com.skygrade.app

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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.skygrade.app.grade.Film
import com.skygrade.app.grade.LutEntry
import com.skygrade.app.grade.LutPreviews
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The line between before (left) and after (right). The GPU does the split; this draws the line on the same spot.
 * [height] is how much of the picture's height it covers, so it stays between film bars.
 * The position is only read while placing and drawing, so moving it never builds the screen again.
 */
@Composable
fun CompareSlider(vm: PlayerViewModel, showLabels: Boolean, height: Float, onDragging: (Boolean) -> Unit) {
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
                .align(Alignment.CenterStart).width(2.dp).fillMaxHeight(height).background(Color.White.copy(alpha = 0.9f)),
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

/** Takes the place of the LUTs. */
@Composable
fun HdrNote(film: Film) = Text(
    "This is an HDR clip, so ${if (film.luts != null) "LUTs and colour sliders" else "the colour sliders"} are off. " +
        "You can still ${if (film == Film.TiltShift) "blur it" else "add film bars"}, trim and export it.",
    Modifier.padding(horizontal = 24.dp, vertical = 10.dp), color = Mist, fontSize = 14.sp,
)

/** One tap to try each look. */
@Composable
fun LutBar(
    luts: LutState, previews: LutPreviews, landscape: Boolean,
    onSelect: (LutEntry?) -> Unit, onImport: () -> Unit, onLibrary: () -> Unit,
) {
    val list = rememberLazyListState()
    LaunchedEffect(luts.active?.id, luts.library) {
        // "No LUT" comes before the first LUT.
        val index = luts.library.indexOfFirst { it.id == luts.active?.id } + 1
        val view = snapshotFlow { list.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        val whole = view.visibleItemsInfo.any { it.index == index && it.offset >= 0 && it.offset + it.size <= view.viewportEndOffset }
        // In the middle, so the looks on both sides peek out.
        if (!whole) list.animateScrollToItem(index, (view.visibleItemsInfo[0].size - view.viewportEndOffset) / 2)
    }
    Row(Modifier.fillMaxWidth().padding(start = if (landscape) 24.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
        // Stays put while the looks scroll, so the library is always one tap away.
        TileButton("LUT library", R.drawable.ic_library, luts.busy, landscape, onLibrary)
        LazyRow(
            Modifier.weight(1f), list,
            contentPadding = PaddingValues(start = 8.dp, end = if (landscape) 24.dp else 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item("none") { LutCard("No LUT", null, previews, landscape, luts.active == null) { onSelect(null) } }
            items(luts.library, { it.id }) { lut -> LutCard(lut.name, lut, previews, landscape, luts.active?.id == lut.id) { onSelect(lut) } }
            item("import") { TileButton("Add my own", R.drawable.ic_add, luts.busy, landscape, onImport) }
        }
    }
}

/** As tall as the cards next to it, and narrow to leave them room. */
@Composable
private fun TileButton(text: String, icon: Int, busy: Boolean, landscape: Boolean, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Column(
        (if (landscape) Modifier.height(62.dp) else Modifier.size(56.dp, CardHeight)).pressable(touch).clip(RoundedCornerShape(14.dp))
            .background(Tile)
            .clickable(touch, ripple(), enabled = !busy, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (landscape) 8.dp else 4.dp),
        Arrangement.spacedBy(if (landscape) 2.dp else 8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(24.dp).padding(2.dp), color = Amber, strokeWidth = 2.dp)
        else Icon(painterResource(icon), null, Modifier.size(24.dp), tint = Quiet)
        Text(text, color = Quiet, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = if (landscape) 1 else 2)
    }
}

/** So four looks fit next to the library button on a phone held upright, with a bit of the next one peeking out. */
private val CardHeight = 142.dp
private val CardWidth = 64.dp

/** A look to pick, with small pictures of what it does. Upright they're on top of each other, so more looks fit side by side. */
@Composable
private fun LutCard(name: String, lut: LutEntry?, previews: LutPreviews, landscape: Boolean, selected: Boolean, onClick: () -> Unit) {
    val text by animateColorAsState(if (selected) Color.White else Quiet, Motion.quick(), label = "text")
    // The outline springs in, and gives the whole card a little bounce when it lands.
    val picked = animateFloatAsState(if (selected) 1f else 0f, Motion.bouncy(), label = "picked")
    val touch = remember { MutableInteractionSource() }
    Column(
        (if (landscape) Modifier.width(52.dp * LutPreviews.SCENES + 6.dp) else Modifier.size(CardWidth, CardHeight)).pressable(touch).graphicsLayer {
            val bounce = 1f + 0.5f * (picked.value - 1f).coerceAtLeast(0f)
            scaleX = bounce; scaleY = bounce
        }.clip(RoundedCornerShape(14.dp)).drawBehind {
            drawRect(Tile)
        }.drawWithContent {
            drawContent()
            val part = picked.value.coerceIn(0f, 1f)
            val line = 2.dp.toPx()
            if (part > 0f) drawRoundRect(Color.White, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(13.dp.toPx()), Stroke(line), alpha = part)
        }
            .clickable(touch, ripple(), role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Slimmer in landscape, where it covers the video.
        LutScenes(lut, previews, Modifier.fillMaxWidth().height(if (landscape) 34.dp else 102.dp).clip(RoundedCornerShape(11.dp)), stacked = !landscape)
        // Names from the same pack often only differ at the end, so that part always shows.
        if (landscape) Text(
            name, Modifier.padding(horizontal = 3.dp, vertical = 3.dp), color = text, fontSize = 12.sp, lineHeight = 16.sp,
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
        ) else Box(Modifier.fillMaxSize(), Alignment.Center) { Text(
            if (name.length > 20) name.take(8) + "\u2026" + name.takeLast(9) else name, color = text, fontSize = 11.sp, lineHeight = 14.sp,
            fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 2,
        ) }
    }
}

/** The example photos with this LUT on them, or as they came out of the camera for null. */
@Composable
private fun LutScenes(lut: LutEntry?, previews: LutPreviews, modifier: Modifier, gap: Dp = 0.dp, corner: Dp = 0.dp, stacked: Boolean = false) {
    val picture by produceState(previews.readyNow(lut)?.asImageBitmap(), lut?.id) { value = previews.load(lut)?.asImageBitmap() }
    // Fades in when it had to be made first. One that's ready is just there, so scrolling stays calm.
    val shown = animateFloatAsState(if (picture == null) 0f else 1f, Motion.medium(), label = "preview")
    Canvas(modifier) {
        val count = LutPreviews.SCENES
        val cell = if (stacked) Size(size.width, size.height / count) else Size((size.width - gap.toPx() * (count - 1)) / count, size.height)
        for (n in 0 until count) {
            val left = if (stacked) 0f else n * (cell.width + gap.toPx())
            val top = if (stacked) n * cell.height else 0f
            val place = Path().apply { addRoundRect(RoundRect(Rect(Offset(left, top), cell), CornerRadius(corner.toPx()))) }
            clipPath(place) {
                drawRect(Color.White.copy(alpha = 0.06f), Offset(left, top), cell)
                val image = picture ?: return@clipPath
                // The middle of the photo, as much as fits this shape.
                val photo = image.width / count
                val scale = minOf(photo / cell.width, image.height / cell.height)
                val cut = IntSize((cell.width * scale).toInt(), (cell.height * scale).toInt())
                // Rounded outwards, so no thin line shows between two photos.
                val from = floor(left).toInt()
                val above = floor(top).toInt()
                drawImage(
                    image, IntOffset(n * photo + (photo - cut.width) / 2, (image.height - cut.height) / 2), cut,
                    IntOffset(from, above), IntSize(ceil(left + cell.width).toInt() - from, ceil(top + cell.height).toInt() - above),
                    alpha = shown.value, filterQuality = FilterQuality.Medium,
                )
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
    val content by animateColorAsState(if (selected) Amber else Color.White, Motion.quick(), label = "text")
    // The highlight springs out from the middle, and gives the whole chip a little bounce when it lands.
    val picked = animateFloatAsState(if (selected) 1f else 0f, Motion.bouncy(), label = "picked")
    val touch = remember { MutableInteractionSource() }
    Row(
        Modifier.height(44.dp).pressable(touch).graphicsLayer {
            val bounce = 1f + 0.5f * (picked.value - 1f).coerceAtLeast(0f)
            scaleX = bounce; scaleY = bounce
        }.clip(CircleShape).drawBehind {
            drawRect(Tile)
            val part = picked.value.coerceIn(0f, 1f)
            if (part > 0f) {
                val filled = Size(size.width * (0.6f + 0.4f * part), size.height * (0.6f + 0.4f * part))
                drawRoundRect(Amber, Offset((size.width - filled.width) / 2, (size.height - filled.height) / 2), filled,
                    CornerRadius(filled.height / 2), alpha = 0.2f * part)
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
fun Sheet(open: Boolean, onClose: () -> Unit, dimmed: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    var shown by remember { mutableStateOf(open) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    LaunchedEffect(open) {
        if (open) shown = true
        else if (shown) {
            state.hide()
            shown = false
        }
    }
    if (shown || open) ModalBottomSheet(
        onClose, containerColor = Panel, sheetState = state,
        scrimColor = if (dimmed) BottomSheetDefaults.ScrimColor else Color.Transparent, content = content,
    )
}

@Composable
fun LutLibrarySheet(
    open: Boolean, luts: LutState, madeFor: String, previews: LutPreviews, onSelect: (LutEntry?) -> Unit, onDelete: (LutEntry) -> Unit, onImport: () -> Unit, onClose: () -> Unit,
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
                LibraryRow(
                    lut.name, if (lut.builtIn) madeFor else "${lut.size} point", lut, previews, lut.id == luts.active?.id,
                    Modifier.animateItem(Motion.quick(), Motion.soft(), Motion.quick()), { onSelect(lut) },
                ) {
                    if (!lut.builtIn) IconButton({ deleting = lut }) {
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
            Icon(painterResource(R.drawable.ic_check), "In use", Modifier.padding(horizontal = 8.dp).size(22.dp), tint = Amber)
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
