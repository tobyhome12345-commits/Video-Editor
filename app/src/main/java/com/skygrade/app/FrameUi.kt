package com.skygrade.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skygrade.app.grade.Border
import com.skygrade.app.grade.BorderSize
import com.skygrade.app.grade.BorderStyle
import com.skygrade.app.grade.Title
import com.skygrade.app.grade.TitleFont
import com.skygrade.app.grade.TitlePlace
import com.skygrade.app.grade.TitleSize
import com.skygrade.app.grade.TitleTime

/** What the Frame tab has in it. They belong together: a border goes around whatever the bars leave, and a title goes inside both. */
enum class FramePart { Bars, Border, Title }

/** A small row to pick the part, and under it two rows for that part. In landscape it's all one row. [note] says what's picked. */
@Composable
fun FramePanel(
    picked: FramePart, onPick: (FramePart) -> Unit, note: String?, changed: (FramePart) -> Boolean, landscape: Boolean, content: @Composable (FramePart) -> Unit,
) {
    val parts = @Composable { modifier: Modifier ->
        val spot = animateFloatAsState(picked.ordinal.toFloat(), Motion.soft(), label = "part")
        Row(modifier.drawBehind {
            val each = size.width / FramePart.entries.size
            val long = 18.dp.toPx()
            drawRoundRect(Color.White, Offset((spot.value + 0.5f) * each - long / 2, size.height - 4.dp.toPx()), Size(long, 2.dp.toPx()), CornerRadius(1.dp.toPx()))
        }) {
            for (part in FramePart.entries) Box(
                Modifier.width(66.dp).fillMaxHeight().clip(RoundedCornerShape(12.dp)).selectable(part == picked, role = Role.Tab) { onPick(part) }, Alignment.Center,
            ) {
                val color by animateColorAsState(if (part == picked) Color.White else Quiet, Motion.quick(), label = part.name)
                val dot = animateFloatAsState(if (changed(part)) 1f else 0f, Motion.bouncy(), label = "changed")
                Box {
                    Text(part.name, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    Box(Modifier.align(Alignment.TopEnd).offset(8.dp).size(5.dp).graphicsLayer { scaleX = dot.value; scaleY = dot.value }.background(Amber, CircleShape))
                }
            }
        }
    }
    if (landscape) {
        val scroll = rememberScrollState()
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(50.dp).fadingEnds(scroll).horizontalScroll(scroll), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            parts(Modifier.height(44.dp))
            content(picked)
        }
    } else Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().height(36.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            parts(Modifier.fillMaxHeight())
            AnimatedContent(note, transitionSpec = { Motion.swap() }, label = "picked") { Text(it ?: "", Modifier.padding(end = 10.dp), color = Mist, fontSize = 13.sp, maxLines = 1) }
        }
        Spacer(Modifier.height(6.dp))
        AnimatedContent(picked, transitionSpec = { Motion.swap() }, label = "part") { part ->
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) { content(part) }
        }
    }
}

/** Little pictures of every border, all in one row, and under that how thick it is and what's written on it. */
@Composable
fun BorderPicker(border: Border, landscape: Boolean, onChange: (Border) -> Unit) {
    var writing by remember { mutableStateOf(false) }
    val spot = animateFloatAsState(border.style.ordinal.toFloat(), Motion.soft(), label = "border")
    Row((if (landscape) Modifier.width(38.dp * BorderStyle.entries.size) else Modifier.fillMaxWidth()).height(44.dp).semantics { contentDescription = "Border" }.drawBehind {
        val round = CornerRadius(12.dp.toPx())
        drawRoundRect(Color.White.copy(alpha = 0.08f), cornerRadius = round)
        val each = size.width / BorderStyle.entries.size
        drawRoundRect(Color.White.copy(alpha = 0.18f), Offset(spot.value * each, 0f), Size(each, size.height), round)
    }) {
        for (style in BorderStyle.entries) Box(
            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).semantics { contentDescription = style.label }
                .selectable(style == border.style, role = Role.RadioButton) { onChange(border.copy(style = style)) }, Alignment.Center,
        ) { Box(Modifier.size(27.dp, 19.dp).drawBehind { little(style) }) }
    }
    val sizes = @Composable { modifier: Modifier ->
        Choices("Thickness", BorderSize.entries.map { it.label }, if (border.on) border.size.ordinal else -1, modifier) {
            // Picking a thickness also turns it on, like the size of the bars does.
            onChange(border.copy(style = if (border.on) border.style else BorderStyle.White, size = BorderSize.entries[it]))
        }
    }
    val words = @Composable { modifier: Modifier -> WordsButton(border.text, "Add words", modifier) { writing = true } }
    if (landscape) {
        sizes(Modifier.width(70.dp * 3))
        if (border.style.hasText) words(Modifier.width(200.dp))
    } else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        sizes(Modifier.weight(1.25f))
        if (border.style.hasText) words(Modifier.weight(1f))
    }
    WordsSheet(writing, "Words on the border", border.text, border.style.hint ?: "", lines = 1, null, { onChange(border.copy(text = it)) }) { writing = false }
}

