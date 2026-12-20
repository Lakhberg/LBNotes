package dev.lakhberg.inkpad

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private sealed interface Ask {
    object New : Ask
    object NewFolder : Ask
    object NewTag : Ask
    data class Rename(val nb: NotebookMeta) : Ask
    data class MoveTo(val nb: NotebookMeta) : Ask
    data class Tags(val nb: NotebookMeta) : Ask
    data class Delete(val nb: NotebookMeta) : Ask
    data class RenameFolder(val name: String) : Ask
    data class DeleteFolder(val name: String) : Ask
    data class RenameTag(val name: String) : Ask
    data class DeleteTag(val name: String) : Ask
}

/** Round icon button for screens that follow the theme (the editor's pills use [IconBtn] instead). */
@Composable
fun HomeIconBtn(kind: IconKind, label: String, tint: Color = MaterialTheme.colorScheme.onBackground, badge: Int = 0, selected: Boolean = false, onClick: () -> Unit) = Box(
    Modifier.size(44.dp).clip(CircleShape).background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
        .clickable(onClick = onClick).semantics { contentDescription = label }, Alignment.Center) {
    ToolIcon(kind, if (selected) MaterialTheme.colorScheme.primary else tint, Modifier.size(24.dp))
    if (badge > 0) Text("$badge", Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 3.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 5.dp),
        color = MaterialTheme.colorScheme.onPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Chip(label: String, selected: Boolean, icon: IconKind? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(if (selected) c.primary else c.surfaceVariant)
        .combinedClickable(onLongClick = onLong, onClick = onClick).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { ToolIcon(icon, if (selected) c.onPrimary else c.onSurfaceVariant, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
        Text(label, color = if (selected) c.onPrimary else c.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** Notebook list: search, folder chips, tag filter, cards, a "+" button. Settings and the trash are one tap away. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class, ExperimentalAnimationApi::class)
@Composable
fun HomeScreen(vm: DrawingViewModel, gridState: LazyGridState, onImportPdf: () -> Unit) {
    var folder by remember { mutableStateOf<String?>(null) } // null = all
    var tagsOn by remember { mutableStateOf(setOf<String>()) }
    var query by remember { mutableStateOf<String?>(null) }  // null = not searching
    var ask by remember { mutableStateOf<Ask?>(null) }
    var inTrash by remember { mutableStateOf(false) }
    var fab by remember { mutableStateOf(false) }
    var tagMenu by remember { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    val q = query?.trim()?.lowercase().orEmpty()
    val shown = vm.notebooks.filter { nb ->
        (folder == null || nb.folder == folder) && tagsOn.all { it in nb.tags } &&
            (q.isEmpty() || nb.title.lowercase().contains(q) || nb.folder.lowercase().contains(q) || nb.tags.any { it.lowercase().contains(q) })
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 8.dp)) {
            if (inTrash) { TrashView(vm) { inTrash = false }; return@Column }
            // top bar: title or search field, then icon actions
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(query != null, Modifier.weight(1f), transitionSpec = { (fadeIn() + slideInVertically { it / 6 }) togetherWith fadeOut() }, label = "search") { searching ->
                    if (searching) {
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        Row(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(22.dp)).background(c.surfaceVariant).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            ToolIcon(IconKind.Search, c.onSurfaceVariant, Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
                            Box(Modifier.weight(1f)) {
                                if (query.isNullOrEmpty()) Text("Search titles, folders and tags", color = c.onSurfaceVariant, fontSize = 15.sp)
                                BasicTextField(query ?: "", { query = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                                    textStyle = androidx.compose.ui.text.TextStyle(color = c.onSurface, fontSize = 16.sp), cursorBrush = SolidColor(c.primary))
                            }
                            HomeIconBtn(IconKind.Close, "Close search") { query = null }
                        }
                    } else Text("Notebooks", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                }
                if (query == null) {
                    HomeIconBtn(IconKind.Search, "Search") { query = "" }
                    HomeIconBtn(IconKind.Pen, "Back to writing") { vm.screen = Screen.Editor }
                    HomeIconBtn(IconKind.Trash, "Trash", badge = vm.trash.size) { vm.refreshTrash(); inTrash = true }
                    HomeIconBtn(IconKind.Settings, "Settings") { vm.openSettings() }
                }
            }
            // folders + tags
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { Chip("All", folder == null) { folder = null } }
                    rowItems(vm.folders) { f -> Chip(f, folder == f, IconKind.Folder, onLong = { ask = Ask.RenameFolder(f) }) { folder = if (folder == f) null else f } }
                    item { Chip("", false, IconKind.Add) { ask = Ask.NewFolder } }
                    rowItems(tagsOn.toList()) { t -> Chip(t, true, IconKind.Tag) { tagsOn = tagsOn - t } }
                }
                Box {
                    HomeIconBtn(IconKind.Tag, "Tags", selected = tagsOn.isNotEmpty()) { tagMenu = true }
                    DropdownMenu(tagMenu, { tagMenu = false }, shape = RoundedCornerShape(20.dp)) {
                        Row(Modifier.width(240.dp).padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Tags", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            HomeIconBtn(IconKind.Add, "New tag") { tagMenu = false; ask = Ask.NewTag }
                        }
                        if (vm.allTags.isEmpty()) Column(Modifier.width(240.dp).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            ToolIcon(IconKind.Tag, c.onSurfaceVariant, Modifier.size(28.dp)); Text("No tags yet", Modifier.padding(top = 6.dp), color = c.onSurfaceVariant, fontSize = 13.sp)
                        }
                        vm.allTags.forEach { t ->
                            val on = t in tagsOn
                            Row(Modifier.width(240.dp).combinedClickable(onLongClick = { tagMenu = false; ask = Ask.RenameTag(t) }) { tagsOn = if (on) tagsOn - t else tagsOn + t }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(20.dp), Alignment.Center) { if (on) ToolIcon(IconKind.Check, c.primary, Modifier.size(20.dp)) }
                                Text(t, Modifier.padding(start = 10.dp).weight(1f), color = if (on) c.primary else c.onSurface)
                                Box(Modifier.size(32.dp).clip(CircleShape).clickable { tagMenu = false; ask = Ask.DeleteTag(t) }, Alignment.Center) { ToolIcon(IconKind.Trash, c.onSurfaceVariant, Modifier.size(18.dp)) }
                            }
                        }
                    }
                }
            }
            if (shown.isEmpty()) Column(Modifier.fillMaxWidth().padding(top = 80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                ToolIcon(IconKind.Notebook, c.onSurfaceVariant, Modifier.size(48.dp))
                Text(if (vm.notebooks.isEmpty()) "No notebooks yet" else "Nothing matches", Modifier.padding(top = 12.dp), color = c.onSurfaceVariant)
            }
            LazyVerticalGrid(GridCells.Adaptive(200.dp), state = gridState, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 120.dp)) {
                items(shown, key = { it.id }) { nb -> NotebookCard(vm, nb, Modifier.animateItem()) { ask = it } }
            }
        }

        // "+" with a small menu card that grows out of it
        if (!inTrash && query == null) {
            val scrim = Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { fab = false }
            if (fab) Box(scrim)
            Column(Modifier.align(Alignment.BottomEnd).padding(24.dp), horizontalAlignment = Alignment.End) {
                AnimatedVisibility(fab, enter = scaleIn(spring(0.8f, 500f), transformOrigin = TransformOrigin(1f, 1f)) + fadeIn(), exit = scaleOut(transformOrigin = TransformOrigin(1f, 1f)) + fadeOut()) {
                    Column(Modifier.padding(bottom = 12.dp).width(240.dp).shadow(12.dp, RoundedCornerShape(22.dp)).background(c.surfaceContainerHigh, RoundedCornerShape(22.dp)).border(1.dp, c.outline.copy(alpha = 0.5f), RoundedCornerShape(22.dp)).padding(vertical = 8.dp)) {
                        listOf(Triple(IconKind.Notebook, "New notebook") { ask = Ask.New }, Triple(IconKind.Pdf, "Import PDF") { onImportPdf() }, Triple(IconKind.Folder, "New folder") { ask = Ask.NewFolder }).forEach { (icon, label, run) ->
                            Row(Modifier.fillMaxWidth().clickable { fab = false; run() }.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                ToolIcon(icon, c.onSurface, Modifier.size(22.dp)); Text(label, Modifier.padding(start = 14.dp), color = c.onSurface)
                            }
                        }
                    }
                }
                val rot by animateFloatAsState(if (fab) 45f else 0f, spring(0.7f, 400f), label = "fabRot")
                Box(Modifier.size(64.dp).shadow(8.dp, CircleShape).background(c.primary, CircleShape).clip(CircleShape).clickable { fab = !fab }.semantics { contentDescription = "Create" }, Alignment.Center) {
                    ToolIcon(IconKind.Add, c.onPrimary, Modifier.size(30.dp).graphicsLayer { rotationZ = rot })
                }
            }
        }
    }

    vm.error?.let { ConfirmDialog("Something went wrong", it, "OK", { vm.error = null }, { vm.error = null }) }

    when (val a = ask) {
        Ask.New -> TextPrompt("New notebook", "Notebook ${vm.notebooks.size + 1}", "Create", { vm.createNotebook(it.ifEmpty { "Untitled" }, folder ?: ""); ask = null }, { ask = null })
        Ask.NewFolder -> TextPrompt("New folder", "", "Create", { vm.createFolder(it); folder = it.trim().ifEmpty { folder }; ask = null }, { ask = null })
        Ask.NewTag -> TextPrompt("New tag", "", "Create", { val t = it.trim(); if (t.isNotEmpty()) tagsOn = tagsOn + t; ask = null; if (t.isNotEmpty()) vm.toast = "Tag filter \"$t\" on. Assign it from a notebook's ⋯ → Tags." }, { ask = null })
        is Ask.Rename -> TextPrompt("Rename notebook", a.nb.title, "Rename", { vm.renameNotebook(a.nb.id, it.ifEmpty { a.nb.title }); ask = null }, { ask = null })
        is Ask.MoveTo -> FolderSheet(vm, a.nb, { ask = null })
        is Ask.Tags -> TagSheet(vm, a.nb) { ask = null }
        is Ask.RenameFolder -> TextPrompt("Rename folder", a.name, "Rename", { vm.renameFolder(a.name, it); if (folder == a.name) folder = it.trim().ifEmpty { a.name }; ask = null }, { ask = null }, extra = { Text("Delete folder", Modifier.clickable { ask = Ask.DeleteFolder(a.name) }.padding(8.dp), color = c.error) })
        is Ask.DeleteFolder -> ConfirmDialog("Delete folder \"${a.name}\"?", "Its notebooks are kept and move out of the folder.", "Delete", { vm.deleteFolder(a.name); if (folder == a.name) folder = null; ask = null }, { ask = null })
        is Ask.RenameTag -> TextPrompt("Rename tag", a.name, "Rename", { vm.renameTag(a.name, it); tagsOn = tagsOn.map { t -> if (t == a.name) it.trim().ifEmpty { t } else t }.toSet(); ask = null }, { ask = null })
        is Ask.DeleteTag -> ConfirmDialog("Delete tag \"${a.name}\"?", "It is removed from every notebook. The notebooks stay.", "Delete", { vm.deleteTag(a.name); tagsOn = tagsOn - a.name; ask = null }, { ask = null })
        is Ask.Delete -> ConfirmDialog("Move \"${a.nb.title}\" to Trash?", "${if (a.nb.pages.size == 1) "Its page goes" else "All ${a.nb.pages.size} pages go"} to the Trash. You can restore them for 30 days.", "Move to Trash",
            { vm.deleteNotebook(a.nb.id); ask = null }, { ask = null })
        null -> Unit
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotebookCard(vm: DrawingViewModel, nb: NotebookMeta, modifier: Modifier, ask: (Ask) -> Unit) {
    val c = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(0.6f, 800f), label = "card")
    Column(modifier.graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(RoundedCornerShape(20.dp)).background(c.surface).border(1.dp, c.outline.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
        .clickable(src, null) { vm.openWithAnimation(nb.id) }) {
        Thumb(vm, nb.id, nb.pages.first().id, Modifier.fillMaxWidth().aspectRatio(PAGE_W / PAGE_H).onGloballyPositioned { vm.cardRects[nb.id] = it.boundsInRoot() }, nb.pages.first().bg)
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 6.dp, bottom = 8.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(nb.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, color = c.onSurface)
                Text(pagesLabel(nb.pages.size) + (if (nb.modified > 0) " · ${ago(nb.modified)}" else ""), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1)
                if (nb.folder.isNotEmpty() || nb.tags.isNotEmpty()) FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), maxLines = 1) {
                    if (nb.folder.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) { ToolIcon(IconKind.Folder, c.onSurfaceVariant, Modifier.size(12.dp)); Text(nb.folder, Modifier.padding(start = 2.dp, end = 4.dp), fontSize = 11.sp, color = c.onSurfaceVariant, maxLines = 1) }
                    nb.tags.take(2).forEach { Text(it, Modifier.background(c.primary.copy(alpha = 0.16f), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 1.dp), fontSize = 11.sp, color = c.primary, maxLines = 1) }
                    if (nb.tags.size > 2) Text("+${nb.tags.size - 2}", fontSize = 11.sp, color = c.onSurfaceVariant)
                }
            }
            Box {
                HomeIconBtn(IconKind.More, "More") { menu = true }
                DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(20.dp)) {
                    InkMenuItem(IconKind.Pen, "Rename") { menu = false; ask(Ask.Rename(nb)) }
                    InkMenuItem(IconKind.Folder, "Move to folder") { menu = false; ask(Ask.MoveTo(nb)) }
                    InkMenuItem(IconKind.Tag, "Tags") { menu = false; ask(Ask.Tags(nb)) }
                    InkMenuItem(IconKind.Trash, "Delete", danger = true) { menu = false; ask(Ask.Delete(nb)) }
                }
            }
        }
    }
}

