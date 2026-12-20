package dev.lakhberg.inkpad

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext


/** Pop-in on open (scale 0.9 -> 1 + fade, light spring), quick fade-out on close. [close] runs its action after the exit animation. */
class Pop(val a: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, val close: (() -> Unit) -> Unit) {
    val modifier get() = Modifier.graphicsLayer { val k = a.value; scaleX = 0.9f + 0.1f * k; scaleY = scaleX; alpha = k.coerceIn(0f, 1f) }
}
val LocalClose = androidx.compose.runtime.compositionLocalOf<(() -> Unit) -> Unit> { { it() } }

@Composable
fun rememberPop(): Pop {
    val a = remember { Animatable(0f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { a.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 420f)) }
    return remember { Pop(a) { then -> if (!closing) { closing = true; scope.launch { a.animateTo(0f, androidx.compose.animation.core.tween(150)); then() } } } }
}

enum class BtnKind { Ghost, Primary, Danger }

/** Dialog button: ghost "Cancel", filled accent main action, red for destructive. Runs its action after the exit animation. */
@Composable
fun DialogButton(label: String, kind: BtnKind = BtnKind.Ghost, enabled: Boolean = true, onClick: () -> Unit) {
    val close = LocalClose.current
    val bg = when (kind) { BtnKind.Ghost -> Color.Transparent; BtnKind.Primary -> MaterialTheme.colorScheme.primary; BtnKind.Danger -> MaterialTheme.colorScheme.error }
    val fg = when (kind) { BtnKind.Ghost -> MaterialTheme.colorScheme.primary; BtnKind.Primary -> MaterialTheme.colorScheme.onPrimary; BtnKind.Danger -> Color.White }
    Text(label, Modifier.padding(start = 8.dp).clip(RoundedCornerShape(20.dp)).background(bg).clickable(enabled = enabled) { close(onClick) }.padding(horizontal = 18.dp, vertical = 10.dp),
        color = if (enabled) fg else fg.copy(alpha = 0.4f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
}

/** The app's dialog: dark rounded card with a hairline border, matching the toolbar pills. */
@Composable
fun InkDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    val pop = rememberPop()
    Dialog({ pop.close(onDismissRequest) }) {
        androidx.compose.runtime.CompositionLocalProvider(LocalClose provides pop.close) {
            run {
                Surface(Modifier.widthIn(max = 460.dp).then(pop.modifier), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)), shadowElevation = 16.dp) {
                    Column(Modifier.padding(start = 24.dp, end = 20.dp, top = 22.dp, bottom = 14.dp)) {
                        title?.let { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalTextStyle provides MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)) { Box(Modifier.padding(bottom = 14.dp)) { it() } } }
                        text?.let { Box(Modifier.padding(bottom = 16.dp)) { it() } }
                        Row(Modifier.fillMaxWidth(), Arrangement.End, Alignment.CenterVertically) { dismissButton?.invoke(); confirmButton() }
                    }
                }
            }
        }
    }
}

/** Page or notebook thumbnail from the PNG cache; a blank sheet until it exists. */
@Composable
fun Thumb(vm: DrawingViewModel, nb: String, page: String, modifier: Modifier = Modifier, bg: PageBg = PageBg.Cream) {
    val file = vm.thumbFile(nb, page)
    val version = vm.thumbVersion
    androidx.compose.runtime.LaunchedEffect(file) { vm.requestThumb(nb, page) } // made on demand, only for cells that are on screen
    val bmp by produceState<ImageBitmap?>(null, file, version) {
        value = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }.getOrNull() }
    }
    val b = bmp
    if (b != null) Image(b, null, modifier, contentScale = ContentScale.Fit)
    else Box(modifier.background(Color(bg.argb)))
}

