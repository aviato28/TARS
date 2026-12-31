package com.vesper28.gargantua.ui

import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.vesper28.gargantua.R
import kotlinx.coroutines.delay

/** A rounded panel that can be tapped. */
fun Modifier.panel(color: Color, radius: Dp, onClick: (() -> Unit)? = null) =
    clip(RoundedCornerShape(radius)).background(color).let { if (onClick != null) it.clickable(onClick = onClick) else it }

@Composable
fun DropBar(
    hint: String, recording: Int?, modifier: Modifier = Modifier, about: String = "", focus: FocusRequester? = null,
) {
    val p = LocalPalette.current
    val act = LocalActions.current
    var text by rememberSaveable { mutableStateOf("") }
    val send = { if (text.isNotBlank()) { act.drop(text, about); text = "" } }
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).panel(p.pan2, 28.dp).padding(start = 26.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(vertical = 6.dp)) {
            if (recording != null) {
                Text("Recording %d:%02d, tap to stop".format(recording / 60, recording % 60), style = face(Face.Regular, 17f, p.cop))
            } else {
                if (text.isEmpty()) Text(hint, style = face(Face.Regular, 17f, p.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(
                    text, { text = it },
                    Modifier.fillMaxWidth().let { if (focus != null) it.focusRequester(focus) else it },
                    textStyle = face(Face.Regular, 17f, p.tx), cursorBrush = SolidColor(p.cop), maxLines = 4,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                )
            }
        }
        val typing = text.isNotBlank() && recording == null
        Box(
            Modifier.padding(start = 8.dp).size(44.dp).clip(CircleShape).background(p.ac)
                .clickable { if (typing) send() else act.mic(about) },
            contentAlignment = Alignment.Center,
        ) {
            if (recording != null) Box(Modifier.size(14.dp).panel(p.on, 3.dp))
            else LineIcon(if (typing) "check" else "mic", 21.dp, p.on, stroke = 2f)
        }
    }
}

/**
 * The black hole. It only shimmers while Home is on screen, at a low frame rate,
 * and holds still when motion is off here or in the system settings.
 */
@Composable
fun Hole(width: Dp, moves: Boolean, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var phase by remember { mutableFloatStateOf(-1f) }
    val still = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    LaunchedEffect(moves, still) {
        phase = -1f
        if (!moves || still) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var t = 0f
            while (true) {
                delay(66)
                t = (t + 0.066f / 16f) % 1f
                phase = t
            }
        }
    }
    val painter = painterResource(if (p.dark) R.drawable.hole_dark else R.drawable.hole_light)
    val glint = if (p.dark) Color(0x24FFFFFF) else Color(0x30FFD9A8)
    Image(
        painter, null,
        modifier.requiredWidth(width).requiredHeight(width * (910f / 1240f))
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                if (phase >= 0f) {
                    // Two soft bands travel across the disc, tinting only what is already drawn.
                    val span = size.width * 0.5f
                    val x = phase * span
                    drawRect(
                        Brush.linearGradient(
                            listOf(Color.Transparent, glint, Color.Transparent), Offset(x, 0f), Offset(x + span / 2, span / 12),
                            tileMode = androidx.compose.ui.graphics.TileMode.Mirror,
                        ),
                        blendMode = BlendMode.SrcAtop,
                    )
                }
            },
        contentScale = ContentScale.FillBounds,
    )
}
