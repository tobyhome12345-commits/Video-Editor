package com.skygrade.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skygrade.app.grade.LutEntry
import com.skygrade.app.grade.Trim
import com.skygrade.app.res.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.MipmapMode
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI

/** What the window can do for its screens. */
class Shell(
    val fullScreen: Boolean, val toggleFullScreen: () -> Unit,
    /** [videos] starts in the Videos folder, and otherwise it's wherever the user was last. */
    val pickVideo: (videos: Boolean) -> Unit,
    val pickLuts: () -> Unit,
    val showShortcuts: () -> Unit,
    /** Windows leaves the keyboard with the folder that something was dragged from. */
    val takeKeyboard: () -> Unit,
)

private val videoTypes = setOf("mp4", "mov", "m4v", "mkv", "avi", "webm", "mts", "m2ts", "ts", "3gp", "insv", "lrf")

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun AppScreen(vm: AppModel, shell: Shell) {
    val state by vm.state.collectAsState()
    var credits by remember { mutableStateOf(false) }
    // Where the clip grows out of: the button that was clicked for it.
    var origin by remember { mutableStateOf(Rect.Zero) }
    val openedBefore = remember { state.file }
    var dropping by remember { mutableStateOf(false) }
    // A short message for things that don't show by themselves.
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(note) { if (note != null) { delay(4500); note = null } }
    val luts by vm.luts.collectAsState()

    val target = remember(vm, shell) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { dropping = true }
            override fun onExited(event: DragAndDropEvent) { dropping = false }
            override fun onEnded(event: DragAndDropEvent) { dropping = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                dropping = false
                val files = (event.dragData() as? DragData.FilesList)?.readFiles().orEmpty()
                    .mapNotNull { runCatching { File(URI(it)) }.getOrNull() }.flatMap { if (it.isDirectory) it.listFiles().orEmpty().toList() else listOf(it) }
                note = vm.drop(files)
                origin = Rect.Zero
                shell.takeKeyboard()
                return files.isNotEmpty()
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Ink).dragAndDropTarget({ it.dragData() is DragData.FilesList }, target)) {
        AnimatedVisibility(state.file == null, enter = slideInVertically(Motion.soft()) { it / 20 } + fadeIn(Motion.medium()), exit = fadeOut(Motion.medium())) {
            AnimatedContent(credits, transitionSpec = { Motion.turnPage(forward = targetState) }, label = "page") { showCredits ->
                if (showCredits) CreditsScreen { credits = false }
                else HomeScreen(shell, { origin = it }) { credits = true }
            }
        }
        // Drawn over the home screen, so it gets every click from the first moment.
        if (state.file != null) PlayerScreen(vm, state, shell, origin, arriving = state.file != openedBefore)
        luts.problem?.let { LutProblemDialog(it, vm::dismissLutProblem) }

        AnimatedVisibility(dropping, enter = fadeIn(Motion.quick()), exit = fadeOut(Motion.quick())) { DropHint() }
        val shownNote = rememberLast(note)
        AnimatedVisibility(note != null, Modifier.align(Alignment.TopCenter).padding(top = 90.dp), enter = Motion.popIn, exit = Motion.popOut) {
            Text(shownNote.orEmpty(), Modifier.background(Panel, CircleShape).padding(horizontal = 22.dp, vertical = 12.dp), color = Color.White, fontSize = 14.sp)
        }
    }
}

/** Sorts out what was dropped. Returns something to tell the user, if it needs any words. */
internal fun AppModel.drop(files: List<File>): String? {
    if (export.value != null) return "Finish or close the export first"
    val cubes = files.filter { it.extension.equals("cube", true) || it.extension.equals("zip", true) }
    val video = files.firstOrNull { it.extension.lowercase() in videoTypes }
    if (cubes.isNotEmpty()) importLuts(cubes)
    if (video != null) open(video)
    return when {
        cubes.isEmpty() && video == null -> "Drop a video, or LUTs that end in .cube"
        cubes.isNotEmpty() && state.value.file == null && cubes.any { it.extension.equals("cube", true) } -> "Added to your LUT library. Open a video to use it."
        else -> null
    }
}

