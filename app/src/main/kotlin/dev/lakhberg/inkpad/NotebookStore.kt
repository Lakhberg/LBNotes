package dev.lakhberg.inkpad

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

const val PAGE_W = 2136f // world units; the Pad 8 screen is 2136 x 3200 px, so a new page fills it at zoom 1
const val PAGE_H = 3200f

/** [pdfPage] is the page index inside the notebook's PDF, or -1 for a plain page. */
data class PageMeta(val id: String, val w: Float = PAGE_W, val h: Float = PAGE_H, val paper: Template = Template.Blank, val pdfPage: Int = -1, val bg: PageBg = PageBg.Cream, val level: Float = 0.5f)

/** A page deleted from a notebook; its files wait in <notebook>/trash/ until restored or 30 days pass. */
data class TrashedPage(val page: PageMeta, val at: Long)

/** [pdf] is the file name of the imported PDF inside the notebook folder (null for plain notebooks). */
data class NotebookMeta(val id: String, val title: String, val folder: String, val pages: List<PageMeta>, val pdf: String? = null, val created: Long = System.currentTimeMillis(), val trashed: List<TrashedPage> = emptyList(), val tags: List<String> = emptyList(), val modified: Long = 0L)

fun newId() = UUID.randomUUID().toString().take(8)

/**
 * notebooks/<id>/meta.json (title, folder, ordered pages with their size/paper/pdf page), <pageId>.ink per page,
 * <pageId>.png thumbnail (regenerable). Page ids are stable, so reordering/deleting never renames files.
 */
class NotebookStore(private val root: File) {
    fun dir(nb: String) = File(root, nb)
    fun pageFile(nb: String, page: String) = File(dir(nb), "$page.ink")
    fun thumbFile(nb: String, page: String) = File(dir(nb), "$page.png")

    fun list(): List<NotebookMeta> =
        (root.listFiles { f -> f.isDirectory } ?: emptyArray()).mapNotNull { load(it.name)?.let { m -> m.copy(modified = modified(m.id)) } }.sortedByDescending { it.created }

    private fun pageOf(p: JSONObject) = PageMeta(p.getString("id"), p.optDouble("w", PAGE_W.toDouble()).toFloat(), p.optDouble("h", PAGE_H.toDouble()).toFloat(),
        Template.entries.firstOrNull { it.name == p.optString("paper") } ?: Template.Blank, p.optInt("pdfPage", -1),
        PageBg.entries.firstOrNull { it.name == p.optString("bg") } ?: PageBg.Cream, p.optDouble("level", 0.5).toFloat())
    private fun jsonOf(p: PageMeta) = JSONObject().put("id", p.id).put("w", p.w.toDouble()).put("h", p.h.toDouble()).put("paper", p.paper.name).put("pdfPage", p.pdfPage).put("bg", p.bg.name).put("level", p.level.toDouble())

    fun load(id: String, base: File = root): NotebookMeta? = try {
        val j = JSONObject(File(File(base, id), "meta.json").readText())
        val pages = j.getJSONArray("pages")
        val tr = j.optJSONArray("trashed")
        val tg = j.optJSONArray("tags")
        NotebookMeta(
            id, j.getString("title"), j.optString("folder", ""),
            List(pages.length()) { pageOf(pages.getJSONObject(it)) },
            j.optString("pdf").ifEmpty { null }, j.optLong("created", 0L),
            if (tr == null) emptyList() else List(tr.length()) { TrashedPage(pageOf(tr.getJSONObject(it)), tr.getJSONObject(it).optLong("at", 0L)) },
            if (tg == null) emptyList() else List(tg.length()) { tg.getString(it) },
        )
    } catch (e: Exception) { null }

    fun save(m: NotebookMeta) {
        val j = JSONObject().put("title", m.title).put("folder", m.folder).put("created", m.created).put("tags", JSONArray(m.tags))
        m.pdf?.let { j.put("pdf", it) }
        j.put("pages", JSONArray().also { a -> m.pages.forEach { a.put(jsonOf(it)) } })
        j.put("trashed", JSONArray().also { a -> m.trashed.forEach { a.put(jsonOf(it.page).put("at", it.at)) } })
        dir(m.id).mkdirs()
        val f = File(dir(m.id), "meta.json"); val tmp = File(dir(m.id), "meta.json.tmp")
        tmp.writeText(j.toString()); tmp.renameTo(f) // atomic like the page files
    }

