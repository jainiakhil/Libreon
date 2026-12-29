// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.offlineoffice.app.R
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch

/** Issue #3: a fox, for whoever finds it. Several quick taps call it. */
fun Modifier.foxTaps(taps: Int = 7, onFound: () -> Unit): Modifier = pointerInput(Unit) {
    var count = 0
    var last = 0L
    detectTapGestures {
        val now = System.currentTimeMillis()
        count = if (now - last < 700) count + 1 else 1
        last = now
        if (count >= taps) {
            count = 0
            onFound()
        }
    }
}

/** The fox flies across the screen, with a word of thanks. */
@Composable
fun FlyingFox(onDone: () -> Unit) {
    Popup(alignment = Alignment.TopStart, properties = PopupProperties(focusable = false)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val fox = 150.dp
            val widthPx = with(density) { maxWidth.toPx() }
            val heightPx = with(density) { maxHeight.toPx() }
            val foxPx = with(density) { fox.toPx() }
            val progress = remember { Animatable(0f) }
            val note = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                launch { note.animateTo(1f, tween(400)); kotlinx.coroutines.delay(2400); note.animateTo(0f, tween(400)) }
                progress.animateTo(1f, tween(3400, easing = LinearEasing))
                onDone()
            }
            val p = progress.value
            val x = -foxPx + p * (widthPx + foxPx)
            val y = heightPx * 0.35f - sin(p * Math.PI.toFloat() * 3) * foxPx * 0.25f - p * foxPx * 0.6f
            Image(
                painterResource(R.drawable.fox_flying),
                contentDescription = stringResource(R.string.ui_extra_picture),
                modifier = Modifier
                    .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                    .size(fox)
                    .rotate(-8f + 6f * sin(p * Math.PI.toFloat() * 6)),
            )
            Surface(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp, start = 24.dp, end = 24.dp).alpha(note.value),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            ) {
                Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.ui_extra_message), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}