@Composable
private fun DropHint() = Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).padding(24.dp), Alignment.Center) {
    Box(Modifier.fillMaxSize().drawBehind {
        drawRoundRect(Amber, cornerRadius = androidx.compose.ui.geometry.CornerRadius(24.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(
            3.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(14.dp.toPx(), 10.dp.toPx()))))
    }, Alignment.Center) { Text("Drop a video or .cube LUTs", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Medium) }
}

@Composable
private fun HomeScreen(shell: Shell, onOrigin: (Rect) -> Unit, onCredits: () -> Unit) {
    var videosAt by remember { mutableStateOf(Rect.Zero) }
    var filesAt by remember { mutableStateOf(Rect.Zero) }
    val videosTouch = remember { MutableInteractionSource() }
    val filesTouch = remember { MutableInteractionSource() }
    RightClick({ listOf(
        MenuItem("Open a video\u2026") { shell.pickVideo(false) }, MenuItem("Import LUTs\u2026", shell.pickLuts),
        MenuItem(if (shell.fullScreen) "Leave full screen" else "Full screen", shell.toggleFullScreen),
        MenuItem("Keyboard shortcuts", shell.showShortcuts), MenuItem("Credits and licences", onCredits),
    ) }) {
        BoxWithConstraints(Modifier.fillMaxSize()
            .background(Brush.verticalGradient(0f to Ink, 0.55f to Color(0xFF10191D), 0.8f to Color(0xFF33251D), 1f to Color(0xFF6B3F22)))) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(28.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(painterResource(Res.drawable.ic_logo), null, Modifier.size(150.dp))
                Text("SkyGrade", fontSize = 38.sp, fontWeight = FontWeight.Light, letterSpacing = 1.sp, color = Color.White)
                Spacer(Modifier.height(8.dp))
                Text("Bring your D-Log footage to life", fontSize = 16.sp, color = Mist, textAlign = TextAlign.Center)
                Spacer(Modifier.height(44.dp))
                val wide = Modifier.widthIn(max = 420.dp).fillMaxWidth().height(58.dp)
                Button(
                    { onOrigin(videosAt); shell.pickVideo(true) }, wide.onGloballyPositioned { videosAt = it.boundsInRoot() }.pressable(videosTouch, 0.97f),
                    shape = RoundedCornerShape(18.dp), interactionSource = videosTouch,
                ) { ButtonLabel(Res.drawable.ic_gallery, "Choose from Videos") }
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(
                    { onOrigin(filesAt); shell.pickVideo(false) }, wide.onGloballyPositioned { filesAt = it.boundsInRoot() }.pressable(filesTouch, 0.97f),
                    shape = RoundedCornerShape(18.dp), interactionSource = filesTouch,
                    colors = ButtonDefaults.filledTonalButtonColors(Color.White.copy(alpha = 0.1f), Color.White),
                ) { ButtonLabel(Res.drawable.ic_folder, "Browse files") }
                Spacer(Modifier.height(20.dp))
                Text("Or drop a video anywhere in this window", fontSize = 13.sp, color = Color.White.copy(alpha = 0.7f))
                Spacer(Modifier.height(4.dp))
                Text("Your original video is never changed", fontSize = 13.sp, color = Color.White.copy(alpha = 0.7f))
                Spacer(Modifier.height(24.dp))
                Row {
                    TextButton(onCredits) { Text("Credits and licences", fontSize = 13.sp, color = Color.White.copy(alpha = 0.8f)) }
                    TextButton(shell.showShortcuts) { Text("Keyboard shortcuts", fontSize = 13.sp, color = Color.White.copy(alpha = 0.8f)) }
                }
                Text("Stabilising by Gyroflow. Free software under GPLv3, with no warranty.",
                    fontSize = 11.sp, lineHeight = 16.sp, color = Color.White.copy(alpha = 0.55f), textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun ButtonLabel(icon: DrawableResource, text: String) {
    Icon(painterResource(icon), null, Modifier.size(22.dp))
    Spacer(Modifier.width(12.dp))
    Text(text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
}

private val noPointer by lazy {
    PointerIcon(Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "none"))
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun PlayerScreen(vm: AppModel, state: PlayerState, shell: Shell, origin: Rect, arriving: Boolean) = BoxWithConstraints(Modifier.fillMaxSize()) {
    // Like the phone on its side, or upright in a narrow window.
    val landscape = maxWidth > maxHeight && maxWidth >= 760.dp
    // In full screen the controls sit on top of the picture and get out of the way, like on the phone's side. In a
    // window there's room to keep them next to it.
    val overlay = shell.fullScreen || (landscape && maxHeight < 520.dp)

    // The home screen fades to black behind the clip.
    val backdrop = remember { Animatable(if (arriving) 0f else 1f) }
    LaunchedEffect(Unit) { backdrop.animateTo(1f, Motion.quick()) }
    val poster by vm.poster.collectAsState()
    var controls by remember(state.file) { mutableStateOf(true) }
    var scrubbing by remember { mutableStateOf(false) }
    var comparing by remember { mutableStateOf(false) }
    var adjusting by remember { mutableStateOf(false) }
    var libraryOpen by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<LutEntry?>(null) }
    val luts by vm.luts.collectAsState()
    val adjust by vm.adjust.collectAsState()
    val trim by vm.trim.collectAsState()
    val export by vm.export.collectAsState()
    val history by vm.history.collectAsState()
    val stab by vm.stab.collectAsState()
    var advancedOpen by remember { mutableStateOf(false) }
    val busy = scrubbing || comparing || adjusting || libraryOpen || export != null || advancedOpen || stab.choosingLens
    val stabBar = @Composable { modifier: Modifier ->
        StabBar(state.gyro, stab, modifier, vm::toggleStabilise, vm::setStab, { advancedOpen = true }) { adjusting = it }
    }

    // How much room the bars take. Kept while they're hidden, so the picture doesn't jump.
    var topBar by remember(landscape) { mutableIntStateOf(0) }
    var bottomBar by remember(landscape) { mutableIntStateOf(0) }

    // Where the mouse was last, and when. Not a state, so moving it never builds the screen again.
    val mouse = remember { object { var at = System.nanoTime(); var y = 0f } }
    val windowHeight = constraints.maxHeight
    LaunchedEffect(controls, state.playing, busy, overlay, luts.active, adjust, stab.settings, stab.on) {
        if (!overlay || !controls || !state.playing || busy) return@LaunchedEffect
        mouse.at = System.nanoTime()
        while (true) {
            delay(200)
            val onBars = mouse.y > 0 && (mouse.y < topBar || mouse.y > windowHeight - bottomBar)
            if (System.nanoTime() - mouse.at > 3_000_000_000 && !onBars) { controls = false; break }
        }
    }
    val showControls = controls || state.error != null || (!overlay && busy)

    RightClick({ listOfNotNull(
        MenuItem(if (state.playing) "Pause" else "Play", vm::togglePlay),
        if (luts.active != null || adjust.active) MenuItem("Before / after", vm::toggleBefore) else null,
        if (history.first) MenuItem("Undo", vm::undo) else null,
        if (history.second) MenuItem("Redo", vm::redo) else null,
        MenuItem("Start the clip here") { vm.trimHere(true) },
        MenuItem("End the clip here") { vm.trimHere(false) },
        if (trim != null) MenuItem("Reset trim", vm::resetTrim) else null,
        MenuItem("LUT library\u2026") { libraryOpen = true },
        MenuItem(if (shell.fullScreen) "Leave full screen" else "Full screen", shell.toggleFullScreen),
        MenuItem("Open another video\u2026") { shell.pickVideo(false) },
        MenuItem("Export", vm::startExport),
        MenuItem("Keyboard shortcuts", shell.showShortcuts),
    ).takeIf { export == null && state.error == null }.orEmpty() }) {
        Box(
            Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = backdrop.value) }
                .onPointerEvent(PointerEventType.Move) {
                    mouse.at = System.nanoTime()
                    mouse.y = it.changes.first().position.y
                    if (overlay && !controls) controls = true
                }
                .pointerHoverIcon(if (overlay && !showControls) noPointer else PointerIcon.Default)
                .combinedClickable(
                    remember { MutableInteractionSource() }, indication = null, onClickLabel = "Show or hide controls",
                    onDoubleClick = shell.toggleFullScreen,
                ) { controls = !controls },
        ) {
            if (state.error == null) {
                val density = LocalDensity.current
                val room = if (overlay) Modifier else with(density) { Modifier.padding(top = (topBar - 24.dp.roundToPx()).coerceAtLeast(0).toDp(), bottom = (bottomBar - 24.dp.roundToPx()).coerceAtLeast(0).toDp()) }
                Box(Modifier.fillMaxSize().then(room), Alignment.Center) {
                    Box(Modifier.aspectRatio(state.aspect, matchHeightConstraintsFirst = landscape)) {
                        VideoPicture(vm, Modifier.fillMaxSize())
                        androidx.compose.animation.AnimatedVisibility(
                            (luts.active != null || adjust.active) && !state.hdr && !state.loading, enter = fadeIn(Motion.quick()), exit = fadeOut(Motion.quick()),
                        ) { CompareSlider(vm, showLabels = showControls, onDragging = { comparing = it }) }
                        poster?.let { Poster(it, origin, ready = !state.loading, onGone = vm::clearPoster) }
                    }
                }
                // Most clips open too fast to need this, so it only shows up if there's a wait.
                AnimatedVisibility(state.loading, Modifier.align(Alignment.Center), enter = fadeIn(Motion.quick(delay = Motion.LONG)), exit = fadeOut(Motion.quick())) {
                    CircularProgressIndicator(color = Amber, strokeWidth = 3.dp)
                }
            } else Box(Modifier.fillMaxSize(), Alignment.Center) {
                ErrorCard(state.error, "Choose another clip", onRetry = vm::retry, onClose = vm::close)
            }

            AnimatedVisibility(showControls, Modifier.align(Alignment.TopCenter).onSizeChanged { if (it.height > 0) topBar = it.height }, enter = Motion.fromTop, exit = Motion.toTop) {
                // There's more room up here in a wide window.
                TopBar(state, vm::close, vm::startExport) { if (landscape) stabBar(Modifier.width(430.dp)) }
            }
            AnimatedVisibility(
                showControls && state.error == null,
                Modifier.align(Alignment.BottomCenter).onSizeChanged { if (it.height > 0) bottomBar = it.height }, enter = Motion.fromBottom, exit = Motion.toBottom,
            ) {
                Transport(vm, state, landscape, {
                    if (!landscape) {
                        stabBar(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp))
                        if (stab.on && stab.result?.aligned == false && stab.settings.gyroDelayMs == 0) Text(
                            "Looks shakier? This camera needs its gyro timing set in Advanced.",
                            Modifier.fillMaxWidth().padding(horizontal = 24.dp), color = Mist, fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    LutBar(luts, vm.previews, state.hdr, landscape, vm::selectLut, { deleting = it }, shell.pickLuts) { libraryOpen = true }
                    Spacer(Modifier.height(if (landscape) 4.dp else 10.dp))
                    AdjustBar(
                        adjust, luts.active != null, state.hdr, landscape, trim, state.durationMs,
                        vm::setAdjust, vm::trimTo, vm::endScrub, vm::resetTrim, vm.frameMs,
                    ) { adjusting = it }
                }) { scrubbing = it }
            }
            LutLibrarySheet(libraryOpen, luts, vm.previews, vm::selectLut, vm::deleteLut, shell.pickLuts) { libraryOpen = false }
            StabSheet(advancedOpen, stab, vm::setStab, vm::chooseLens) { advancedOpen = false }
            LensSheet(stab.choosingLens, state.gyro?.camera, stab.lenses, vm::searchLenses, vm::pickLens)
            stab.problem?.let { StabProblemDialog(it, vm::dismissStabProblem) }
            deleting?.let { lut -> DeleteLutDialog(lut, { deleting = null }) { vm.deleteLut(lut) } }
            val shownExport = rememberLast(export)
            AnimatedVisibility(export != null, enter = fadeIn(Motion.quick()), exit = fadeOut(Motion.quick())) {
                val card = Modifier.animateEnterExit(scaleIn(Motion.soft(), 0.9f), scaleOut(Motion.quick(), 0.96f))
                shownExport?.let { ExportOverlay(it, state.details, export != null, card, vm::cancelExport, vm::dismissExport, vm::startExport) }
            }
        }
    }
}

/**
 * The clip's first frame, growing out of the button it was picked with. The player starts at the same moment
 * underneath, and shows through as soon as it's ready.
 */
@Composable
private fun Poster(still: ImageBitmap, origin: Rect, ready: Boolean, onGone: () -> Unit) {
    val grown = remember(still) { Animatable(0f) }
    val fade = remember(still) { Animatable(1f) }
    var at by remember { mutableStateOf(Rect.Zero) }
    LaunchedEffect(still) { grown.animateTo(1f, Motion.soft()) }
    LaunchedEffect(still, ready) {
        if (!ready) return@LaunchedEffect
        snapshotFlow { grown.value }.first { it > 0.97f }
        fade.animateTo(0f, Motion.quick())
        onGone()
    }
    Image(
        still, null, Modifier.fillMaxSize().onGloballyPositioned { at = it.boundsInRoot() }.graphicsLayer {
            if (at.isEmpty) { alpha = 0f; return@graphicsLayer }
            val from = if (origin.isEmpty) at.center else origin.center
            val size = 0.3f + 0.7f * grown.value
            scaleX = size; scaleY = size
            translationX = (from.x - at.center.x) * (1f - grown.value)
            translationY = (from.y - at.center.y) * (1f - grown.value)
            alpha = fade.value * (grown.value * 6f).coerceIn(0f, 1f)
            shape = RoundedCornerShape(24.dp * (1f - grown.value).coerceAtLeast(0f) / size)
            clip = true
        }, contentScale = ContentScale.Crop,
    )
}

/** The graded frame, made for exactly this many pixels, so it's sharp on any screen. */
@Composable
private fun VideoPicture(vm: AppModel, modifier: Modifier) {
    Canvas(modifier.onSizeChanged { vm.setView(it.width, it.height) }.semantics { contentDescription = "Video" }) {
        val picture = vm.picture ?: return@Canvas
        val sampling = if (picture.width == size.width.toInt() && picture.height == size.height.toInt()) FilterMipmap(FilterMode.NEAREST, MipmapMode.NONE)
            else FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE) // only for a moment, while the window changes size
        drawIntoCanvas {
            it.nativeCanvas.drawImageRect(picture.image, org.jetbrains.skia.Rect.makeWH(picture.width.toFloat(), picture.height.toFloat()),
                org.jetbrains.skia.Rect.makeWH(size.width, size.height), sampling, null, true)
        }
    }
}

@Composable
private fun TopBar(state: PlayerState, onClose: () -> Unit, onExport: () -> Unit, middle: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
            .padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tip("Close this clip") { IconButton(onClose) { Icon(painterResource(Res.drawable.ic_back), "Close clip", tint = Color.White) } }
        Spacer(Modifier.width(4.dp))
        Column(Modifier.weight(1f)) {
            Text(state.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // These keep their place while they're empty, so the picture under them doesn't shift.
            Text(state.details, color = Mist, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (state.error == null) Crossfade(state.gyro?.found, animationSpec = Motion.medium(), label = "gyro") { found ->
                Text(when (found) { null -> ""; true -> "Gyro data found"; false -> "No gyro data" }, color = if (found == true) Amber else Mist, fontSize = 13.sp)
            }
        }
        if (state.error == null) middle()
        AnimatedVisibility(state.error == null && !state.loading, enter = Motion.popIn, exit = Motion.popOut) {
            val touch = remember { MutableInteractionSource() }
            Tip("Save a graded copy to Videos \u203a SkyGrade (Ctrl+E)") {
                Button(onExport, Modifier.padding(start = 12.dp).height(44.dp).pressable(touch),
                    contentPadding = PaddingValues(horizontal = 20.dp), interactionSource = touch) {
                    Text("Export", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun Transport(
    vm: AppModel, state: PlayerState, landscape: Boolean, look: @Composable () -> Unit, onScrubbing: (Boolean) -> Unit,
) {
    val position by vm.position.collectAsState()
    val trim by vm.trim.collectAsState()
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
            .padding(top = 24.dp, bottom = if (landscape) 4.dp else 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        look()
        val time = TextStyle(fontSize = 14.sp, fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium, fontFamily = Roboto)
        val scrubBar = @Composable { modifier: Modifier ->
            ScrubBar(
                position, state.durationMs, trim, modifier.onWheel { way, _ -> vm.step(forward = way > 0) },
                onScrub = { onScrubbing(true); vm.scrubTo(it) },
                onDone = { vm.endScrub(); onScrubbing(false) },
            )
        }
        if (landscape) Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            PlayButton(state, 48.dp, vm::togglePlay)
            Text(formatTimeExact(position), color = Color.White, style = time)
            scrubBar(Modifier.weight(1f))
            Text(formatTime(state.durationMs), color = Mist, style = time)
        } else {
            scrubBar(Modifier.padding(horizontal = 24.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(formatTimeExact(position), Modifier.weight(1f), color = Color.White, style = time)
                PlayButton(state, 60.dp, vm::togglePlay)
                Text(formatTime(state.durationMs), Modifier.weight(1f), color = Mist, style = time, textAlign = TextAlign.End)
            }
        }
    }
}

@Composable
private fun PlayButton(state: PlayerState, size: Dp, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Tip(if (state.playing) "Pause (Space)" else "Play (Space)") {
        FilledIconButton(
            onClick, Modifier.size(size).pressable(touch, 0.9f), shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(Color.White, Ink), interactionSource = touch,
        ) { PlayPauseIcon(state.playing, state.ended, size / 2) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScrubBar(position: Long, duration: Long, trim: Trim?, modifier: Modifier, onScrub: (Long) -> Unit, onDone: () -> Unit) {
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Slider(
        value = fraction,
        onValueChange = { onScrub((it * duration).toLong()) },
        onValueChangeFinished = onDone,
        enabled = duration > 0,
        modifier = modifier.semantics {
            contentDescription = "Scrub bar"
            stateDescription = "${formatTime(position)} of ${formatTime(duration)}"
        },
        thumb = { Box(Modifier.size(20.dp).background(Amber, CircleShape)) },
        track = {
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).drawBehind {
                fun part(from: Float, to: Float, color: Color) {
                    if (to > from) drawRect(color, Offset(size.width * from, 0f), Size(size.width * (to - from), size.height))
                }
                // The trimmed-off ends are fainter.
                val start = if (trim == null || duration <= 0) 0f else trim.start.toFloat() / duration
                val end = if (trim == null || duration <= 0) 1f else trim.end.toFloat() / duration
                part(0f, 1f, Color.White.copy(alpha = 0.1f))
                part(start, end, Color.White.copy(alpha = 0.2f))
                part(start, it.value.coerceAtMost(end), Amber)
            })
        },
    )
}

@Composable
fun ErrorCard(error: ClipError, closeLabel: String, onRetry: () -> Unit, onClose: () -> Unit) {
    Column(
        Modifier.appear().padding(24.dp).widthIn(max = 460.dp)
            .background(Panel, RoundedCornerShape(24.dp)).verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        Text(error.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        Text(error.detail, color = Color.White.copy(alpha = 0.8f), fontSize = 15.sp, lineHeight = 22.sp)
        Spacer(Modifier.height(10.dp))
        Text(error.code, color = Mist, fontSize = 12.sp)
        Spacer(Modifier.height(20.dp))
        Button(onClose, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) { Text(closeLabel) }
        if (error.canRetry) TextButton(onRetry, Modifier.fillMaxWidth().height(48.dp)) { Text("Try again") }
    }
}
