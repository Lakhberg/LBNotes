package dev.lakhberg.inkpad

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Proportions measured from Notewise's toolbar on this screen: pills ~48 dp tall, buttons 40 dp, icons 22 dp.
internal val PillBg = Color(0xFF25282D)
internal val PillSelected = Color(0xFF2F5E94)
private val Dim = Color(0x66FFFFFF)
private val Accent = Color(0xFF6FA8FF)
private val BTN = 40.dp
private val ICON = 22.dp

@Composable
fun Pill(modifier: Modifier = Modifier, arrangement: Arrangement.Horizontal = Arrangement.Start, content: @Composable RowScope.() -> Unit) = Row(
    modifier.shadow(6.dp, RoundedCornerShape(26.dp)).background(PillBg.copy(alpha = 0.96f), RoundedCornerShape(26.dp)).padding(horizontal = 4.dp, vertical = 4.dp),
    horizontalArrangement = arrangement, verticalAlignment = Alignment.CenterVertically, content = content)

/** 40 dp touch target, 22 dp icon. */
@Composable
fun IconBtn(kind: IconKind, selected: Boolean = false, enabled: Boolean = true, label: String = kind.name, tint: Color? = null, onClick: () -> Unit) = Box(
    Modifier.size(BTN).clip(RoundedCornerShape(8.dp)).background(if (selected) PillSelected else Color.Transparent)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
    Alignment.Center) { ToolIcon(kind, tint ?: if (enabled) Color.White else Dim, Modifier.size(ICON)) }

@Composable private fun Divider() = Box(Modifier.padding(horizontal = 3.dp).width(1.dp).height(22.dp).background(Dim))

@Composable
private fun Swatch(c: Color, selected: Boolean, label: String, onTap: () -> Unit, onLong: () -> Unit) = Column(
    Modifier.size(width = 34.dp, height = BTN).semantics { contentDescription = label }.pointerInput(Unit) { detectTapGestures(onTap = { onTap() }, onLongPress = { onLong() }) },
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
    Box(Modifier.size(24.dp).background(c, RoundedCornerShape(5.dp)).border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(5.dp)))
    Box(Modifier.padding(top = 2.dp).size(4.dp).background(if (selected) Accent else Color.Transparent, CircleShape))
}

/** Round dot as wide as the pen is thick (scaled up so 2 / 5 / 9 stay clearly different); the chosen size has an accent ring. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun SizeChip(size: Float, selected: Boolean, label: String, onEdit: () -> Unit, onTap: () -> Unit) = Box(
    Modifier.size(width = 34.dp, height = BTN).clip(RoundedCornerShape(8.dp)).semantics { contentDescription = label }
        .androidx_combined(onTap = { if (selected) onEdit() else onTap() }, onLong = { onTap(); onEdit() }), Alignment.Center) {
    Box(Modifier.size(28.dp).border(if (selected) 2.dp else 0.dp, if (selected) Accent else Color.Transparent, RoundedCornerShape(6.dp)), Alignment.Center) {
        Box(Modifier.size((3f + size * 0.7f).coerceIn(4f, 22f).dp).background(Color.White.copy(alpha = if (selected) 1f else 0.6f), CircleShape))
    }
}

class ExportActions(val pdf: () -> Unit, val share: () -> Unit, val png: () -> Unit)

/**
 * The docked top bar, one slim row: back, pages | tabs (from 2 notebooks) | undo, redo | tools | colour + options | menu.
 * Tap the selected tool (or the options button) to drop the options card below the dock. The dock stays put; the tab under it hides it
 * (it slides up and leaves a small handle; tap the handle to slide it back).
 * Only a graphics layer moves, never the editor's size (the ink view is front-buffered).
 */
