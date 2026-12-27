package com.skygrade.app

import android.content.res.Configuration
import android.graphics.Bitmap
import android.provider.MediaStore
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import com.skygrade.app.grade.Miniature
import com.skygrade.app.grade.Film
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
val Dusk = Brush.verticalGradient(0f to Ink, 0.5f to Color(0xFF0C1114), 0.8f to Color(0xFF181412), 1f to Color(0xFF2B1D14))

@Composable
private fun HomeScreen(onGallery: () -> Unit, onFiles: () -> Unit, onCredits: () -> Unit) {
    val galleryTouch = remember { MutableInteractionSource() }
    val filesTouch = remember { MutableInteractionSource() }
    val name = @Composable { modifier: Modifier ->
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.ic_logo), null, Modifier.size(132.dp))
            Text("SkyGrade", fontSize = 36.sp, fontWeight = FontWeight.Light, letterSpacing = 1.sp, color = Color.White)
            Spacer(Modifier.height(6.dp))
            Text("Bring your footage to life", fontSize = 15.sp, color = Mist, textAlign = TextAlign.Center)
        }
    }
    val buttons = @Composable { modifier: Modifier ->
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            val wide = Modifier.widthIn(max = 420.dp).fillMaxWidth().height(60.dp)
            Button(
                onGallery, wide.pressable(galleryTouch, 0.97f),
                shape = RoundedCornerShape(20.dp), interactionSource = galleryTouch,
            ) { ButtonLabel(R.drawable.ic_gallery, "Choose from gallery") }
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(
                onFiles, wide.pressable(filesTouch, 0.97f),
                shape = RoundedCornerShape(20.dp), interactionSource = filesTouch,
                colors = ButtonDefaults.filledTonalButtonColors(Color.White.copy(alpha = 0.08f), Color.White),
            ) { ButtonLabel(R.drawable.ic_folder, "Browse files") }
            Spacer(Modifier.height(18.dp))
            Text("Your original video is never changed", fontSize = 13.sp, color = Mist)
            Spacer(Modifier.height(10.dp))
            TextButton(onCredits) { Text("Credits and licences", fontSize = 12.sp, color = Mist) }
            Text("Stabilising by Gyroflow\nFree software under GPLv3, with no warranty",
                fontSize = 10.sp, lineHeight = 14.sp, color = Color.White.copy(alpha = 0.5f), textAlign = TextAlign.Center)
        }
    }
    Box(Modifier.fillMaxSize().background(Dusk).safeDrawingPadding()) { BoxWithConstraints {
        // Scrolls when it doesn't fit.
        val whole = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
        if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) Row(whole.padding(24.dp), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) {
            name(Modifier.weight(1f))
            buttons(Modifier.weight(1f))
        } else Column(whole.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 12.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
            Spacer(Modifier)
            name(Modifier)
            // At the bottom, where your thumb is.
            buttons(Modifier.padding(top = 24.dp))
        }
    } }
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
    val border by vm.border.collectAsStateWithLifecycle()
    val title by vm.title.collectAsStateWithLifecycle()
    val mini by vm.mini.collectAsStateWithLifecycle()
    val tilts = state.film == Film.TiltShift
    var linesShown by remember { mutableStateOf(false) }
    val export by vm.export.collectAsStateWithLifecycle()
    // LUT files have no type Android knows, so the picker has to show every file.
    val picker = rememberLauncherForActivityResult(OpenMultipleDocuments(), vm::importLuts)
    val importLuts = { picker.launch(arrayOf("*/*")) }
    val moreFromGallery = rememberLauncherForActivityResult(PickMultipleVisualMedia(), vm::addToBatch)
    val moreFromFiles = rememberLauncherForActivityResult(OpenMultipleDocuments(), vm::addToBatch)
    // From the same place as the clip that's open.
    val batch = BatchActions({
        if (state.uri?.authority == MediaStore.AUTHORITY) moreFromGallery.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly))
        else moreFromFiles.launch(arrayOf("video/*"))
    }, vm::removeFromBatch, vm::startBatch)
    val stab by vm.stab.collectAsStateWithLifecycle()
    var advancedOpen by remember { mutableStateOf(false) }
    val busy = scrubbing || comparing || adjusting || libraryOpen || export != null || advancedOpen || stab.choosingLens
    val stabBar = @Composable { StabBar(state.gyro, stab, landscape, vm::toggleStabilise, vm::setStab, { advancedOpen = true }) { adjusting = it } }

    // How much room the bars take. Kept while they're hidden, so the picture doesn't jump.
    var topBar by remember(landscape) { mutableIntStateOf(0) }
    var bottomBar by remember(landscape) { mutableIntStateOf(0) }

    // In landscape the controls sit on top of the picture, so get them out of the way.
    LaunchedEffect(controls, state.playing, busy, landscape, luts.active, adjust, bars, border, title, mini, stab.settings, stab.on) {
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
                    ((luts.active != null || adjust.active) && !state.hdr || tilts && mini.active) && !state.loading, enter = fadeIn(Motion.quick()), exit = fadeOut(Motion.quick()),
                ) { CompareSlider(vm, showLabels = showControls, inPicture.value, onDragging = { comparing = it }) }
                androidx.compose.animation.AnimatedVisibility(
                    tilts && linesShown && !state.loading, enter = fadeIn(Motion.quick()), exit = fadeOut(Motion.quick()),
                ) { BlurLines(mini, vm::setMini, state.aspect, bars, border) { adjusting = it } }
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
            TopBar(state, vm::close, vm::openBatch, vm::startExport)
        }
        AnimatedVisibility(
            showControls && state.error == null,
            Modifier.align(Alignment.BottomCenter).onSizeChanged { if (it.height > 0) bottomBar = it.height }, enter = Motion.fromBottom, exit = Motion.toBottom,
        ) {
            Transport(vm, state, landscape, {
                val hasLuts = state.film.luts != null
                if (state.hdr) HdrNote(state.film)
                val lutBar = @Composable { LutBar(luts, vm.previews, landscape, vm::selectLut, importLuts) { libraryOpen = true } }
                AdjustBar(
                    stabBar.takeIf { state.film.gyro }, stab.on, lutBar.takeIf { hasLuts && !state.hdr },
                    state.film.tools, adjust, luts.active != null, state.hdr, landscape, trim, state.durationMs, bars, vm::setBars,
                    border, vm::setBorder, title, vm::setTitle, vm::editTitle,
                    if (tilts) { -> MiniPanel(mini, vm::setMini, landscape, state.hdr, { linesShown = it }) { adjusting = it } } else null, tilts && mini != Miniature(), if (tilts) mini.speed else 1,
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
            shownExport?.let { ExportOverlay(it, details, export != null, card, batch, vm::cancelExport, vm::dismissExport, vm::startExport) }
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

/** How far to move a centred picture so the bars don't cover it. One that's too tall starts right under the top bar. */
private fun clearOfBars(picture: Int, screen: Int, top: Int, bottom: Int): Int {
    val centred = (screen - picture) / 2
    val room = screen - top - bottom
    return (if (picture <= room) top + (room - picture) / 2 else minOf(screen - picture, top)) - centred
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

/** The usual sizes by the name everyone knows, so the rest fits too. */
private fun shortSize(details: String): String {
    val size = details.substringBefore(" · ")
    val name = when (size.split(" × ").mapNotNull { it.toIntOrNull() }.sorted()) {
        listOf(4320, 7680) -> "8K"
        listOf(2160, 3840) -> "4K"
        listOf(1512, 2688), listOf(1530, 2720) -> "2.7K"
        listOf(1080, 1920) -> "1080p"
        listOf(720, 1280) -> "720p"
        else -> return details
    }
    return name + details.removePrefix(size)
}

private val barInsets
    @Composable get() = WindowInsets.safeDrawing

@Composable
private fun TopBar(state: PlayerState, onClose: () -> Unit, onBatch: () -> Unit, onExport: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.75f), 0.65f to Color.Black.copy(alpha = 0.55f), 1f to Color.Transparent))
            .windowInsetsPadding(barInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClose) { Icon(painterResource(R.drawable.ic_back), "Close clip", tint = Color.White) }
        Column(Modifier.weight(1f)) {
            Text(state.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Keeps its place while it's empty, so the picture under it doesn't shift. Closer together, so all of it fits.
            Text(shortSize(state.details.replace("  ·  ", " · ")), color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp, letterSpacing = 0.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        AnimatedVisibility(state.error == null && !state.loading, enter = Motion.popIn, exit = Motion.popOut) {
            val touch = remember { MutableInteractionSource() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBatch) { Icon(painterResource(R.drawable.ic_batch), "Export lots of clips", tint = Color.White) }
                Button(onExport, Modifier.padding(start = 2.dp).height(40.dp).pressable(touch),
                    contentPadding = PaddingValues(horizontal = 18.dp), interactionSource = touch) {
                    Text("Export", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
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
            // There can be video behind the controls, so it gets dark soon to keep them readable.
            .background(Brush.verticalGradient(0f to Color.Transparent, (if (landscape) 0.3f else 0.2f) to Color.Black.copy(alpha = 0.6f), 1f to Color.Black.copy(alpha = 0.85f)))
            .windowInsetsPadding(barInsets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(top = 24.dp, bottom = if (landscape) 2.dp else 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val time = TextStyle(fontSize = 13.sp, fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium)
        val scrubBar = @Composable { modifier: Modifier ->
            ScrubBar(
                position, state.durationMs, trim, modifier,
                onScrub = { onScrubbing(true); vm.scrubTo(it) },
                onDone = { vm.endScrub(); onScrubbing(false) },
            )
        }
        // Right under the picture, well away from the slider that changes it.
        if (landscape) Row(
            // One row, because height is precious here.
            Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            PlayButton(state, 44.dp, vm::togglePlay)
            Text(formatTimeExact(position), color = Color.White, style = time)
            scrubBar(Modifier.weight(1f))
            Text(formatTime(state.durationMs), color = Mist, style = time)
        } else {
            scrubBar(Modifier.padding(horizontal = 20.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(formatTimeExact(position), Modifier.weight(1f), color = Color.White, style = time)
                PlayButton(state, 52.dp, vm::togglePlay)
                Text(formatTime(state.durationMs), Modifier.weight(1f), color = Mist, style = time, textAlign = TextAlign.End)
            }
            Spacer(Modifier.height(16.dp))
        }
        look()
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
        thumb = { Box(Modifier.size(18.dp).background(Color.White, CircleShape)) },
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
                part(start, it.value.coerceAtMost(end), Color.White.copy(alpha = 0.85f))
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
