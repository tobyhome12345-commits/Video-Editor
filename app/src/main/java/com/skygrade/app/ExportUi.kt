package com.skygrade.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

sealed interface ExportState {
    data class Running(val progress: Float) : ExportState
    /** [colour] says how it was saved, for clips where that matters. */
    data class Done(val video: Uri, val colour: String? = null, val cropped: Boolean = false) : ExportState
    data class Failed(val error: ClipError) : ExportState
}

/** Covers the player from the moment an export starts until its result is dismissed. Not [active] while it fades away. */
@Composable
fun ExportOverlay(export: ExportState, details: String, active: Boolean, card: Modifier, onCancel: () -> Unit, onDismiss: () -> Unit, onRetry: () -> Unit) {
    // Going back mid-export would lose it, so that takes a tap on Cancel.
    BackHandler(active) { if (export !is ExportState.Running) onDismiss() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f))
            .then(if (active) Modifier.clickable(remember { MutableInteractionSource() }, indication = null) {} else Modifier),
        Alignment.Center,
    ) {
        if (export is ExportState.Failed) ErrorCard(export.error, "Back to editing", onRetry, onDismiss)
        else Column(
            card.safeDrawingPadding().padding(24.dp).widthIn(max = 420.dp).fillMaxWidth()
                .background(Panel, RoundedCornerShape(28.dp)).verticalScroll(rememberScrollState()).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val done = export is ExportState.Done
            ExportRing((export as? ExportState.Running)?.progress ?: 1f, done)
            Spacer(Modifier.height(18.dp))
            AnimatedContent(export, transitionSpec = { Motion.swap() }, contentKey = { it is ExportState.Done }, label = "export") { shown ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (shown is ExportState.Done) Done(shown, onDismiss) else Running(details, onCancel)
                }
            }
        }
    }
}

@Composable
private fun Running(details: String, onCancel: () -> Unit) {
    Text("Exporting your video", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(4.dp))
    Text(details, color = Mist, fontSize = 13.sp, textAlign = TextAlign.Center)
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

private fun Context.watch(video: Uri) {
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
