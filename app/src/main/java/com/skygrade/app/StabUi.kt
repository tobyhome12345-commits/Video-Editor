package com.skygrade.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skygrade.app.gyro.GyroInfo
import com.skygrade.app.gyro.Lens
import com.skygrade.app.gyro.StabSettings
import kotlin.math.roundToInt

/** One button that steadies the video, and how smooth it should be. */
@Composable
fun StabBar(
    gyro: GyroInfo?, stab: StabState, modifier: Modifier, onToggle: () -> Unit, onChange: (StabSettings) -> Unit,
    onAdvanced: () -> Unit, onAdjusting: (Boolean) -> Unit,
) {
    var why by remember { mutableStateOf(false) }
    Row(modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        when {
            gyro == null -> Text("Checking for gyro data\u2026", color = Mist, fontSize = 14.sp)
            !gyro.found -> {
                Row(
                    Modifier.height(44.dp).background(Color(0xFF2A2D32).copy(alpha = 0.5f), CircleShape).clickable { why = true }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_steady), null, Modifier.size(20.dp), tint = Mist)
                    Spacer(Modifier.width(8.dp))
                    Text("Stabilise", color = Mist, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.width(12.dp))
                Text("Needs gyro data, and this clip has none", Modifier.weight(1f), color = Mist, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 2)
                TextButton({ why = true }) { Text("Why?") }
            }
            else -> {
                Chip("Stabilise", R.drawable.ic_steady, selected = stab.on, busy = stab.busy && stab.result == null, onClick = onToggle)
                Spacer(Modifier.width(10.dp))
                if (stab.on) SmoothnessSlider(stab.settings.smoothness, Modifier.weight(1f), { onChange(stab.settings.copy(smoothness = it)) }, onAdjusting)
                else Text("Tap to smooth out the shakes", Modifier.weight(1f), color = Mist, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onAdvanced, Modifier.size(44.dp)) {
                    Icon(painterResource(R.drawable.ic_tune), "Advanced", Modifier.size(22.dp), tint = Color.White)
                }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmoothnessSlider(value: Float, modifier: Modifier, onChange: (Float) -> Unit, onAdjusting: (Boolean) -> Unit) {
    DisposableEffect(Unit) { onDispose { onAdjusting(false) } }
    val percent = (value * 100).roundToInt()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Slider(
            value = value,
            onValueChange = {
                onAdjusting(true)
                val new = (it * 100).roundToInt() / 100f
                if (new != value) onChange(new)
            },
            onValueChangeFinished = { onAdjusting(false) },
            modifier = Modifier.weight(1f).semantics {
                contentDescription = "Smoothness slider"
                stateDescription = "$percent%"
            },
            thumb = { Box(Modifier.size(22.dp).background(Color.White, CircleShape)) },
            track = {
                Box(Modifier.fillMaxWidth().height(4.dp).drawBehind {
                    val round = CornerRadius(size.height / 2)
                    drawRoundRect(Color.White.copy(alpha = 0.22f), cornerRadius = round)
                    drawRoundRect(Amber, size = Size(size.width * value, size.height), cornerRadius = round)
                })
            },
        )
        Column(Modifier.width(58.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$percent%", color = Color.White, style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"))
            Text("Smooth", color = Mist, fontSize = 11.sp)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StabSheet(stab: StabState, onChange: (StabSettings) -> Unit, onLens: () -> Unit, onClose: () -> Unit) {
    val s = stab.settings
    ModalBottomSheet(onClose, containerColor = Panel, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            Text("Advanced", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            Switched("Keep the horizon level", "Removes the tilt in turns. Zooms in more.", s.levelHorizon) { onChange(s.copy(levelHorizon = it)) }
            Switched("Same zoom all the way", "Stays at one zoom, instead of changing it slowly.", s.steadyZoom) { onChange(s.copy(steadyZoom = it)) }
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
                Spacer(Modifier.height(8.dp))
                Text("Gyro timing: ${s.gyroDelayMs} ms", color = Color.White, fontSize = 16.sp)
                Text("This camera doesn't say exactly when its gyro data starts. If the picture wobbles, move this until it stops.",
                    color = Mist, fontSize = 13.sp, lineHeight = 18.sp)
                Slider(s.gyroDelayMs.toFloat(), { onChange(s.copy(gyroDelayMs = it.roundToInt())) },
                    Modifier.semantics { contentDescription = "Gyro timing slider" }, valueRange = -200f..200f)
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LensSheet(camera: String?, lenses: List<Lens>?, onSearch: (String) -> Unit, onPick: (Lens?) -> Unit) {
    var text by remember { mutableStateOf(camera.orEmpty()) }
    ModalBottomSheet({ onPick(null) }, containerColor = Panel, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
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
