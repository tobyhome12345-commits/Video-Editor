package com.skygrade.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skygrade.app.gyro.GyroInfo
import com.skygrade.app.gyro.Lens
import com.skygrade.app.gyro.LensLook
import com.skygrade.app.gyro.StabSettings
import com.skygrade.app.gyro.StabStyle
import kotlin.math.roundToInt

/** One button that steadies the video, and in what style and how smooth: next to it in landscape, and under it upright. */
@Composable
fun StabBar(
    gyro: GyroInfo?, stab: StabState, landscape: Boolean, onToggle: () -> Unit, onChange: (StabSettings) -> Unit,
    onAdvanced: () -> Unit, onAdjusting: (Boolean) -> Unit,
) {
    var why by remember { mutableStateOf(false) }
    val smoothness = @Composable { modifier: Modifier ->
        SmoothnessSlider(stab.settings.smoothness, landscape, modifier, { onChange(stab.settings.copy(smoothness = it)) }, onAdjusting)
    }
    val styles = @Composable { modifier: Modifier ->
        Choices("Stabilising style", StabStyle.entries.map { it.label }, StabStyle.of(stab.settings)?.ordinal ?: -1, modifier) {
            onChange(StabStyle.entries[it].with(stab.settings))
        }
    }
    AnimatedContent(gyro?.found, Modifier.fillMaxSize().padding(horizontal = if (landscape) 24.dp else 20.dp), { Motion.swap() }, Alignment.Center, "gyro") { found ->
        when {
            found == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Checking for gyro data\u2026", color = Mist, fontSize = 14.sp) }
            !found -> Row(Modifier.fillMaxSize(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_steady), null, Modifier.size(24.dp), tint = Mist)
                Column(Modifier.weight(1f)) {
                    Text("No gyro data", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("Stabilise needs it, and this clip has none", color = Mist, fontSize = 13.sp, lineHeight = 17.sp)
                }
                TextButton({ why = true }) { Text("Why?") }
            }
            else -> Column(Modifier.fillMaxSize(), Arrangement.Center) {
                Row(Modifier.fillMaxWidth().height(48.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    val waiting = stab.busy && stab.result == null
                    Chip("Stabilise", selected = stab.on, busy = waiting, onClick = onToggle, leading = { SteadyIcon(stab.on && !waiting, waiting, it) })
                    AnimatedContent(stab.on, Modifier.weight(1f), { Motion.swap() }, Alignment.CenterStart, "steady") { on ->
                        if (on && landscape) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                            styles(Modifier.width(336.dp))
                            smoothness(Modifier.weight(1f))
                        } else {
                            val late = on && stab.result?.aligned == false && stab.settings.gyroDelayMs == 0
                            Column(Modifier.fillMaxWidth()) {
                                Text(if (late) "Looks shakier?" else "Gyro data found", color = Color.White, fontSize = 14.sp, maxLines = 1)
                                Text(if (late) "Set the gyro timing" else if (on) "Steadying your clip" else "Smooth out the shakes",
                                    color = Mist, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    IconButton(onAdvanced, Modifier.size(44.dp)) {
                        Icon(painterResource(R.drawable.ic_tune), "Advanced", Modifier.size(22.dp), tint = Quiet)
                    }
                }
                if (!landscape) AnimatedVisibility(stab.on) { Column {
                    styles(Modifier.fillMaxWidth().padding(top = 4.dp))
                    smoothness(Modifier.fillMaxWidth())
                } }
            }
        }
    }
    if (why) NoGyroDialog(gyro?.problem) { why = false }
}

@Composable
fun StabProblemDialog(text: String, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose, containerColor = Panel,
    title = { Text("Couldn't stabilise this clip") },
    text = { Text("Everything else still works. What went wrong:\n\n$text") },
    confirmButton = { TextButton(onClose) { Text("OK") } },
)

@Composable
private fun SmoothnessSlider(value: Float, landscape: Boolean, modifier: Modifier, onChange: (Float) -> Unit, onAdjusting: (Boolean) -> Unit) {
    val text = "${(value * 100).roundToInt()}%"
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (!landscape) Text("Smooth", Modifier.padding(end = 12.dp), color = Mist, fontSize = 13.sp)
        ValueSlider(
            "Smoothness", value, 0f..1f, StabSettings().smoothness, text, { (it * 100).roundToInt() / 100f },
            rememberSmoothReset(value, onChange), Modifier.weight(1f), fillFrom = 0f, marked = false, onChange, onAdjusting,
        )
        Column(Modifier.width(56.dp), horizontalAlignment = if (landscape) Alignment.CenterHorizontally else Alignment.End) {
            Text(text, color = Color.White, style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"))
            if (landscape) Text("Smooth", color = Mist, fontSize = 11.sp)
        }
    }
}

@Composable
private fun NoGyroDialog(problem: String?, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose, containerColor = Panel,
    title = { Text("Why can't I stabilise this?") },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Stabilise uses the drone's own motion recording, called gyro data, and there isn't any in this file. " +
                "Everything else still works.\n\n" +
                "To get it on a DJI Avata 2, before you fly:\n" +
                "\u2022 Turn EIS (RockSteady) off\n\u2022 Set FOV to Wide\n\u2022 Use the drone's recording, not the goggles'\n\n" +
                "Copy the original file too. Sending a video through a chat app or editing it usually removes gyro data.")
            if (problem != null) {
                Spacer(Modifier.height(12.dp))
                Text("Technical detail: $problem", color = Mist, fontSize = 12.sp)
            }
        }
    },
    confirmButton = { TextButton(onClose) { Text("OK") } },
)

@Composable
fun StabSheet(open: Boolean, stab: StabState, onChange: (StabSettings) -> Unit, onLens: () -> Unit, onClose: () -> Unit) {
    val s = stab.settings
    // Low enough to see what the sliders do to the picture.
    Sheet(open, onClose, dimmed = false) {
        Column(Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.5f).dp).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            Text("Advanced", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            Switched("Keep the horizon level", "Removes the tilt in turns. Zooms in more.", s.levelHorizon) { onChange(s.copy(levelHorizon = it)) }
            AnimatedVisibility(s.levelHorizon) {
                Share("How level", "Less keeps some of the lean.", s.levelAmount, 1f, 1f, marked = false) { onChange(s.copy(levelAmount = it)) }
            }
            Switched("Same zoom all the way", "Stays at one zoom, instead of changing it slowly.", s.steadyZoom) { onChange(s.copy(steadyZoom = it)) }
            Setting("Zoom limit", "Lower keeps more of your shot, but wild moments stay shakier." + if (s.levelHorizon) " Keeping it level can go past this." else "",
                s.zoomLimit.toFloat(), 5f..100f, 30f, "${s.zoomLimit}%", { (it / 5).roundToInt() * 5f }, fillFrom = 5f, marked = false) { onChange(s.copy(zoomLimit = it.roundToInt())) }
            Heading("How smooth")
            Share("Turning", "Left and right.", s.turning, 2f, 1f) { onChange(s.copy(turning = it)) }
            Share("Tilting", "Up and down.", s.tilting, 2f, 1f) { onChange(s.copy(tilting = it)) }
            Share("Leaning", "Into turns. Lower feels more like FPV.", s.leaning, 2f, 1f) { onChange(s.copy(leaning = it)) }
            Share("Fast moves", "Higher stays floaty when you whip around.", s.fastMoves, 1f, 0.5f) { onChange(s.copy(fastMoves = it)) }
            Heading("Picture")
            Setting("Straighten", "For a clip that's a bit wonky.", s.straighten, -15f..15f, 0f, degrees(s.straighten), { (it * 2).roundToInt() / 2f }) {
                onChange(s.copy(straighten = it))
            }
            Text("Lens look", Modifier.padding(top = 10.dp), color = Color.White, fontSize = 16.sp)
            Text("Straight lines, or the curvy wide view.", Modifier.padding(bottom = 8.dp), color = Mist, fontSize = 13.sp, lineHeight = 18.sp)
            Choices("Lens look", LensLook.entries.map { it.label }, s.lensLook.ordinal, Modifier.fillMaxWidth()) { onChange(s.copy(lensLook = LensLook.entries[it])) }
            Spacer(Modifier.height(8.dp))
            val result = stab.result
            if (result != null && !result.lensInClip) Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onLens).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Lens", color = Color.White, fontSize = 16.sp)
                    Text(result.lens.ifEmpty { "Not picked yet" }, color = Mist, fontSize = 13.sp)
                }
                Text("Change", color = Amber, fontSize = 15.sp)
            }
            if (result != null && !result.aligned && !result.needsLens) {
                Setting("Gyro timing", "This camera doesn't say exactly when its gyro data starts. If the picture wobbles, move this until it stops.",
                    s.gyroDelayMs.toFloat(), -200f..200f, 0f, "${s.gyroDelayMs} ms", { it.roundToInt().toFloat() }) { onChange(s.copy(gyroDelayMs = it.roundToInt())) }
            }
            if (stab.on && result != null && result.shader.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                val (least, most) = result.zoom.start.percent() to result.zoom.endInclusive.percent()
                Text((if (result.lensInClip) "The lens details come from your clip. " else "") +
                    "Zoomed in ${if (least == most) "$most%" else "$least to $most%"} to hide the edges.", color = Mist, fontSize = 13.sp, lineHeight = 18.sp)
            }
            TextButton({ onChange(StabSettings()) }, Modifier.align(Alignment.End), enabled = s != StabSettings()) { Text("Reset everything") }
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun degrees(value: Float) = when {
    value == 0f -> "0\u00b0"
    value % 1f == 0f -> "%+d\u00b0".format(value.roundToInt())
    else -> "%+.1f\u00b0".format(value)
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(top = 16.dp, bottom = 2.dp), color = Quiet, fontSize = 13.sp, fontWeight = FontWeight.Medium)

