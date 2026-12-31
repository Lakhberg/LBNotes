package dev.lakhberg.inkpad

import android.graphics.Matrix
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.Matrix as ComposeMatrix
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.ink.authoring.compose.InProgressStrokes
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.exp

class MainActivity : ComponentActivity() {
    private val vm: DrawingViewModel by viewModels()
    // Gestures arrive as key events once PenEngineClient has enabled touch film; onChange is only logged.
    private val penEngine by lazy { PenEngineClient(this) { a, b, c -> Log.d("InkPad", "pen engine event $a $b $c") } }
    override fun onStart() { super.onStart(); penEngine.start() }
    override fun onStop() { penEngine.stop(); super.onStop() }

    private val gestures by lazy { GestureMap(getSharedPreferences("gestures", MODE_PRIVATE)) }

    // dispatchKeyEvent runs before Compose sees the key, so pen gestures are never swallowed by the UI.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val g = Gesture.forKey(event.keyCode) ?: return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            Log.d("InkPad", "pen gesture $g")
            if (vm.screen == Screen.Editor) vm.perform(gestures.get(g))
        }
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm.attach(filesDir, getSharedPreferences("app", MODE_PRIVATE), getSharedPreferences("notebook", MODE_PRIVATE))
        vm.animationsOn = android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        vm.attachPen(getSharedPreferences("pen", MODE_PRIVATE))
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) { // benchmark hooks: adb shell am start ... --ei fill 1500 --ef zoom 1.5
            intent.getIntExtra("fill", 0).takeIf { it > 0 }?.let { n -> window.decorView.postDelayed({ vm.debugFill(n, 10) }, 1500) }
            intent.getFloatExtra("zoom", 0f).takeIf { it > 0f }?.let { z -> window.decorView.postDelayed({ vm.debugZoom(z) }, 2500) }
        }
        // Ask for the panel's highest refresh rate (Pad 8 does 144 Hz).
        display?.supportedModes?.maxByOrNull { it.refreshRate }?.let { mode ->
            window.attributes = window.attributes.apply { preferredDisplayModeId = mode.modeId }
        }
        val pdfPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.importPdf(contentResolver, uri) }
        val pdfSaver = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri -> if (uri != null) vm.exportPdf(contentResolver, uri) }
        val pngSaver = registerForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri -> if (uri != null) vm.exportPng(contentResolver, uri) }
        val zipSaver = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> if (uri != null) vm.backupAll(contentResolver, uri) }
        val zipPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.restoreBackup(contentResolver, uri) }
        fun fileName(base: String, ext: String) = base.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifEmpty { "notebook" } + ext
        val share = {
            vm.sharePdf(cacheDir) { f ->
                val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", f)
                startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("application/pdf")
                    .putExtra(android.content.Intent.EXTRA_STREAM, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share PDF"))
            }
        }
        val exports = ExportActions(
            pdf = { pdfSaver.launch(fileName(vm.nbTitle, ".pdf")) },
            share = share,
            png = { pngSaver.launch(fileName("${vm.nbTitle} page ${vm.pageIdx + 1}", ".png")) },
        )
        if (android.os.Build.VERSION.SDK_INT >= 35) window.decorView.requestedFrameRate = 120f // the HIGH category is only 90 Hz on this panel; the system caps apps at 120
        setContent {
          InkTheme(vm.dark) {
            androidx.compose.runtime.SideEffect { // bars follow the theme: the editor desk is light or dark with it
                val light = !vm.dark
                enableEdgeToEdge(if (light) androidx.activity.SystemBarStyle.light(0, 0) else androidx.activity.SystemBarStyle.dark(0))
            }
            val homeGrid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            when (vm.screen) {
                Screen.Home -> HomeScreen(vm, homeGrid, onImportPdf = { pdfPicker.launch(arrayOf("application/pdf")) })
                Screen.Settings -> SettingsScreen(vm, gestures, onBackup = { zipSaver.launch("InkPad backup.zip") }, onRestore = { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) })
                Screen.Editor -> InkScreen(vm, gestures, exports)
            }
            OpenCloseOverlay(vm)
            ToastHost(vm)
            vm.busy?.let { BusyDialog(it) }
          }
        }
    }
}