@Composable
fun TextPrompt(title: String, initial: String, confirm: String, onDone: (String) -> Unit, onCancel: () -> Unit, extra: (@Composable () -> Unit)? = null) {
    var text by remember { mutableStateOf(initial) }
    InkDialog(
        onDismissRequest = onCancel, title = { Text(title) },
        text = { Column { OutlinedTextField(text, { text = it }, singleLine = true); extra?.invoke() } },
        confirmButton = { DialogButton(confirm, BtnKind.Primary) { onDone(text.trim()) } },
        dismissButton = { DialogButton("Cancel", onClick = onCancel) },
    )
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onYes: () -> Unit, onCancel: () -> Unit) = InkDialog(
    onDismissRequest = onCancel, title = { Text(title) }, text = { Text(body) },
    confirmButton = { DialogButton(confirm, if (confirm.startsWith("Delete") || confirm == "Clear" || confirm == "Empty" || confirm.startsWith("Move")) BtnKind.Danger else BtnKind.Primary, onClick = onYes) }, dismissButton = { DialogButton("Cancel", onClick = onCancel) },
)

/** Page grid of the open notebook: jump to a page, move it earlier/later, delete it, or add one. */
@Composable
fun PagesDialog(vm: DrawingViewModel, onDone: () -> Unit) {
    var deleting by remember { mutableIntStateOf(-1) }
    var showDeleted by remember { mutableStateOf(false) }
    val pop = rememberPop()
    Dialog({ pop.close(onDone) }, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        run { Surface(Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.8f).then(pop.modifier), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)), shadowElevation = 16.dp) {
            Column(Modifier.padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${vm.nbTitle}: ${pagesLabel(vm.pageCount)}", style = MaterialTheme.typography.titleMedium)
                    Row {
                        if (vm.trashedPages.isNotEmpty()) TextButton({ showDeleted = !showDeleted }) { Text(if (showDeleted) "Pages" else "Recently deleted (${vm.trashedPages.size})") }
                        TextButton({ pop.close { vm.addPage(); onDone() } }) { Text("+ Page") }; TextButton({ pop.close(onDone) }) { Text("Done") }
                    }
                }
                if (showDeleted) Column(Modifier.weight(1f)) {
                    Text("Deleted pages are kept for 30 days.", Modifier.padding(vertical = 8.dp))
                    vm.trashedPages.forEach { t ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Page deleted ${ago(t.at)}")
                            TextButton({ vm.restorePage(t.page.id); showDeleted = vm.trashedPages.size > 1 }) { Text("Restore") }
                        }
                    }
                } else LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(vm.pages, key = { _, p -> p.id }) { i, p ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Thumb(vm, vm.nbId, p.id, bg = p.bg, modifier = Modifier.fillMaxWidth().aspectRatio(p.w / p.h)
                                .border(if (i == vm.pageIdx) 3.dp else 1.dp, if (i == vm.pageIdx) MaterialTheme.colorScheme.primary else Color.Gray)
                                .clickable { pop.close { vm.goTo(i); onDone() } })
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton({ vm.movePage(i, -1) }, enabled = i > 0) { Text("◀") }
                                Text("${i + 1}")
                                TextButton({ vm.movePage(i, 1) }, enabled = i < vm.pageCount - 1) { Text("▶") }
                                TextButton({ deleting = i }) { Text("✕") }
                            }
                        }
                    }
                }
            }
        }
    } }
    if (deleting >= 0) ConfirmDialog("Delete page ${deleting + 1}?", "It moves to Recently deleted and can be restored for 30 days.", "Delete",
        { vm.deletePage(deleting); deleting = -1 }, { deleting = -1 })
}