@Composable
fun EditorChrome(
    vm: DrawingViewModel,
    onHome: () -> Unit, onPages: () -> Unit, onPickColor: (Int) -> Unit, onPressure: () -> Unit,
    onPaper: () -> Unit, onClear: () -> Unit, exports: ExportActions, modifier: Modifier = Modifier,
) {
    val shown by androidx.compose.animation.core.animateFloatAsState(if (vm.barShown) 1f else 0f,
        if (vm.barShown) androidx.compose.animation.core.spring(dampingRatio = 0.78f, stiffness = 420f) else androidx.compose.animation.core.tween(150, easing = androidx.compose.animation.core.FastOutLinearInEasing), label = "dock")
    val lasso = vm.mode == Mode.Lasso && vm.selection.isNotEmpty()
    val optionsVisible = vm.barShown && (vm.optionsOpen || lasso)
    Box(modifier.fillMaxWidth()) {
        val tabsH = if (vm.tabs.size >= 2) 44.dp else 0.dp
        // the peek handle: there while the dock is away, just under the (always visible) tabs
        val peek = (1f - shown).coerceIn(0f, 1f)
        if (peek > 0.01f) Box(Modifier.align(Alignment.TopCenter).padding(top = tabsH).fillMaxWidth().height(30.dp).graphicsLayer { alpha = peek }
            .background(PillBg).semantics { contentDescription = "Show toolbar" }
            .pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (e.type == PointerEventType.Enter && e.changes.any { it.type == PointerType.Stylus || it.type == PointerType.Mouse }) { vm.barShown = true } } } }
            .clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) { vm.barShown = true }, Alignment.Center) {
            ToolIcon(IconKind.ChevronDown, Color.White, Modifier.size(24.dp))
        }
        if (shown > 0.001f) Column(Modifier.fillMaxWidth().padding(top = tabsH)
            .graphicsLayer { translationY = -size.height * (1f - shown); alpha = (shown * 1.6f).coerceAtMost(1f) }, horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.fillMaxWidth().shadow(8.dp, androidx.compose.ui.graphics.RectangleShape)
                .background(PillBg, androidx.compose.ui.graphics.RectangleShape)
                .onGloballyPositioned { vm.topInset = it.boundsInWindow().bottom }.padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(IconKind.Back, label = "Notebooks", onClick = onHome); IconBtn(IconKind.Grid, label = "Pages", onClick = onPages)
                    Spacer(Modifier.weight(1f))
                    IconBtn(IconKind.Undo, enabled = vm.canUndo, onClick = vm::undo)
                    IconBtn(IconKind.Redo, enabled = vm.canRedo, onClick = vm::redo)
                    Spacer(Modifier.width(14.dp))
                    fun pick(on: Boolean, go: () -> Unit) { if (on) vm.optionsOpen = !vm.optionsOpen else go() }
                    val pen = vm.mode == Mode.Draw && vm.tool.base == Tool.Pen
                    IconBtn(penIcon(vm.penStyle), pen, label = vm.penStyle.label) { pick(pen) { vm.selectTool(vm.penStyle) } }
                    val hi = vm.mode == Mode.Draw && vm.tool == Tool.Highlighter
                    IconBtn(IconKind.Highlighter, hi, label = "Highlighter") { pick(hi) { vm.selectTool(Tool.Highlighter) } }
                    val mk = vm.mode == Mode.Draw && vm.tool == Tool.Marker
                    IconBtn(IconKind.Marker, mk, label = "Marker") { pick(mk) { vm.selectTool(Tool.Marker) } }
                    IconBtn(IconKind.Eraser, vm.mode == Mode.Erase, label = "Eraser") { pick(vm.mode == Mode.Erase) { vm.switchMode(Mode.Erase) } }
                    IconBtn(IconKind.Lasso, vm.mode == Mode.Lasso, label = "Lasso") { pick(vm.mode == Mode.Lasso) { vm.switchMode(Mode.Lasso) } }
                    IconBtn(IconKind.Shapes, vm.mode == Mode.Shape, label = "Shapes") { pick(vm.mode == Mode.Shape) { vm.switchMode(Mode.Shape); vm.optionsOpen = true } }
                    Spacer(Modifier.width(10.dp))
                    // colour dot + chevron: opens / closes the options card
                    Row(Modifier.height(40.dp).clip(RoundedCornerShape(8.dp)).background(if (vm.optionsOpen) PillSelected else Color(0xFF383C43)).semantics { contentDescription = "Tool options" }
                        .clickable { vm.optionsOpen = !vm.optionsOpen }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (vm.mode == Mode.Draw || vm.mode == Mode.Shape) { Box(Modifier.size(20.dp).background(vm.slotColors[vm.colorIdx], RoundedCornerShape(4.dp)).border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(4.dp))); Spacer(Modifier.width(6.dp)) }
                        Box(Modifier.graphicsLayer { rotationZ = if (vm.optionsOpen) 180f else 0f }) { ToolIcon(IconKind.ChevronDown, Color.White, Modifier.size(18.dp)) }
                    }
                    Spacer(Modifier.weight(1f))
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        IconBtn(IconKind.More, label = "More") { menu = true }
                        DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(20.dp)) {
                            InkMenuItem(IconKind.Paper, "Paper & colour") { menu = false; onPaper() }
                            InkMenuItem(IconKind.Add, "Add page") { menu = false; vm.addPage() }
                            InkMenuItem(IconKind.Trash, "Remove blank pages at the end") { menu = false; val n = vm.trimBlankPages(); vm.toast = if (n == 0) "No blank pages at the end" else "$n blank page(s) moved to Recently deleted" }
                            InkMenuItem(IconKind.Notebook, "Switch notebook") { menu = false; vm.switcherOpen = true }
                            InkMenuItem(IconKind.Settings, "Settings") { menu = false; vm.openSettings() }
                            InkMenuItem(IconKind.Export, "Export notebook as PDF") { menu = false; exports.pdf() }
                            InkMenuItem(IconKind.Share, "Share notebook (PDF)") { menu = false; exports.share() }
                            InkMenuItem(IconKind.Image, "Export this page as PNG") { menu = false; exports.png() }
                            InkMenuItem(IconKind.Eraser, "Clear this page", danger = true, enabled = vm.strokes.isNotEmpty()) { menu = false; onClear() }
                        }
                    }
                }
            }
            Box(Modifier.width(96.dp).height(28.dp).background(PillBg, RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp)).semantics { contentDescription = "Hide toolbar" }
                .clickable { vm.optionsOpen = false; vm.barShown = false }, Alignment.Center) { ToolIcon(IconKind.ChevronUp, Color.White, Modifier.size(22.dp)) }
            androidx.compose.animation.AnimatedVisibility(optionsVisible, enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(140)) + androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(0.8f, 500f), initialScale = 0.92f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)),
                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(100)) + androidx.compose.animation.scaleOut(targetScale = 0.95f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f))) {
                Row(Modifier.padding(top = 8.dp).shadow(8.dp, RoundedCornerShape(8.dp)).background(PillBg, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp).animateContentSize(),
                    verticalAlignment = Alignment.CenterVertically) { OptionsRow(vm, onPickColor, onPressure) }
            }
        }
        if (tabsH > 0.dp) Box(Modifier.fillMaxWidth().height(tabsH).background(PillBg).padding(horizontal = 10.dp), Alignment.CenterStart) { TabStrip(vm) }
    }
}

