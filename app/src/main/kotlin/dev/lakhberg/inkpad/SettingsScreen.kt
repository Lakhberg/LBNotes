package dev.lakhberg.inkpad

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Segmented control of icons (or short labels); the selected one is filled. */
@Composable
fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, icon: ((T) -> IconKind)? = null, onPick: (T) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.clip(RoundedCornerShape(22.dp)).background(c.surfaceVariant).padding(3.dp)) {
        options.forEach { o ->
            val on = o == selected
            Box(Modifier.height(38.dp).clip(RoundedCornerShape(19.dp)).background(if (on) c.primary else Color.Transparent).clickable { onPick(o) }.padding(horizontal = 14.dp)
                .semantics { contentDescription = label(o) }, Alignment.Center) {
                if (icon != null) ToolIcon(icon(o), if (on) c.onPrimary else c.onSurfaceVariant, Modifier.size(22.dp))
                else Text(label(o), color = if (on) c.onPrimary else c.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    Text(title.uppercase(), Modifier.padding(start = 8.dp, top = 22.dp, bottom = 8.dp), color = c.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).border(1.dp, c.outline.copy(alpha = 0.35f), RoundedCornerShape(24.dp)).padding(horizontal = 18.dp, vertical = 8.dp)) { content() }
}

@Composable
private fun SettingRow(icon: IconKind, label: String, hint: String? = null, trailing: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        ToolIcon(icon, c.onSurfaceVariant, Modifier.size(24.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(label, color = c.onSurface, fontSize = 16.sp)
            if (hint != null) Text(hint, color = c.onSurfaceVariant, fontSize = 12.sp)
        }
        trailing()
    }
}

/** One page for everything that is a preference: theme, new-page defaults, pen, eraser, sorting, backup. */
@Composable
fun SettingsScreen(vm: DrawingViewModel, gestures: GestureMap, onBackup: () -> Unit, onRestore: () -> Unit) {
    val c = MaterialTheme.colorScheme
    BackHandler { vm.closeSettings() }
    Column(Modifier.fillMaxWidth().statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            HomeIconBtn(IconKind.Back, "Back") { vm.closeSettings() }
            Text("Settings", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 40.dp)) {
            Section("Appearance") {
                SettingRow(IconKind.Sun, "Theme") { Segmented(listOf(false, true), vm.dark, { if (it) "Dark" else "Light" }, { if (it) IconKind.Moon else IconKind.Sun }) { if (it != vm.dark) vm.toggleDark() } }
                SettingRow(IconKind.Paper, "Page colour for new notebooks") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PageBg.entries.forEach { b -> Box(Modifier.size(34.dp).background(Color(b.argb), CircleShape).border(if (vm.defBg == b) 3.dp else 1.dp, if (vm.defBg == b) c.primary else c.outline, CircleShape)
                            .clickable { vm.setDefaults(vm.defPaper, b) }.semantics { contentDescription = b.label }) }
                    }
                }
                SettingRow(IconKind.Grid, "Paper for new notebooks") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Template.entries.forEach { t ->
                            Canvas(Modifier.size(width = 44.dp, height = 56.dp).clip(RoundedCornerShape(8.dp)).border(if (vm.defPaper == t) 3.dp else 1.dp, if (vm.defPaper == t) c.primary else c.outline, RoundedCornerShape(8.dp))
                                .clickable { vm.setDefaults(t, vm.defBg) }.semantics { contentDescription = t.label }) {
                                drawRect(Color(vm.defBg.argb)); val sc = size.width / 400f
                                withTransform({ scale(sc, sc, Offset.Zero) }) { t.draw(this, 0f, PAPER_ORIGIN_Y - 64f, 400f, size.height / sc + PAPER_ORIGIN_Y, 1f / sc, vm.defBg.line) }
                            }
                        }
                    }
                }
                SettingRow(IconKind.Grid, "Paper density for new notebooks", "Fewer lines, dots and bigger boxes on the left") {
                    androidx.compose.material3.Slider(vm.defLevel, { vm.setDefaults(vm.defPaper, vm.defBg, Math.round(it * 20) / 20f) }, Modifier.widthIn(max = 220.dp).semantics { contentDescription = "Paper density" })
                }
            }
            Section("Pen") {
                SettingRow(IconKind.Shapes, "Shape snap", "Hold = keep the pen still at the end of a stroke, then drag to adjust. Always = any stroke that looks like a shape.") { Segmented(Snap.entries, vm.snap, { it.label }, { when (it) { Snap.Off -> IconKind.ShapesOff; Snap.Hold -> IconKind.ShapesHold; Snap.Always -> IconKind.ShapesAlways } }) { while (vm.snap != it) vm.cycleSnap() } }
                SettingRow(IconKind.Curve, "Smoothing", "Evens out a shaky hand when the stroke ends") { Segmented(listOf(0, 1, 2), vm.smoothing, { listOf("Off", "Low", "High")[it] }) { vm.chooseSmoothing(it) } }
                PenSettingsBody(vm, gestures)
            }
            Section("Eraser") {
                SettingRow(IconKind.Eraser, "Mode") { Segmented(listOf(false, true), vm.eraserPartial, { if (it) "Partial" else "Stroke" }, { if (it) IconKind.EraseCut else IconKind.EraseStroke }) { if (it != vm.eraserPartial) vm.toggleEraserPartial() } }
                SettingRow(IconKind.Layers, "Erases") { Segmented(EraseTarget.entries, vm.eraserTarget, { it.label }, { when (it) { EraseTarget.All -> IconKind.Layers; EraseTarget.Ink -> IconKind.Pen; EraseTarget.Highlighter -> IconKind.Highlighter } }) { while (vm.eraserTarget != it) vm.cycleEraserTarget() } }
                SettingRow(IconKind.Eraser, "Size") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        vm.eraserSizes.forEachIndexed { i, s -> Box(Modifier.size((10 + s / 4f).dp).border(if (i == vm.eraserIdx) 3.dp else 1.5.dp, if (i == vm.eraserIdx) c.primary else c.outline, CircleShape).clip(CircleShape).clickable { vm.selectEraserSize(i) }.semantics { contentDescription = "Eraser size ${i + 1}" }) }
                    }
                }
            }
            Section("Notebooks") {
                SettingRow(IconKind.Notebook, "Sort by") { Segmented(listOf(true, false), vm.sortModified, { if (it) "Modified" else "Created" }) { vm.chooseSortModified(it); vm.refreshHome() } }
            }
            Section("Backup") {
                SettingRow(IconKind.Export, "Back up all notebooks", "Saves a zip you can keep anywhere") { HomeIconBtn(IconKind.ChevronRight, "Back up", onClick = onBackup) }
                SettingRow(IconKind.Restore, "Restore from a backup", "Existing notebooks are never overwritten") { HomeIconBtn(IconKind.ChevronRight, "Restore", onClick = onRestore) }
                Text("Empty folders are not part of a backup; every notebook keeps its own folder and tags.", Modifier.padding(bottom = 8.dp), color = c.onSurfaceVariant, fontSize = 12.sp)
            }
            Section("About") {
                SettingRow(IconKind.Trash, "Trash", "Deleted notebooks and pages are kept for 30 days") {}
                SettingRow(IconKind.Notebook, "LBNotes", "Notebooks live in the app's private storage") {}
            }
        }
    }
}