/** A [Setting] that goes from 0 to [most], shown in percent. */
@Composable
private fun Share(title: String, detail: String, value: Float, most: Float, default: Float, marked: Boolean = true, onChange: (Float) -> Unit) = Setting(
    title, detail, value, 0f..most, default, "${(value * 100).roundToInt()}%", { (it * 20).roundToInt() / 20f }, if (marked) default else 0f, marked, onChange,
)

/** A slider with its name and number above it. Amber numbers are the ones that have been changed. */
@Composable
private fun Setting(
    title: String, detail: String, value: Float, range: ClosedFloatingPointRange<Float>, default: Float, text: String, snap: (Float) -> Float,
    fillFrom: Float = default, marked: Boolean = true, onChange: (Float) -> Unit,
) = Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 16.sp)
            Text(detail, color = Mist, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Text(text, Modifier.padding(start = 12.dp), color = if (value != default) Amber else Color.White,
            style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"))
    }
    ValueSlider(title, value, range, default, text, snap, rememberSmoothReset(value, onChange), Modifier.fillMaxWidth(), fillFrom, marked, onChange, {})
}

private fun Double.percent() = ((this - 1) * 100).roundToInt().coerceAtLeast(0)

@Composable
private fun Switched(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 16.sp)
            Text(detail, color = Mist, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.width(12.dp))
        Switch(on, null)
    }
}

