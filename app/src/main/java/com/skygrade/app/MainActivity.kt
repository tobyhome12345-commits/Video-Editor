package com.skygrade.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

val Ink = Color(0xFF08090B)
val Panel = Color(0xFF15171B)
val Amber = Color(0xFFFFB267)
val Mist = Color(0xFF9BA3AB)
/** For things you can tap that aren't picked right now. */
val Quiet = Color(0xFFB9BFC5)
/** Behind buttons, dark enough to read over a bright video. */
val Tile = Color(0xD924272B)

class MainActivity : ComponentActivity() {
    val viewModel: PlayerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        useFastestScreen(true)
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(SystemBarStyle.dark(clear), SystemBarStyle.dark(clear))
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Amber, onPrimary = Ink, background = Ink, surface = Panel,
                    onBackground = Color.White, onSurface = Color.White, onSurfaceVariant = Mist,
                )
            ) { AppScreen(viewModel) }
        }
    }

    /** Phones can slow the screen down to match a 30 fps video, which would make everything around it less smooth. */
    fun useFastestScreen(on: Boolean) {
        val now = display?.mode ?: return
        val fastest = display.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
            .maxOfOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredRefreshRate = if (on) fastest else 0f }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) viewModel.pause()
    }
}