private const val PEN_GUARD_NS = 400_000_000L // ignore finger moves for 0.4 s after the pen was last seen
private const val FLING_FRICTION = 1.9f      // velocity decays by e^-1.9 per second (a flick of 6000 px/s glides about 3100 px)
private const val BAKE_MIN_STROKES = 30       // re-tessellating strokes at every zoom step costs ~0.2 ms each, so even moderately written pages are drawn from a picture
private fun worldToScreenX(panX: Float) = panX
private typealias InkStroke = androidx.ink.strokes.Stroke // `Stroke` in this file is Compose's drawing style
private const val FLING_MIN_SPEED = 350f     // px/s below which a lift is just a stop

private fun PointerType.isPen() = this == PointerType.Stylus || this == PointerType.Eraser

@Composable
fun InkScreen(vm: DrawingViewModel, gestures: GestureMap, exports: ExportActions) {
    var settings by remember { mutableStateOf(false) }
    var picker by remember { mutableIntStateOf(-1) }   // slot being edited, -1 = closed
    var confirmClear by remember { mutableStateOf(false) }
    var pagesOpen by remember { mutableStateOf(false) }
    var paperOpen by remember { mutableStateOf(false) }
    BackHandler { vm.leaveAnimated() }
    val layer = androidx.compose.ui.graphics.rememberGraphicsLayer()
    androidx.compose.runtime.DisposableEffect(layer) { vm.captureEditor = { layer.toImageBitmap() }; onDispose { vm.captureEditor = null } }
    // These watch pan/zoom/hover OUTSIDE composition (snapshotFlow): reading them here would recompose the whole screen,
    // toolbar included, on every frame of a scroll and on every hover event.
    LaunchedEffect(vm.nbId) {
        launch { snapshotFlow { Triple(vm.zoom, vm.pan, vm.pages) }.collectLatest { delay(120); vm.renderBackdrops() } } // PDF images once the view is still
        launch { snapshotFlow { vm.hover }.collectLatest { if (it != null) { delay(1500); vm.hover = null } } }           // the dot must not linger if the pen vanishes
    }

    Box(Modifier.fillMaxSize().background(deskColor(vm.dark)).onSizeChanged { vm.setView(it) }) {
        Box(Modifier.fillMaxSize().drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }) { DocCanvas(vm) }
        // Always mounted: taking a layer out of composition while a page loads would cut a fling dead and drop the gesture in progress.
        when (vm.mode) {
            Mode.Lasso -> LassoLayer(vm)
            Mode.Erase -> EraseLayer(vm)
            Mode.Draw -> WetInk(vm)
            Mode.Shape -> {} // the finger layer hands pen events to the view model
        }
        FingerLayer(vm)
        EditorChrome(
            vm, onHome = { vm.leaveAnimated() }, onPages = { pagesOpen = true },
            onPickColor = { picker = it }, onPressure = { settings = true }, onPaper = { paperOpen = true },
            onClear = { confirmClear = true }, exports = exports, modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding(),
        )
        androidx.compose.animation.AnimatedVisibility(!paperOpen && !pagesOpen, Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 20.dp),
            enter = androidx.compose.animation.scaleIn() + androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.scaleOut() + androidx.compose.animation.fadeOut()) {
            PageArrows(vm)
        }
        PageScrubber(vm)
        if (vm.switcherOpen) NotebookSwitcher(vm)
        PageZoomPill(vm, onPages = { pagesOpen = true }, modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 20.dp))

        if (confirmClear) ConfirmDialog("Clear this page?", "Everything on this page is removed. Undo brings it back until you leave the notebook.", "Clear",
            { vm.clear(); confirmClear = false }, { confirmClear = false })
        if (picker >= 0) ColorPickerDialog(vm.slotColors[picker], { vm.setSlotColor(picker, it) }) { vm.restyle(color = vm.slotColors[picker]); picker = -1 }
        if (settings) PenSettingsDialog(vm, gestures) { settings = false }
        if (pagesOpen) PagesDialog(vm) { pagesOpen = false }
        if (paperOpen) PaperSheet(vm, { paperOpen = false }, Modifier.align(Alignment.CenterEnd).padding(end = 76.dp))
    }
}