/** What to write, how big, where, and when. The font is where you do the writing. */
@Composable
fun TitlePicker(title: Title, landscape: Boolean, onChange: (Title) -> Unit, onEditing: (Boolean) -> Unit) {
    var writing by remember { mutableStateOf(false) }
    val editing by rememberUpdatedState(onEditing)
    DisposableEffect(Unit) {
        editing(true)
        onDispose { editing(false) }
    }
    val words = @Composable { modifier: Modifier -> WordsButton(title.text, "Add a title", modifier) { writing = true } }
    val sizes = @Composable { modifier: Modifier ->
        Choices("Title size", TitleSize.entries.map { it.label }, title.size.ordinal, modifier) { onChange(title.copy(size = TitleSize.entries[it])) }
    }
    val place = @Composable { modifier: Modifier ->
        Choices("Title place", TitlePlace.entries.map { it.label }, title.place.ordinal, modifier) { onChange(title.copy(place = TitlePlace.entries[it])) }
    }
    val time = @Composable { modifier: Modifier ->
        Choices("Title time", TitleTime.entries.map { it.label }, title.time.ordinal, modifier) { onChange(title.copy(time = TitleTime.entries[it])) }
    }
    if (landscape) {
        words(Modifier.width(180.dp))
        sizes(Modifier.width(44.dp * 3))
        place(Modifier.width(62.dp * 3))
        time(Modifier.width(62.dp * 3))
    } else {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            words(Modifier.weight(1.7f))
            sizes(Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            place(Modifier.weight(1f))
            time(Modifier.weight(1f))
        }
    }
    WordsSheet(writing, "Title", title.text, "Write something", lines = Title.MOST_LINES, title.font, { onChange(title.copy(text = it)) },
        { onChange(title.copy(font = it)) }) { writing = false }
}

/** Shows the words, and opens the keyboard to change them. */
@Composable
private fun WordsButton(text: String, empty: String, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.08f)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(16.dp), tint = Quiet)
        Text(text.trim().replace('\n', ' ').ifEmpty { empty }, color = if (text.isBlank()) Quiet else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private val TitleFont.family get() = FontFamily(Font(file))

/** Where you type. The video behind it changes with every letter. */
@Composable
private fun WordsSheet(
    open: Boolean, heading: String, text: String, hint: String, lines: Int, font: TitleFont?, onText: (String) -> Unit, onFont: (TitleFont) -> Unit = {}, onClose: () -> Unit,
) = Sheet(open, onClose, dimmed = false) {
    var typed by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).imePadding(), Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(heading, Modifier.weight(1f), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium)
            if (typed.text.isNotEmpty()) TextButton({ typed = TextFieldValue(""); onText("") }) { Text("Clear", color = Mist) }
            TextButton(onClose) { Text("Done") }
        }
        OutlinedTextField(
            typed, { new ->
                val kept = new.text.lines().take(lines).joinToString("\n").take(Title.MOST)
                val changed = kept != typed.text
                typed = if (kept == new.text) new else TextFieldValue(kept, TextRange(kept.length))
                if (changed) onText(kept)
            },
            Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = heading },
            textStyle = TextStyle(color = Color.White, fontSize = 20.sp, lineHeight = 26.sp, fontFamily = font?.family),
            placeholder = { Text(hint, color = Quiet, fontSize = 16.sp) },
            supportingText = if (lines > 1) ({ Text("The first line is big. Lines under it are small.", color = Mist, fontSize = 12.sp) }) else null,
            singleLine = lines == 1, maxLines = lines, shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = if (lines == 1) ImeAction.Done else ImeAction.Default),
            keyboardActions = KeyboardActions(onDone = { onClose() }),
        )
        if (font != null) Choices("Font", TitleFont.entries.map { it.label }, font.ordinal, Modifier.fillMaxWidth(), TitleFont.entries.map { it.family }) { onFont(TitleFont.entries[it]) }
    }
}