/** Only for clips that don't say what they were filmed with. */
@Composable
fun LensSheet(open: Boolean, camera: String?, found: List<Lens>?, onSearch: (String) -> Unit, onPick: (Lens?) -> Unit) {
    var text by remember(open) { mutableStateOf(camera.orEmpty()) }
    val last = rememberLast(found)
    // Keeps the list while it slides away.
    val lenses = if (open) found else last
    Sheet(open, { onPick(null) }) {
        Column(Modifier.fillMaxHeight(0.85f).padding(horizontal = 24.dp)) {
            Text("Which lens was this filmed with?", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
            Text("This clip doesn't say. Pick the camera and the setting you used, and it'll be remembered.", color = Mist, fontSize = 14.sp, lineHeight = 20.sp)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(text, { text = it; onSearch(it) }, Modifier.fillMaxWidth(), label = { Text("Search, like \u201cHERO11 wide\u201d") },
                singleLine = true, shape = RoundedCornerShape(14.dp))
            Spacer(Modifier.height(8.dp))
            when {
                lenses == null -> CircularProgressIndicator(Modifier.padding(24.dp).align(Alignment.CenterHorizontally), color = Amber)
                lenses.isEmpty() -> Text(if (text.isBlank()) "Type your camera's name" else "Nothing found. Try fewer words.", Modifier.padding(vertical = 20.dp), color = Mist)
                else -> LazyColumn(Modifier.weight(1f)) {
                    items(lenses, { it.id }) { lens ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(lens) }.padding(vertical = 12.dp)) {
                            Text(lens.name, color = Color.White, fontSize = 15.sp, lineHeight = 20.sp)
                            if (lens.official) Text("Checked by Gyroflow", color = Amber, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