/** Everything on the page, drawn in the draw phase only (state read here never recomposes anything). */
@Composable
private fun DocCanvas(vm: DrawingViewModel) {
    val renderer = remember { CanvasStrokeRenderer.create() }
    val worldToScreen = remember { Matrix() }
    val tileMatrix = remember { Matrix() }
    val accent = MaterialTheme.colorScheme.primary
    val scope = rememberCoroutineScope()
    val cache = remember { PageBitmapCache(scope) }
    val tilePaint = remember { android.graphics.Paint().apply { isFilterBitmap = true } }
    val bmpPaint = remember { android.graphics.Paint().apply { isFilterBitmap = true } }
    // Dense pages are baked into a picture on a background thread: the first bake of a visible page (and of its neighbours, so a
    // fling never runs into an unbaked page) starts at once; re-bakes after new strokes / erasing / a zoom change wait until the
    // view has been still for a moment.
    LaunchedEffect(vm.nbId) {
        snapshotFlow { Triple(vm.visiblePages().map { i -> vm.pages.getOrNull(i)?.id?.let { id -> id to System.identityHashCode(vm.pageStrokes[id]) } }, vm.zoom, vm.visiblePages().first) } // ids + identity of each visible page's stroke list
            .collectLatest {
                val z = vm.zoom
                val r = vm.visiblePages()
                val near = ((r.first - 1).coerceAtLeast(0)..(r.last + 1).coerceAtMost(vm.pages.lastIndex)).mapNotNull { vm.pages.getOrNull(it) }
                cache.retainOnly(near.map { it.id }.toSet())
                val bz = minOf(z, 1f) // zoomed in, the 100% picture is stretched while the view moves; crisp strokes are drawn once it settles
                for (pg in near) {
                    val list = vm.pageStrokes[pg.id] ?: continue
                    if (list.size < BAKE_MIN_STROKES) cache.entries.remove(pg.id) else if (cache.entries[pg.id] == null) cache.request(pg, list, bz)
                }
                delay(250)
                for (pg in near) {
                    val list = vm.pageStrokes[pg.id] ?: continue
                    val e = cache.entries[pg.id] ?: continue
                    if (list.size >= BAKE_MIN_STROKES && (e.strokes !== list || kotlin.math.abs(e.zoom - bz) > 0.02f * bz)) cache.request(pg, list, bz)
                }
            }
    }
    Canvas(Modifier.fillMaxSize()) {
        val z = vm.zoom; val o = vm.overscroll; val pan = Offset(vm.pan.x, vm.pan.y - o) // the end of the document pulled up by o
        val lay = vm.layout
        val vis = vm.visiblePages()
        val c = drawContext.canvas.nativeCanvas
        // 1. page sheets, paper pattern (one tiled image per page) and PDF page images (stretched into place until the fresh render arrives)
        for (i in vis) {
            val pg = vm.pages.getOrNull(i) ?: continue
            val top = lay.tops[i]
            val ox = pan.x; val oy = pan.y + top * z
            val look = vm.lookFor(pg)
            drawRect(if (pg.pdfPage >= 0) Color.White else Color(look.bg.argb), Offset(ox, oy), Size(pg.w * z, pg.h * z))
            if (pg.pdfPage < 0) PaperTiles.get(look.paper, look.bg, look.level, z)?.let { t ->
                tileMatrix.setScale(z / t.sx, z / t.sy)
                tileMatrix.postTranslate(ox - t.pad * z / t.sx, oy + PAPER_ORIGIN_Y * z - t.pad * z / t.sy)
                t.shader.setLocalMatrix(tileMatrix)
                tilePaint.shader = t.shader
                c.drawRect(maxOf(ox, 0f), maxOf(oy, 0f), minOf(ox + pg.w * z, size.width), minOf(oy + pg.h * z, size.height), tilePaint)
            }
            vm.backdrops[pg.id]?.let { bd ->
                withTransform({ translate(ox, oy); scale(z / bd.zoom, z / bd.zoom, Offset.Zero); translate(-bd.pageOrigin.x, -bd.pageOrigin.y); translate(bd.region.x, bd.region.y) }) { drawImage(bd.img) }
            }
        }
        // 2. strokes. A dense page is drawn from its baked picture plus any strokes added since; otherwise every page's
        //    highlighter first, then its ink (highlighting never covers writing). Offscreen strokes are skipped when zoomed in.
        val sel = vm.selection
        val shape = vm.shapeLive
        val live = ArrayList<Triple<Int, List<InkStroke>, Boolean>>() // (page index, strokes to draw live, was baked)
        for (i in vis) {
            val pg = vm.pages.getOrNull(i) ?: continue
            val list = vm.pageStrokes[pg.id] ?: continue
            if (list.isEmpty()) continue
            val e = cache.entries[pg.id]
            val selectedHere = sel.isNotEmpty() && vm.selPage == pg.id
            val moving = vm.inkPan != pan || vm.inkZoom != z // settled copies lag the live view by 40 ms
            val editedHere = shape?.replaces != null && shape.page == pg.id // the baked picture still holds the old shape
            if (e != null && !selectedHere && !editedHere && cache.isPrefixOf(e, list) && (if (z <= 1.0f) kotlin.math.abs(e.zoom - z) < 0.6f * z else moving)) {
                val ox = pan.x; val oy = pan.y + lay.tops[i] * z
                c.save(); c.translate(ox, oy); c.scale(z / e.zoom, z / e.zoom); c.drawBitmap(e.bmp, 0f, 0f, bmpPaint); c.restore()
                if (list.size > e.strokes.size) live.add(Triple(i, list.subList(e.strokes.size, list.size), true))
            } else if (e == null && !editedHere && list.size >= BAKE_MIN_STROKES && z <= 1.0f && pg.id !in cache.failed) {
                // a dense page whose picture is still being made (it was just flung into view): paper only for a moment, like a
                // tile loading, instead of a 150 ms frame drawing every stroke live
            } else live.add(Triple(i, list, false))
        }
        for (layer in listOf(Layer.Highlighter, Layer.Ink)) for ((i, strokes, baked) in live) {
            val pg = vm.pages.getOrNull(i) ?: continue
            worldToScreen.setScale(z, z); worldToScreen.postTranslate(pan.x, pan.y + lay.tops[i] * z)
            c.save(); c.concat(worldToScreen)
            val all = if (shape?.replaces != null && shape.page == pg.id) strokes.filter { it !== shape.replaces } else strokes
            val shown = if (baked || all.size < 60) all else {
                // zoomed in on a dense page: only strokes that touch the screen (page-local rectangle) are drawn
                val l = -worldToScreenX(pan.x) / z; val t = (-(pan.y + lay.tops[i] * z)) / z
                val r = l + size.width / z; val b = t + size.height / z
                all.filter { st -> val bb = cache.boundsOf(st); bb == null || (bb[2] >= l && bb[0] <= r && bb[3] >= t && bb[1] <= b) }
            }
            if (sel.isEmpty() || vm.selPage != pg.id) drawStrokes(c, renderer, shown, layer)
            else {
                drawStrokes(c, renderer, shown.filter { it !in sel }, layer)
                c.save(); c.translate(vm.moveDelta.x, vm.moveDelta.y); drawStrokes(c, renderer, shown.filter { it in sel }, layer); c.restore()
            }
            c.restore()
        }
        // the shape under the pen, then the handles of the shape being made or edited
        val shapePage = shape?.page ?: vm.shapeSel?.page
        val si = if (shapePage == null) -1 else vm.pages.indexOfFirst { it.id == shapePage }
        if (si >= 0 && (vm.mode == Mode.Draw || vm.mode == Mode.Shape)) {
            val top = pan.y + lay.tops[si] * z
            shape?.let { live ->
                worldToScreen.setScale(z, z); worldToScreen.postTranslate(pan.x, top)
                c.save(); c.concat(worldToScreen); renderer.draw(c, live.stroke, worldToScreen); c.restore()
            }
            (shape?.shape ?: vm.shapeSel?.shape)?.let { s ->
                val hs = Shapes.handles(s)
                hs.forEachIndexed { k, h ->
                    val at = Offset(pan.x + h.x * z, top + h.y * z)
                    val rotate = k == hs.lastIndex && hs.size > 2
                    drawCircle(if (rotate) accent else Color.White, 11f, at)
                    drawCircle(if (rotate) Color.White else accent, 11f, at, style = Stroke(3f))
                }
            }
        }
        // 3. selection outline, lasso loop
        vm.selBounds?.let { b ->
            val i = vm.pages.indexOfFirst { it.id == vm.selPage }
            if (i >= 0) withTransform({ translate(pan.x, pan.y + lay.tops[i] * z); scale(z, z, Offset.Zero) }) {
                drawRect(accent, Offset(b.left + vm.moveDelta.x, b.top + vm.moveDelta.y), Size(b.width, b.height), style = Stroke(2f / z, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f / z, 10f / z))))
            }
        }
        if (vm.lassoPts.size > 1) {
            val path = Path().apply { moveTo(vm.lassoPts[0].x, vm.lassoPts[0].y); vm.lassoPts.forEach { lineTo(it.x, it.y) } }
            drawPath(path, accent, style = Stroke(3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))))
        }
        // 4. the "+" ring in the desk revealed below the last page: it fills as you pull; full = solid, the page is added when you lift
        if (o > 8f) {
            val p = (o / DrawingViewModel.OVERSCROLL_TARGET_PX).coerceIn(0f, 1f)
            val r = 30f + 26f * p
            val ctr = Offset(size.width / 2f, size.height - o / 2f)
            if (o >= 2 * r + 10f) {
                val blue = Color(0xFF6AA3FF)
                if (vm.armed || vm.completing) {
                    drawCircle(blue, r, ctr)
                    drawLine(Color(0xFF12306B), Offset(ctr.x - r * 0.38f, ctr.y), Offset(ctr.x + r * 0.38f, ctr.y), 5f, StrokeCap.Round)
                    drawLine(Color(0xFF12306B), Offset(ctr.x, ctr.y - r * 0.38f), Offset(ctr.x, ctr.y + r * 0.38f), 5f, StrokeCap.Round)
                } else {
                    drawCircle(Color(0xFF25282D), r, ctr)
                    drawCircle(Color(0x55FFFFFF), r - 3f, ctr, style = Stroke(2f)) // faint track the blue arc fills
                    drawArc(blue, -90f, 360f * p, false, Offset(ctr.x - r, ctr.y - r), Size(2 * r, 2 * r), style = Stroke(5f, cap = StrokeCap.Round))
                    drawLine(Color.White, Offset(ctr.x - r * 0.38f, ctr.y), Offset(ctr.x + r * 0.38f, ctr.y), 4f, StrokeCap.Round)
                    drawLine(Color.White, Offset(ctr.x, ctr.y - r * 0.38f), Offset(ctr.x, ctr.y + r * 0.38f), 4f, StrokeCap.Round)
                }
            }
        }
        // 5. brush preview while the pen hovers (hidden as soon as it touches)
        vm.hover?.let { h ->
            if (vm.mode == Mode.Draw || vm.mode == Mode.Shape) {
                val r = maxOf(vm.penSize * z / 2f, 4f)
                drawCircle(vm.slotColors[vm.colorIdx].copy(alpha = 0.45f), r, h)
                drawCircle(Color(0xAA333333), r, h, style = Stroke(2f))
            } else if (vm.mode == Mode.Erase) drawCircle(Color(0xAA333333), vm.eraserSizes[vm.eraserIdx], h, style = Stroke(2.5f))
        }
    }
}