@Composable
private fun FolderSheet(vm: DrawingViewModel, nb: NotebookMeta, onDone: () -> Unit) {
    var newName by remember { mutableStateOf("") }
    val c = MaterialTheme.colorScheme
    InkDialog(onDismissRequest = onDone, title = { Text("Move to folder") }, confirmButton = { DialogButton("Done", BtnKind.Primary, onClick = onDone) }, text = {
        Column {
            (listOf("") + vm.folders).forEach { f ->
                val on = nb.folder == f
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { vm.setFolder(nb.id, f); onDone() }.padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ToolIcon(if (f.isEmpty()) IconKind.Notebook else IconKind.Folder, if (on) c.primary else c.onSurfaceVariant, Modifier.size(22.dp))
                    Text(if (f.isEmpty()) "No folder" else f, Modifier.padding(start = 12.dp).weight(1f), color = if (on) c.primary else c.onSurface)
                    if (on) ToolIcon(IconKind.Check, c.primary, Modifier.size(20.dp))
                }
            }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.OutlinedTextField(newName, { newName = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("New folder") })
                HomeIconBtn(IconKind.Add, "Create folder and move here") { if (newName.isNotBlank()) { vm.createFolder(newName); vm.setFolder(nb.id, newName); onDone() } }
            }
        }
    })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagSheet(vm: DrawingViewModel, nb: NotebookMeta, onDone: () -> Unit) {
    var tags by remember { mutableStateOf(nb.tags) }
    var newTag by remember { mutableStateOf("") }
    val all = (vm.allTags + tags).distinct().sorted()
    InkDialog(onDismissRequest = onDone, title = { Text("Tags") }, confirmButton = { DialogButton("Done", BtnKind.Primary) { vm.setTags(nb.id, tags); onDone() } },
        dismissButton = { DialogButton("Cancel", onClick = onDone) }, text = {
            Column {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    all.forEach { t -> Chip(t, t in tags, IconKind.Tag) { tags = if (t in tags) tags - t else tags + t } }
                    if (all.isEmpty()) Text("No tags yet. Add one below.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.OutlinedTextField(newTag, { newTag = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("New tag") })
                    HomeIconBtn(IconKind.Add, "Add tag") { val t = newTag.trim(); if (t.isNotEmpty()) { tags = (tags + t).distinct(); newTag = "" } }
                }
            }
        })
}