/** A border, small enough for a button. Only what makes each one different is on it. */
private fun DrawScope.little(style: BorderStyle) {
    val w = size.width
    val h = size.height
    val t = 3.dp.toPx()
    val thin = Stroke(1.2.dp.toPx())
    val picture = Color.White.copy(alpha = 0.22f)
    val soft = Color.White.copy(alpha = 0.55f)
    val round = CornerRadius(2.5.dp.toPx())
    fun mat(color: Color, hole: Rect, corner: Float = 0f) = drawPath(Path().apply {
        fillType = PathFillType.EvenOdd
        addRoundRect(RoundRect(Rect(Offset.Zero, size), round))
        addRoundRect(RoundRect(hole, CornerRadius(corner)))
    }, color)
    if (style != BorderStyle.Off) drawRoundRect(picture, cornerRadius = round)
    val inset = Rect(t, t, w - t, h - t)
    when (style) {
        BorderStyle.Off -> {
            val r = h * 0.4f
            drawCircle(soft, r, style = thin)
            drawLine(soft, center + Offset(-r, r) * 0.7f, center + Offset(r, -r) * 0.7f, thin.width)
        }
        BorderStyle.Line -> drawRect(Color.White, inset.topLeft, inset.size, style = thin)
        BorderStyle.White -> mat(Color.White, inset)
        BorderStyle.Black -> { mat(Color.Black, inset); drawRoundRect(soft, cornerRadius = round, style = Stroke(1.dp.toPx())) }
        BorderStyle.Round -> { mat(Color.Black, inset, 4.dp.toPx()); drawRoundRect(soft, cornerRadius = round, style = Stroke(1.dp.toPx())) }
        BorderStyle.Caption -> {
            drawPath(Path().apply {
                moveTo(w * 0.32f, h - t); lineTo(t, h - t); lineTo(t, t); lineTo(w - t, t); lineTo(w - t, h - t); lineTo(w * 0.68f, h - t)
            }, Color.White, style = thin)
            drawLine(Color.White, Offset(w * 0.4f, h - t), Offset(w * 0.6f, h - t), 2.dp.toPx())
        }
        BorderStyle.Gallery -> {
            mat(Color(0xFFF4F0E8), Rect(t * 1.2f, t * 1.2f, w - t * 1.2f, h - t * 2.1f))
            drawLine(Color(0xFF3B3731), Offset(w * 0.36f, h - t), Offset(w * 0.64f, h - t), 1.2.dp.toPx())
        }
        BorderStyle.Print -> mat(Color(0xFFFBFAF6), Rect(t * 0.8f, t * 0.8f, w - t * 0.8f, h - t * 2.3f))
        BorderStyle.Strip -> {
            mat(Color.Black, Rect(0f, t * 1.4f, w, h - t * 1.4f))
            for (y in listOf(t * 0.7f, h - t * 0.7f)) for (i in 0 until 5) drawRect(Color.White, Offset(w * (i + 0.5f) / 5 - t * 0.4f, y - t * 0.35f), Size(t * 0.8f, t * 0.7f))
        }
        BorderStyle.Finder -> {
            val arm = 4.dp.toPx()
            for (x in listOf(inset.left, inset.right)) for (y in listOf(inset.top, inset.bottom)) drawPath(Path().apply {
                moveTo(x + if (x == inset.left) arm else -arm, y); lineTo(x, y); lineTo(x, y + if (y == inset.top) arm else -arm)
            }, Color.White, style = thin)
            drawCircle(Color(0xFFD8483C), 1.4.dp.toPx(), Offset(inset.left + t * 1.3f, inset.top + t * 1.2f))
        }
    }
}
