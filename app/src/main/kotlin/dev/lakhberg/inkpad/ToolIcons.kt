package dev.lakhberg.inkpad

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

enum class IconKind { Pen, Highlighter, Marker, Eraser, Lasso, Shapes, Undo, Redo, Finger, Grid, Back, More, ChevronUp, ChevronDown, Plus, Curve, Trash, Export,
    Settings, Folder, Tag, Search, Close, Check, Add, Restore, Share, Image, Pdf, Notebook, Paper, MoreH, ChevronLeft, ChevronRight,
    EraseStroke, EraseCut, Layers, PageOne, PageAll, Sun, Moon, Copy, Paste, Rotate, ShapesOff, ShapesHold, ShapesAlways, Ball, Fountain, Dashed, DashDot, LineSolid, ShapeLine, ShapeArrow, ShapeRect, ShapeEllipse, ShapeTriangle, AngleSnap, EqualSides }

/** Hand-drawn line icons on a 24 x 24 grid (no icon-font dependency, scale and tint freely). */
@Composable
fun ToolIcon(kind: IconKind, tint: Color, modifier: Modifier = Modifier) = Canvas(modifier) {
    val u = size.minDimension / 24f
    val st = Stroke(2.1f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun o(x: Float, y: Float) = Offset(x * u, y * u)
    fun poly(vararg p: Float, close: Boolean = false) = Path().apply {
        moveTo(p[0] * u, p[1] * u); for (i in 2 until p.size step 2) lineTo(p[i] * u, p[i + 1] * u); if (close) close() }
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, w: Float = 2.1f) = drawLine(tint, o(x1, y1), o(x2, y2), w * u, StrokeCap.Round)
    when (kind) {
        IconKind.Pen -> { drawPath(poly(4f, 20f, 5f, 15f, 16f, 4f, 20f, 8f, 9f, 19f, close = true), tint, style = st); line(13f, 7f, 17f, 11f) }
        IconKind.Ball -> { drawPath(poly(5f, 15f, 15f, 5f, 19f, 9f, 9f, 19f, close = true), tint, style = st); drawCircle(tint, 2.6f * u, o(5.5f, 18.5f)); line(13f, 7f, 17f, 11f) }
        IconKind.Fountain -> { drawPath(poly(12f, 3f, 18f, 12f, 12f, 21f, 6f, 12f, close = true), tint, style = st); line(12f, 13f, 12f, 21f, 1.8f); drawCircle(tint, 1.5f * u, o(12f, 11f)) }
        IconKind.LineSolid -> line(4f, 20f, 20f, 4f, 2.6f)
        IconKind.DashDot -> { line(4f, 20f, 9f, 15f); drawCircle(tint, 1.5f * u, o(12f, 12f)); line(15f, 9f, 20f, 4f) }
        IconKind.Dashed -> { line(4f, 19f, 8f, 15f); line(10f, 13f, 14f, 9f); line(16f, 7f, 20f, 3f) }
        IconKind.Highlighter -> { drawPath(poly(6f, 16f, 14f, 8f, 18f, 12f, 10f, 20f, close = true), tint, style = st); line(14f, 8f, 17f, 5f, 3.2f); line(3f, 22f, 12f, 22f, 2.6f) }
        IconKind.Marker -> { line(6f, 18f, 17f, 7f, 6f); drawCircle(tint, 2.6f * u, o(5f, 20f)) }
        IconKind.Eraser -> { drawPath(poly(3f, 14f, 11f, 6f, 20f, 15f, 12f, 21f, close = true), tint, style = st); line(7f, 18f, 15f, 10f); line(13f, 21f, 21f, 21f) }
        IconKind.Lasso -> {
            drawOval(tint, o(4f, 4f), Size(16f * u, 12f * u), style = Stroke(2.1f * u, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.5f * u, 3f * u))))
            drawPath(poly(9f, 16f, 8f, 19f, 10f, 21f), tint, style = st)
        }
        IconKind.ShapesOff, IconKind.ShapesHold, IconKind.ShapesAlways -> {
            drawCircle(tint, 5f * u, o(9f, 10f), style = st); drawPath(poly(12f, 21f, 21f, 21f, 16.5f, 13f, close = true), tint, style = st)
            when (kind) {
                IconKind.ShapesOff -> line(3f, 3f, 21f, 21f, 2.4f)
                IconKind.ShapesHold -> { drawCircle(tint, 3f * u, o(18f, 6f), style = Stroke(1.8f * u)); line(18f, 4.8f, 18f, 6f, 1.4f); line(18f, 6f, 19f, 6.6f, 1.4f) }
                else -> drawCircle(tint, 3f * u, o(18f, 6f))
            }
        }
        IconKind.ShapeLine -> { line(5f, 19f, 19f, 5f); drawCircle(tint, 2.2f * u, o(5f, 19f)); drawCircle(tint, 2.2f * u, o(19f, 5f)) }
        IconKind.ShapeArrow -> { line(5f, 19f, 19f, 5f); drawPath(poly(10f, 5f, 19f, 5f, 19f, 14f), tint, style = st) }
        IconKind.ShapeRect -> drawRoundRect(tint, o(4f, 6f), Size(16f * u, 12f * u), androidx.compose.ui.geometry.CornerRadius(1f * u), style = st)
        IconKind.ShapeEllipse -> drawOval(tint, o(3f, 6f), Size(18f * u, 12f * u), style = st)
        IconKind.ShapeTriangle -> drawPath(poly(12f, 4f, 20f, 19f, 4f, 19f, close = true), tint, style = st)
        IconKind.AngleSnap -> { line(4f, 19f, 20f, 19f); line(4f, 19f, 16f, 6f); drawArc(tint, -47f, 47f, false, o(-6f, 9f), Size(20f * u, 20f * u), style = Stroke(1.8f * u)) }
        IconKind.EqualSides -> { drawRoundRect(tint, o(5f, 5f), Size(14f * u, 14f * u), androidx.compose.ui.geometry.CornerRadius(1f * u), style = st); line(12f, 2.5f, 12f, 7.5f, 1.8f); line(2.5f, 12f, 7.5f, 12f, 1.8f) }
        IconKind.Shapes -> { drawCircle(tint, 5f * u, o(9f, 9f), style = st); drawPath(poly(12f, 21f, 21f, 21f, 16.5f, 12f, close = true), tint, style = st) }
        IconKind.Undo, IconKind.Redo -> {
            val f = if (kind == IconKind.Undo) 1f else -1f
            fun x(v: Float) = if (f > 0) v else 24f - v
            drawPath(Path().apply { moveTo(x(4f) * u, 10f * u); cubicTo(x(10f) * u, 9f * u, x(19f) * u, 9f * u, x(19f) * u, 15f * u); cubicTo(x(19f) * u, 19f * u, x(16f) * u, 20f * u, x(12f) * u, 20f * u) }, tint, style = st)
            drawPath(poly(x(8f), 6f, x(4f), 10f, x(8f), 14f), tint, style = st)
        }
        IconKind.Finger -> { drawRoundRect(tint, o(10f, 3f), Size(4f * u, 11f * u), androidx.compose.ui.geometry.CornerRadius(2f * u), style = st); drawRoundRect(tint, o(6f, 12f), Size(12f * u, 9f * u), androidx.compose.ui.geometry.CornerRadius(4f * u), style = st) }
        IconKind.Grid -> { for (gx in 0..1) for (gy in 0..1) drawRoundRect(tint, o(4f + gx * 9f, 4f + gy * 9f), Size(7f * u, 7f * u), androidx.compose.ui.geometry.CornerRadius(1.5f * u), style = st) }
        IconKind.Back -> { line(19f, 12f, 5f, 12f); drawPath(poly(11f, 6f, 5f, 12f, 11f, 18f), tint, style = st) }
        IconKind.More -> { for (i in 0..2) drawCircle(tint, 1.8f * u, o(12f, 5f + i * 7f)) }
        IconKind.ChevronUp -> drawPath(poly(6f, 15f, 12f, 9f, 18f, 15f), tint, style = st)
        IconKind.ChevronDown -> drawPath(poly(6f, 9f, 12f, 15f, 18f, 9f), tint, style = st)
        IconKind.Plus -> { drawCircle(tint, 9f * u, o(12f, 12f), style = Stroke(1.8f * u)); line(12f, 8f, 12f, 16f, 1.8f); line(8f, 12f, 16f, 12f, 1.8f) }
        IconKind.Curve -> drawPath(Path().apply { moveTo(4f * u, 19f * u); cubicTo(10f * u, 19f * u, 11f * u, 5f * u, 20f * u, 5f * u) }, tint, style = st)
        IconKind.Trash -> { drawPath(poly(6f, 8f, 7f, 20f, 17f, 20f, 18f, 8f), tint, style = st); line(4f, 8f, 20f, 8f); line(9f, 5f, 15f, 5f) }
        IconKind.Settings -> { drawCircle(tint, 3.2f * u, o(12f, 12f), style = st); for (k in 0 until 8) { val a = k * Math.PI.toFloat() / 4f; line(12f + 6.6f * kotlin.math.cos(a), 12f + 6.6f * kotlin.math.sin(a), 12f + 9f * kotlin.math.cos(a), 12f + 9f * kotlin.math.sin(a), 2.6f) }; drawCircle(tint, 6.4f * u, o(12f, 12f), style = st) }
        IconKind.Folder -> drawPath(poly(3f, 7f, 3f, 19f, 21f, 19f, 21f, 9f, 11f, 9f, 9f, 6f, 4f, 6f, close = true), tint, style = st)
        IconKind.Tag -> { drawPath(poly(3f, 12f, 12f, 3f, 20f, 3f, 21f, 4f, 21f, 12f, 12f, 21f, close = true), tint, style = st); drawCircle(tint, 1.6f * u, o(16f, 8f)) }
        IconKind.Search -> { drawCircle(tint, 6.5f * u, o(10.5f, 10.5f), style = st); line(15.5f, 15.5f, 21f, 21f) }
        IconKind.Close -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
        IconKind.Check -> drawPath(poly(5f, 12.5f, 10f, 17.5f, 19f, 7f), tint, style = st)
        IconKind.Add -> { line(12f, 5f, 12f, 19f, 2.4f); line(5f, 12f, 19f, 12f, 2.4f) }
        IconKind.Restore -> { drawPath(Path().apply { moveTo(5f * u, 12f * u); cubicTo(5f * u, 7f * u, 9f * u, 4f * u, 13f * u, 4f * u); cubicTo(17.5f * u, 4f * u, 20f * u, 8f * u, 20f * u, 12f * u); cubicTo(20f * u, 16.5f * u, 16.5f * u, 20f * u, 12f * u, 20f * u) }, tint, style = st); drawPath(poly(2f, 8f, 5f, 12f, 9f, 9f), tint, style = st) }
        IconKind.Share -> { drawCircle(tint, 2.6f * u, o(6f, 12f), style = st); drawCircle(tint, 2.6f * u, o(18f, 6f), style = st); drawCircle(tint, 2.6f * u, o(18f, 18f), style = st); line(8.3f, 10.8f, 15.7f, 7.2f); line(8.3f, 13.2f, 15.7f, 16.8f) }
        IconKind.Image -> { drawRoundRect(tint, o(3f, 4f), Size(18f * u, 16f * u), androidx.compose.ui.geometry.CornerRadius(2.5f * u), style = st); drawCircle(tint, 1.8f * u, o(8.5f, 9.5f)); drawPath(poly(4f, 18f, 10f, 12f, 14f, 16f, 17f, 13f, 20f, 16f), tint, style = st) }
        IconKind.Pdf -> { drawPath(poly(6f, 3f, 6f, 21f, 18f, 21f, 18f, 8f, 13f, 3f, close = true), tint, style = st); drawPath(poly(13f, 3f, 13f, 8f, 18f, 8f), tint, style = st); line(9f, 14f, 15f, 14f, 1.8f); line(9f, 17f, 13f, 17f, 1.8f) }
        IconKind.Notebook -> { drawRoundRect(tint, o(5f, 3f), Size(14f * u, 18f * u), androidx.compose.ui.geometry.CornerRadius(2f * u), style = st); line(9f, 3f, 9f, 21f, 1.8f); line(12f, 8f, 16f, 8f, 1.8f) }
        IconKind.Paper -> { drawRoundRect(tint, o(5f, 3f), Size(14f * u, 18f * u), androidx.compose.ui.geometry.CornerRadius(2f * u), style = st); line(8.5f, 9f, 15.5f, 9f, 1.6f); line(8.5f, 13f, 15.5f, 13f, 1.6f); line(8.5f, 17f, 15.5f, 17f, 1.6f) }
        IconKind.MoreH -> { for (i in 0..2) drawCircle(tint, 1.8f * u, o(5f + i * 7f, 12f)) }
        IconKind.ChevronLeft -> drawPath(poly(15f, 6f, 9f, 12f, 15f, 18f), tint, style = st)
        IconKind.ChevronRight -> drawPath(poly(9f, 6f, 15f, 12f, 9f, 18f), tint, style = st)
        IconKind.EraseStroke -> { drawPath(poly(3f, 14f, 11f, 6f, 20f, 15f, 12f, 21f, close = true), tint, style = st); line(5f, 4f, 19f, 4f, 1.6f) }
        IconKind.EraseCut -> { drawPath(Path().apply { moveTo(3f * u, 17f * u); cubicTo(8f * u, 5f * u, 14f * u, 19f * u, 21f * u, 7f * u) }, tint, style = Stroke(2.1f * u, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f * u, 3.5f * u)))); drawCircle(tint, 3.2f * u, o(12f, 12f), style = Stroke(1.6f * u)) }
        IconKind.Layers -> { drawPath(poly(12f, 4f, 21f, 9f, 12f, 14f, 3f, 9f, close = true), tint, style = st); drawPath(poly(3f, 13f, 12f, 18f, 21f, 13f), tint, style = st) }
        IconKind.PageOne -> { drawRoundRect(tint, o(6f, 3f), Size(12f * u, 18f * u), androidx.compose.ui.geometry.CornerRadius(2f * u), style = st) }
        IconKind.PageAll -> { drawRoundRect(tint, o(8f, 3f), Size(12f * u, 15f * u), androidx.compose.ui.geometry.CornerRadius(2f * u), style = st); drawPath(poly(5f, 7f, 4f, 7f, 4f, 21f, 16f, 21f, 16f, 20f), tint, style = st) }
        IconKind.Sun -> { drawCircle(tint, 4.2f * u, o(12f, 12f), style = st); for (k in 0 until 8) { val a = k * Math.PI.toFloat() / 4f; line(12f + 7f * kotlin.math.cos(a), 12f + 7f * kotlin.math.sin(a), 12f + 9.5f * kotlin.math.cos(a), 12f + 9.5f * kotlin.math.sin(a), 2f) } }
        IconKind.Moon -> drawPath(Path().apply { moveTo(19f * u, 14.5f * u); cubicTo(12f * u, 18f * u, 5f * u, 12f * u, 8.5f * u, 4.5f * u); cubicTo(2.5f * u, 6f * u, 2f * u, 17f * u, 11f * u, 20f * u); cubicTo(15f * u, 21f * u, 18f * u, 18.5f * u, 19f * u, 14.5f * u); close() }, tint, style = st)
        IconKind.Copy -> { drawRoundRect(tint, o(8f, 8f), Size(12f * u, 12f * u), androidx.compose.ui.geometry.CornerRadius(2.5f * u), style = st); drawPath(poly(16f, 8f, 16f, 5f, 5f, 5f, 4f, 6f, 4f, 16f, 8f, 16f), tint, style = st) }
        IconKind.Paste -> { drawRoundRect(tint, o(5f, 5f), Size(14f * u, 16f * u), androidx.compose.ui.geometry.CornerRadius(2.5f * u), style = st); drawRoundRect(tint, o(9f, 3f), Size(6f * u, 4f * u), androidx.compose.ui.geometry.CornerRadius(1.5f * u), style = st); line(9f, 13f, 15f, 13f, 1.8f); line(9f, 17f, 13f, 17f, 1.8f) }
        IconKind.Rotate -> { drawArc(tint, -60f, 290f, false, o(5f, 5f), Size(14f * u, 14f * u), style = st); drawPath(poly(14.5f, 2.5f, 17.5f, 5.5f, 13.5f, 7.5f), tint, style = st) }
        IconKind.Export -> { line(12f, 15f, 12f, 4f); drawPath(poly(7f, 8f, 12f, 3f, 17f, 8f), tint, style = st); drawPath(poly(5f, 13f, 5f, 20f, 19f, 20f, 19f, 13f), tint, style = st) }
    }
}
