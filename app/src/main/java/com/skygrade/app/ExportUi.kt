package com.skygrade.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

sealed interface ExportState {
    /** When several are done in one go, [clips] has all of them, and this is number [at] of the [of] that can be done. */
    data class Running(val progress: Float, val clips: List<BatchClip> = emptyList(), val at: Int = 1, val of: Int = 1) : ExportState
    /** [colour] says how it was saved, for clips where that matters. */
    data class Done(val video: Uri, val colour: String? = null, val cropped: Boolean = false) : ExportState
    data class Failed(val error: ClipError) : ExportState

    /** Choosing which clips to export together. [free] is how many bytes there's room for. */
    data class Ready(
        val clips: List<BatchClip>, val steady: Boolean = false, val trimmed: Boolean = false, val hdr: Boolean = false, val free: Long = Long.MAX_VALUE,
    ) : ExportState
    /** All of them had their turn, or the user stopped halfway. */
    data class AllDone(val clips: List<BatchClip>) : ExportState
}

/** How far the words stay from the edge of the card. */
val CardEdge = 28.dp

/** What the buttons for exporting several clips do. */
class BatchActions(val onPick: () -> Unit, val onRemove: (BatchClip) -> Unit, val onStart: () -> Unit)

/** Covers the player from the moment an export starts until its result is dismissed. Not [active] while it fades away. */
@Composable
fun ExportOverlay(
    export: ExportState, details: String, active: Boolean, card: Modifier, batch: BatchActions,
    onCancel: () -> Unit, onDismiss: () -> Unit, onRetry: () -> Unit,
) {
    // Going back mid-export would lose it, so that takes a tap on Cancel.
    BackHandler(active) { if (export !is ExportState.Running) onDismiss() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f))
            .then(if (active) Modifier.clickable(remember { MutableInteractionSource() }, indication = null) {} else Modifier),
        Alignment.Center,
    ) {
        if (export is ExportState.Failed) ErrorCard(export.error, "Back to editing", onRetry, onDismiss)
        else {
            // Sideways there isn't enough height to stack everything.
            val wide = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
            val nothing = export is ExportState.AllDone && export.clips.none { it.state is BatchClip.State.Saved }
            val ring = @Composable { modifier: Modifier ->
                ExportRing((export as? ExportState.Running)?.progress ?: 1f, export is ExportState.Done || export is ExportState.AllDone, modifier)
            }
            val hasRing = export !is ExportState.Ready && !nothing
            val words = @Composable { modifier: Modifier -> AnimatedContent(export, modifier, transitionSpec = { Motion.swap() }, contentKey = { it::class }, label = "export") { shown ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    when (shown) {
                        is ExportState.Done -> Done(shown, onDismiss)
                        is ExportState.Ready -> BatchPicker(shown, batch.onPick, batch.onRemove, batch.onStart, onDismiss)
                        is ExportState.AllDone -> BatchDone(shown, onDismiss)
                        is ExportState.Running -> Running(details, shown, onCancel)
                        is ExportState.Failed -> {}
                    }
                }
            } }
            val whole = card.safeDrawingPadding().padding(if (wide) 12.dp else 24.dp).widthIn(max = if (wide) 620.dp else 420.dp).fillMaxWidth()
                .background(Panel, RoundedCornerShape(28.dp)).verticalScroll(rememberScrollState()).padding(CardEdge)
            if (wide) Row(whole, verticalAlignment = Alignment.CenterVertically) {
                AnimatedVisibility(hasRing, enter = expandHorizontally(Motion.soft()) + fadeIn(Motion.quick()), exit = shrinkHorizontally(Motion.soft()) + fadeOut(Motion.quick())) {
                    ring(Modifier.padding(end = 28.dp))
                }
                words(Modifier.weight(1f))
            } else Column(whole, horizontalAlignment = Alignment.CenterHorizontally) {
                AnimatedVisibility(hasRing, enter = expandVertically(Motion.soft()) + fadeIn(Motion.quick()), exit = shrinkVertically(Motion.soft()) + fadeOut(Motion.quick())) {
                    ring(Modifier.padding(bottom = 18.dp))
                }
                words(Modifier)
            }
        }
    }
}

@Composable
private fun Running(details: String, export: ExportState.Running, onCancel: () -> Unit) {
    val clips = export.clips
    Text(if (export.of <= 1) "Exporting your video" else "Exporting clip ${export.at} of ${export.of}", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(if (clips.isEmpty()) 4.dp else 16.dp))
    if (clips.isEmpty()) Text(details, color = Mist, fontSize = 13.sp, textAlign = TextAlign.Center) else ClipStrip(clips)
    Spacer(Modifier.height(18.dp))
    Text("You can turn the screen off or use other apps. Just don't swipe SkyGrade away.",
        color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
    Spacer(Modifier.height(12.dp))
    TextButton(onCancel, Modifier.height(48.dp)) { Text("Cancel") }
}

@Composable
private fun Done(export: ExportState.Done, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Text("Saved to your gallery", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(6.dp))
    Text(listOfNotNull("It's in the SkyGrade album.", export.colour, if (export.cropped) "The top and bottom are cropped off." else null, "Your original video hasn't changed.").joinToString(" "),
        color = Mist, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
    Spacer(Modifier.height(24.dp))
    val button = Modifier.fillMaxWidth().height(52.dp)
    Button({ context.watch(export.video) }, button, shape = RoundedCornerShape(16.dp)) { Text("Watch it") }
    Spacer(Modifier.height(10.dp))
    FilledTonalButton({ context.share(export.video) }, button, shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.filledTonalButtonColors(Color.White.copy(alpha = 0.1f), Color.White)) { Text("Share") }
    Spacer(Modifier.height(4.dp))
    TextButton(onDismiss, Modifier.height(48.dp)) { Text("Keep editing") }
}

fun Context.watch(video: Uri) {
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(video, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent.createChooser(intent, null)) // explains that there's no video player
    }
}

private fun Context.share(video: Uri) {
    val intent = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, video)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(intent, null))
}