private fun currentToolIcon(vm: DrawingViewModel) = when {
    vm.mode == Mode.Erase -> IconKind.Eraser
    vm.mode == Mode.Lasso -> IconKind.Lasso
    vm.mode == Mode.Shape -> IconKind.Shapes
    vm.tool == Tool.Highlighter -> IconKind.Highlighter
    vm.tool == Tool.Marker -> IconKind.Marker
    else -> penIcon(vm.tool)
}

private fun penIcon(t: Tool) = when (t) { Tool.Ball -> IconKind.Ball; Tool.Fountain -> IconKind.Fountain; else -> IconKind.Pen }
private fun shapeIcon(k: ShapeKind) = when (k) { ShapeKind.Line -> IconKind.ShapeLine; ShapeKind.Arrow -> IconKind.ShapeArrow; ShapeKind.Rect -> IconKind.ShapeRect; ShapeKind.Ellipse -> IconKind.ShapeEllipse; ShapeKind.Triangle -> IconKind.ShapeTriangle }
private fun lineIcon(s: LineStyle) = when (s) { LineStyle.Solid -> IconKind.LineSolid; LineStyle.Dashed -> IconKind.Dashed; LineStyle.DashDot -> IconKind.DashDot }

@Composable
private fun OptionsRow(vm: DrawingViewModel, onPickColor: (Int) -> Unit, onPressure: () -> Unit) {
    when (vm.mode) {
        Mode.Erase -> {
            IconBtn(if (vm.eraserPartial) IconKind.EraseCut else IconKind.EraseStroke, selected = true, label = if (vm.eraserPartial) "Partial eraser (tap for stroke eraser)" else "Stroke eraser (tap for partial eraser)") { vm.toggleEraserPartial() }
            IconBtn(when (vm.eraserTarget) { EraseTarget.All -> IconKind.Layers; EraseTarget.Ink -> IconKind.Pen; EraseTarget.Highlighter -> IconKind.Highlighter }, label = "Erases: ${vm.eraserTarget.label} (tap to change)") { vm.cycleEraserTarget() }
            Divider()
            vm.eraserSizes.forEachIndexed { i, s ->
                Box(Modifier.size(BTN).clip(RoundedCornerShape(8.dp)).semantics { contentDescription = "Eraser size ${i + 1}" }.clickable { vm.selectEraserSize(i) }, Alignment.Center) {
                    Box(Modifier.size((8 + s / 4f).dp).border(if (i == vm.eraserIdx) 3.dp else 1.5.dp, if (i == vm.eraserIdx) Accent else Dim, CircleShape))
                }
            }
        }
        Mode.Lasso -> {
            if (vm.selection.isEmpty()) {
                Text("Draw a loop around strokes to select them", Modifier.padding(horizontal = 10.dp, vertical = 10.dp), color = Color.White, fontSize = 13.sp)
                if (vm.hasClip) IconBtn(IconKind.Paste, label = "Paste here", onClick = vm::pasteHere)
            }
            else {
                Text("${vm.selection.size} selected", Modifier.padding(horizontal = 10.dp), color = Color.White, fontSize = 13.sp)
                IconBtn(IconKind.Rotate, label = "Rotate 90°", onClick = vm::rotateSelection)
                IconBtn(IconKind.Copy, label = "Copy", onClick = vm::copySelection)
                if (vm.hasClip) IconBtn(IconKind.Paste, label = "Paste here", onClick = vm::pasteHere)
                IconBtn(IconKind.Trash, label = "Delete selection", onClick = vm::deleteSelection)
                IconBtn(IconKind.Close, label = "Deselect") { vm.clearSelection() }
            }
        }
        Mode.Shape -> Column(horizontalAlignment = Alignment.CenterHorizontally) { // two rows: one would not fit a portrait screen
            Row(verticalAlignment = Alignment.CenterVertically) {
                ShapeKind.entries.forEach { k -> IconBtn(shapeIcon(k), k == vm.shapeKind, label = k.label) { vm.chooseShapeKind(k) } }
                Divider()
                AngleToggle(vm)
                IconBtn(IconKind.EqualSides, label = "Equal sides: ${if (vm.equalSides) "on" else "off"}", tint = if (vm.equalSides) Accent else Dim) { vm.toggleEqualSides() }
                if (vm.tool.base == Tool.Pen) IconBtn(lineIcon(vm.lineStyle), label = "Line: ${vm.lineStyle.label}", tint = if (vm.lineStyle == LineStyle.Solid) Dim else Accent, onClick = vm::cycleLineStyle)
                Divider(); IconBtn(IconKind.Trash, enabled = vm.shapeSel != null, label = "Delete shape", onClick = vm::deleteShape) // always there: the row must not shift
            }
            Row(verticalAlignment = Alignment.CenterVertically) { StyleControls(vm, onPickColor) }
        }
        Mode.Draw -> {
            if (vm.tool.base == Tool.Pen) {
                IconBtn(penIcon(vm.tool), label = "Pen type: ${vm.tool.label}", onClick = vm::cyclePenType)
                IconBtn(lineIcon(vm.lineStyle), label = "Line: ${vm.lineStyle.label}", tint = if (vm.lineStyle == LineStyle.Solid) Dim else Accent, onClick = vm::cycleLineStyle)
                Divider()
                IconBtn(IconKind.Settings, label = "Pen settings: pressure and gestures", onClick = onPressure); Divider()
            }
            StyleControls(vm, onPickColor)
            Divider()
            // icon only (tinted by state); the mode is shown as a toast when tapped
            IconBtn(when (vm.snap) { Snap.Off -> IconKind.ShapesOff; Snap.Hold -> IconKind.ShapesHold; Snap.Always -> IconKind.ShapesAlways }, label = "Shape snap: ${vm.snap.label}", tint = if (vm.snap == Snap.Off) Dim else Accent) { vm.cycleSnap(); vm.toast = vm.snap.hint }
            if (vm.snap != Snap.Off) AngleToggle(vm)
        }
    }
}