/** Deleted notebooks: restore, delete for good, or empty the trash. Items are removed automatically after 30 days. */
@Composable
private fun TrashView(vm: DrawingViewModel, onBack: () -> Unit) {
    val c = MaterialTheme.colorScheme
    var confirmEmpty by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(onBack = onBack)
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        HomeIconBtn(IconKind.Back, "Back", onClick = onBack)
        Text("Trash", Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        if (vm.trash.isNotEmpty()) HomeIconBtn(IconKind.Trash, "Empty trash", tint = c.error) { confirmEmpty = true }
    }
    Text("Deleted notebooks stay here for 30 days.", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
    if (vm.trash.isEmpty()) Column(Modifier.fillMaxWidth().padding(top = 80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ToolIcon(IconKind.Trash, c.onSurfaceVariant, Modifier.size(48.dp)); Text("The trash is empty", Modifier.padding(top = 12.dp), color = c.onSurfaceVariant)
    }
    vm.trash.forEach { (nb, at) ->
        var confirm by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(nb.title, style = MaterialTheme.typography.titleMedium)
                Text("${pagesLabel(nb.pages.size)} · deleted ${ago(at)}", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
            HomeIconBtn(IconKind.Restore, "Restore") { vm.restoreNotebook(nb.id) }
            HomeIconBtn(IconKind.Trash, "Delete for good", tint = c.error) { confirm = true }
        }
        if (confirm) ConfirmDialog("Delete \"${nb.title}\" for good?", "This cannot be undone.", "Delete", { vm.purgeNotebook(nb.id); confirm = false }, { confirm = false })
    }
    if (confirmEmpty) ConfirmDialog("Empty the trash?", "${vm.trash.size} notebook(s) are removed for good.", "Empty", { vm.emptyTrash(); confirmEmpty = false }, { confirmEmpty = false })
}

fun ago(at: Long): String {
    val m = (System.currentTimeMillis() - at) / 60000
    return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 60 * 24 -> "${m / 60} h ago"; else -> "${m / (60 * 24)} days ago" }
}

fun pagesLabel(n: Int) = if (n == 1) "1 page" else "$n pages"