/** Gesture mapping + pressure sensitivity (used by the dialog and the Settings page). */
@Composable
fun PenSettingsBody(vm: DrawingViewModel, gestures: GestureMap) {
    var tick by remember { mutableIntStateOf(0) } // re-read gesture labels after a change
    val accent = MaterialTheme.colorScheme.primary
    Column {
        Gesture.entries.forEach { g ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(g.label)
                TextButton({ gestures.cycle(g); tick++ }) { Text(tick.let { gestures.get(g).label }) }
            }
        }
        Text("Tap an action to change it. Pinch stays with Xiaomi's settings.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        Text("Pressure sensitivity: ${PenCurves.NAMES[vm.pressureLevel]}", Modifier.padding(top = 16.dp))
        Row { repeat(PenCurves.LEVELS) { l -> TextButton({ vm.setPressure(l) }, enabled = l != vm.pressureLevel) { Text("${l + 1}") } } }
        Canvas(Modifier.fillMaxWidth().height(90.dp)) { // pressure (x) to line width (y)
            val pts = (0..40).map { i -> val x = i / 40f; Offset(x * size.width, size.height * (1f - PenCurves.curveY(vm.pressureLevel, x))) }
            for (i in 1 until pts.size) drawLine(accent, pts[i - 1], pts[i], strokeWidth = 4f)
        }
        Text("Light touch  →  hard press", Modifier.padding(top = 2.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
    }
}

@Composable
fun PenSettingsDialog(vm: DrawingViewModel, gestures: GestureMap, onDone: () -> Unit) = InkDialog(
    onDismissRequest = onDone, confirmButton = { DialogButton("Done", BtnKind.Primary, onClick = onDone) },
    title = { Text("Pen gestures & pressure") }, text = { PenSettingsBody(vm, gestures) },
)

/** Any color: swatches for speed, plus hue / saturation / brightness sliders; applied live to the chosen slot. */
@Composable
fun ColorPickerDialog(initial: Color, onColor: (Color) -> Unit, onDone: () -> Unit) {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial.toArgb(), it) } }
    var h by remember { mutableStateOf(hsv[0]) }
    var s by remember { mutableStateOf(hsv[1]) }
    var v by remember { mutableStateOf(hsv[2]) }
    fun at(h: Float, s: Float, v: Float) = Color(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))
    val color = at(h, s, v)
    fun pick(c: Color) { val a = FloatArray(3); android.graphics.Color.colorToHSV(c.toArgb(), a); h = a[0]; s = a[1]; v = a[2]; onColor(c) }
    InkDialog(
        onDismissRequest = onDone,
        confirmButton = { DialogButton("Done", BtnKind.Primary, onClick = onDone) },
        title = { Text("Pick a color") },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(56.dp).background(color, CircleShape))
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    SWATCHES.forEach { c -> Box(Modifier.size(34.dp).background(c, CircleShape).border(1.dp, Color.Gray, CircleShape).pointerInput(c) { detectTapGestures { pick(c) } }) }
                }
                GradientSlider("Hue", h, 0f..360f, (0..6).map { at(it * 60f, s.coerceAtLeast(0.6f), v.coerceAtLeast(0.7f)) }) { h = it; onColor(at(h, s, v)) }
                GradientSlider("Saturation", s, 0f..1f, listOf(at(h, 0f, v), at(h, 1f, v))) { s = it; onColor(at(h, s, v)) }
                GradientSlider("Brightness", v, 0f..1f, listOf(Color.Black, at(h, s, 1f))) { v = it; onColor(at(h, s, v)) }
                Text("#%06X".format(color.toArgb() and 0xFFFFFF))
            }
        },
    )
}

@Composable
private fun GradientSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, track: List<Color>, onChange: (Float) -> Unit) {
    Text(label)
    Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(14.dp).background(androidx.compose.ui.graphics.Brush.horizontalGradient(track), CircleShape))
        Slider(value, onChange, valueRange = range, colors = SliderDefaults.colors(
            activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent,
            activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent))
    }
}

private val SWATCHES = listOf(0xFF000000, 0xFF555555, 0xFFD62828, 0xFFF77F00, 0xFFFCBF49, 0xFF2E9E4F, 0xFF00A6A6, 0xFF2F6FED, 0xFF7B2CBF, 0xFFE63E9B).map { Color(it) }


/** Small confirmation: slides up and fades, optional action button (e.g. Undo), gone after a few seconds. */
@Composable
fun ToastHost(vm: DrawingViewModel) {
    val t = vm.toast
    var last by remember { mutableStateOf("") }
    var lastAction by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    if (t != null) { last = t; lastAction = vm.toastAction }
    androidx.compose.runtime.LaunchedEffect(t) { if (t != null) { kotlinx.coroutines.delay(if (vm.toastAction != null) 6000 else 3500); if (vm.toast == t) { vm.toast = null; vm.toastAction = null } } }
    Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
        androidx.compose.animation.AnimatedVisibility(t != null,
            enter = androidx.compose.animation.slideInVertically(spring(dampingRatio = 0.8f, stiffness = 500f)) { it / 2 } + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.slideOutVertically { it / 2 } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150))) {
            Row(Modifier.padding(bottom = 96.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(24.dp)).border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(24.dp)).padding(start = 22.dp, end = if (lastAction != null) 8.dp else 22.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(last, Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurface)
                lastAction?.let { (label, run) -> TextButton({ vm.toast = null; vm.toastAction = null; run() }) { Text(label) } }
            }
        }
    }
}

