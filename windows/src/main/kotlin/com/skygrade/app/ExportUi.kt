package com.skygrade.app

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

sealed interface ExportState {
    data class Running(val progress: Float) : ExportState
    /** [colour] says how it was saved, for clips where that matters. */
    data class Done(val video: File, val colour: String? = null) : ExportState
    data class Failed(val error: ClipError) : ExportState
}

/** Covers the player from the moment an export starts until its result is dismissed. Not [active] while it fades away. */
@Composable
fun ExportOverlay(export: ExportState, details: String, active: Boolean, card: Modifier, onCancel: () -> Unit, onDismiss: () -> Unit, onRetry: () -> Unit) {
    // Esc mid-export would lose it, so that takes a click on Cancel.
    OnEsc(active) { if (export !is ExportState.Running) onDismiss() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f))
            .then(if (active) Modifier.clickable(remember { MutableInteractionSource() }, indication = null) {} else Modifier),
        Alignment.Center,
    ) {
        if (export is ExportState.Failed) ErrorCard(export.error, "Back to editing", onRetry, onDismiss)
        else Column(
            card.padding(24.dp).widthIn(max = 420.dp).fillMaxWidth()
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
    Text("You can use other apps in the meantime. Just don't close SkyGrade.",
        color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
    Spacer(Modifier.height(12.dp))
    TextButton(onCancel, Modifier.height(48.dp)) { Text("Cancel") }
}

@Composable
private fun Done(export: ExportState.Done, onDismiss: () -> Unit) {
    Text("Saved to your Videos", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(6.dp))
    Text(listOfNotNull("It's in the SkyGrade folder.", export.colour, "Your original video hasn't changed.").joinToString(" "),
        color = Mist, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
    Spacer(Modifier.height(24.dp))
    val button = Modifier.fillMaxWidth().height(52.dp)
    Button({ Windows.open(export.video) }, button, shape = RoundedCornerShape(16.dp)) { Text("Watch it") }
    Spacer(Modifier.height(10.dp))
    FilledTonalButton({ Windows.showInFolder(export.video) }, button, shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.filledTonalButtonColors(Color.White.copy(alpha = 0.1f), Color.White)) { Text("Show in folder") }
    Spacer(Modifier.height(4.dp))
    TextButton(onDismiss, Modifier.height(48.dp)) { Text("Keep editing") }
}
