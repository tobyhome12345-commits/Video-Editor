package com.skygrade.app

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.window.Popup
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// What a PC has and a phone doesn't: a mouse wheel, a right button, a pointer that hovers, and a keyboard.

/** Explains something after the mouse has rested on it for a moment. A click or a key makes it go away. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Tip(text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var at by remember { mutableStateOf<Offset?>(null) }
    var shown by remember { mutableStateOf(false) }
    val keys = Tips.hidden
    LaunchedEffect(at == null, keys) {
        shown = false
        if (at == null) return@LaunchedEffect
        delay(650)
        shown = true
        delay(7000)
        shown = false
    }
    Box(modifier.pointerInput(Unit) {
        var clicked = false
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                when (event.type) {
                    PointerEventType.Enter -> { clicked = false; at = event.changes.first().position }
                    PointerEventType.Move -> if (!clicked && !shown) at = event.changes.first().position
                    PointerEventType.Exit, PointerEventType.Press, PointerEventType.Scroll -> { clicked = true; at = null }
                }
            }
        }
    }, propagateMinConstraints = true) {
        content()
        val place = at
        if (shown && place != null) Popup(TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 18.dp)).positionProvider(place), {}) {
            Text(text, Modifier.background(Color(0xFF24272C), RoundedCornerShape(8.dp)).border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(8.dp))
                .widthIn(max = 320.dp).padding(horizontal = 10.dp, vertical = 6.dp), color = Color.White, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

object Tips {
    internal var hidden by mutableIntStateOf(0)
        private set
    fun hide() { hidden++ }
}

class MenuItem(val label: String, val run: () -> Unit)

/** The [items] show up with the right mouse button. */
@Composable
fun RightClick(items: () -> List<MenuItem>, content: @Composable () -> Unit) =
    ContextMenuArea({ items().map { ContextMenuItem(it.label, it.run) } }, content = content)

/** One [step] for each notch of the mouse wheel. Up is 1 and down is -1. [at] says where the mouse is, from 0 to 1. */
fun Modifier.onWheel(step: (direction: Int, at: Float) -> Unit) = composed {
    val latest by rememberUpdatedState(step)
    pointerInput(Unit) {
        // Touchpads scroll in tiny bits.
        var left = 0f
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type != PointerEventType.Scroll) continue
                val change = event.changes.first()
                if (change.isConsumed) continue
                left -= change.scrollDelta.run { if (y != 0f) y else x }
                event.changes.forEach { it.consume() }
                val at = (change.position.x / size.width).coerceIn(0f, 1f)
                while (left >= 0.99f) { left -= 1f; latest(1, at) }
                while (left <= -0.99f) { left += 1f; latest(-1, at) }
            }
        }
    }
}

/**
 * Moves a value by one [notch] for each notch of the wheel. Counts from its own last number for a moment, because a fast
 * spin sends more than one before the screen has caught up.
 */
fun Modifier.onWheelChange(value: Float, notch: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) = composed {
    val memory = remember { object { var value = 0f; var at = 0L } }
    onWheel { way, _ ->
        val now = System.nanoTime()
        val from = if (now - memory.at < 250_000_000) memory.value else value
        // No sticky middle here, because every step counts.
        memory.value = (((from / notch).roundToInt() + way) * notch).coerceIn(range.start, range.endInclusive)
        memory.at = now
        onChange(memory.value)
    }
}

/** While someone's typing, letters are letters and not shortcuts. */
object Typing {
    var fields = 0
    val now get() = fields > 0
}

@Composable
fun CountsAsTyping() = DisposableEffect(Unit) { Typing.fields++; onDispose { Typing.fields-- } }

/** For typing an exact number. Gives null if the user changed their mind. */
@Composable
fun NumberField(start: String, name: String, modifier: Modifier, onDone: (Float?) -> Unit) {
    val focus = remember { FocusRequester() }
    var text by remember { mutableStateOf(start.replace('\u2212', '-').trimStart('+').filter { it.isDigit() || it in "-." }.let { TextFieldValue(it, TextRange(0, it.length)) }) }
    var hadFocus by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    fun finish(keep: Boolean) {
        if (done) return
        done = true
        onDone(if (keep) text.text.replace(',', '.').replace('\u2212', '-').filter { it.isDigit() || it in "-." }.toFloatOrNull() else null)
    }
    CountsAsTyping()
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        text, { if (it.text.length <= 6) text = it },
        modifier.focusRequester(focus).onFocusChanged { if (it.isFocused) hadFocus = true else if (hadFocus) finish(true) }
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (it.key) {
                    Key.Enter, Key.NumPadEnter -> { finish(true); true }
                    Key.Escape -> { finish(false); true }
                    else -> false
                }
            }.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp)).border(1.dp, Amber, RoundedCornerShape(6.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
        singleLine = true, cursorBrush = SolidColor(Amber),
        textStyle = TextStyle(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, fontFamily = Roboto),
    )
}

/** Esc closes whatever opened last. */
object Esc {
    private val open = mutableListOf<() -> Unit>()
    fun press(): Boolean { (open.lastOrNull() ?: return false)(); return true }
    internal fun add(action: () -> Unit) { open += action }
    internal fun remove(action: () -> Unit) { open -= action }
}

@Composable
fun OnEsc(on: Boolean = true, action: () -> Unit) {
    val latest by rememberUpdatedState(action)
    if (on) DisposableEffect(Unit) {
        val mine = { latest() }
        Esc.add(mine)
        onDispose { Esc.remove(mine) }
    }
}

private val shortcuts = listOf(
    "Space" to "Play or pause",
    "\u2190  \u2192" to "One frame back or forward",
    "Home  End" to "Jump to the start or end",
    "I" to "Trim: start at this frame",
    "O" to "Trim: end at this frame",
    "B" to "Show the original, and back again",
    "Ctrl + Z" to "Undo",
    "Ctrl + Y" to "Redo",
    "Ctrl + O" to "Open a video",
    "Ctrl + E" to "Export",
    "F" to "Full screen",
    "Esc" to "Close a panel, or leave full screen",
    "F1" to "This list",
)

private val mouse = listOf(
    "Scroll on a slider" to "Fine-tune it, one step at a time",
    "Double-click a slider" to "Put it back to normal",
    "Click a slider's number" to "Type the exact number you want",
    "Scroll on the time bar" to "One frame at a time",
    "Double-click the video" to "Full screen",
    "Right-click" to "More to do with what's under the mouse",
    "Drag and drop" to "Videos and .cube LUTs, anywhere in the window",
)

@Composable
fun ShortcutsDialog(onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose, containerColor = Panel,
    title = { Text("Keyboard and mouse") },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for ((keys, what) in shortcuts) Row(Modifier.fillMaxWidth().padding(vertical = 2.5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(150.dp)) {
                    Text(keys, Modifier.background(Color.White.copy(alpha = 0.1f), RoundedCornerShape(6.dp)).padding(horizontal = 9.dp, vertical = 3.dp),
                        color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Text(what, color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp)
            }
            Spacer(Modifier.height(10.dp))
            for ((how, what) in mouse) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Text(how, Modifier.width(150.dp).padding(end = 8.dp), color = Amber, fontSize = 13.sp, lineHeight = 18.sp)
                Text(what, color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp, lineHeight = 18.sp)
            }
        }
    },
    confirmButton = { TextButton(onClose) { Text("OK") } },
)
