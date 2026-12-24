package com.skygrade.app

import androidx.compose.foundation.DarkDefaultContextMenuRepresentation
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.skygrade.app.res.Res
import com.skygrade.app.res.app_icon
import org.jetbrains.compose.resources.painterResource
import java.awt.Dimension
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

val Ink = Color(0xFF08090B)
val Panel = Color(0xFF15171B)
val Amber = Color(0xFFFFB267)
val Mist = Color(0xFF9BA3AB)

/** The letters that Android uses, so the app looks the same here. */
val Roboto: FontFamily by lazy {
    fun font(name: String, weight: FontWeight) = Font("com/skygrade/app/font/roboto_$name.ttf", weight)
    FontFamily(font("light", FontWeight.Light), font("regular", FontWeight.Normal), font("medium", FontWeight.Medium), font("semibold", FontWeight.SemiBold))
}

@Composable
fun SkyGradeTheme(content: @Composable () -> Unit) {
    fun TextStyle.roboto() = copy(fontFamily = Roboto)
    val letters = remember {
        Typography().run {
            Typography(displayLarge.roboto(), displayMedium.roboto(), displaySmall.roboto(), headlineLarge.roboto(), headlineMedium.roboto(), headlineSmall.roboto(),
                titleLarge.roboto(), titleMedium.roboto(), titleSmall.roboto(), bodyLarge.roboto(), bodyMedium.roboto(), bodySmall.roboto(),
                labelLarge.roboto(), labelMedium.roboto(), labelSmall.roboto())
        }
    }
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Amber, onPrimary = Ink, background = Ink, surface = Panel,
            onBackground = Color.White, onSurface = Color.White, onSurfaceVariant = Mist,
        ), typography = letters,
    ) { CompositionLocalProvider(LocalContextMenuRepresentation provides DarkDefaultContextMenuRepresentation, content = content) }
}

fun main(args: Array<String>) {
    Thread.setDefaultUncaughtExceptionHandler { _, e -> Log.e("Something went wrong", e) }
    System.setProperty("apple.awt.application.name", "SkyGrade")
    val model = AppModel()
    // "Open with" in Windows hands over the video like this.
    args.firstOrNull()?.let { File(it).absoluteFile }?.takeIf { it.isFile }?.let(model::open)
    application(exitProcessOnExit = true) { MainWindow(model) }
}