/** Wet ink: low-latency front-buffer rendering + motion prediction. Pen input becomes document coordinates via the settled view. */
@Composable
private fun WetInk(vm: DrawingViewModel) {
    val toWorld = remember(vm.inkZoom, vm.inkPan) { ComposeMatrix().apply { scale(1f / vm.inkZoom, 1f / vm.inkZoom); translate(-vm.inkPan.x, -vm.inkPan.y) } }
    InProgressStrokes(
        pointerEventToWorldTransform = toWorld,
        defaultBrush = vm.brush,
        nextBrush = { vm.brush },
        onStrokesFinished = vm::onStrokesFinished,
    )
}

/** Pen only: a loop selects; a drag that starts inside the selection moves it. */
@Composable
private fun LassoLayer(vm: DrawingViewModel) {
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitPointerEventScope {
            var phase = 0 // 0 idle, 1 drawing a loop, 2 dragging the selection
            var last = Offset.Zero
            while (true) {
                val ev = awaitPointerEvent()
                val pen = ev.changes.firstOrNull { it.type.isPen() }
                if (pen != null && pen.pressed) {
                    if (phase == 0) { if (vm.hitSelection(pen.position)) { phase = 2; last = pen.position } else { phase = 1; vm.lassoStart(pen.position) } }
                    else if (phase == 1) vm.lassoMove(pen.position)
                    else { vm.moveBy(pen.position - last); last = pen.position }
                    pen.consume()
                } else if (phase != 0) { if (phase == 1) vm.lassoEnd() else vm.moveEnd(); phase = 0 }
            }
        }
    })
}

