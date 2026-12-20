package dev.lakhberg.inkpad

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

private val CARD_RADIUS = 20f

/**
 * Notebook open/close: a picture drawn above everything (the editor is never scaled or faded: its ink view is front-buffered and
 * its size drives zoom and page position).
 * Open: the card's thumbnail grows to exactly where the editor will draw the page (90% width, 140 px from the top), corners
 *   straightening, over a darkening-to-desk backdrop; it fades out once the editor behind it is ready.
 * Close: the picture of the page you were on shrinks from where it was into its card; corners round, then it dissolves into the card.
 * All touches are swallowed while it runs.
 */
@Composable
fun OpenCloseOverlay(vm: DrawingViewModel) {
    val a = vm.anim ?: return
    val p = androidx.compose.runtime.remember(a) { Animatable(0f) }
    val fade = androidx.compose.runtime.remember(a) { Animatable(1f) } // 1 = picture fully shown
    LaunchedEffect(a) {
        if (a.open) {
            p.animateTo(1f, tween(340, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)))   // grow, with nothing else running
            vm.openNotebook(a.id)                                                        // the main-thread load happens behind the still picture
            repeat(3) { androidx.compose.runtime.withFrameNanos { } }
            fade.animateTo(0f, tween(160))
        } else {
            kotlinx.coroutines.delay(16)
            p.animateTo(1f, tween(320, easing = CubicBezierEasing(0.25f, 0.1f, 0.1f, 1f)))
        }
        vm.anim = null
    }
    Canvas(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }) {
        val k = p.value
        val w = size.width
        val pageW = w * 0.9f
        val open = Rect(Offset((w - pageW) / 2f, vm.pageTopInset), Size(pageW, pageW * PAGE_H / PAGE_W))
        val card = vm.cardRects[a.id] ?: a.card ?: Rect(Offset(w * 0.35f, size.height * 0.35f), Size(w * 0.3f, w * 0.3f * PAGE_H / PAGE_W))
        val from = if (a.open) card else a.page ?: Rect(Offset.Zero, size)
        val to = if (a.open) open else card
        val r = Rect(lerp(from.topLeft, to.topLeft, k), lerp(from.bottomRight, to.bottomRight, k))
        val alpha = if (a.open) fade.value else (1f - ((k - 0.85f) / 0.15f)).coerceIn(0f, 1f)
        val radius = (if (a.open) CARD_RADIUS * (1f - k) else CARD_RADIUS * k) * density
        if (a.open) drawRect(deskColor(vm.dark), alpha = (k * 1.5f).coerceAtMost(1f) * fade.value)
        val clip = Path().apply { addRoundRect(RoundRect(r, CornerRadius(radius))) }
        clipPath(clip) {
            val img = a.img
            if (img == null) drawRect(Color(a.bg), r.topLeft, r.size, alpha = alpha)
            else if (a.open) drawImage(img, dstOffset = IntOffset(r.left.toInt(), r.top.toInt()), dstSize = IntSize(r.width.toInt().coerceAtLeast(1), r.height.toInt().coerceAtLeast(1)), alpha = alpha)
            else {
                // the screen picture is placed so that the page rectangle lands on r (the desk around it is clipped away)
                val s = r.width / from.width
                drawRect(Color(a.bg), r.topLeft, r.size, alpha = alpha)
                drawImage(img, dstOffset = IntOffset((r.left - from.left * s).toInt(), (r.top - from.top * s).toInt()), dstSize = IntSize((size.width * s).toInt().coerceAtLeast(1), (size.height * s).toInt().coerceAtLeast(1)), alpha = alpha)
            }
        }
    }
}