/** Modal progress for long jobs (export, backup, restore). */
@Composable
fun BusyDialog(text: String) = InkDialog(
    onDismissRequest = {}, confirmButton = {}, title = { Text(text) },
    text = { androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth()) },
)

/**
 * Paper side sheet: floats at the right edge without dimming, so the page behind (still scrollable) shows the choice live.
 * Nothing is saved until Apply; Cancel / back drops the preview.
 */
@Composable
fun PaperSheet(vm: DrawingViewModel, onDone: () -> Unit, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf(vm.template) }
    var bgPick by remember { mutableStateOf(vm.page?.bg ?: PageBg.Cream) }
    var level by remember { mutableStateOf(vm.page?.level ?: 0.5f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(Unit) { shown = true }
    LaunchedEffect(pick, bgPick, level, all) { vm.previewPaper(pick, bgPick, level, all) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.previewPaper(null, PageBg.Cream, 0.5f, false) } }
    fun close(apply: Boolean) { if (apply) vm.setPaper(pick, bgPick, level, all); shown = false; scope.launch { kotlinx.coroutines.delay(220); onDone() } }
    androidx.activity.compose.BackHandler { close(false) }
    androidx.compose.animation.AnimatedVisibility(shown, modifier,
        enter = androidx.compose.animation.slideInHorizontally(spring(dampingRatio = 0.8f, stiffness = 380f)) { it / 2 } + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(180)) { it / 2 } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150))) {
        run {
            Surface(Modifier.width(300.dp), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)), shadowElevation = 16.dp) {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(20.dp)) {
                    Text("Paper", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("Apply to", Modifier.padding(top = 14.dp, bottom = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(false to "This page", true to "All pages").forEach { (v, label) ->
                            val on = all == v
                            Text(label, Modifier.clip(RoundedCornerShape(20.dp)).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant).clickable { all = v }.padding(horizontal = 14.dp, vertical = 8.dp),
                                color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Text("PDF pages keep their own background.", Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    Text("Page colour", Modifier.padding(top = 14.dp, bottom = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        PageBg.entries.forEach { c ->
                            Column(Modifier.clickable { bgPick = c }, horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(40.dp).background(Color(c.argb), CircleShape).border(if (bgPick == c) 3.dp else 1.dp, if (bgPick == c) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape))
                                Text(c.label, Modifier.padding(top = 4.dp), fontSize = 12.sp, color = if (bgPick == c) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                    Template.entries.chunked(2).forEach { row ->
                        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { t ->
                                val sel = pick == t
                                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { pick = t }, horizontalAlignment = Alignment.CenterHorizontally) {
                                    Canvas(Modifier.fillMaxWidth().aspectRatio(0.78f).clip(RoundedCornerShape(10.dp)).border(if (sel) 3.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))) {
                                        drawRect(Color(bgPick.argb))
                                        val sc = size.width / 560f
                                        withTransform({ scale(sc, sc, Offset.Zero) }) { t.draw(this, 0f, PAPER_ORIGIN_Y - 64f, 560f, size.height / sc + PAPER_ORIGIN_Y, 1f / sc, bgPick.line, level) }
                                    }
                                    Text(t.label, Modifier.padding(top = 6.dp), fontSize = 13.sp, color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                            repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    if (pick != Template.Blank) {
                        Text("Density", Modifier.padding(top = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                        androidx.compose.material3.Slider(level, { level = Math.round(it * 20) / 20f }, Modifier)
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.End) {
                        Text("Cancel", Modifier.clip(RoundedCornerShape(20.dp)).clickable { close(false) }.padding(horizontal = 18.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.primary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("Apply", Modifier.padding(start = 8.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.primary).clickable { close(true) }.padding(horizontal = 18.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.onPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

/** Menu row with a leading icon; destructive rows are red. */
@Composable
fun InkMenuItem(icon: IconKind, label: String, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    androidx.compose.material3.DropdownMenuItem({ Text(label, color = if (enabled) tint else tint.copy(alpha = 0.4f)) }, onClick, enabled = enabled,
        leadingIcon = { ToolIcon(icon, if (enabled) tint else tint.copy(alpha = 0.4f), Modifier.size(22.dp)) })
}
