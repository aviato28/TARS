package com.vesper28.gargantua.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.vesper28.gargantua.R

/** Colours from the approved drawings. */
data class Palette(
    val dark: Boolean, val bg: Color, val pan: Color, val pan2: Color, val tx: Color, val dim: Color,
    val ac: Color, val on: Color, val cop: Color, val line: Color, val off: Color, val side: Color,
)

val DarkPalette = Palette(
    true, Color(0xFF0D0C10), Color(0xFF1A181E), Color(0xFF25222A), Color(0xFFF5F0E8), Color(0xFFA8A09A),
    Color(0xFFFFD9A8), Color(0xFF0D0C10), Color(0xFFE0955C), Color(0xFF2B2830), Color(0xFF25222A), Color(0xFF141217),
)
val LightPalette = Palette(
    false, Color(0xFFF4EFE7), Color(0xFFFFFFFF), Color(0xFFFFFFFF), Color(0xFF1E1A1C), Color(0xFF7D746C),
    Color(0xFFB5581F), Color(0xFFFFF6EA), Color(0xFFB5581F), Color(0xFFE3DACC), Color(0xFFE3DACC), Color(0xFFEDE7DC),
)

val LocalPalette = staticCompositionLocalOf { DarkPalette }

private val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
)
private val Display = FontFamily(Font(R.font.inter_display_semibold, FontWeight.SemiBold))

enum class Face { Regular, Medium, Strong, Title }

/** Sizes are in sp so the phone's text size setting is respected. */
fun face(face: Face, size: Float, color: Color, line: Float = 0f) = TextStyle(
    fontFamily = if (face == Face.Title) Display else Inter,
    fontWeight = when (face) {
        Face.Regular -> FontWeight.Normal
        Face.Medium -> FontWeight.Medium
        else -> FontWeight.SemiBold
    },
    fontSize = size.sp,
    lineHeight = (if (line > 0) line else size * 1.3f).sp,
    color = color,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

/** Places a text so that its first baseline sits [y] below the top of the parent, as drawn. */
fun Modifier.baseline(y: Dp) = layout { measurable, constraints ->
    val p = measurable.measure(constraints.copy(minHeight = 0))
    val b = p[FirstBaseline]
    layout(p.width, p.height) { p.place(0, y.roundToPx() - b) }
}
