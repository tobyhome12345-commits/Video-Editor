package com.skygrade.app.grade

import com.skygrade.app.R

enum class TitleFont(val label: String, val file: Int, val height: Float) {
    Clean("Clean", R.font.title_clean, 1f),
    Classic("Classic", R.font.title_classic, 0.92f),
    Bold("Bold", R.font.title_bold, 1.22f),
    Hand("Hand", R.font.title_hand, 1.3f),
}

/** How big the first line is, as a part of the video's short side. */
enum class TitleSize(val label: String, val part: Float) { Small("S", 0.06f), Medium("M", 0.095f), Large("L", 0.15f) }

enum class TitlePlace(val label: String, val at: Float) { Top("Top", 0f), Middle("Middle", 0.5f), Bottom("Bottom", 1f) }

enum class TitleTime(val label: String, val note: String) {
    Always("Always", "The whole video"), Start("Start", "First 4 seconds"), End("End", "Last 4 seconds")
}

/** Words on the video. The first line is the big one. */
data class Title(
    val text: String = "", val font: TitleFont = TitleFont.Clean, val size: TitleSize = TitleSize.Medium,
    val place: TitlePlace = TitlePlace.Bottom, val time: TitleTime = TitleTime.Always,
) {
    val on get() = text.isNotBlank()

    /** How much of it shows at a moment in the part of the clip that's kept, from 0 to 1. All in microseconds. */
    fun shown(at: Long, start: Long, end: Long): Float {
        if (time == TitleTime.Always || end <= start) return 1f
        val long = minOf(LENGTH, end - start)
        val fade = minOf(FADE, long / 3).toFloat()
        val part = when (time) {
            // The end of the video is an end already, so it only fades in there.
            TitleTime.End -> (at - (end - long)) / fade
            else -> minOf((at - start) / fade, (start + long - at) / fade)
        }.coerceIn(0f, 1f)
        return part * part * (3 - 2 * part)
    }

    companion object {
        const val LENGTH = 4_000_000L
        private const val FADE = 700_000L
        const val MOST_LINES = 3
        const val MOST = 120
    }
}