@Composable
private fun AngleToggle(vm: DrawingViewModel) = IconBtn(IconKind.AngleSnap, label = "Angle snap: ${if (vm.angleSnap) "on" else "off"}", tint = if (vm.angleSnap) Accent else Dim) { vm.toggleAngleSnap() }

/** Thickness presets, highlighter opacity and colours of the current tool: shared by writing and the shape tool. */
@Composable
private fun StyleControls(vm: DrawingViewModel, onPickColor: (Int) -> Unit) {
    var edit by remember { mutableStateOf<String?>(null) } // "size" or "alpha": which preset is being edited
    vm.sizePresets.forEachIndexed { i, v -> SizeChip(v, i == vm.sizeIdx, "Size ${i + 1}", { edit = "size" }) { vm.selectSize(i) } }
    if (vm.tool.base == Tool.Highlighter) {
        Divider()
        vm.hlAlphas.forEachIndexed { i, a -> AlphaChip(vm.slotColors[vm.colorIdx], a, i == vm.hlAlphaIdx, "Opacity ${i + 1}", { edit = "alpha" }) { vm.selectHlAlpha(i) } }
    }
    if (edit == "size") PresetDialog("Thickness (preset ${vm.sizeIdx + 1})", vm.penSize, 1f..40f, { vm.setPresetSize(it) }, { vm.restyle(size = vm.penSize); edit = null }) { v ->
        Box(Modifier.height(44.dp).fillMaxWidth(), Alignment.Center) { Box(Modifier.fillMaxWidth().height(v.coerceIn(1f, 40f).dp).background(vm.slotColors[vm.colorIdx].copy(alpha = if (vm.tool.base == Tool.Highlighter) vm.hlAlpha else 1f), CircleShape)) }
    }
    if (edit == "alpha") PresetDialog("Opacity (preset ${vm.hlAlphaIdx + 1})", vm.hlAlpha, 0.1f..0.9f, { vm.setHlAlpha(it) }, { vm.restyle(alpha = vm.hlAlpha); edit = null }) { v ->
        Box(Modifier.height(44.dp).fillMaxWidth().background(Color.White, RoundedCornerShape(8.dp)), Alignment.Center) { Box(Modifier.fillMaxWidth(0.9f).height(24.dp).background(vm.slotColors[vm.colorIdx].copy(alpha = v), RoundedCornerShape(4.dp))) }
    }
    Divider()
    vm.slotColors.forEachIndexed { i, c -> Swatch(c, i == vm.colorIdx, "Colour ${i + 1}", { vm.selectColor(i) }, { vm.selectColor(i); onPickColor(i) }) }
    IconBtn(IconKind.Plus, label = "Custom colour") { onPickColor(vm.colorIdx) }
}

