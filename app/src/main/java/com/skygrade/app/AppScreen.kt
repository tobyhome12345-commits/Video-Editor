package com.skygrade.app

import android.content.res.Configuration
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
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

@Composable
fun AppScreen(vm: PlayerViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { it?.let(vm::open) }
    val files = rememberLauncherForActivityResult(OpenDocument()) { it?.let(vm::open) }
    val pickGallery = { gallery.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly)) }
    val pickFiles = { files.launch(arrayOf("video/*")) }

    var credits by rememberSaveable { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Ink)) {
        if (state.uri == null && credits) {
            BackHandler { credits = false }
            CreditsScreen { credits = false }
        } else if (state.uri == null) HomeScreen(pickGallery, pickFiles) { credits = true }
        else {
            BackHandler(onBack = vm::close)
            PlayerScreen(vm, state)
        }
    }
}

@Composable
private fun HomeScreen(onGallery: () -> Unit, onFiles: () -> Unit, onCredits: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(0f to Ink, 0.55f to Color(0xFF10191D), 0.8f to Color(0xFF33251D), 1f to Color(0xFF6B3F22)))
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.ic_logo), null, Modifier.size(150.dp))
        Text("SkyGrade", fontSize = 38.sp, fontWeight = FontWeight.Light, letterSpacing = 1.sp, color = Color.White)
        Spacer(Modifier.height(8.dp))
        Text("Bring your D-Log footage to life", fontSize = 16.sp, color = Mist, textAlign = TextAlign.Center)
        Spacer(Modifier.height(44.dp))
        val wide = Modifier.widthIn(max = 420.dp).fillMaxWidth().height(58.dp)
        Button(onGallery, wide, shape = RoundedCornerShape(18.dp)) { ButtonLabel(R.drawable.ic_gallery, "Choose from gallery") }
        Spacer(Modifier.height(12.dp))
        FilledTonalButton(
            onFiles, wide, shape = RoundedCornerShape(18.dp),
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
private fun PlayerScreen(vm: PlayerViewModel, state: PlayerState) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var controls by remember(state.uri) { mutableStateOf(true) }
    var scrubbing by remember { mutableStateOf(false) }
    var comparing by remember { mutableStateOf(false) }
    var adjusting by remember { mutableStateOf(false) }
    var libraryOpen by remember { mutableStateOf(false) }
    val luts by vm.luts.collectAsStateWithLifecycle()
    val adjust by vm.adjust.collectAsStateWithLifecycle()
    val trim by vm.trim.collectAsStateWithLifecycle()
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
    LaunchedEffect(controls, state.playing, busy, landscape, luts.active, adjust, stab.settings, stab.on) {
        if (landscape && controls && state.playing && !busy) {
            delay(3000)
            controls = false
        }
    }
    val showControls = controls || state.error != null
    SystemBars(visible = showControls)
    KeepScreenOn(state.playing && state.error == null)

    Box(
        Modifier.fillMaxSize().background(Color.Black).clickable(
            remember { MutableInteractionSource() }, indication = null, onClickLabel = "Show or hide controls",
        ) { controls = !controls },
        contentAlignment = Alignment.Center,
    ) {
        if (state.error == null) {
            Box(Modifier.layout { measurable, constraints ->
                val picture = measurable.measure(constraints)
                layout(picture.width, picture.height) {
                    picture.place(0, if (landscape) 0 else clearOfBars(picture.height, constraints.maxHeight, topBar, bottomBar))
                }
            }.aspectRatio(state.aspect, matchHeightConstraintsFirst = landscape)) {
                VideoSurface(vm, Modifier.fillMaxSize())
                if ((luts.active != null || adjust.active) && !state.hdr && !state.loading) {
                    CompareSlider(vm, showLabels = showControls, onDragging = { comparing = it })
                }
            }
            if (state.loading) CircularProgressIndicator(color = Amber, strokeWidth = 3.dp)
        } else {
            ErrorCard(state.error, "Choose another clip", onRetry = vm::retry, onClose = vm::close)
        }

        // There's no room for both the title and an error card in landscape.
        val showTitle = showControls && !(landscape && state.error != null)
        AnimatedVisibility(showTitle, Modifier.align(Alignment.TopCenter).onSizeChanged { if (it.height > 0) topBar = it.height }, enter = fadeIn(), exit = fadeOut()) {
            // There's more room up here in landscape.
            TopBar(state, vm::close, vm::startExport) { if (landscape) stabBar(Modifier.width(430.dp)) }
        }
        AnimatedVisibility(
            showControls && state.error == null,
            Modifier.align(Alignment.BottomCenter).onSizeChanged { if (it.height > 0) bottomBar = it.height }, enter = fadeIn(), exit = fadeOut(),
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
                LutBar(luts, state.hdr, vm::selectLut, importLuts) { libraryOpen = true }
                Spacer(Modifier.height(if (landscape) 4.dp else 10.dp))
                AdjustBar(
                    adjust, luts.active != null, state.hdr, landscape, trim, state.durationMs,
                    vm::setAdjust, vm::trimTo, vm::endScrub, vm::resetTrim,
                ) { adjusting = it }
            }) { scrubbing = it }
        }
        if (libraryOpen) LutLibrarySheet(luts, vm::selectLut, vm::deleteLut, importLuts) { libraryOpen = false }
        if (advancedOpen) StabSheet(stab, vm::setStab, vm::chooseLens) { advancedOpen = false }
        if (stab.choosingLens) LensSheet(state.gyro?.camera, stab.lenses, vm::searchLenses, vm::pickLens)
        stab.problem?.let { StabProblemDialog(it, vm::dismissStabProblem) }
        luts.problem?.let { LutProblemDialog(it, vm::dismissLutProblem) }
        export?.let { ExportOverlay(it, state.details, vm::cancelExport, vm::dismissExport, vm::startExport) }
    }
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
            if (state.details.isNotEmpty()) Text(state.details, color = Mist, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (state.error == null) state.gyro?.let {
                Text(if (it.found) "Gyro data found" else "No gyro data", color = if (it.found) Amber else Mist, fontSize = 13.sp)
            }
        }
        if (state.error == null) middle()
        if (state.error == null && !state.loading) {
            Spacer(Modifier.width(12.dp))
            Button(onExport, Modifier.height(44.dp), contentPadding = PaddingValues(horizontal = 20.dp)) {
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
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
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
private fun PlayButton(state: PlayerState, size: Dp, onClick: () -> Unit) = FilledIconButton(
    onClick, Modifier.size(size), shape = CircleShape, colors = IconButtonDefaults.filledIconButtonColors(Color.White, Ink),
) {
    val (icon, label) = when {
        state.ended -> R.drawable.ic_replay to "Replay"
        state.playing -> R.drawable.ic_pause to "Pause"
        else -> R.drawable.ic_play to "Play"
    }
    Icon(painterResource(icon), label, Modifier.size(size / 2))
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
        Modifier.safeDrawingPadding().padding(24.dp).widthIn(max = 460.dp)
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