    /** Last time anything in the notebook changed (derived from file times, so the file format stays as it is). */
    fun modified(id: String): Long = (dir(id).listFiles() ?: emptyArray()).maxOfOrNull { it.lastModified() } ?: 0L

    fun create(title: String, folder: String = "", paper: Template = Template.Blank, bg: PageBg = PageBg.Cream, level: Float = 0.5f): NotebookMeta =
        NotebookMeta(newId(), title, folder, listOf(PageMeta(newId(), paper = paper, bg = bg, level = level))).also { save(it) }

    fun delete(id: String) { dir(id).deleteRecursively() }

    // ---- notebook trash: whole folders move to files/trash/<id>/ with a timestamp, restorable for 30 days
    private val trashRoot get() = File(root.parentFile, "trash")
    fun trashDir(id: String) = File(trashRoot, id)

    fun trashNotebook(id: String) {
        trashRoot.mkdirs()
        File(trashRoot, id).deleteRecursively()
        if (!dir(id).renameTo(File(trashRoot, id))) { dir(id).copyRecursively(File(trashRoot, id), true); dir(id).deleteRecursively() }
        File(trashRoot, "$id/trashed_at").writeText(System.currentTimeMillis().toString())
    }

    fun listTrash(): List<Pair<NotebookMeta, Long>> =
        (trashRoot.listFiles { f -> f.isDirectory } ?: emptyArray()).mapNotNull { d ->
            load(d.name, trashRoot)?.let { it to (File(d, "trashed_at").takeIf { f -> f.exists() }?.readText()?.trim()?.toLongOrNull() ?: 0L) }
        }.sortedByDescending { it.second }

    fun restoreNotebook(id: String) {
        val src = File(trashRoot, id)
        File(src, "trashed_at").delete()
        val target = if (dir(id).exists()) File(root, newId()).also { /* id clash: restore as a copy */ } else dir(id)
        root.mkdirs()
        if (!src.renameTo(target)) { src.copyRecursively(target, true); src.deleteRecursively() }
    }

    fun purgeNotebook(id: String) { File(trashRoot, id).deleteRecursively() }
    fun purgeOldTrash(maxAgeMs: Long = 30L * 24 * 3600 * 1000) = listTrash().filter { System.currentTimeMillis() - it.second > maxAgeMs }.forEach { purgeNotebook(it.first.id) }

    // ---- page trash inside a notebook: files move to <notebook>/trash/
    fun trashPageFiles(nb: String, page: String) {
        val t = File(dir(nb), "trash").also { it.mkdirs() }
        pageFile(nb, page).takeIf { it.exists() }?.renameTo(File(t, "$page.ink"))
        thumbFile(nb, page).delete()
    }
    fun restorePageFiles(nb: String, page: String) { File(File(dir(nb), "trash"), "$page.ink").takeIf { it.exists() }?.renameTo(pageFile(nb, page)) }
    fun purgePageFiles(nb: String, page: String) { File(File(dir(nb), "trash"), "$page.ink").delete() }

    /**
     * First run after the upgrade: the old single notebook (page<n>.ink in filesDir, paper in prefs "notebook")
     * becomes "Notebook 1". Files are copied, never moved or deleted, so the old data stays as a backup.
     */
    fun migrateLegacy(filesDir: File, legacy: SharedPreferences) {
        if (root.exists() && list().isNotEmpty()) return
        val count = legacy.getInt("pageCount", 1).coerceAtLeast(1)
        val pages = List(count) { i ->
            val p = PageMeta(newId(), paper = Template.entries.firstOrNull { it.name == legacy.getString("tpl$i", null) } ?: Template.Blank)
            val old = File(filesDir, "page${i + 1}.ink")
            if (old.exists()) { dir("migrating").mkdirs(); old.copyTo(File(dir("migrating"), "${p.id}.ink"), overwrite = true) }
            p
        }
        val nb = NotebookMeta(newId(), "Notebook 1", "", pages)
        dir(nb.id).mkdirs()
        dir("migrating").listFiles()?.forEach { it.copyTo(File(dir(nb.id), it.name), overwrite = true) }
        dir("migrating").deleteRecursively()
        save(nb)
    }
}