/** Bottom-left pill: current page / total (tap for the page grid) and zoom (tap to reset). Paging is the up/down pair at the right. */
@Composable
fun PageZoomPill(vm: DrawingViewModel, onPages: () -> Unit, modifier: Modifier = Modifier) = Pill(modifier) {
    Text("${vm.pageIdx + 1} / ${vm.pageCount}", Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onPages).padding(horizontal = 12.dp, vertical = 10.dp), color = Color.White, fontSize = 14.sp)
    Divider()
    val pct by remember { derivedStateOf { (vm.zoom * 100).toInt() } } // recompose only when the number changes, not on every zoom frame
    Text("$pct%", Modifier.clip(RoundedCornerShape(20.dp)).clickable { vm.resetView() }.padding(horizontal = 12.dp, vertical = 10.dp), color = Color.White, fontSize = 14.sp)
}

/** Previous / next page buttons, docked bottom-right. */
@Composable
fun PageArrows(vm: DrawingViewModel, modifier: Modifier = Modifier) = Column(
    modifier.shadow(6.dp, RoundedCornerShape(26.dp)).background(PillBg.copy(alpha = 0.96f), RoundedCornerShape(26.dp)).padding(4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    IconBtn(IconKind.ChevronUp, enabled = vm.pageIdx > 0, label = "Previous page") { vm.goToAnimated(vm.pageIdx - 1) }
    IconBtn(IconKind.ChevronDown, enabled = vm.pageIdx < vm.pageCount - 1, label = "Next page") { vm.goToAnimated(vm.pageIdx + 1) }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Modifier.androidx_combined(onTap: () -> Unit, onLong: () -> Unit) = this.combinedClickable(onClick = onTap, onLongClick = onLong)

/** Highlighter opacity preset: the current colour at that opacity on a light backing; accent ring when chosen. Tap the chosen one (or long-press any) to edit it. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AlphaChip(color: Color, alpha: Float, selected: Boolean, label: String, onEdit: () -> Unit, onTap: () -> Unit) = Box(
    Modifier.size(width = 34.dp, height = BTN).clip(RoundedCornerShape(8.dp)).semantics { contentDescription = label }
        .combinedClickable(onClick = { if (selected) onEdit() else onTap() }, onLongClick = { onTap(); onEdit() }), Alignment.Center) {
    Box(Modifier.size(28.dp).border(if (selected) 2.dp else 0.dp, if (selected) Accent else Color.Transparent, RoundedCornerShape(6.dp)), Alignment.Center) {
        Box(Modifier.size(20.dp).background(Color(0xFFF2EFE6), CircleShape).background(color.copy(alpha = alpha), CircleShape))
    }
}

/** Slider dialog that edits one preset live. [preview] draws the current value. */
@Composable
private fun PresetDialog(title: String, value: Float, range: ClosedFloatingPointRange<Float>, onValue: (Float) -> Unit, onDone: () -> Unit, preview: @Composable (Float) -> Unit) {
    InkDialog(onDismissRequest = onDone, confirmButton = { DialogButton("Done", BtnKind.Primary, onClick = onDone) }, title = { Text(title) }, text = {
        Column {
            preview(value)
            androidx.compose.material3.Slider(value, onValue, valueRange = range)
        }
    })
}
