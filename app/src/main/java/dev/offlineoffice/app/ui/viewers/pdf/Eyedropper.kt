// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.offlineoffice.app.R
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Picks a colour off the pages, for the background of the text mark [markId]. Touching takes a
 * picture of what the viewer shows; the finger then moves over it, and lifting picks.
 */
class Eyedropper(val markId: Long, private val state: PdfViewerState, private val scope: CoroutineScope) {
    /** Where the finger is, in viewport pixels; null while nothing is touched. */
    var finger by mutableStateOf<Offset?>(null)
        private set

    /** The visible pages at screen resolution, transparent between them. */
    var picture by mutableStateOf<Bitmap?>(null)
        private set
    private var job: Job? = null

    fun touch(at: Offset) {
        finger = at
        picture = null
        job?.cancel()
        job = scope.launch { picture = runCatching { takePicture() }.getOrNull() }
    }

    fun move(to: Offset) {
        finger = to
    }

    fun cancel() {
        finger = null
        job?.cancel()
    }

    fun lift() {
        val at = finger ?: return
        scope.launch {
            job?.join()
            finger = null
            val color = colorAt(at)
            if (color == null) state.showMessage(R.string.pdf_eyedropper_tap_page) else state.pickedColor(this@Eyedropper, color)
        }
    }

    /** The colour at [at]: of a few pixels rather than one, as scanned paper is speckled. */
    fun colorAt(at: Offset): Int? {
        val image = picture ?: return null
        val x = at.x.toInt()
        val y = at.y.toInt()
        val pixels = ArrayList<Int>(PATCH * PATCH)
        for (py in y - PATCH / 2..y + PATCH / 2) for (px in x - PATCH / 2..x + PATCH / 2) {
            if (px in 0 until image.width && py in 0 until image.height) image.getPixel(px, py).let { if (it ushr 24 != 0) pixels += it }
        }
        return TextBackground.dominantColor(pixels.toIntArray())
    }

    private suspend fun takePicture(): Bitmap {
        val view = state.viewport
        val scale = state.scale
        val image = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val white = Paint().apply { color = android.graphics.Color.WHITE }
        val layout = state.listState.layoutInfo
        for (item in layout.visibleItemsInfo) {
            val size = state.session.pageSizes.getOrNull(item.index) ?: continue
            val width = (size.width * scale).roundToInt()
            val height = (size.height * scale).roundToInt()
            val left = ((state.contentWidthPx - width) / 2f).roundToInt() - state.hScroll.value
            val top = item.offset - layout.viewportStartOffset
            val x0 = maxOf(left, 0)
            val y0 = maxOf(top, 0)
            val x1 = minOf(left + width, view.width)
            val y1 = minOf(top + height, view.height)
            if (x1 <= x0 || y1 <= y0) continue
            val part = state.session.renderRegion(item.index, width, height, x0 - left, y0 - top, x1 - x0, y1 - y0)
            canvas.drawRect(x0.toFloat(), y0.toFloat(), x1.toFloat(), y1.toFloat(), white)
            canvas.drawBitmap(part, x0.toFloat(), y0.toFloat(), null)
        }
        return image
    }

    companion object {
        @StringRes val HINT = R.string.pdf_eyedropper_hint

        /** Side of the square of pixels a colour is taken from. */
        const val PATCH = 5
    }
}

/** One finger moves the eyedropper and picks when lifted; a second one leaves it to the pinch. */
suspend fun PointerInputScope.detectEyedropper(dropper: Eyedropper) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    down.consume()
    dropper.touch(down.position)
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.firstOrNull { it.id == down.id }
        if (change == null || event.changes.count { it.pressed } > 1) {
            dropper.cancel()
            break
        }
        change.consume()
        if (!change.pressed) {
            dropper.lift()
            break
        }
        dropper.move(change.position)
    }
}

/** A magnifier next to the finger, ringed in the colour that lifting it would pick. */
@Composable
fun EyedropperLoupe(dropper: Eyedropper) {
    val finger = dropper.finger ?: return
    val picture = dropper.picture ?: return
    val image = picture.asImageBitmap()
    Canvas(Modifier.fillMaxSize()) {
        val radius = 60.dp.toPx()
        val away = 100.dp.toPx()
        // Above the finger, or below it near the top.
        val y = if (finger.y - away - radius >= 0) finger.y - away else finger.y + away
        val centre = Offset(finger.x.coerceIn(radius, maxOf(radius, size.width - radius)), y)
        val circle = Path().apply { addOval(Rect(centre, radius)) }
        val zoom = 3.dp.toPx()
        clipPath(circle) {
            drawRect(Color(0xFF5F6368), centre - Offset(radius, radius), Size(radius * 2, radius * 2))
            // The middle of the picked pixel sits in the middle of the loupe.
            val across = (radius * 2 / zoom).toInt() + 2
            val x0 = finger.x.toInt() - across / 2
            val y0 = finger.y.toInt() - across / 2
            val sx = x0.coerceIn(0, picture.width)
            val sy = y0.coerceIn(0, picture.height)
            val w = (x0 + across).coerceAtMost(picture.width) - sx
            val h = (y0 + across).coerceAtMost(picture.height) - sy
            val origin = centre - Offset((across / 2 + 0.5f) * zoom, (across / 2 + 0.5f) * zoom)
            if (w > 0 && h > 0) drawImage(
                image,
                srcOffset = IntOffset(sx, sy),
                srcSize = IntSize(w, h),
                dstOffset = IntOffset((origin.x + (sx - x0) * zoom).roundToInt(), (origin.y + (sy - y0) * zoom).roundToInt()),
                dstSize = IntSize((w * zoom).roundToInt(), (h * zoom).roundToInt()),
                filterQuality = FilterQuality.None,
            )
        }
        val picked = dropper.colorAt(finger)
        if (picked != null) drawCircle(Color(picked), radius, centre, style = Stroke(12.dp.toPx()))
        drawCircle(Color.White, radius + 6.dp.toPx(), centre, style = Stroke(2.dp.toPx()))
        drawCircle(Color(0xFF5F6368), radius + 7.5.dp.toPx(), centre, style = Stroke(1.dp.toPx()))
        val box = Eyedropper.PATCH * zoom
        val corner = centre - Offset(box / 2, box / 2)
        drawRect(Color.White, corner, Size(box, box), style = Stroke(3.dp.toPx()))
        drawRect(Color.Black, corner, Size(box, box), style = Stroke(1.dp.toPx()))
    }
}
