package com.skygrade.app

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skygrade.app.grade.ClipFacts
import java.util.Locale

/** One of the clips that get exported together. */
data class BatchClip(
    val uri: Uri, val name: String, val still: Bitmap? = null,
    /** Null until it's been read. */
    val facts: ClipFacts? = null,
    /** How long the copy will be, and about how many bytes it takes. */
    val lengthMs: Long = 0, val space: Long = 0,
    val state: State = State.Waiting,
) {
    sealed interface State {
        data object Waiting : State
        data object Working : State
        /** [shaky] if it was meant to be stabilised but couldn't be, and [eightBit] if the original had more colour. */
        data class Saved(val video: Uri, val shaky: Boolean = false, val eightBit: Boolean = false) : State
        data class Failed(val error: ClipError) : State
    }

    val ready get() = facts != null || state is State.Failed
}

/** The gallery hides real file names, so those clips are called by their number. */
fun List<BatchClip>.label(at: Int) = this[at].name.takeIf { it.contains('.') } ?: "Clip ${at + 1}"

/** Pick the clips, see what's going to happen, and start. */
@Composable
fun BatchPicker(batch: ExportState.Ready, onPick: () -> Unit, onRemove: (BatchClip) -> Unit, onStart: () -> Unit, onDismiss: () -> Unit) {
    val clips = batch.clips
    val doable = clips.filter { it.state !is BatchClip.State.Failed }
    Text("Export lots of clips", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(6.dp))
    Text(listOfNotNull(
        if (batch.hdr) "They all get the same film bars as this one." else "They all get the look you made here: the same LUT, sliders and film bars.",
        "They're stabilised too, if they have gyro data.".takeIf { batch.steady },
        "Your trim is only for this clip.".takeIf { batch.trimmed },
    ).joinToString(" "), color = Mist, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
    Spacer(Modifier.height(20.dp))
    ClipStrip(clips, onRemove = onRemove)
    val needs = doable.sumOf { it.space }
    if (needs > batch.free) {
        Spacer(Modifier.height(14.dp))
        Text("This needs about ${gigabytes(needs)}, but your phone only has ${gigabytes(batch.free)} free. Not all of them will fit.",
            color = Amber, fontSize = 13.sp, lineHeight = 19.sp, textAlign = TextAlign.Center)
    }
    Problems(clips)
    Spacer(Modifier.height(22.dp))
    val button = Modifier.fillMaxWidth().height(52.dp)
    val shape = RoundedCornerShape(16.dp)
    val quiet = ButtonDefaults.filledTonalButtonColors(Color.White.copy(alpha = 0.1f), Color.White)
    if (clips.size <= 1) Button(onPick, button, shape = shape) { Text("Choose more clips") }
    else {
        val reading = clips.any { !it.ready }
        val start = @Composable { modifier: Modifier ->
            Button(onStart, modifier, enabled = !reading && doable.isNotEmpty(), shape = shape) {
                Text(if (reading) "Checking your clips\u2026" else if (doable.size == 1) "Export 1 clip" else "Export ${doable.size} clips")
            }
        }
        val more = @Composable { modifier: Modifier -> FilledTonalButton(onPick, modifier, shape = shape, colors = quiet) { Text("Add more") } }
        if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            more(Modifier.weight(1f).height(52.dp))
            start(Modifier.weight(1f).height(52.dp))
        } else {
            start(button)
            Spacer(Modifier.height(10.dp))
            more(button)
        }
    }
    Spacer(Modifier.height(4.dp))
    TextButton(onDismiss, Modifier.height(48.dp)) { Text("Cancel") }
}

