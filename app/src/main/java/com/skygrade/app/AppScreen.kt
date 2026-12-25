package com.skygrade.app

import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.skygrade.app.grade.Trim
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

@Composable
fun AppScreen(vm: PlayerViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { it?.let(vm::pick) }
    val files = rememberLauncherForActivityResult(OpenDocument()) { it?.let(vm::pick) }
    val pickGallery = { gallery.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly)) }
    val pickFiles = { files.launch(arrayOf("video/*")) }

    var credits by rememberSaveable { mutableStateOf(false) }
    // Where the clip grows out of: the small picture on the screen before it.
    var origin by remember { mutableStateOf(Rect.Zero) }
    // A clip that was already open, for example before turning the phone, is just there.
    val openedBefore = remember { state.uri }
    val picked by vm.picked.collectAsStateWithLifecycle()
    val clip = rememberLast(picked)
    // Where the user came from stays put while a clip opens over it.
    val lastPage = remember { arrayOf(Page.Home) }
    val page = if (state.uri != null) lastPage[0] else if (picked != null) Page.Choose else if (credits) Page.Credits else Page.Home
    SideEffect { lastPage[0] = page }

    Box(Modifier.fillMaxSize().background(Ink)) {
        AnimatedVisibility(state.uri == null, enter = slideInVertically(Motion.soft()) { it / 20 } + fadeIn(Motion.medium()), exit = fadeOut(Motion.medium())) {
            BackHandler(credits && state.uri == null) { credits = false }
            BackHandler(picked != null && state.uri == null, vm::forgetPicked)
            AnimatedContent(page, transitionSpec = { Motion.turnPage(forward = targetState != Page.Home) }, label = "page") { shown ->
                when (shown) {
                    Page.Credits -> CreditsScreen { credits = false }
                    Page.Choose -> clip?.let { ChooseScreen(it, vm::forgetPicked) { film, from -> origin = from; vm.open(it.uri, film) } }
                    Page.Home -> HomeScreen(pickGallery, pickFiles) { credits = true }
                }
            }
        }
        // Drawn over the home screen, so it gets every tap from the first moment.
        if (state.uri != null) {
            BackHandler(onBack = vm::close)
            PlayerScreen(vm, state, origin, arriving = state.uri != openedBefore)
        }
    }
}

private enum class Page { Home, Credits, Choose }

/** The warm glow at the bottom that the home screen and the ones around it share. */
val Dusk = Brush.verticalGradient(0f to Ink, 0.55f to Color(0xFF10191D), 0.8f to Color(0xFF33251D), 1f to Color(0xFF6B3F22))

@Composable
private fun HomeScreen(onGallery: () -> Unit, onFiles: () -> Unit, onCredits: () -> Unit) {
    val galleryTouch = remember { MutableInteractionSource() }
    val filesTouch = remember { MutableInteractionSource() }
    Column(
        Modifier
            .fillMaxSize()
            .background(Dusk)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.ic_logo), null, Modifier.size(150.dp))
        Text("SkyGrade", fontSize = 38.sp, fontWeight = FontWeight.Light, letterSpacing = 1.sp, color = Color.White)
        Spacer(Modifier.height(8.dp))
        Text("Bring your footage to life", fontSize = 16.sp, color = Mist, textAlign = TextAlign.Center)
        Spacer(Modifier.height(44.dp))
        val wide = Modifier.widthIn(max = 420.dp).fillMaxWidth().height(58.dp)
        Button(
            onGallery, wide.pressable(galleryTouch, 0.97f),
            shape = RoundedCornerShape(18.dp), interactionSource = galleryTouch,
        ) { ButtonLabel(R.drawable.ic_gallery, "Choose from gallery") }
        Spacer(Modifier.height(12.dp))
        FilledTonalButton(
            onFiles, wide.pressable(filesTouch, 0.97f),
            shape = RoundedCornerShape(18.dp), interactionSource = filesTouch,
            colors = ButtonDefaults.filledTonalButtonColors(Color.White.copy(alpha = 0.1f), Color.White),
        ) { ButtonLabel(R.drawable.ic_folder, "Browse files") }
        Spacer(Modifier.height(20.dp))
        Text("Your original video is never changed", fontSize = 13.sp, color = Color.White.copy(alpha = 0.7f))
        Spacer(Modifier.height(28.dp))
        TextButton(onCredits) {
            Text("Credits and licences", fontSize = 13.sp, color = Color.White.copy(alpha = 0.8f))
        }
        Text("Stabilising by Gyroflow. Free software under GPLv3, with no warranty.",
            fontSize = 11.sp, lineHeight = 16.sp, color = Color.White.copy(alpha = 0.55f), textAlign = TextAlign.Center)
    }
}