/** Stylus-only stroke eraser drag. */
@Composable
private fun EraseLayer(vm: DrawingViewModel) {
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitPointerEventScope {
            var down = false
            while (true) {
                val ev = awaitPointerEvent()
                val pen = ev.changes.firstOrNull { it.type.isPen() }
                if (pen != null && pen.pressed) {
                    if (!down) { down = true; vm.eraseStart() }
                    vm.erase(pen.position.x, pen.position.y)
                    pen.consume()
                } else if (down) { down = false; vm.eraseEnd() }
            }
        }
    })
}

/**
 * Fingers move the page: drag = scroll (with inertia), pinch = zoom, double-tap = fit width and back. The pen only writes.
 * Touches are always consumed (palm rejection) and never move the page while the pen is near the screen. The pen's hover
 * position drives the brush dot.
 */
@Composable
private fun FingerLayer(vm: DrawingViewModel) {
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize().pointerInputWithSiblingFallthrough {
        awaitPointerEventScope {
            var penSeen = 0L; var penBlocked = false
            var downAt = 0L; var downPos = Offset.Zero; var moved = false; var multi = false
            var lastTapAt = 0L; var lastTapPos = Offset.Zero
            var flingJob: Job? = null
            var gStart = 0L; var gMax = 0; var gMoved = false; var scrubbing = false
            val origins = HashMap<androidx.compose.ui.input.pointer.PointerId, Offset>()
            val tracker = VelocityTracker()
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val now = System.nanoTime()
                val pen = ev.changes.firstOrNull { it.type.isPen() }
                if (pen != null) {
                    penSeen = now
                    // a stroke may only start on a page: a pen-down on the desk is swallowed (the wet-ink layer ignores consumed events) until the pen lifts
                    val shapeTook = vm.shapePen(pen.position, pen.pressed, !pen.previousPressed, pen.pressure)
                    if (shapeTook) pen.consume() // consuming also makes the ink view drop the wet line it had started
                    if (ev.type == PointerEventType.Press && vm.mode == Mode.Draw) penBlocked = !shapeTook && !vm.onPage(pen.position)
                    if (penBlocked && vm.mode == Mode.Draw) { pen.consume(); if (!pen.pressed) penBlocked = false }
                    flingJob?.cancel()
                    vm.syncInkView()
                    vm.hover = if (!pen.pressed && ev.type != PointerEventType.Exit) pen.position else null
                } else {
                    val guarded = now - penSeen <= PEN_GUARD_NS
                    val down = ev.changes.count { it.pressed }
                    if (ev.type == PointerEventType.Press) { flingJob?.cancel(); if (ev.changes.size == 1) tracker.resetTracking() }
                    // quick still tap with two fingers = undo, three = redo
                    if (down > 0 && gStart == 0L) { gStart = now; gMax = 0; gMoved = false; origins.clear() }
                    gMax = maxOf(gMax, down)
                    ev.changes.forEach { if (it.pressed) { val o0 = origins.getOrPut(it.id) { it.position }; if ((it.position - o0).getDistance() > 30f) gMoved = true } }
                    if (down == 0 && gStart != 0L) {
                        if (!guarded && !gMoved && gMax in 2..3 && now - gStart < 300_000_000L) { if (gMax == 2) vm.undo() else vm.redo() }
                        gStart = 0L
                    }
                    // grab the page scrubber handle
                    if (ev.type == PointerEventType.Press && ev.changes.size == 1 && vm.scrubOn && !guarded) {
                        val q = ev.changes[0].position
                        if (q.x > size.width - 130f && q.y > vm.thumbTop() - 70f && q.y < vm.thumbTop() + vm.thumbHeight() + 70f) scrubbing = true
                    }
                    if (scrubbing) { if (down > 0) vm.scrubTo(ev.changes[0].position.y) else scrubbing = false }
                    else if (down > 0 && !guarded) {
                        ev.changes.forEach { tracker.addPointerInputChange(it) }
                        val c = ev.calculateCentroid() // Unspecified (NaN) on the finger-down event
                        if (c.isSpecified) vm.transform(c, ev.calculatePan(), ev.calculateZoom())
                    }
                    // a quick, still, single-finger tap; two of them close together = fit to width / back
                    if (ev.type == PointerEventType.Press && ev.changes.size == 1) { downAt = now; downPos = ev.changes[0].position; moved = false; multi = false }
                    if (down > 1) multi = true
                    if (ev.type == PointerEventType.Move && ev.changes.any { (it.position - downPos).getDistance() > 24f }) moved = true
                    if (ev.type == PointerEventType.Release && !guarded && !moved && !multi && now - downAt < 250_000_000L) {
                        val pos = ev.changes[0].position
                        if (now - lastTapAt < 350_000_000L && (pos - lastTapPos).getDistance() < 80f) { vm.toggleFit(pos); lastTapAt = 0L }
                        else { lastTapAt = now; lastTapPos = pos }
                    }
                    if (down == 0) {
                        // a flick keeps the page gliding (frame-clock driven, like a native scroll view); a pull past the end never flings
                        if (ev.type == PointerEventType.Release && moved && !multi && !guarded && vm.overscroll == 0f) {
                            ev.changes.forEach { tracker.addPointerInputChange(it) }
                            val v = tracker.calculateVelocity()
                            val start = Offset(v.x, v.y)
                            if (start.getDistance() > FLING_MIN_SPEED) flingJob = scope.launch {
                                var vel = start
                                var last = withFrameNanos { it }
                                while (vel.getDistance() > 60f) {
                                    val t = withFrameNanos { it }
                                    val dt = ((t - last) / 1e9f).coerceAtMost(0.05f); last = t
                                    if (!vm.scrollBy(vel * dt)) break
                                    vel *= exp(-FLING_FRICTION * dt)
                                }
                            }
                        }
                        vm.endGesture()
                    }
                }
                ev.changes.forEach { if (!it.type.isPen()) it.consume() }
            }
        }
    })
}

/** Thin handle on the right edge, visible while the document scrolls (and for a moment after); the finger layer handles the drag. */
@Composable
private fun PageScrubber(vm: DrawingViewModel) {
    LaunchedEffect(Unit) { snapshotFlow { vm.pan.y }.collectLatest { vm.scrubOn = vm.scrubbable; delay(1400); vm.scrubOn = false } }
    val a by androidx.compose.animation.core.animateFloatAsState(if (vm.scrubOn) 1f else 0f, androidx.compose.animation.core.tween(180), label = "scrub")
    if (a <= 0.01f) return
    val accent = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) {
        val w = 12f; val x = size.width - 22f - w
        drawRoundRect(accent.copy(alpha = 0.75f * a), Offset(x, vm.thumbTop()), Size(w, vm.thumbHeight()), androidx.compose.ui.geometry.CornerRadius(w / 2))
    }
}