@Composable
fun BatchDone(batch: ExportState.AllDone, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clips = batch.clips
    val saved = clips.mapNotNull { it.state as? BatchClip.State.Saved }
    val left = clips.count { it.state == BatchClip.State.Waiting }
    Text(when {
        saved.isEmpty() -> "None of them could be saved"
        saved.size < clips.size -> "${saved.size} of ${clips.size} videos saved"
        else -> if (saved.size == 1) "Your video is saved" else "All ${saved.size} videos saved"
    }, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    Spacer(Modifier.height(6.dp))
    fun some(count: Int) = if (count == clips.size) "They" else if (count == 1) "One of them" else "$count of them"
    val shaky = saved.count { it.shaky }
    val eightBit = saved.count { it.eightBit }
    Text(listOfNotNull(
        "They're in the SkyGrade album. Tap one to watch it.".takeIf { saved.isNotEmpty() },
        "You stopped before the last ${if (left == 1) "one" else "$left"}.".takeIf { left > 0 },
        "${some(shaky)} couldn't be stabilised, so ${if (shaky == 1) "it's" else "they're"} saved without it.".takeIf { shaky > 0 },
        "${some(eightBit)} got saved with 8-bit colour.".takeIf { eightBit > 0 },
        "Your original videos haven't changed.",
    ).joinToString(" "), color = Mist, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
    Spacer(Modifier.height(20.dp))
    ClipStrip(clips, onWatch = { context.watch(it) })
    Problems(clips)
    Spacer(Modifier.height(22.dp))
    val button = Modifier.fillMaxWidth().height(52.dp)
    Button(onDismiss, button, shape = RoundedCornerShape(16.dp)) { Text("Keep editing") }
    if (saved.isNotEmpty()) TextButton({ context.shareAll(saved.map { it.video }) }, Modifier.height(48.dp)) { Text("Share") }
}

/** Which clips can't be done and why, with the ones that have the same problem together. */
@Composable
private fun Problems(clips: List<BatchClip>) {
    val failed = clips.indices.mapNotNull { i -> (clips[i].state as? BatchClip.State.Failed)?.let { it.error to clips.label(i) } }
    for ((error, names) in failed.groupBy({ it.first.title to it.first.detail }, { it.second })) {
        Spacer(Modifier.height(14.dp))
        Text("${names.joinToString(", ")}: ${error.first}", Modifier.fillMaxWidth(), color = Color.White, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium)
        Text(error.second, Modifier.fillMaxWidth(), color = Mist, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

/** A small picture of every clip, with how far along it is. */
@Composable
fun ClipStrip(clips: List<BatchClip>, onRemove: ((BatchClip) -> Unit)? = null, onWatch: ((Uri) -> Unit)? = null) {
    val list = rememberLazyListState()
    val working = clips.indexOfFirst { it.state == BatchClip.State.Working }
    LaunchedEffect(working) { if (working > 0) list.animateScrollToItem(working - 1) }
    // Reaches to the edges of the card, so it's clear that there's more to scroll to.
    val edge = with(LocalDensity.current) { CardEdge.roundToPx() }
    LazyRow(Modifier.layout { row, room ->
        val placed = row.measure(room.copy(minWidth = room.maxWidth + 2 * edge, maxWidth = room.maxWidth + 2 * edge))
        layout(room.maxWidth, placed.height) { placed.place(-edge, 0) }
    }, list, PaddingValues(horizontal = CardEdge), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        itemsIndexed(clips, key = { _, clip -> clip.uri.toString() }) { i, clip ->
            val state = clip.state
            val video = (state as? BatchClip.State.Saved)?.video
            val shape = RoundedCornerShape(12.dp)
            Box(
                Modifier.animateItem().size(92.dp, 58.dp).clip(shape).background(Tile)
                    .then(if (state == BatchClip.State.Working) Modifier.border(2.dp, Amber, shape) else Modifier)
                    .semantics {
                        contentDescription = clips.label(i)
                        stateDescription = when (state) {
                            BatchClip.State.Waiting -> "Waiting"
                            BatchClip.State.Working -> "Exporting"
                            is BatchClip.State.Saved -> "Saved"
                            is BatchClip.State.Failed -> state.error.title
                        }
                    }
                    .then(when {
                        onRemove != null -> Modifier.clickable(onClickLabel = "Remove") { onRemove(clip) }
                        video != null && onWatch != null -> Modifier.clickable(onClickLabel = "Watch") { onWatch(video) }
                        else -> Modifier
                    }),
            ) {
                val faint = state is BatchClip.State.Failed || onRemove == null && state == BatchClip.State.Waiting
                clip.still?.let { still ->
                    Image(remember(still) { still.asImageBitmap() }, null, Modifier.fillMaxSize().alpha(if (faint) 0.35f else 1f), contentScale = ContentScale.Crop)
                }
                if (!clip.ready) CircularProgressIndicator(Modifier.size(20.dp).align(Alignment.Center), color = Color.White, strokeWidth = 2.dp)
                if (clip.lengthMs > 0) Text(
                    formatTime(clip.lengthMs), Modifier.align(Alignment.BottomStart).padding(5.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(5.dp)).padding(horizontal = 4.dp),
                    color = Color.White, fontSize = 10.sp, lineHeight = 14.sp, letterSpacing = 0.sp,
                )
                val badge = Modifier.align(Alignment.TopEnd).padding(5.dp).size(18.dp)
                when {
                    state is BatchClip.State.Saved -> Box(badge.background(Amber, CircleShape), Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_check), null, Modifier.size(13.dp), tint = Ink)
                    }
                    state is BatchClip.State.Failed -> Box(badge.background(Color.White, CircleShape), Alignment.Center) {
                        Text("!", color = Ink, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    onRemove != null -> Box(badge.background(Color.Black.copy(alpha = 0.6f), CircleShape), Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_close), null, Modifier.size(12.dp), tint = Color.White)
                    }
                }
            }
        }
    }
}

private fun gigabytes(bytes: Long) = "%.1f GB".format(Locale.ROOT, bytes / 1e9)

private fun Context.shareAll(videos: List<Uri>) {
    val intent = (if (videos.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, videos[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(videos)))
        .setType("video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(intent, null))
}
