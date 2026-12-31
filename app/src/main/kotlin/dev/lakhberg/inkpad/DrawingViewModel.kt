package dev.lakhberg.inkpad

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.debounce
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import androidx.ink.brush.Brush
import androidx.ink.brush.compose.composeColor
import androidx.ink.brush.compose.createWithComposeColor
import androidx.ink.geometry.AffineTransform
import androidx.ink.geometry.Intersection.intersects
import androidx.ink.geometry.MutableParallelogram
import androidx.ink.geometry.MutableSegment
import androidx.ink.geometry.MutableVec
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class Screen { Home, Editor, Settings }
enum class Mode { Draw, Erase, Lasso, Shape }
/** The shape whose handles are showing: an ordinary stroke plus the geometry read back from it. */
class ShapeSel(val page: String, val stroke: Stroke, val shape: Shape)
/** A shape while the pen is still down; [replaces] is the stroke it stands in for (null = a new one). */
class ShapeLive(val page: String, val shape: Shape, val stroke: Stroke, val replaces: Stroke?)
private enum class ShapeGesture { None, Ignore, HoldWatch, Held, Press, Drawing, Handle, Moving }
/** Which strokes the eraser touches. Ordinal is stored in prefs: only append. */
enum class EraseTarget(val label: String) { All("All"), Ink("Ink only"), Highlighter("Highlighter only");
    fun allows(s: Stroke) = when (this) { All -> true; Ink -> Pens.toolOf(s.brush.family) != Tool.Highlighter; Highlighter -> Pens.toolOf(s.brush.family) == Tool.Highlighter } }

private const val MAX_TABS = 8

/** Notebooks, pages, tools, view and undo history. The page on screen is notebook [nbId] page [pageIdx]. */
class DrawingViewModel : ViewModel() {
    // ---- storage
    private var store: NotebookStore? = null
    private var app: SharedPreferences? = null
    private var meta: NotebookMeta? = null
    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(1) // one writer: saves and thumbnails stay in order
    @OptIn(ExperimentalCoroutinesApi::class)
    private val thumbIo = Dispatchers.IO.limitedParallelism(1) // thumbnails never queue in front of a save

    var screen by mutableStateOf(Screen.Editor)
    var notebooks by mutableStateOf<List<NotebookMeta>>(emptyList()); private set
    var thumbVersion by mutableIntStateOf(0); private set // bumped when a thumbnail file changed
    var nbId by mutableStateOf(""); private set
    var nbTitle by mutableStateOf(""); private set
    var pages by mutableStateOf<List<PageMeta>>(emptyList()); private set
    var pageIdx by mutableIntStateOf(0); private set
    private var loadGen = 0 // bumped when another notebook opens: late page loads of the old one are dropped

    val pageCount get() = pages.size
    val page get() = pages.getOrNull(pageIdx)
    val template get() = page?.paper ?: Template.Blank
    fun thumbFile(nb: String, page: String) = store!!.thumbFile(nb, page)
    var error by mutableStateOf<String?>(null)
    var toastAction by mutableStateOf<Pair<String, () -> Unit>?>(null) // shown next to the toast (e.g. Undo)
    var toast by mutableStateOf<String?>(null)   // short confirmation shown for a few seconds
    var busy by mutableStateOf<String?>(null)    // non-null = a long job is running (export / backup), shown as a progress dialog

    private fun job(start: String, fail: String, body: suspend () -> String) {
        viewModelScope.launch {
            busy = start
            try { toast = withContext(Dispatchers.IO) { body() } } catch (e: Exception) { error = "$fail (${e.message ?: "unknown error"})" } finally { busy = null }
        }
    }

    /** Whole notebook as a PDF into [uri] (a file the user picked). */
    fun exportPdf(cr: android.content.ContentResolver, uri: android.net.Uri) {
        val m = meta ?: return; val s = store ?: return; val cur = pageStrokes.toMap(); val doc = pdf
        job("Exporting…", "Could not export the PDF") {
            cr.openOutputStream(uri)!!.use { Exporter.writePdf(it, m, s, doc, cur) { i, n -> busy = "Exporting page $i of $n…" } }
            "PDF saved"
        }
    }

    /** Same PDF into the cache for the share sheet; [done] gets the file on the main thread. */
    fun sharePdf(cacheDir: File, done: (File) -> Unit) {
        val m = meta ?: return; val s = store ?: return; val cur = pageStrokes.toMap(); val doc = pdf
        viewModelScope.launch {
            busy = "Preparing…"
            try {
                val f = withContext(Dispatchers.IO) {
                    val dir = File(cacheDir, "exports").also { it.deleteRecursively(); it.mkdirs() }
                    File(dir, m.title.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifEmpty { "notebook" } + ".pdf").also { file ->
                        file.outputStream().use { Exporter.writePdf(it, m, s, doc, cur) { i, n -> busy = "Preparing page $i of $n…" } } }
                }
                done(f)
            } catch (e: Exception) { error = "Could not prepare the PDF (${e.message ?: "unknown error"})" } finally { busy = null }
        }
    }

    /** The page on screen as a PNG at full resolution. */
    fun exportPng(cr: android.content.ContentResolver, uri: android.net.Uri) {
        val pg = page ?: return; val snapshot = strokes; val doc = pdf
        job("Exporting…", "Could not export the image") {
            val bg = if (pg.pdfPage >= 0) doc?.renderFit(pg.pdfPage, pg.w.toInt()) else null
            val bmp = Thumbs.renderBitmap(snapshot, pg, bg, pg.w.toInt())
            cr.openOutputStream(uri)!!.use { Exporter.writePng(it, bmp) }
            bmp.recycle(); bg?.recycle()
            "Image saved"
        }
    }

    fun backupAll(cr: android.content.ContentResolver, uri: android.net.Uri) {
        val s = store ?: return; val all = notebooks
        job("Backing up…", "Could not write the backup") {
            cr.openOutputStream(uri)!!.use { Exporter.writeBackup(it, s, all) }
            "Backup saved (${all.size} notebook${if (all.size == 1) "" else "s"})"
        }
    }

    fun restoreBackup(cr: android.content.ContentResolver, uri: android.net.Uri) {
        val s = store ?: return
        job("Restoring…", "Could not read that backup") {
            val (restored, skipped) = cr.openInputStream(uri)!!.use { Exporter.readBackup(it, s) }
            withContext(Dispatchers.Main) { refreshHome() }
            when { restored == 0 && skipped == 0 -> "No notebooks found in that file"
                   else -> "Restored $restored notebook${if (restored == 1) "" else "s"}" + if (skipped > 0) " ($skipped already here, left untouched)" else "" }
        }
    }

    // ---- PDF notebooks: every visible PDF page gets a backdrop image rendered for the part of it on screen (see PdfPages)
    private var pdf: PdfPages? = null
    class Backdrop(val img: ImageBitmap, val zoom: Float, val pageOrigin: Offset, val region: Offset)
    val backdrops = mutableStateMapOf<String, Backdrop>()

    private fun openPdf(m: NotebookMeta) {
        pdf?.close(); pdf = null; backdrops.clear()
        m.pdf?.let { name -> pdf = try { PdfPages(File(store!!.dir(m.id), name)) } catch (e: Exception) { error = "Could not open the PDF of \"${m.title}\"."; null } }
    }

