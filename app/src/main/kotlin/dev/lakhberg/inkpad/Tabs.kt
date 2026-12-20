package dev.lakhberg.inkpad

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Slim row of the open notebooks above the toolbar (shown from 2 tabs on): tap = switch, x = close, + = pick another notebook. */
@Composable
fun TabStrip(vm: DrawingViewModel, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        vm.tabs.toList().forEach { id ->
            val on = id == vm.nbId
            Row(Modifier.height(34.dp).clip(RoundedCornerShape(6.dp)).background(if (on) PillSelected else Color(0xFF383C43))
                .clickable { vm.switchTo(id) }.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(vm.tabTitle(id).ifEmpty { "Notebook" }, Modifier.widthIn(max = 150.dp), color = Color.White.copy(alpha = if (on) 1f else 0.7f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box(Modifier.size(26.dp).clip(RoundedCornerShape(4.dp)).semantics { contentDescription = "Close tab" }.clickable { vm.closeTab(id) }, Alignment.Center) { ToolIcon(IconKind.Close, Color.White.copy(alpha = 0.7f), Modifier.size(14.dp)) }
            }
        }
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF383C43)).semantics { contentDescription = "Open another notebook" }.clickable { vm.switcherOpen = true }, Alignment.Center) { ToolIcon(IconKind.Add, Color.White, Modifier.size(16.dp)) }
    }
}

/** All notebooks, most recently changed first: tap one to open it as a tab. A dot marks the ones already open. */
@Composable
fun NotebookSwitcher(vm: DrawingViewModel) {
    var folder by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var tag by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var query by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    val list = vm.notebooks.filter { (folder == null || it.folder == folder) && (tag == null || tag in it.tags) && it.title.contains(query, ignoreCase = true) }.sortedByDescending { it.modified }
    InkDialog({ vm.switcherOpen = false }, confirmButton = { DialogButton("Close", BtnKind.Ghost) { vm.switcherOpen = false } }, title = { Text("Open notebook") }, text = {
      Column {
        androidx.compose.material3.OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(bottom = 8.dp), singleLine = true, placeholder = { Text("Search") })
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("All", folder == null && tag == null) { folder = null; tag = null }
            vm.folders.forEach { f -> Chip(f, folder == f, IconKind.Folder) { folder = if (folder == f) null else f } }
            vm.allTags.forEach { t -> Chip(t, tag == t, IconKind.Tag) { tag = if (tag == t) null else t } }
        }
        LazyVerticalGrid(GridCells.Adaptive(130.dp), Modifier.heightIn(max = 520.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(list, key = { it.id }) { nb ->
                val open = nb.id in vm.tabs
                Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { vm.switcherOpen = false; vm.switchTo(nb.id) }) {
                    Thumb(vm, nb.id, nb.pages.first().id, Modifier.fillMaxWidth().aspectRatio(PAGE_W / PAGE_H).clip(RoundedCornerShape(10.dp))
                        .border(if (nb.id == vm.nbId) 3.dp else 1.dp, if (nb.id == vm.nbId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp)), nb.pages.first().bg)
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (open) Box(Modifier.padding(end = 6.dp).size(7.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                        Text(nb.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
      }
    })
}
