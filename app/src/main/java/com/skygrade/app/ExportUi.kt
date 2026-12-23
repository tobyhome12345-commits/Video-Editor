package com.skygrade.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

sealed interface ExportState {
    data class Running(val progress: Float) : ExportState
    /** [colour] says how it was saved, for clips where that matters. */
    data class Done(val video: Uri, val colour: String? = null) : ExportState
    data class Failed(val error: ClipError) : ExportState
}

/** Covers the player from the moment an export starts until its result is dismissed. */
@Composable
fun ExportOverlay(export: ExportState, details: String, onCancel: () -> Unit, onDismiss: () -> Unit, onRetry: () -> Unit) {
    // Going back mid-export would lose it, so that takes a tap on Cancel.
    BackHandler { if (export !is ExportState.Running) onDismiss() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f))
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
        Alignment.Center,
    ) {
        if (export is ExportState.Failed) ErrorCard(export.error, "Back to editing", onRetry, onDismiss)
        else Column(
            Modifier.safeDrawingPadding().padding(24.dp).widthIn(max = 420.dp).fillMaxWidth()
                .background(Panel, RoundedCornerShape(28.dp)).verticalScroll(rememberScrollState()).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (export is ExportState.Running) Running(export.progress, details, onCancel)
            else if (export is ExportState.Done) Done(export, onDismiss)
        }
    }
}

@Composable
private fun Running(progress: Float, details: String, onCancel: () -> Unit) {
    val smooth by animateFloatAsState(progress, label = "progress")
    Text("${(progress * 100).toInt()}%", color = Color.White,
        style = TextStyle(fontSize = 56.sp, fontWeight = FontWeight.Light, fontFeatureSettings = "tnum"))
    Text("Exporting your video", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(4.dp))
    Text(details, color = Mist, fontSize = 13.sp, textAlign = TextAlign.Center)
    Spacer(Modifier.height(22.dp))
    Box(
        Modifier.fillMaxWidth().height(8.dp).background(Color.White.copy(alpha = 0.14f), CircleShape)
            .semantics { contentDescription = "Export progress" },
    ) { Box(Modifier.fillMaxWidth(smooth).fillMaxHeight().background(Amber, CircleShape)) }
    Spacer(Modifier.height(20.dp))
    Text("You can turn the screen off or use other apps. Just don't swipe SkyGrade away.",
        color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
    Spacer(Modifier.height(12.dp))
    TextButton(onCancel, Modifier.height(48.dp)) { Text("Cancel") }
}

@Composable
private fun Done(export: ExportState.Done, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Box(Modifier.size(64.dp).background(Amber, CircleShape), Alignment.Center) {
        Icon(painterResource(R.drawable.ic_check), null, Modifier.size(36.dp), tint = Ink)
    }
    Spacer(Modifier.height(18.dp))
    Text("Saved to your gallery", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(6.dp))
    Text(listOfNotNull("It's in the SkyGrade album.", export.colour, "Your original video hasn't changed.").joinToString(" "),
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