@Composable
internal fun ApplicationScope.MainWindow(model: AppModel) {
    val saved = model.saved
    val screen = remember { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
    val window = rememberWindowState(
        placement = if (saved["window.big"] == "true") WindowPlacement.Maximized else WindowPlacement.Floating,
        position = WindowPosition(androidx.compose.ui.Alignment.Center),
        size = DpSize((saved["window.width"]?.toFloatOrNull() ?: 1280f).coerceIn(480f, screen.width.toFloat().coerceAtLeast(480f)).dp,
            (saved["window.height"]?.toFloatOrNull() ?: 820f).coerceIn(560f, screen.height.toFloat().coerceAtLeast(560f)).dp),
    )
    // What to go back to after full screen.
    var before by remember { mutableStateOf(window.placement) }
    // Compose's own full screen keeps the title bar on Windows.
    var full by remember { mutableStateOf(false) }
    val fullScreen = full || window.placement == WindowPlacement.Fullscreen
    lateinit var frame: Frame
    fun toggleFullScreen() {
        if (full) {
            Windows.leaveFullScreen(frame)
            full = false
            if (before == WindowPlacement.Maximized) window.placement = before
        } else if (window.placement == WindowPlacement.Fullscreen) window.placement = before
        else {
            before = window.placement
            if (Windows.fullScreen(frame)) full = true else window.placement = WindowPlacement.Fullscreen
        }
    }
    var shortcuts by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }

    fun quit() {
        window.placement.let { saved["window.big"] = (if (full || it == WindowPlacement.Fullscreen) before else it) == WindowPlacement.Maximized }
        if (window.placement == WindowPlacement.Floating && !full) {
            saved["window.width"] = window.size.width.value
            saved["window.height"] = window.size.height.value
        }
        model.shutDown()
        exitApplication()
    }

    fun pickVideo(videos: Boolean) {
        val folder = if (videos) AppFolders.videos else saved["folder.video"]?.let(::File)?.takeIf { it.isDirectory } ?: AppFolders.videos
        pickFiles(frame, "Choose a video", folder, "*.mp4;*.mov;*.m4v;*.mkv;*.avi;*.webm;*.mts;*.m2ts", many = false).firstOrNull()?.let {
            saved["folder.video"] = it.parent
            model.open(it)
        }
    }
    fun pickLuts() {
        val folder = saved["folder.luts"]?.let(::File)?.takeIf { it.isDirectory } ?: AppFolders.downloads
        val files = pickFiles(frame, "Choose LUTs", folder, "*.cube", many = true)
        files.firstOrNull()?.let { saved["folder.luts"] = it.parent }
        model.importLuts(files)
    }

    fun shortcut(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        Tips.hide()
        if (Typing.now) return false
        if (event.key == Key.F1) { shortcuts = true; return true }
        if (event.key == Key.F11) { toggleFullScreen(); return true }
        val exporting = model.export.value != null
        val open = model.state.value.file != null && !exporting && model.state.value.error == null
        if (event.isCtrlPressed && !event.isAltPressed) {
            when (event.key) {
                Key.O -> if (!exporting) pickVideo(false)
                Key.E -> if (open) model.startExport()
                Key.Z -> if (open) { if (event.isShiftPressed) model.redo() else model.undo() }
                Key.Y -> if (open) model.redo()
                else -> return false
            }
            return true
        }
        if (event.isAltPressed || event.isMetaPressed) return false
        if (event.key == Key.F) { toggleFullScreen(); return true }
        if (!open) return false
        when (event.key) {
            Key.Spacebar -> model.togglePlay()
            Key.DirectionLeft -> model.step(forward = false)
            Key.DirectionRight -> model.step(forward = true)
            Key.MoveHome -> { model.scrubTo(model.trim.value?.start ?: 0); model.endScrub() }
            Key.MoveEnd -> { model.pause(); model.scrubTo(model.trim.value?.end ?: model.state.value.durationMs); model.endScrub() }
            Key.I -> model.trimHere(first = true)
            Key.O -> model.trimHere(first = false)
            Key.B -> model.toggleBefore()
            else -> return false
        }
        return true
    }

    Window(
        onCloseRequest = { if (model.export.value is ExportState.Running) leaving = true else quit() },
        state = window, title = "SkyGrade", icon = painterResource(Res.drawable.app_icon),
        onPreviewKeyEvent = ::shortcut,
        onKeyEvent = {
            // Dialogs get Esc first. The window keeps the first version of this, so it can't use fullScreen.
            if (it.type != KeyEventType.KeyDown || it.key != Key.Escape || Typing.now) false
            else if (Esc.press()) true else if (full || window.placement == WindowPlacement.Fullscreen) { toggleFullScreen(); true } else false
        },
    ) {
        frame = this.window
        remember { this.window.minimumSize = Dimension(480, 560); this.window.background = java.awt.Color(0x08090B); Windows.darkTitleBar(this.window) }
        val state by model.state.collectAsState()
        val export by model.export.collectAsState()
        val exporting = export is ExportState.Running
        val watching = state.playing && state.error == null
        LaunchedEffect(watching, exporting) { Windows.stayAwake(watching || exporting, screen = watching) }
        LaunchedEffect((export as? ExportState.Running)?.progress?.times(100)?.toInt()) { Windows.taskbar(this@Window.window, (export as? ExportState.Running)?.progress) }
        LaunchedEffect(export is ExportState.Done) { if (export is ExportState.Done) Windows.attention(this@Window.window) }
        // A minimised window doesn't need to play.
        LaunchedEffect(window.isMinimized) { if (window.isMinimized) model.pause() }

        SkyGradeTheme {
            val shell = remember(fullScreen) {
                Shell(fullScreen, ::toggleFullScreen, ::pickVideo, ::pickLuts, { shortcuts = true }) { this.window.toFront(); this.window.requestFocus() }
            }
            AppScreen(model, shell)
            if (shortcuts) ShortcutsDialog { shortcuts = false }
            if (leaving) AlertDialog(
                onDismissRequest = { leaving = false }, containerColor = Panel,
                title = { Text("Stop the export?") },
                text = { Text("Your video isn't finished yet. If you close SkyGrade now, nothing is saved.") },
                confirmButton = { TextButton({ quit() }) { Text("Stop and close") } },
                dismissButton = { TextButton({ leaving = false }) { Text("Keep going") } },
            )
        }
    }
}

/** Windows' own file window. */
private fun pickFiles(owner: Frame, title: String, folder: File, pattern: String, many: Boolean): List<File> {
    Windows.pickFiles(owner, title, folder, pattern, many)?.let { return it }
    val dialog = FileDialog(owner, title, FileDialog.LOAD)
    dialog.directory = folder.absolutePath
    dialog.file = pattern
    dialog.isMultipleMode = many
    dialog.isVisible = true
    return dialog.files.toList()
}