@Composable
private fun ButtonLabel(@DrawableRes icon: Int, text: String) {
    Icon(painterResource(icon), null, Modifier.size(22.dp))
    Spacer(Modifier.width(12.dp))
    Text(text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun PlayerScreen(vm: PlayerViewModel, state: PlayerState, origin: Rect, arriving: Boolean) {
    // The home screen fades to black behind the clip.
    val backdrop = remember { Animatable(if (arriving) 0f else 1f) }
    LaunchedEffect(Unit) { backdrop.animateTo(1f, Motion.quick()) }
    val poster by vm.poster.collectAsStateWithLifecycle()
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var controls by remember(state.uri) { mutableStateOf(true) }
    var scrubbing by remember { mutableStateOf(false) }
    var comparing by remember { mutableStateOf(false) }
    var adjusting by remember { mutableStateOf(false) }
    var libraryOpen by remember { mutableStateOf(false) }
    val luts by vm.luts.collectAsStateWithLifecycle()
    val adjust by vm.adjust.collectAsStateWithLifecycle()
    val trim by vm.trim.collectAsStateWithLifecycle()
    val bars by vm.bars.collectAsStateWithLifecycle()
    val export by vm.export.collectAsStateWithLifecycle()
    // LUT files have no type Android knows, so the picker has to show every file.
    val picker = rememberLauncherForActivityResult(OpenMultipleDocuments(), vm::importLuts)
    val importLuts = { picker.launch(arrayOf("*/*")) }
    val stab by vm.stab.collectAsStateWithLifecycle()
    var advancedOpen by remember { mutableStateOf(false) }
    val busy = scrubbing || comparing || adjusting || libraryOpen || export != null || advancedOpen || stab.choosingLens
    val stabBar = @Composable { modifier: Modifier ->
        StabBar(state.gyro, stab, modifier, vm::toggleStabilise, vm::setStab, { advancedOpen = true }) { adjusting = it }
    }

    // How much room the bars take. Kept while they're hidden, so the picture doesn't jump.
    var topBar by remember(landscape) { mutableIntStateOf(0) }
    var bottomBar by remember(landscape) { mutableIntStateOf(0) }

    // In landscape the controls sit on top of the picture, so get them out of the way.
    LaunchedEffect(controls, state.playing, busy, landscape, luts.active, adjust, bars, stab.settings, stab.on) {
        if (landscape && controls && state.playing && !busy) {
            delay(3000)
            controls = false
        }
    }
    val showControls = controls || state.error != null
    SystemBars(visible = showControls)
    KeepScreenOn(state.playing && state.error == null)
    // An export needs the GPU more than the screen does.
    val exporting = export is ExportState.Running
    val activity = LocalActivity.current as? MainActivity
    LaunchedEffect(activity, exporting) { activity?.useFastestScreen(!exporting) }

    Box(
        Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = backdrop.value) }.clickable(
            remember { MutableInteractionSource() }, indication = null, onClickLabel = "Show or hide controls",
        ) { controls = !controls },
        contentAlignment = Alignment.Center,
    ) {
        val inPicture = animateFloatAsState(if (bars.on) bars.size.keep(state.aspect) else 1f, Motion.long(), label = "bars")
        if (state.error == null) {
            Box(Modifier.layout { measurable, constraints ->
                val picture = measurable.measure(constraints)
                layout(picture.width, picture.height) {
                    picture.place(0, if (landscape) 0 else clearOfBars(picture.height, constraints.maxHeight, topBar, bottomBar))
                }
            }.aspectRatio(state.aspect, matchHeightConstraintsFirst = landscape)) {
                VideoSurface(vm, Modifier.fillMaxSize())
                androidx.compose.animation.AnimatedVisibility(
                    (luts.active != null || adjust.active) && !state.hdr && !state.loading, enter = fadeIn(Motion.quick()), exit = fadeOut(Motion.quick()),
                ) { CompareSlider(vm, showLabels = showControls, inPicture.value, onDragging = { comparing = it }) }
                poster?.let { Poster(it, origin, ready = !state.loading, onGone = vm::clearPoster) }
            }
            // Most clips open too fast to need this, so it only shows up if there's a wait.
            AnimatedVisibility(state.loading, enter = fadeIn(Motion.quick(delay = Motion.LONG)), exit = fadeOut(Motion.quick())) {
                CircularProgressIndicator(color = Amber, strokeWidth = 3.dp)
            }
        } else {
            ErrorCard(state.error, "Choose another clip", onRetry = vm::retry, onClose = vm::close)
        }

        // There's no room for both the title and an error card in landscape.
        val showTitle = showControls && !(landscape && state.error != null)
        AnimatedVisibility(showTitle, Modifier.align(Alignment.TopCenter).onSizeChanged { if (it.height > 0) topBar = it.height }, enter = Motion.fromTop, exit = Motion.toTop) {
            // There's more room up here in landscape.
            TopBar(state, vm::close, vm::startExport) { if (landscape && state.film.gyro) stabBar(Modifier.width(430.dp)) }
        }
        AnimatedVisibility(
            showControls && state.error == null,
            Modifier.align(Alignment.BottomCenter).onSizeChanged { if (it.height > 0) bottomBar = it.height }, enter = Motion.fromBottom, exit = Motion.toBottom,
        ) {
            Transport(vm, state, landscape, {
                if (!landscape && state.film.gyro) {
                    stabBar(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp))
                    if (stab.on && stab.result?.aligned == false && stab.settings.gyroDelayMs == 0) Text(
                        "Looks shakier? This camera needs its gyro timing set in Advanced.",
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp), color = Mist, fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                val hasLuts = state.film.luts != null
                if (state.hdr) HdrNote(hasLuts)
                val lutBar = @Composable { LutBar(luts, vm.previews, landscape, vm::selectLut, importLuts) { libraryOpen = true } }
                val showLuts = hasLuts && !state.hdr
                if (showLuts && !landscape) lutBar()
                if (state.hdr || showLuts && !landscape) Spacer(Modifier.height(if (landscape) 4.dp else 10.dp))
                AdjustBar(
                    // There's less height in landscape, so they get a tab there.
                    lutBar.takeIf { showLuts && landscape },
                    state.film.tools, adjust, luts.active != null, state.hdr, landscape, trim, state.durationMs, bars, vm::setBars,
                    vm::setAdjust, vm::setMix, vm::trimTo, vm::endScrub, vm::resetTrim,
                ) { adjusting = it }
            }) { scrubbing = it }
        }
        LutLibrarySheet(libraryOpen, luts, state.film.madeFor, vm.previews, vm::selectLut, vm::deleteLut, importLuts) { libraryOpen = false }
        StabSheet(advancedOpen, stab, vm::setStab, vm::chooseLens) { advancedOpen = false }
        LensSheet(stab.choosingLens, state.gyro?.camera, stab.lenses, vm::searchLenses, vm::pickLens)
        stab.problem?.let { StabProblemDialog(it, vm::dismissStabProblem) }
        luts.problem?.let { LutProblemDialog(it, vm::dismissLutProblem) }
        val shownExport = rememberLast(export)
        AnimatedVisibility(export != null, enter = fadeIn(Motion.quick()), exit = fadeOut(Motion.quick())) {
            val card = Modifier.animateEnterExit(scaleIn(Motion.soft(), 0.9f), scaleOut(Motion.quick(), 0.96f))
            // The size at the start is the original's.
            val details = if (bars.crops(state.aspect)) "Cropped  ·  " + state.details.substringAfter("  ·  ") else state.details
            shownExport?.let { ExportOverlay(it, details, export != null, card, vm::cancelExport, vm::dismissExport, vm::startExport) }
        }
    }
}