    /** Re-renders the backdrops of the PDF pages on screen for the current zoom and pan; the editor calls this once the view settles. */
    suspend fun renderBackdrops() {
        val doc = pdf ?: return
        val v = viewSize; if (v == IntSize.Zero) return
        val z = zoom; val p = pan
        val wanted = visiblePages().filter { it in pages.indices && pages[it].pdfPage >= 0 }
        backdrops.keys.filter { id -> wanted.none { pages[it].id == id } }.forEach { backdrops.remove(it) }
        for (i in wanted) {
            val pg = pages[i]
            val ox = p.x; val oy = p.y + layout.tops[i] * z // where the page's corner is on screen
            val x0 = maxOf(0f, ox).toInt(); val y0 = maxOf(0f, oy).toInt()
            val x1 = minOf(v.width.toFloat(), ox + pg.w * z).toInt(); val y1 = minOf(v.height.toFloat(), oy + pg.h * z).toInt()
            if (x1 - x0 < 2 || y1 - y0 < 2) continue
            val bmp = try { withContext(pdfIo) { doc.renderView(pg.pdfPage, x1 - x0, y1 - y0, pg.w, z, ox - x0, oy - y0) } } catch (e: Exception) { continue }
            backdrops[pg.id] = Backdrop(bmp.asImageBitmap(), z, Offset(ox, oy), Offset(x0.toFloat(), y0.toFloat()))
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val pdfIo = Dispatchers.IO.limitedParallelism(1)

    /** Copies the chosen PDF into a new notebook (one page per PDF page) and opens it. */
    fun importPdf(cr: android.content.ContentResolver, uri: android.net.Uri) {
        val s = store ?: return
        viewModelScope.launch {
            val id = newId()
            busy = "Importing…"
            try {
                val nb = withContext(io) {
                    val title = cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null }?.removeSuffix(".pdf")?.removeSuffix(".PDF") ?: "PDF"
                    s.dir(id).mkdirs()
                    val file = File(s.dir(id), "source.pdf")
                    cr.openInputStream(uri)!!.use { i -> file.outputStream().use { o -> i.copyTo(o) } }
                    PdfPages(file).use { doc ->
                        require(doc.count > 0) { "the PDF has no pages" }
                        val pages = List(doc.count) { i -> if (i % 25 == 0) busy = "Importing page ${i + 1} of ${doc.count}…"; val (pw, ph) = doc.size(i); PageMeta(newId(), PAGE_W, PAGE_W * ph / pw, Template.Blank, i) }
                        NotebookMeta(id, title, "", pages, "source.pdf").also { s.save(it) }
                    }
                }
                refreshHome(); openNotebook(nb.id)
            } catch (e: Exception) {
                s.delete(id)
                error = "Could not import that PDF (${e.message ?: "unreadable or protected"})."
            } finally { busy = null }
        }
    }

    /** Opens storage once per process: migrates the old single notebook, then reopens the last notebook. */
    fun attach(filesDir: File, appPrefs: SharedPreferences, legacyPrefs: SharedPreferences) {
        if (store != null) return
        startViewWatchers()
        val s = NotebookStore(File(filesDir, "notebooks")).also { store = it }
        app = appPrefs
        dark = appPrefs.getBoolean("dark", true)
        defPaper = Template.entries.firstOrNull { it.name == appPrefs.getString("defPaper", null) } ?: Template.Blank
        defLevel = appPrefs.getFloat("defLevel", 0.5f)
        defBg = PageBg.entries.firstOrNull { it.name == appPrefs.getString("defBg", null) } ?: PageBg.Cream
        sortModified = appPrefs.getBoolean("sortModified", true)
        savedFolders = runCatching { org.json.JSONArray(appPrefs.getString("folders", "[]")).let { a -> List(a.length()) { a.getString(it) } } }.getOrDefault(emptyList())
        s.migrateLegacy(filesDir, legacyPrefs)
        s.purgeOldTrash()
        refreshTrash()
        refreshHome()
        appPrefs.getString("tabs", "")!!.split(",").filter { it.isNotEmpty() && notebooks.any { n -> n.id == it } }.take(MAX_TABS).let { tabs.addAll(it) }
        val last = appPrefs.getString("lastNotebook", null)
        openNotebook(notebooks.firstOrNull { it.id == last }?.id ?: notebooks.first().id)
    }

    private val thumbAsked = HashSet<String>()
    /** Thumbnail for one page, made when its cell first appears (a 1000-page PDF must not render 1000 at once). */
    fun requestThumb(nb: String, pageId: String) {
        val s = store ?: return
        if (s.thumbFile(nb, pageId).exists() || !thumbAsked.add("$nb/$pageId")) return
        val m = (if (nb == nbId) meta else s.load(nb)) ?: return
        val pg = m.pages.firstOrNull { it.id == pageId } ?: return
        ensureThumbs(m.copy(pages = listOf(pg)), all = true)
    }

    fun refreshHome() { notebooks = store!!.list().let { l -> if (sortModified) l.sortedByDescending { it.modified } else l }; notebooks.forEach { ensureThumbs(it, all = false) } }

    /** Renders missing thumbnails (first page, or all pages) on the IO thread. */
    fun ensureThumbs(m: NotebookMeta, all: Boolean) {
        val s = store ?: return
        viewModelScope.launch(thumbIo) {
            var changed = false
            val todo = (if (all) m.pages else m.pages.take(1)).filter { !s.thumbFile(m.id, it.id).exists() }
            if (todo.isNotEmpty()) {
                val doc = m.pdf?.let { runCatching { PdfPages(File(s.dir(m.id), it)) }.getOrNull() }
                try {
                    todo.forEach { p ->
                        val bg = if (p.pdfPage >= 0) runCatching { doc?.renderFit(p.pdfPage, 420) }.getOrNull() else null
                        runCatching { Thumbs.render(PageFile.load(s.pageFile(m.id, p.id)), p, s.thumbFile(m.id, p.id), bg) }; changed = true
                    }
                } finally { doc?.close() }
            }
            if (changed) withContext(Dispatchers.Main) { thumbVersion++ }
        }
    }

    // ---- the open notebook is one tall document: pages stacked top to bottom, strokes kept per page in page-local coordinates
    var layout by mutableStateOf(DocLayout(emptyList())); private set
    val pageStrokes = mutableStateMapOf<String, List<Stroke>>()
    private val loading = HashSet<String>()
    @OptIn(ExperimentalCoroutinesApi::class)
    private val loadIo = Dispatchers.IO.limitedParallelism(2) // page loads never queue behind saves
    private var wanted: Set<String> = emptySet()
    private var pendingPage = -1

    // ---- tabs: the notebooks you have open. Switching keeps each one's strokes, undo history and view in memory, so it is instant.
    val tabs = mutableStateListOf<String>()
    var switcherOpen by mutableStateOf(false)
    private class Session(val strokes: Map<String, List<Stroke>>, val history: List<Delta>, val histIdx: Int, val zoom: Float, val pan: Offset)
    private val sessions = HashMap<String, Session>()
    fun tabTitle(id: String) = if (id == nbId) nbTitle else notebooks.firstOrNull { it.id == id }?.title ?: ""
    private fun stashCurrent() {
        if (nbId.isEmpty() || nbId !in tabs) return
        sessions[nbId] = Session(HashMap(pageStrokes), ArrayList(history), histIdx, zoom, pan)
    }
    private fun saveTabs() { app?.edit()?.putString("tabs", tabs.joinToString(","))?.apply() }

    /** Tab tap / switcher pick: no card animation. */
    fun switchTo(id: String) { if (id != nbId || screen != Screen.Editor) { paperPreviewReset(); openNotebook(id) } }
    private fun paperPreviewReset() { previewPaper(null, PageBg.Cream, 0.5f, false) }

    fun closeTab(id: String) {
        val i = tabs.indexOf(id); if (i < 0) return
        tabs.removeAt(i); sessions.remove(id); saveTabs()
        if (id == nbId) { if (tabs.isEmpty()) { leaveAnimated() } else switchTo(tabs[minOf(i, tabs.lastIndex)]) }
    }

    fun openNotebook(id: String) {
        val m = store!!.load(id)?.let { purgeOldPages(it) } ?: run { tabs.remove(id); saveTabs(); return }
        if (id != nbId) stashCurrent()
        if (id !in tabs) { tabs.add(id); while (tabs.size > MAX_TABS) { val old = tabs.first { it != id }; tabs.remove(old); sessions.remove(old) }; }
        saveTabs()
        meta = m; nbId = id; nbTitle = m.title; pages = m.pages; trashedPages = m.trashed
        openPdf(m)
        app?.edit()?.putString("lastNotebook", id)?.apply()
        loadGen++; pageStrokes.clear(); loading.clear(); history.clear(); histIdx = 0; histSize = 0; clearSelection()
        layout = DocLayout(m.pages.map { it.h })
        pageIdx = 0
        pendingPage = app?.getInt("lastPage_$id", 0)?.coerceIn(0, m.pages.lastIndex) ?: 0
        zoom = defaultZoom(); pan = Offset.Zero
        val ses = sessions[id]
        if (ses != null) { // back to a tab: strokes, undo and view exactly as left
            pageStrokes.putAll(ses.strokes.filterKeys { k -> m.pages.any { it.id == k } }); history.addAll(ses.history); histIdx = ses.histIdx; histSize = history.size
            zoom = ses.zoom; pan = clampPan(ses.pan, zoom); pendingPage = -1; refreshCurrent(); ensureLoaded()
        } else if (viewSize != IntSize.Zero) { goTo(pendingPage); pendingPage = -1 }
        screen = Screen.Editor
    }

    private fun updateMeta(m: NotebookMeta) { meta = m; pages = m.pages; trashedPages = m.trashed; nbTitle = m.title; store!!.save(m) }

    private fun relayout() { layout = DocLayout(pages.map { it.h }); pan = clampPan(pan, zoom); refreshCurrent(); ensureLoaded() }

    fun restorePage(pageId: String) {
        val m = meta ?: return
        val t = m.trashed.firstOrNull { it.page.id == pageId } ?: return
        store!!.restorePageFiles(nbId, pageId)
        updateMeta(m.copy(pages = m.pages + t.page, trashed = m.trashed - t))
        relayout(); refreshHome()
    }

    private fun purgeOldPages(m: NotebookMeta): NotebookMeta {
        val old = m.trashed.filter { System.currentTimeMillis() - it.at > 30L * 24 * 3600 * 1000 }
        if (old.isEmpty()) return m
        old.forEach { store!!.purgePageFiles(m.id, it.page.id) }
        return m.copy(trashed = m.trashed - old.toSet()).also { store!!.save(it) }
    }

    /** The pages that touch the screen. */
    fun visiblePages(): IntRange {
        val h = if (viewSize.height == 0) 1 else viewSize.height
        return layout.visible(-pan.y / zoom, (h - pan.y) / zoom)
    }

    /** True once every page on screen has its strokes loaded: until then input is ignored (it could not be attached to a page). */
    val ready: Boolean by androidx.compose.runtime.derivedStateOf { val r = visiblePages(); !r.isEmpty() && r.all { it in pages.indices && pageStrokes.containsKey(pages[it].id) } }

    /** Loads the strokes of the visible pages and their neighbours; forgets pages far away (memory on 300-page PDFs). */
    fun ensureLoaded() {
        val s = store ?: return
        if (pages.isEmpty()) return
        val r = visiblePages()
        val want = (r.first - 1).coerceAtLeast(0)..(r.last + 1).coerceAtMost(pages.lastIndex)
        val nb = nbId; val gen = loadGen
        wanted = want.map { pages[it].id }.toHashSet()
        for (i in want) {
            val pid = pages[i].id
            if (pageStrokes.containsKey(pid) || !loading.add(pid)) continue
            viewModelScope.launch {
                // a page the view has already flown past is not read at all (fast flings over 1000 pages)
                val loaded = withContext(loadIo) { if (pid in wanted) PageFile.load(s.pageFile(nb, pid)) else null }
                if (loaded != null && gen == loadGen) pageStrokes[pid] = loaded
                loading.remove(pid)
            }
        }
        if (pageStrokes.size > 14) pages.forEachIndexed { i, pg -> if (i < want.first - 6 || i > want.last + 6) pageStrokes.remove(pg.id) }
    }

    /** The page under the middle of the screen is "the current page" (page counter, Paper, Clear page, PNG export). */
    private fun refreshCurrent() {
        if (pages.isEmpty()) return
        val h = if (viewSize.height == 0) 1 else viewSize.height
        val i = layout.pageAt((h / 2f - pan.y) / zoom).coerceIn(0, pages.lastIndex)
        if (i != pageIdx) pageIdx = i
    }

    /** Scrolls so page [i] starts just under the toolbar. */
    fun goTo(i: Int) {
        if (i !in pages.indices) return
        pan = clampPan(Offset(pan.x, pageTopInset - layout.tops[i] * zoom), zoom)
        refreshCurrent(); ensureLoaded()
    }

    /** Appends a page like the last one; [scrollTo] false keeps the view where it is (used when pushing past the bottom). */
    fun addPage(scrollTo: Boolean = true) {
        val m = meta ?: return
        val last = pages.lastOrNull() ?: return
        updateMeta(m.copy(pages = m.pages + PageMeta(newId(), last.w, last.h, last.paper, bg = last.bg, level = last.level))) // copies size, paper and colour (not the PDF)
        relayout()
        if (scrollTo) goTo(pages.lastIndex)
    }

    var trashedPages by mutableStateOf<List<TrashedPage>>(emptyList()); private set

    fun deletePage(i: Int) {
        val m = meta ?: return
        val gone = m.pages.getOrNull(i) ?: return
        val rest = m.pages.filterIndexed { k, _ -> k != i }.ifEmpty { listOf(PageMeta(newId())) }
        store!!.trashPageFiles(nbId, gone.id) // the writing is kept for 30 days, see restorePage
        pageStrokes.remove(gone.id); backdrops.remove(gone.id)
        history.clear(); histIdx = 0; histSize = 0; clearSelection()
        updateMeta(m.copy(pages = rest, trashed = m.trashed + TrashedPage(gone, System.currentTimeMillis())))
        relayout(); goTo(i.coerceAtMost(pages.lastIndex))
    }

    fun movePage(i: Int, delta: Int) {
        val m = meta ?: return
        val j = i + delta
        if (j !in m.pages.indices) return
        updateMeta(m.copy(pages = m.pages.toMutableList().also { val p = it.removeAt(i); it.add(j, p) }))
        relayout()
    }

    /** Live preview from the paper sheet: shown instead of the saved paper until Apply (null = none). */
    class Look(val paper: Template, val bg: PageBg, val level: Float = 0.5f)
    private var preview by mutableStateOf<Look?>(null)
    private var previewAll = false
    fun previewPaper(t: Template?, bg: PageBg, level: Float, all: Boolean) { preview = t?.let { Look(it, bg, level) }; previewAll = all }
    fun lookFor(pg: PageMeta): Look = preview?.takeIf { pg.pdfPage < 0 && (previewAll || pg.id == page?.id) } ?: Look(pg.paper, pg.bg, pg.level)

    /** App theme (Home, dialogs, menus, sheets): dark or light, remembered. */
    var dark by mutableStateOf(true); private set
    fun toggleDark() { dark = !dark; app?.edit()?.putBoolean("dark", dark)?.apply() }

    /** Moves the blank pages at the very end (no ink, not PDF) to "Recently deleted"; the first page always stays. Returns how many. */
    fun trimBlankPages(): Int {
        val m = meta ?: return 0
        val st = store ?: return 0
        var n = 0
        while (m.pages.size - n > 1) {
            val pg = m.pages[m.pages.size - 1 - n]
            if (pg.pdfPage >= 0 || (pageStrokes[pg.id] ?: PageFile.load(st.pageFile(nbId, pg.id))).isNotEmpty()) break
            n++
        }
        if (n == 0) return 0
        val gone = m.pages.takeLast(n)
        gone.forEach { st.trashPageFiles(nbId, it.id); pageStrokes.remove(it.id); backdrops.remove(it.id) }
        history.clear(); histIdx = 0; histSize = 0; clearSelection()
        val now = System.currentTimeMillis()
        updateMeta(m.copy(pages = m.pages.dropLast(n), trashed = m.trashed + gone.map { TrashedPage(it, now) }))
        relayout()
        return n
    }

    /** Paper for the current page, or for every page (PDF pages are skipped: their own picture is the background). New pages copy the last page's paper. */
    fun setPaper(t: Template, bg: PageBg, level: Float, all: Boolean) {
        val m = meta ?: return
        val cur = page?.id
        val hit = m.pages.filter { (it.paper != t || it.bg != bg || it.level != level) && (if (all) it.pdfPage < 0 else it.id == cur) }.map { it.id }.toSet()
        if (hit.isEmpty()) return
        updateMeta(m.copy(pages = m.pages.map { if (it.id in hit) it.copy(paper = t, bg = bg, level = level) else it }))
        saveSoon(hit.filter { it in pageStrokes }) // refreshes thumbnails of loaded pages; the rest update when opened
    }

    // ---- home screen
    fun createNotebook(title: String, folder: String = "") { openNotebook(store!!.create(title, folder, defPaper, defBg, defLevel).id); refreshHome() }

    // ---- settings that apply to new notebooks, and Home sorting
    var defPaper by mutableStateOf(Template.Blank); private set
    var defBg by mutableStateOf(PageBg.Cream); private set
    var defLevel by mutableStateOf(0.5f); private set
    var sortModified by mutableStateOf(true); private set
    fun setDefaults(t: Template, bg: PageBg, level: Float = defLevel) { defPaper = t; defBg = bg; defLevel = level; app?.edit()?.putString("defPaper", t.name)?.putString("defBg", bg.name)?.putFloat("defLevel", level)?.apply() }
    fun chooseSortModified(v: Boolean) { sortModified = v; app?.edit()?.putBoolean("sortModified", v)?.apply() }
    var backTo = Screen.Home
    fun openSettings() { backTo = screen; screen = Screen.Settings }
    fun closeSettings() { screen = backTo }

    // ---- folders (one level; a notebook has at most one) and tags (any number). Empty folders live in the app prefs.
    private var savedFolders by mutableStateOf<List<String>>(emptyList())
    val folders get() = (savedFolders + notebooks.map { it.folder }).filter { it.isNotEmpty() }.distinct()
    val allTags get() = notebooks.flatMap { it.tags }.distinct().sorted()
    private fun saveFolders() { app?.edit()?.putString("folders", org.json.JSONArray(savedFolders).toString())?.apply() }
    fun createFolder(name: String) { val n = name.trim(); if (n.isNotEmpty() && n !in folders) { savedFolders = savedFolders + n; saveFolders() } }
    fun renameFolder(old: String, new: String) {
        val n = new.trim(); if (n.isEmpty() || n == old) return
        savedFolders = savedFolders.map { if (it == old) n else it }.distinct(); saveFolders()
        notebooks.filter { it.folder == old }.forEach { store!!.load(it.id)?.let { m -> store!!.save(m.copy(folder = n)) } }; refreshHome()
    }
    /** Notebooks in the folder move out of it; nothing is ever deleted. */
    fun deleteFolder(name: String) {
        savedFolders = savedFolders - name; saveFolders()
        notebooks.filter { it.folder == name }.forEach { store!!.load(it.id)?.let { m -> store!!.save(m.copy(folder = "")) } }; refreshHome()
    }
    fun setTags(id: String, tags: List<String>) { store!!.load(id)?.let { store!!.save(it.copy(tags = tags.map(String::trim).filter(String::isNotEmpty).distinct())) }; refreshHome() }
    fun renameTag(old: String, new: String) {
        val n = new.trim(); if (n.isEmpty() || n == old) return
        notebooks.filter { old in it.tags }.forEach { nb -> store!!.load(nb.id)?.let { m -> store!!.save(m.copy(tags = m.tags.map { if (it == old) n else it }.distinct())) } }; refreshHome()
    }
    fun deleteTag(name: String) {
        notebooks.filter { name in it.tags }.forEach { nb -> store!!.load(nb.id)?.let { m -> store!!.save(m.copy(tags = m.tags - name)) } }; refreshHome()
    }
    fun renameNotebook(id: String, title: String) { store!!.load(id)?.let { store!!.save(it.copy(title = title)) }; if (id == nbId) nbTitle = title; refreshHome() }
    fun setFolder(id: String, folder: String) { store!!.load(id)?.let { store!!.save(it.copy(folder = folder.trim())) }; refreshHome() }
    var trash by mutableStateOf<List<Pair<NotebookMeta, Long>>>(emptyList()); private set
    fun refreshTrash() { trash = store!!.listTrash() }
    fun restoreNotebook(id: String) { store!!.restoreNotebook(id); refreshTrash(); refreshHome() }
    fun purgeNotebook(id: String) { store!!.purgeNotebook(id); refreshTrash() }
    fun emptyTrash() { trash.forEach { store!!.purgeNotebook(it.first.id) }; refreshTrash() }

    /** Moves the notebook to the Trash (restorable for 30 days). */
    fun deleteNotebook(id: String) {
        if (id in tabs) { tabs.remove(id); sessions.remove(id); saveTabs() }
        if (id == nbId) { loadGen++; pageStrokes.clear() }
        store!!.trashNotebook(id)
        refreshTrash()
        refreshHome()
        if (id == nbId) openNotebook((notebooks.firstOrNull() ?: store!!.create("Notebook 1").also { refreshHome() }).id).also { screen = Screen.Home }
    }
    val cardRects = HashMap<String, androidx.compose.ui.geometry.Rect>() // where each Home card is on screen (for the open/close animation)
    /** The notebook open/close animation: an overlay picture that grows out of (or shrinks into) the card. Never transforms the editor itself. */
    class Anim(val open: Boolean, val id: String, val card: androidx.compose.ui.geometry.Rect?, val img: androidx.compose.ui.graphics.ImageBitmap?, val bg: Int, val page: androidx.compose.ui.geometry.Rect? = null)
    var anim by mutableStateOf<Anim?>(null)
    var captureEditor: (suspend () -> androidx.compose.ui.graphics.ImageBitmap?)? = null
    var animationsOn = true

    fun openWithAnimation(id: String) {
        val s = store ?: return openNotebook(id)
        val nb = notebooks.firstOrNull { it.id == id }
        if (nb == null || !animationsOn || anim != null) return openNotebook(id)
        viewModelScope.launch {
            val page = nb.pages.first()
            val img = withContext(Dispatchers.IO) { runCatching { android.graphics.BitmapFactory.decodeFile(s.thumbFile(id, page.id).path)?.asImageBitmap() }.getOrNull() }
            anim = Anim(true, id, cardRects[id], img, page.bg.argb) // the overlay grows first, then opens the notebook behind itself (see OpenCloseOverlay)
        }
    }

    /** Back from the editor: snapshot the page, show Home, and let the snapshot shrink into the card. */
    fun leaveAnimated() {
        val id = nbId
        stashCurrent()
        val cap = captureEditor
        if (!animationsOn || anim != null || cap == null || id.isEmpty()) return showHome()
        viewModelScope.launch {
            val img = runCatching { cap() }.getOrNull()
            val pg = pages.getOrNull(pageIdx)
            val rect = pg?.let { androidx.compose.ui.geometry.Rect(pan.x, pan.y + layout.tops[pageIdx] * zoom, pan.x + it.w * zoom, pan.y + layout.tops[pageIdx] * zoom + it.h * zoom) }
            val bgArgb = pg?.bg?.argb ?: PageBg.Cream.argb
            refreshHome()
            screen = Screen.Home
            if (img != null) anim = Anim(false, id, null, img, bgArgb, rect)
        }
    }
    fun showHome() { stashCurrent(); refreshHome(); screen = Screen.Home }

    override fun onCleared() { pdf?.close(); super.onCleared() }

    // ---- view: screen = document * zoom + pan. The document is as wide as a page; pages stack vertically (DocLayout).
    var zoom by mutableFloatStateOf(1f); private set
    var pan by mutableStateOf(Offset.Zero); private set
    /** zoom/pan as of ~40 ms after the view stopped moving: the ink view only needs them when the pen can touch down, and
     *  following every frame would recompose it (and re-create its native state) all through a scroll. */
    var inkZoom by mutableFloatStateOf(1f); private set
    var inkPan by mutableStateOf(Offset.Zero); private set
    private var viewSize = IntSize.Zero

    /** Called the moment the pen shows up (even hovering): the ink view must use the CURRENT view, not the one from 40 ms ago. */
    fun syncInkView() { if (inkZoom != zoom) inkZoom = zoom; if (inkPan != pan) inkPan = pan }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun startViewWatchers() {
        viewModelScope.launch { snapshotFlow { zoom to pan }.debounce(40).collect { inkZoom = it.first; inkPan = it.second } }
        // "last page" is written once the view has been calm for a moment, not on every page a fling crosses
        viewModelScope.launch { snapshotFlow { pageIdx }.debounce(800).collect { if (nbId.isNotEmpty()) app?.edit()?.putInt("lastPage_$nbId", it)?.apply() } }
    }
    /** How far (px) the end of the document has been pulled up past the last page; the revealed desk shows the "+" ring. */
    var overscroll by mutableFloatStateOf(0f); private set
    /** The ring is full: the page is added when the finger lifts (and not before). Pulling back below the ring disarms it. */
    var armed by mutableStateOf(false); private set
    /** True from the lift until the new page has slid in. */
    var completing by mutableStateOf(false); private set
    private var panAnim: kotlinx.coroutines.Job? = null
    private var overAnim: kotlinx.coroutines.Job? = null
    private var animToken = 0
    private fun cancelView() { panAnim?.cancel(); animToken++ }

    /** Runs [step] with an eased 0..1 on every display frame (Choreographer, so it keeps pace with 144 Hz) until done or [cancelView]. */
    private fun frames(ms: Long, step: (Float) -> Unit) {
        val my = ++animToken; val t0 = android.os.SystemClock.uptimeMillis()
        val ch = android.view.Choreographer.getInstance()
        ch.postFrameCallback(object : android.view.Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (my != animToken) return
                val k = ((android.os.SystemClock.uptimeMillis() - t0) / ms.toFloat()).coerceIn(0f, 1f)
                step(1f - (1f - k) * (1f - k) * (1f - k))
                if (k < 1f) ch.postFrameCallback(this)
            }
        })
    }

    /** Glides the zoom to [target] about [focus]; a touch or another move cancels it. */
    private fun animateZoom(target: Float, focus: Offset) {
        val z0 = zoom; val p0 = pan; val z1 = target.coerceIn(minZoom(), MAX_ZOOM)
        if (z0 == z1) return
        frames(260) { k ->
            val z = z0 + (z1 - z0) * k
            pan = clampPan(focus - (focus - p0) * (z / z0), z); zoom = z
            refreshCurrent(); ensureLoaded()
        }
    }

    private fun tween(ms: Long, from: Float, to: Float, set: (Float) -> Unit): kotlinx.coroutines.Job = viewModelScope.launch {
        val t0 = android.os.SystemClock.uptimeMillis()
        while (true) {
            val k = ((android.os.SystemClock.uptimeMillis() - t0) / ms.toFloat()).coerceIn(0f, 1f)
            set(from + (to - from) * (1f - (1f - k) * (1f - k) * (1f - k))) // ease-out
            if (k >= 1f) break
            kotlinx.coroutines.delay(8)
        }
    }

    /** Zoom at which a page is exactly as wide as the screen (Notewise's "locked to the full screen"). */
    fun fitZoom() = if (viewSize.width == 0) 1f else viewSize.width / PAGE_W
    private fun defaultZoom() = fitZoom() * 0.9f // page with a little desk on both sides, like Notewise opens
    private fun minZoom() = fitZoom() * 0.45f

    fun setView(s: IntSize) {
        val first = viewSize == IntSize.Zero
        viewSize = s
        if (first) zoom = defaultZoom()
        pan = clampPan(pan, zoom)
        if (pendingPage >= 0) { goTo(pendingPage); pendingPage = -1 } else { refreshCurrent(); ensureLoaded() }
    }

    /** Narrower than the screen: centred and locked sideways. Wider (zoomed in): edge to edge. Vertically: the whole document. */
    private fun clampPan(p: Offset, z: Float): Offset {
        if (viewSize == IntSize.Zero) return p
        val contentW = PAGE_W * z; val contentH = layout.height * z
        val x = if (contentW <= viewSize.width) (viewSize.width - contentW) / 2 else p.x.coerceIn(viewSize.width - contentW, 0f)
        val y = if (contentH <= viewSize.height) 0f else p.y.coerceIn(viewSize.height - contentH, 0f)
        return Offset(x, y)
    }

    private fun bottomPanY(z: Float) = if (layout.height * z <= viewSize.height) 0f else viewSize.height - layout.height * z

    /**
     * Pinch/drag step: zoom about [centroid] by [scale], then move by [drag]. Pulling past the end of the document drags the
     * end away (with resistance) and fills a "+" ring in the desk it reveals; a full ring only ARMS the new page.
     */
    fun transform(centroid: Offset, drag: Offset, scale: Float) {
        if (!scale.isFinite() || !drag.isValid() || !centroid.isValid() || completing) return // a NaN here would crash the ink view
        cancelView(); overAnim?.cancel()
        val z = (zoom * scale).coerceIn(minZoom(), MAX_ZOOM)
        val raw = centroid - (centroid - pan) * (z / zoom) + drag
        if (scale == 1f) {
            val bottom = bottomPanY(z)
            if (overscroll > 0f && drag.y > 0f) { // pulling back down: the stretched end returns first, the page does not move
                overscroll = (overscroll - drag.y).coerceAtLeast(0f)
                armed = overscroll >= OVERSCROLL_TARGET
                pan = clampPan(Offset(raw.x, pan.y), z); return
            }
            if (raw.y < bottom) overscroll = (overscroll + (bottom - raw.y) * OVERSCROLL_RESISTANCE).coerceAtMost(OVERSCROLL_TARGET * 1.3f)
            armed = overscroll >= OVERSCROLL_TARGET
        }
        pan = clampPan(raw, z)
        zoom = z
        refreshCurrent(); ensureLoaded()
    }

    // ---- page scrubber: a thin handle at the right edge while the document scrolls; drag it to jump through a long notebook
    var scrubOn by mutableStateOf(false)
    private val scrubMargin = 170f
    private fun trackH() = (viewSize.height - 2 * scrubMargin).coerceAtLeast(1f)
    private fun docScroll() = (layout.height * zoom - viewSize.height).coerceAtLeast(0f)
    val scrubbable get() = docScroll() > viewSize.height * 0.5f // only for documents of more than about 1.5 screens
    fun thumbHeight() = (viewSize.height / (layout.height * zoom) * trackH()).coerceIn(120f, trackH())
    fun thumbTop() = scrubMargin + (if (docScroll() == 0f) 0f else (-pan.y / docScroll()).coerceIn(0f, 1f)) * (trackH() - thumbHeight())
    /** The handle's centre goes to screen y: scroll the document to match. */
    fun scrubTo(y: Float) {
        cancelView()
        val f = ((y - thumbHeight() / 2f - scrubMargin) / (trackH() - thumbHeight()).coerceAtLeast(1f)).coerceIn(0f, 1f)
        pan = clampPan(Offset(pan.x, -f * docScroll()), zoom); refreshCurrent(); ensureLoaded()
    }

    /** Inertia scrolling (called per frame by the UI): moves the view, never pulls past the end. Returns false when it hit a limit. */
    fun scrollBy(d: Offset): Boolean {
        if (completing) return false
        cancelView()
        val before = pan
        pan = clampPan(pan + d, zoom)
        refreshCurrent(); ensureLoaded()
        return pan != before
    }

    /** The finger lifted with a full ring: add the page now, let the stretch spring closed and glide to the new page. */
    private fun complete() {
        completing = true; armed = false
        viewModelScope.launch {
            addPage(scrollTo = false)
            completing = false
            overAnim = tween(260, overscroll, 0f) { overscroll = it }
            goToAnimated(pages.lastIndex)
        }
    }

    /** Call when the fingers lift: a full ring adds the page, an unfinished pull springs back. */
    fun endGesture() {
        if (completing) return
        if (armed) complete()
        else if (overscroll > 0f) overAnim = tween(200, overscroll, 0f) { overscroll = it }
        else snapZoom()
    }

    /** Same as [goTo] but the document glides there. */
    fun goToAnimated(i: Int) {
        if (i !in pages.indices) return
        val target = clampPan(Offset(pan.x, pageTopInset - layout.tops[i] * zoom), zoom).y
        cancelView()
        panAnim = tween(280, pan.y, target) { pan = clampPan(Offset(pan.x, it), zoom); refreshCurrent(); ensureLoaded() }
    }

    /** Double-tap: fit the page to the full screen width (locked sideways), or back to the page with desk margins. */
    fun toggleFit(focus: Offset) {
        if (completing) return
        cancelView(); overAnim?.cancel(); overscroll = 0f; armed = false
        val fit = fitZoom()
        animateZoom(if (kotlin.math.abs(zoom - fit) < fit * 0.03f) defaultZoom() else fit, focus)
    }

    fun resetView() = animateZoom(defaultZoom(), Offset(viewSize.width / 2f, viewSize.height / 2f))

    /** After a pinch, a zoom that ends close to "fit width" or the default view settles onto it (like the double-tap targets). */
    private fun snapZoom() {
        val c = Offset(viewSize.width / 2f, viewSize.height / 2f)
        listOf(fitZoom(), defaultZoom()).firstOrNull { kotlin.math.abs(zoom - it) in 0.002f..(it * 0.04f) }?.let { animateZoom(it, c) }
    }

    // ---- hover: where the pen is above the screen (screen px), for the brush dot; null while it touches or is away
    // ---- docked top bar: where its bottom edge is (px, measured), whether it is out, and the pen-driven auto hide
    var topInset by mutableFloatStateOf(420f)
    val pageTopInset get() = topInset + 24f // a page jumped to starts just under the bar
    var barShown by mutableStateOf(true)
    var optionsOpen by mutableStateOf(false) // the options card under the dock
    /** True when the screen point is on a page (not on the desk around or between pages): the pen only writes there. */
    fun onPage(p: Offset): Boolean {
        if (pages.isEmpty()) return false
        val d = toDoc(p); val i = layout.pageAt(d.y).coerceIn(0, pages.lastIndex)
        val x = d.x; val y = d.y - layout.tops[i]
        return x >= 0f && x <= pages[i].w && y >= 0f && y <= pages[i].h
    }
    var hover by mutableStateOf<Offset?>(null)

    // ---- pen tools: every tool keeps its own 5 colours, 3 sizes, selection and pressure; all remembered
    class ToolState(colors: List<Color>, sizes: List<Float>, sizeIdx: Int = 1) {
        val colors = mutableStateListOf(*colors.toTypedArray())
        val sizes = mutableStateListOf(*sizes.toTypedArray())
        var colorIdx by mutableIntStateOf(0)
        var sizeIdx by mutableIntStateOf(sizeIdx)
    }
    private val states = mapOf(
        // Palette ORDER is part of the stored format (colorIdx indexes it): the first four keep the original pen order,
        // new colours may only be appended.
        Tool.Pen to ToolState(listOf(Color.Black, Color(0xFFD62828), Color(0xFF2F6FED), Color(0xFF2E9E4F), Color(0xFFF08A3C)), listOf(2f, 5f, 9f)),
        Tool.Highlighter to ToolState(listOf(Color(0xFFFFD60A), Color(0xFF34C759), Color(0xFFFF6FAE), Color(0xFFFF9F0A), Color(0xFF5AC8FA)), listOf(10f, 18f, 28f)),
        Tool.Marker to ToolState(listOf(Color.Black, Color(0xFF2F6FED), Color(0xFFD62828), Color(0xFF2E9E4F), Color(0xFFF08A3C)), listOf(4f, 8f, 14f)),
    )
    var mode by mutableStateOf(Mode.Draw); private set
    fun switchMode(m: Mode) {
        val keep = m == mode || (m == Mode.Shape && mode == Mode.Draw) // shape handles survive picking the shape tool
        mode = m
        if (m != Mode.Lasso && !keep) clearSelection()
    }
    var tool by mutableStateOf(Tool.Pen)
    var penStyle by mutableStateOf(Tool.Pen); private set // the pen type (Pen / Ball / Fountain) last used: what the pen button selects
    var lineStyle by mutableStateOf(LineStyle.Solid); private set // solid / dashed / dotted, for every pen type
    fun cyclePenType() { val t = listOf(Tool.Pen, Tool.Ball, Tool.Fountain); selectTool(t[(t.indexOf(penStyle) + 1) % t.size]); toast = penStyle.label }
    fun cycleLineStyle() { lineStyle = LineStyle.entries[(lineStyle.ordinal + 1) % LineStyle.entries.size]; penPrefs?.edit()?.putInt("lineStyle", lineStyle.ordinal)?.apply(); toast = "${lineStyle.label} line"; restyle(style = lineStyle) }
    private val ts get() = states.getValue(tool.base)
    val slotColors get() = ts.colors
    val sizePresets get() = ts.sizes
    var colorIdx: Int get() = ts.colorIdx; set(v) { ts.colorIdx = v }
    var sizeIdx: Int get() = ts.sizeIdx; set(v) { ts.sizeIdx = v }
    var pressureLevel by mutableIntStateOf(PenCurves.DEFAULT)
    val penSize get() = ts.sizes[ts.sizeIdx]
    /** Three highlighter opacity presets (each editable) and the chosen one; the default middle value is the old fixed 0.4. */
    val hlAlphas = mutableStateListOf(0.25f, 0.4f, 0.6f)
    var hlAlphaIdx by mutableIntStateOf(1); private set
    val hlAlpha get() = hlAlphas[hlAlphaIdx]
    fun selectHlAlpha(i: Int) { hlAlphaIdx = i; leaveForDraw(); penPrefs?.edit()?.putInt("hlAlphaIdx", i)?.apply(); restyle(alpha = hlAlpha) }
    fun setHlAlpha(v: Float) { hlAlphas[hlAlphaIdx] = v.coerceIn(0.1f, 0.9f); penPrefs?.edit()?.putFloat("hlAlpha$hlAlphaIdx", hlAlphas[hlAlphaIdx])?.apply() }
    private var brushKey: List<Any>? = null
    private var brushVal: Brush? = null
    /** Cached: building a native Brush on every read made the ink view re-initialise on each recomposition. */
    val brush: Brush get() {
        val st = if (tool.base == Tool.Pen) lineStyle else LineStyle.Solid
        val key = listOf(tool, ts.colors[ts.colorIdx], penSize, pressureLevel, st, hlAlpha)
        if (key != brushKey) { brushVal = Pens.brush(tool, ts.colors[ts.colorIdx], penSize, pressureLevel, st, hlAlpha); brushKey = key }
        return brushVal!!
    }
    var snap by mutableStateOf(Snap.Hold); private set
    fun cycleSnap() { snap = snap.next(); penPrefs?.edit()?.putInt("snap", snap.ordinal)?.apply() }
    val eraserSizes = listOf(14f, 30f, 64f) // screen px
    var eraserIdx by mutableIntStateOf(1); private set
    fun selectEraserSize(i: Int) { eraserIdx = i; penPrefs?.edit()?.putInt("eraserIdx", i)?.apply() }
    var eraserPartial by mutableStateOf(false); private set
    fun toggleEraserPartial() { eraserPartial = !eraserPartial; penPrefs?.edit()?.putBoolean("eraserPartial", eraserPartial)?.apply() }
    var eraserTarget by mutableStateOf(EraseTarget.All); private set
    fun cycleEraserTarget() { eraserTarget = EraseTarget.entries[(eraserTarget.ordinal + 1) % EraseTarget.entries.size]; penPrefs?.edit()?.putInt("eraserTarget", eraserTarget.ordinal)?.apply() }
    private var penPrefs: SharedPreferences? = null

    fun attachPen(p: SharedPreferences) {
        penPrefs = p
        for ((t, st) in states) {
            val k = t.name
            for (i in st.colors.indices) {
                // the very first version stored the pen's 4 colours/3 sizes without a tool prefix
                val key = if (p.contains("${k}_slot$i")) "${k}_slot$i" else if (t == Tool.Pen && p.contains("slot$i")) "slot$i" else null
                if (key != null) st.colors[i] = Color(p.getInt(key, 0))
            }
            for (i in st.sizes.indices) {
                val key = if (p.contains("${k}_size$i")) "${k}_size$i" else if (t == Tool.Pen && p.contains("size$i")) "size$i" else null
                if (key != null) st.sizes[i] = p.getFloat(key, st.sizes[i])
            }
            st.colorIdx = (if (p.contains("${k}_colorIdx")) p.getInt("${k}_colorIdx", 0) else if (t == Tool.Pen) p.getInt("colorIdx", 0) else 0).coerceIn(0, st.colors.lastIndex)
            st.sizeIdx = (if (p.contains("${k}_sizeIdx")) p.getInt("${k}_sizeIdx", 1) else if (t == Tool.Pen) p.getInt("sizeIdx", 1) else 1).coerceIn(0, st.sizes.lastIndex)
        }
        for (i in hlAlphas.indices) hlAlphas[i] = p.getFloat("hlAlpha$i", hlAlphas[i]).coerceIn(0.1f, 0.9f)
        hlAlphaIdx = p.getInt("hlAlphaIdx", 1).coerceIn(0, hlAlphas.lastIndex)
        pressureLevel = p.getInt("pressureLevel", PenCurves.DEFAULT).coerceIn(0, PenCurves.LEVELS - 1)
        tool = Tool.entries.getOrElse(p.getInt("tool", 0)) { Tool.Pen }
        if (tool.base == Tool.Pen) penStyle = tool
        lineStyle = LineStyle.entries.getOrElse(p.getInt("lineStyle", 0)) { LineStyle.Solid }
        snap = Snap.entries.getOrElse(p.getInt("snap", Snap.Hold.ordinal)) { Snap.Hold }
        shapeKind = ShapeKind.entries.getOrElse(p.getInt("shapeKind", 0)) { ShapeKind.Line }
        angleSnap = p.getBoolean("angleSnap", true)
        equalSides = p.getBoolean("equalSides", false)
        smoothing = p.getInt("smoothing", 0).coerceIn(0, 2)
        eraserIdx = p.getInt("eraserIdx", 1).coerceIn(0, eraserSizes.lastIndex)
        eraserPartial = p.getBoolean("eraserPartial", false)
        eraserTarget = EraseTarget.entries.getOrElse(p.getInt("eraserTarget", 0)) { EraseTarget.All }
    }

    fun selectTool(t: Tool) { tool = t; if (t.base == Tool.Pen) penStyle = t; switchMode(Mode.Draw); penPrefs?.edit()?.putInt("tool", t.ordinal)?.apply() }
    fun selectColor(i: Int) { colorIdx = i; leaveForDraw(); penPrefs?.edit()?.putInt("${tool.base.name}_colorIdx", i)?.apply(); restyle(color = slotColors[i]) }
    fun selectSize(i: Int) { sizeIdx = i; leaveForDraw(); penPrefs?.edit()?.putInt("${tool.base.name}_sizeIdx", i)?.apply(); restyle(size = penSize) }
    /** Choosing a colour or size goes back to writing, except in the shape tool. */
    private fun leaveForDraw() { if (mode != Mode.Shape) switchMode(Mode.Draw) }
    fun setSlotColor(i: Int, c: Color) { ts.colors[i] = c; penPrefs?.edit()?.putInt("${tool.base.name}_slot$i", c.toArgb())?.apply() }
    fun setPresetSize(v: Float) { ts.sizes[ts.sizeIdx] = v.coerceIn(1f, 40f); penPrefs?.edit()?.putFloat("${tool.base.name}_size${ts.sizeIdx}", ts.sizes[ts.sizeIdx])?.apply() }
    fun setPressure(l: Int) { pressureLevel = l; penPrefs?.edit()?.putInt("pressureLevel", l)?.apply() }

    fun perform(a: PenAction) = when (a) {
        PenAction.None -> Unit
        PenAction.ToggleEraser -> switchMode(if (mode == Mode.Erase) Mode.Draw else Mode.Erase)
        PenAction.Undo -> undo()
        PenAction.Redo -> redo()
        PenAction.NextColor -> selectColor((colorIdx + 1) % slotColors.size)
        PenAction.CycleSize -> selectSize((sizeIdx + 1) % sizePresets.size)
        PenAction.ThickerPen -> { setPresetSize(penSize + 1f); restyle(size = penSize) }
        PenAction.ThinnerPen -> { setPresetSize(penSize - 1f); restyle(size = penSize) }
    }

    // ---- strokes live per page in page-local coordinates; undo/redo is a list of per-page changes (ids, so page moves keep working)
    val strokes: List<Stroke> get() = pageStrokes[page?.id].orEmpty()
    fun strokesOf(id: String): List<Stroke> = pageStrokes[id].orEmpty()
    var selection by mutableStateOf<Set<Stroke>>(emptySet()); private set
    var selPage by mutableStateOf<String?>(null); private set

    private class Delta(val before: Map<String, List<Stroke>>, val after: Map<String, List<Stroke>>)
    private val history = mutableListOf<Delta>()
    private var histIdx by mutableIntStateOf(0)
    private var histSize by mutableIntStateOf(0)
    val canUndo get() = histIdx > 0
    val canRedo get() = histIdx < histSize

    /** Saves the pages [ids] and refreshes their thumbnails, both off the main thread. */
    private fun saveSoon(ids: Collection<String>) {
        val s = store ?: return
        val nb = nbId; val doc = pdf
        for (id in ids.toSet()) {
            val pg = pages.firstOrNull { it.id == id } ?: continue
            val snapshot = strokesOf(id)
            viewModelScope.launch(io) {
                // the notebook may have been moved to the Trash while this save was queued: never let that crash the app
                runCatching { PageFile.save(s.pageFile(nb, id), snapshot) }.onFailure { android.util.Log.w("InkPad", "save skipped: $it") }
            }
            viewModelScope.launch(thumbIo) {
                val bg = if (pg.pdfPage >= 0) runCatching { doc?.renderFit(pg.pdfPage, 420) }.getOrNull() else null
                runCatching { Thumbs.render(snapshot, pg, s.thumbFile(nb, id), bg) }
                withContext(Dispatchers.Main) { thumbVersion++ }
            }
        }
    }

    private fun record(before: Map<String, List<Stroke>>, after: Map<String, List<Stroke>>) {
        while (history.size > histIdx) history.removeAt(history.size - 1) // drop the redo branch
        history.add(Delta(before, after))
        if (history.size > 100) history.removeAt(0)
        histIdx = history.size; histSize = history.size
    }

    /** Sets the stroke lists of some pages as ONE undo step and saves them. */
    private fun commitPages(changes: Map<String, List<Stroke>>) {
        if (changes.isEmpty()) return
        val before = changes.keys.associateWith { strokesOf(it) }
        changes.forEach { (id, l) -> pageStrokes[id] = l }
        record(before, changes)
        saveSoon(changes.keys)
    }

    /** Replaces a hand-drawn line/ellipse/triangle/rectangle with the clean shape when snapping is on. */
    /** Smoothing level 0 Off / 1 Low / 2 High: light averaging of the finished stroke (the wet line you see while writing is raw). */
    var smoothing by mutableIntStateOf(0); private set
    fun chooseSmoothing(i: Int) { smoothing = i; penPrefs?.edit()?.putInt("smoothing", i)?.apply() }
    private fun smoothed(s: Stroke): Stroke {
        val passes = intArrayOf(0, 3, 10)[smoothing.coerceIn(0, 2)]
        return if (passes == 0 || s.inputs.size < 5) s else StrokeOps.withXY(s, Geom.smooth(StrokeOps.points(s), passes))
    }

    private fun snapped(s: Stroke): Stroke {
        if (snap != Snap.Always || s.inputs.size < 6) return s // "Hold" already happened while the pen was down (shapePen)
        val pts = StrokeOps.points(s)
        val shape = Shapes.classify(pts)?.let { if (it is Shape.Line) Shapes.drawn(ShapeKind.Line, it.a, it.b, false, angleStep) else it } ?: return s
        android.util.Log.d("InkPad", "snapped to ${shape::class.simpleName}")
        return StrokeOps.fromPoints(s, Shapes.outline(shape, pts.map { it.pressure }.average().toFloat()))
    }

    /** Wet strokes arrive in document coordinates: each goes to the page its first point is on, shifted into page coordinates. */
    fun onStrokesFinished(finished: List<Stroke>) {
        val add = HashMap<String, MutableList<Stroke>>()
        val scribbled = HashMap<String, MutableSet<Stroke>>()
        for (st in finished) {
            val i = layout.pageAt(st.inputs.get(0).y).coerceIn(0, pages.lastIndex)
            val id = pages[i].id
            loadNow(id)
            val local = StrokeOps.translate(st, 0f, -layout.tops[i])
            val others = strokesOf(id)
            val hit = if (tool != Tool.Highlighter && local.inputs.size >= 12) Scribble.victims(StrokeOps.points(local), others.map { StrokeOps.points(it) }) else emptyList()
            if (hit.isNotEmpty()) scribbled.getOrPut(id) { HashSet() }.addAll(hit.map { others[it] })
            val sn = snapped(local)
            val pg = pages[i]
            val kept = if (sn.inputs.size < 2) listOf(sn) else {
                val pts = StrokeOps.points(sn)
                val runs = Geom.clipRect(pts, pg.w, pg.h)
                if (runs.size == 1 && runs[0] === pts) listOf(if (sn === local) smoothed(local) else sn) else runs.map { StrokeOps.fromPoints(sn, it) } // shortcut: a stroke that ran off the page loses its tilt data
            }
            add.getOrPut(id) { strokesOf(id).toMutableList() }.addAll(kept)
            if (id in scribbled) scribbled.getValue(id).addAll(kept)
        }
        commitPages(add) // the scribble is first kept as ordinary ink, so the erase below is its own undo step
        if (scribbled.isNotEmpty()) {
            commitPages(scribbled.mapValues { (id, gone) -> strokesOf(id).filter { it !in gone } })
            toast = "Scribble erased"; toastAction = "Undo" to { undo() }
        }
    }


    fun undo() {
        if (!canUndo) return
        val d = history[--histIdx]
        d.before.forEach { (id, l) -> pageStrokes[id] = l }
        clearSelection(); saveSoon(d.before.keys)
    }

    fun redo() {
        if (!canRedo) return
        val d = history[histIdx++]
        d.after.forEach { (id, l) -> pageStrokes[id] = l }
        clearSelection(); saveSoon(d.after.keys)
    }

    // ---- debug helpers, reachable only in debuggable builds (see MainActivity): fill pages with strokes to measure drawing performance
    fun debugFill(perPage: Int, pageCount: Int) { viewModelScope.launch(Dispatchers.Default) {
        val rnd = java.util.Random(1)
        val brush = Pens.brush(Tool.Pen, Color.Black, 3f, 2)
        for (pi in 0 until minOf(pageCount, pages.size)) {
            val id = pages[pi].id
            val list = ArrayList<Stroke>(perPage)
            repeat(perPage) {
                val b = androidx.ink.strokes.MutableStrokeInputBatch()
                var x = rnd.nextFloat() * 1900f + 100f; var y = rnd.nextFloat() * 2800f + 150f; var t = 0L
                repeat(30) { x += rnd.nextFloat() * 7f - 2.5f; y += rnd.nextFloat() * 7f - 3.5f; b.add(androidx.ink.brush.InputToolType.STYLUS, x, y, t); t += 8 }
                list += Stroke(brush, b)
            }
            withContext(Dispatchers.Main) { commitPages(mapOf(id to list)) } // saved to disk too, so later runs load them cold
        }
    } }

    fun debugZoom(factor: Float) { val c = Offset(viewSize.width / 2f, viewSize.height / 2f); transform(c, Offset.Zero, factor / zoom * zoom) }

    fun clear() { val id = page?.id ?: return; clearSelection(); if (strokesOf(id).isNotEmpty()) commitPages(mapOf(id to emptyList())) }

    // ---- lasso: draw a loop with the pen to select strokes of one page, drag inside the selection to move it
    val lassoPts = mutableStateListOf<Offset>() // screen points of the loop being drawn
    var moveDelta by mutableStateOf(Offset.Zero); private set // page-local offset of the selection while dragging
    var selBounds by mutableStateOf<Rect?>(null); private set  // page-local bounds of the selection

    private fun toDoc(p: Offset) = Offset((p.x - pan.x) / zoom, (p.y - pan.y) / zoom)
    private fun indexOfPage(id: String?) = pages.indexOfFirst { it.id == id }

    private fun boundsOf(sel: Collection<Stroke>): Rect? {
        var r: Rect? = null
        for (st in sel) { val b = st.shape.computeBoundingBox() ?: continue
            val rb = Rect(b.xMin, b.yMin, b.xMax, b.yMax); r = r?.let { Rect(minOf(it.left, rb.left), minOf(it.top, rb.top), maxOf(it.right, rb.right), maxOf(it.bottom, rb.bottom)) } ?: rb }
        return r
    }

    fun lassoStart(p: Offset) { clearSelection(); lassoPts.clear(); lassoPts.add(p) }
    fun lassoMove(p: Offset) { lassoPts.add(p) }
    fun lassoEnd() {
        val doc = lassoPts.map { toDoc(it) }
        lassoPts.clear()
        if (doc.size < 3 || pages.isEmpty()) return
        val i = layout.pageAt(doc[0].y).coerceIn(0, pages.lastIndex) // the page where the loop starts
        val id = pages[i].id; val top = layout.tops[i]
        val list = strokesOf(id)
        val hit = Geom.selected(list.map { StrokeOps.points(it) }, doc.map { P(it.x, it.y - top) })
        selection = hit.map { list[it] }.toSet()
        selPage = if (selection.isEmpty()) null else id
        selBounds = boundsOf(selection)
    }
    fun hitSelection(screen: Offset): Boolean {
        val b = selBounds ?: return false
        val i = indexOfPage(selPage); if (i < 0) return false
        val d = toDoc(screen); val m = 24f / zoom
        val x = d.x; val y = d.y - layout.tops[i]
        return x in (b.left - m)..(b.right + m) && y in (b.top - m)..(b.bottom + m)
    }
    fun moveBy(screenDelta: Offset) { moveDelta += screenDelta / zoom }
    fun moveEnd() {
        val d = moveDelta; moveDelta = Offset.Zero
        val id = selPage ?: return
        if (selection.isEmpty() || d == Offset.Zero) return
        val moved = selection.associateWith { StrokeOps.translate(it, d.x, d.y) }
        commitPages(mapOf(id to strokesOf(id).map { moved[it] ?: it }))
        selection = moved.values.toSet(); selBounds = boundsOf(selection)
    }
    fun deleteSelection() {
        val id = selPage ?: return
        val gone = selection; clearSelection()
        if (gone.isNotEmpty()) commitPages(mapOf(id to strokesOf(id).filter { it !in gone }))
    }
    // clipboard: strokes in page-local coordinates; paste goes onto the page in view (nudged when it is the page they came from)
    private var clip: List<Stroke> = emptyList(); private var clipPage: String? = null; private var pasteN = 0
    var hasClip by mutableStateOf(false); private set
    fun copySelection() { if (selection.isEmpty()) return; clip = selection.toList(); clipPage = selPage; pasteN = 0; hasClip = true; toast = "Copied ${clip.size}" }
    fun pasteHere() {
        val id = page?.id ?: return
        if (clip.isEmpty()) return
        val d = if (id == clipPage) 48f * ++pasteN else 0f
        val added = clip.map { StrokeOps.translate(it, d, d) }
        commitPages(mapOf(id to strokesOf(id) + added))
        selection = added.toSet(); selPage = id; selBounds = boundsOf(selection)
    }
    fun rotateSelection() {
        val id = selPage ?: return; val b = selBounds ?: return
        if (selection.isEmpty()) return
        val rotated = selection.associateWith { StrokeOps.rotate90(it, b.center.x, b.center.y) }
        commitPages(mapOf(id to strokesOf(id).map { rotated[it] ?: it }))
        selection = rotated.values.toSet(); selBounds = boundsOf(selection)
    }
    fun clearSelection() { selection = emptySet(); selPage = null; selBounds = null; moveDelta = Offset.Zero; clearShape() }

    // ---- shapes: the shape tool, hold-to-shape and handle editing. All geometry is in page-local coordinates.
    var shapeKind by mutableStateOf(ShapeKind.Line); private set
    fun chooseShapeKind(k: ShapeKind) { shapeKind = k; shapeSel = null; penPrefs?.edit()?.putInt("shapeKind", k.ordinal)?.apply() }
    var angleSnap by mutableStateOf(true); private set
    fun toggleAngleSnap() { angleSnap = !angleSnap; penPrefs?.edit()?.putBoolean("angleSnap", angleSnap)?.apply(); toast = if (angleSnap) "Angles snap to 15°" else "Free angles" }
    var equalSides by mutableStateOf(false); private set
    fun toggleEqualSides() { equalSides = !equalSides; penPrefs?.edit()?.putBoolean("equalSides", equalSides)?.apply(); toast = if (equalSides) "Square / circle / equal triangle" else "Any proportions" }
    private val angleStep get() = if (angleSnap && mode == Mode.Shape) (Math.PI / 12).toFloat() else 0f // hold-to-shape is always free-hand

    var shapeSel by mutableStateOf<ShapeSel?>(null); private set
    var shapeLive by mutableStateOf<ShapeLive?>(null); private set

    private var gesture = ShapeGesture.None
    private var penDown = false
    private var taken = false            // this pen contact belongs to the shape code: the wet ink must not see it
    private var gPage = ""
    private var gStart = P(0f, 0f)       // where the pen went down, the hold anchor, or the grab point
    private var gLast = P(0f, 0f)
    private var gBase: Shape? = null     // the shape being adjusted, as it was when the drag began
    private var gHandle = 0
    private var gMoved = false
    private val gPts = ArrayList<P>()
    private var holdJob: kotlinx.coroutines.Job? = null

    private fun clearShape() {
        holdJob?.cancel(); shapeSel = null; shapeLive = null
        gesture = if (taken) ShapeGesture.Ignore else ShapeGesture.None
    }

    private fun loadNow(id: String) { if (!pageStrokes.containsKey(id)) pageStrokes[id] = PageFile.load(store!!.pageFile(nbId, id)) } // not loaded yet (a fast flick): load it now, never drop a stroke

    /** Every pen event, before the ink view sees it. True = taken for shapes, so the ink view must not draw with it. */
    fun shapePen(screen: Offset, pressed: Boolean, fresh: Boolean, pressure: Float): Boolean {
        if (mode != Mode.Draw && mode != Mode.Shape) { penDown = false; taken = false; return false }
        if (pressed && (fresh || !penDown)) { penDown = true; shapeDown(screen, pressure) }
        else if (pressed) shapeMove(screen, pressure)
        else if (penDown) { penDown = false; val t = taken; shapeUp(); return t }
        else return false
        return taken
    }

    private fun localOn(id: String, screen: Offset): P? {
        val i = indexOfPage(id); if (i < 0) return null
        val d = toDoc(screen)
        return P(d.x, d.y - layout.tops[i])
    }

    private fun shapeDown(screen: Offset, pressure: Float) {
        holdJob?.cancel(); shapeLive = null; taken = false; gMoved = false; gesture = ShapeGesture.None
        if (pages.isEmpty()) return
        val sel = shapeSel
        if (sel != null) {
            val p = localOn(sel.page, screen)
            if (p != null) {
                val hs = Shapes.handles(sel.shape)
                val k = hs.indices.minByOrNull { Geom.dist(p, hs[it]) }!!
                val onHandle = Geom.dist(p, hs[k]) * zoom < HANDLE_HIT_PX
                if (onHandle || (mode == Mode.Shape && near(sel.stroke, p))) {
                    gesture = if (onHandle) ShapeGesture.Handle else ShapeGesture.Moving
                    taken = true; gPage = sel.page; gHandle = k; gStart = p; gBase = sel.shape
                    return
                }
            }
        }
        val d = toDoc(screen)
        val i = layout.pageAt(d.y).coerceIn(0, pages.lastIndex)
        val p = P(d.x, d.y - layout.tops[i], 0L, pressure)
        gPage = pages[i].id; gStart = p; gLast = p
        if (mode == Mode.Shape) {
            taken = true
            if (!onPage(screen)) { shapeSel = null; gesture = ShapeGesture.Ignore; return }
            loadNow(gPage); gesture = ShapeGesture.Press // a tap or a new shape: decided by whether the pen moves
        } else {
            shapeSel = null // writing anywhere else dismisses the handles
            if (snap != Snap.Off && onPage(screen)) { loadNow(gPage); gesture = ShapeGesture.HoldWatch; gPts.clear(); gPts.add(p); startHold() }
        }
    }

    private fun startHold() {
        holdJob?.cancel()
        holdJob = viewModelScope.launch {
            kotlinx.coroutines.delay(HOLD_MS)
            if (gesture != ShapeGesture.HoldWatch) return@launch
            var shape = Shapes.classify(gPts) ?: return@launch
            if (shape is Shape.Line) shape = Shapes.drawn(ShapeKind.Line, shape.a, shape.b, false, angleStep)
            gesture = ShapeGesture.Held; taken = true; gBase = shape; gStart = gPts.last(); gMoved = false
            preview(shape, brush, null, gPts.map { it.pressure }.average().toFloat())
        }
    }

    private fun preview(shape: Shape, brush: Brush, replaces: Stroke?, pressure: Float) {
        shapeLive = ShapeLive(gPage, shape, StrokeOps.fromPoints(brush, Shapes.outline(shape, pressure.coerceIn(0.05f, 1f))), replaces)
    }

    private fun shapeMove(screen: Offset, pressure: Float) {
        val i = indexOfPage(gPage); if (i < 0) return
        val p = (localOn(gPage, screen) ?: return).copy(pressure = pressure)
        val pg = pages[i]
        val onPaper = p.copy(x = p.x.coerceIn(0f, pg.w), y = p.y.coerceIn(0f, pg.h))
        val base = gBase
        when (gesture) {
            ShapeGesture.HoldWatch -> { gPts.add(p); if (Geom.dist(p, gLast) > HOLD_RADIUS) { gLast = p; startHold() } }
            ShapeGesture.Held -> {
                if (!gMoved && Geom.dist(p, gStart) > HOLD_RADIUS) gMoved = true
                val live = shapeLive ?: return
                if (gMoved && base != null) preview(Shapes.adjustHeld(base, gStart, p, angleStep), live.stroke.brush, null, live.stroke.inputs.get(0).pressure)
            }
            ShapeGesture.Press, ShapeGesture.Drawing -> {
                if (gesture == ShapeGesture.Press && Geom.dist(p, gStart) * zoom < TAP_SLOP_PX) return
                gesture = ShapeGesture.Drawing; shapeSel = null
                preview(Shapes.drawn(shapeKind, gStart.copy(pressure = 1f), onPaper.copy(pressure = 1f), equalSides, angleStep), brush, null, NEW_PRESSURE)
            }
            ShapeGesture.Handle, ShapeGesture.Moving -> {
                val sel = shapeSel ?: return
                if (base == null || (!gMoved && Geom.dist(p, gStart) * zoom < TAP_SLOP_PX)) return
                gMoved = true
                val shape = if (gesture == ShapeGesture.Moving) Shapes.moved(base, p.x - gStart.x, p.y - gStart.y)
                    else Shapes.dragHandle(base, gHandle, p.copy(pressure = 1f, t = 0L), equalSides, angleStep)
                preview(shape, sel.stroke.brush, sel.stroke, sel.stroke.inputs.get(0).pressure)
            }
            ShapeGesture.None, ShapeGesture.Ignore -> {}
        }
    }

    private fun shapeUp() {
        holdJob?.cancel()
        val g = gesture; val live = shapeLive
        gesture = ShapeGesture.None; shapeLive = null; taken = false
        if (g == ShapeGesture.Press) selectShapeAt(gStart)
        else if (live != null) putShape(live.page, live.shape, live.stroke, live.replaces)
    }

    /** Adds [stroke] (or swaps it in for [replaces]) as one undo step, cut to the page, and leaves its handles showing. */
    private fun putShape(id: String, shape: Shape, stroke: Stroke, replaces: Stroke?) {
        val pg = pages.firstOrNull { it.id == id } ?: return
        val pts = StrokeOps.points(stroke)
        val runs = Geom.clipRect(pts, pg.w, pg.h)
        if (runs.isEmpty()) return // dragged fully off the page: keep the original
        val whole = runs.size == 1 && runs[0] === pts
        val added = if (whole) listOf(stroke) else runs.map { StrokeOps.fromPoints(stroke.brush, it) }
        val list = strokesOf(id)
        if (replaces != null && replaces !in list) return
        commitPages(mapOf(id to if (replaces == null) list + added else list.flatMap { if (it === replaces) added else listOf(it) }))
        shapeSel = if (whole) ShapeSel(id, stroke, shape) else null
    }

    /** True when page point [p] is on the line of [s], with a finger-sized margin. */
    private fun near(s: Stroke, p: P): Boolean {
        val tol = maxOf(SHAPE_TAP_PX / zoom, s.brush.size)
        val box = s.shape.computeBoundingBox() ?: return false
        if (p.x < box.xMin - tol || p.x > box.xMax + tol || p.y < box.yMin - tol || p.y > box.yMax + tol) return false
        return StrokeOps.points(s).zipWithNext().any { (a, b) ->
            val dx = b.x - a.x; val dy = b.y - a.y; val l2 = dx * dx + dy * dy
            val t = if (l2 == 0f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / l2).coerceIn(0f, 1f)
            kotlin.math.hypot(p.x - a.x - t * dx, p.y - a.y - t * dy) <= tol
        }
    }

    /** Tap with the shape tool: the topmost shape under the pen gets handles; anywhere else dismisses them. */
    private fun selectShapeAt(p: P) {
        shapeSel = strokesOf(gPage).asReversed().firstNotNullOfOrNull { st ->
            if (!near(st, p)) null else Shapes.recognise(StrokeOps.points(st))?.let { ShapeSel(gPage, st, it) }
        }
    }

    /** Applies a changed colour, thickness, line style or opacity to the shape with handles (shape tool only). */
    fun restyle(color: Color? = null, size: Float? = null, style: LineStyle? = null, alpha: Float? = null) {
        if (mode != Mode.Shape) return
        val sel = shapeSel ?: return
        val old = sel.stroke.brush
        val t = Pens.toolOf(old.family)
        val c = (color ?: old.composeColor).copy(alpha = if (t == Tool.Highlighter) alpha ?: old.composeColor.alpha else 1f)
        val family = Pens.family(t, Pens.levelOf(old.family), if (t.base == Tool.Pen) style ?: Pens.styleOf(old.family) else LineStyle.Solid)
        val new = Brush.createWithComposeColor(family, c, size ?: old.size, old.epsilon)
        if (new.colorLong == old.colorLong && new.size == old.size && new.family == old.family) return
        putShape(sel.page, sel.shape, StrokeOps.fromPoints(new, StrokeOps.points(sel.stroke)), sel.stroke)
    }

    fun deleteShape() {
        val sel = shapeSel ?: return
        shapeSel = null
        commitPages(mapOf(sel.page to strokesOf(sel.page).filter { it !== sel.stroke }))
    }

    // ---- stroke eraser: live while dragging (across pages), one undo step when the pen lifts
    private var prev: MutableVec? = null
    private var eraseBefore: HashMap<String, List<Stroke>>? = null

    fun eraseStart() { prev = null; eraseBefore = HashMap() }

    fun erase(screenX: Float, screenY: Float) {
        val d = toDoc(Offset(screenX, screenY))
        val p = prev ?: MutableVec(d.x, d.y) // first contact erases under the pen too, so a tap works
        prev = MutableVec(d.x, d.y)
        val pad = eraserSizes[eraserIdx] / zoom
        val len = kotlin.math.hypot(d.x - p.x, d.y - p.y)
        val n = kotlin.math.ceil(len / (pad / 2f)).toInt().coerceAtLeast(1) // circle stamps along the move: no gaps when the pen is fast
        for (i in layout.visible(minOf(p.y, d.y) - pad, maxOf(p.y, d.y) + pad)) {
            val pg = pages.getOrNull(i) ?: continue
            val list = pageStrokes[pg.id] ?: continue
            val top = layout.tops[i]
            val box = MutableParallelogram().populateFromSegmentAndPadding(MutableSegment(MutableVec(p.x, p.y - top), MutableVec(d.x + 0.01f, d.y - top)), pad)
            val hit = list.filter { eraserTarget.allows(it) && box.intersects(it.shape, AffineTransform.IDENTITY) }
            if (hit.isEmpty()) continue
            val repl = HashMap<Stroke, List<Stroke>>()
            for (s in hit) {
                if (!eraserPartial) { repl[s] = emptyList(); continue }
                val r = pad + s.brush.size / 2f // the circle reaches the stroke's edge, not only its centre line
                var pieces: List<List<P>> = listOf(StrokeOps.points(s)); var changed = false
                for (k in 1..n) {
                    val cx = p.x + (d.x - p.x) * k / n; val cy = p.y + (d.y - p.y) * k / n - top
                    pieces = pieces.flatMap { pc -> Geom.cut(pc, cx, cy, r)?.also { changed = true } ?: listOf(pc) }
                }
                if (changed) repl[s] = pieces.map { StrokeOps.fromPoints(s, it) }
            }
            if (repl.isEmpty()) continue
            eraseBefore?.putIfAbsent(pg.id, list); pageStrokes[pg.id] = list.flatMap { repl[it] ?: listOf(it) }
        }
    }

    fun eraseEnd() {
        prev = null
        val before = eraseBefore; eraseBefore = null
        if (before.isNullOrEmpty()) return
        record(before, before.keys.associateWith { strokesOf(it) })
        saveSoon(before.keys)
    }

    companion object {
        private const val HOLD_MS = 350L
        private const val HOLD_RADIUS = 10f       // page units: less movement than this is a resting pen
        private const val HANDLE_HIT_PX = 36f
        private const val SHAPE_TAP_PX = 24f
        private const val TAP_SLOP_PX = 10f
        private const val NEW_PRESSURE = 0.5f     // drawn shapes have no pen pressure of their own
        private const val MAX_ZOOM = 6f
        private const val OVERSCROLL_TARGET = 300f   // px of stretch (visible) that fills the ring
        private const val OVERSCROLL_RESISTANCE = 0.55f // the end follows the finger at about half speed
        const val OVERSCROLL_TARGET_PX = OVERSCROLL_TARGET
        val DEFAULT_COLORS = listOf(Color.Black, Color(0xFFD62828), Color(0xFF2F6FED), Color(0xFF2E9E4F))
    }
}
