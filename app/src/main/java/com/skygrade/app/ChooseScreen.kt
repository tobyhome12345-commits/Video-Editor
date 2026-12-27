package com.skygrade.app

import android.content.res.Configuration
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skygrade.app.grade.Film

/** Asks what kind of clip it is. [onChoose] also gets where its picture was, so the clip can grow out of it. */
@Composable
fun ChooseScreen(clip: PickedClip, onBack: () -> Unit, onChoose: (Film, Rect) -> Unit) {
    var pictureAt by remember { mutableStateOf(Rect.Zero) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val picture = @Composable { modifier: Modifier ->
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(16f / 9f).onGloballyPositioned { pictureAt = it.boundsInRoot() }
                    .clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.06f)),
            ) {
                Crossfade(clip.still, animationSpec = Motion.medium(), label = "clip") { still ->
                    if (still != null) Image(still.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
            Text(clip.name, Modifier.padding(top = 10.dp), color = Mist, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
    }
    val choices = @Composable { modifier: Modifier ->
        Column(modifier, Arrangement.spacedBy(if (landscape) 7.dp else 12.dp), Alignment.CenterHorizontally) {
            Text("What kind of video is it?", Modifier.padding(bottom = 6.dp), color = Color.White, fontSize = if (landscape) 18.sp else 22.sp,
                fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
            for (film in Film.entries) FilmCard(film, slim = landscape) { onChoose(film, pictureAt) }
        }
    }
    Box(Modifier.fillMaxSize().background(Dusk).safeDrawingPadding()) {
        // Scrolls when it doesn't fit.
        BoxWithConstraints {
            // Landscape has room for the back button next to the picture.
            val around = if (landscape) PaddingValues(start = 60.dp, end = 28.dp, top = 4.dp, bottom = 4.dp) else PaddingValues(start = 24.dp, end = 24.dp, top = 64.dp, bottom = 20.dp)
            val whole = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(around)
            if (landscape) Row(whole, Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
                picture(Modifier.weight(0.5f))
                choices(Modifier.weight(1f))
            } else Column(whole, Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
                picture(Modifier)
                // At the bottom, where your thumb is.
                choices(Modifier.padding(top = 24.dp))
            }
        }
        IconButton(onBack, Modifier.padding(start = 8.dp, top = 8.dp)) { Icon(painterResource(R.drawable.ic_back), "Back", tint = Color.White) }
    }
}

@Composable
private fun FilmCard(film: Film, slim: Boolean, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Row(
        Modifier.widthIn(max = if (slim) 480.dp else 420.dp).fillMaxWidth().pressable(touch, 0.97f).clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.08f))
            .clickable(touch, ripple(), role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = if (slim) 9.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = when (film) { Film.DLog -> R.drawable.ic_drone; Film.SamsungLog -> R.drawable.ic_phone; Film.Normal -> R.drawable.ic_video; Film.TiltShift -> R.drawable.ic_tilt }
        Icon(painterResource(icon), null, Modifier.size(28.dp), tint = Quiet)
        Spacer(Modifier.width(18.dp))
        Column {
            Text(film.label, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Text(film.detail, color = Mist, fontSize = if (slim) 12.sp else 13.sp, lineHeight = if (slim) 16.sp else 18.sp)
        }
    }
}