/**
 * The clip's thumbnail, growing out of the small one the user saw before. The player starts at the same moment
 * underneath, and shows through as soon as it's ready.
 */
@Composable
private fun Poster(still: Bitmap, origin: Rect, ready: Boolean, onGone: () -> Unit) {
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
    val picture = remember(still) { still.asImageBitmap() }
    Image(
        picture, null, Modifier.fillMaxSize().onGloballyPositioned { at = it.boundsInRoot() }.graphicsLayer {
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

/** How far to move a centred picture so the bars don't cover it, or cover as little as possible. */
private fun clearOfBars(picture: Int, screen: Int, top: Int, bottom: Int): Int {
    val centred = (screen - picture) / 2
    val room = screen - top - bottom
    return (if (picture <= room) top + (room - picture) / 2 else minOf(centred, top)) - centred
}

@Composable
private fun VideoSurface(vm: PlayerViewModel, modifier: Modifier) {
    // A new player needs a new surface.
    val player = vm.player
    key(player) {
        AndroidView(
            factory = { context ->
                SurfaceView(context).also { view ->
                    player.setVideoSurfaceView(view)
                    // Android only creates the surface the next time the whole window is laid out. If the player was
                    // replaced while paused, nothing else on screen changes, so ask for that here or it stays black.
                    view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                        if (!view.holder.surface.isValid) view.post { view.rootView.requestLayout() }
                    }
                }
            },
            modifier = modifier,
            onRelease = player::clearVideoSurfaceView,
        )
    }
}

private val barInsets
    @Composable get() = WindowInsets.safeDrawing

@Composable
private fun TopBar(state: PlayerState, onClose: () -> Unit, onExport: () -> Unit, middle: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
            .windowInsetsPadding(barInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClose) { Icon(painterResource(R.drawable.ic_back), "Close clip", tint = Color.White) }
        Spacer(Modifier.width(4.dp))
        Column(Modifier.weight(1f)) {
            Text(state.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // These keep their place while they're empty, so the picture under them doesn't shift.
            Text(state.details, color = Mist, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (state.error == null && !state.film.gyro) Text(state.film.label, color = Mist, fontSize = 13.sp)
            else if (state.error == null) Crossfade(state.gyro?.found, animationSpec = Motion.medium(), label = "gyro") { found ->
                Text(when (found) { null -> ""; true -> "Gyro data found"; false -> "No gyro data" }, color = if (found == true) Amber else Mist, fontSize = 13.sp)
            }
        }
        if (state.error == null) middle()
        AnimatedVisibility(state.error == null && !state.loading, enter = Motion.popIn, exit = Motion.popOut) {
            val touch = remember { MutableInteractionSource() }
            Button(onExport, Modifier.padding(start = 12.dp).height(44.dp).pressable(touch),
                contentPadding = PaddingValues(horizontal = 20.dp), interactionSource = touch) {
                Text("Export", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun Transport(
    vm: PlayerViewModel, state: PlayerState, landscape: Boolean, look: @Composable () -> Unit, onScrubbing: (Boolean) -> Unit,
) {
    val position by vm.position.collectAsStateWithLifecycle()
    val trim by vm.trim.collectAsStateWithLifecycle()
    Column(
        Modifier
            .fillMaxWidth()
            // In landscape there's always video behind the controls, so it gets dark sooner to keep them readable.
            .background(Brush.verticalGradient(0f to Color.Transparent, (if (landscape) 0.3f else 0.5f) to Color.Black.copy(alpha = if (landscape) 0.6f else 0.4f), 1f to Color.Black.copy(alpha = 0.8f)))
            .windowInsetsPadding(barInsets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(top = 24.dp, bottom = if (landscape) 4.dp else 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        look()
        val time = TextStyle(fontSize = 14.sp, fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium)
        val scrubBar = @Composable { modifier: Modifier ->
            ScrubBar(
                position, state.durationMs, trim, modifier,
                onScrub = { onScrubbing(true); vm.scrubTo(it) },
                onDone = { vm.endScrub(); onScrubbing(false) },
            )
        }
        if (landscape) Row(
            // One row, because height is precious here.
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
    FilledIconButton(
        onClick, Modifier.size(size).pressable(touch, 0.9f), shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(Color.White, Ink), interactionSource = touch,
    ) { PlayPauseIcon(state.playing, state.ended, size / 2) }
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
        Modifier.appear().safeDrawingPadding().padding(24.dp).widthIn(max = 460.dp)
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

@Composable
private fun SystemBars(visible: Boolean) {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window, visible) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) bars.show(WindowInsetsCompat.Type.systemBars()) else bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

@Composable
private fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}
