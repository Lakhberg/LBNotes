package dev.lakhberg.inkpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class NotebookStoreTest {
    // notebooks/ inside a private temp folder, so each test also gets its own trash/ next to it
    private fun store() = NotebookStore(Files.createTempDirectory("nb").toFile().resolve("notebooks").also { it.mkdirs() })

    @Test fun roundTripKeepsEverything() {
        val s = store()
        val m = NotebookMeta("abc", "Physics", "Uni", listOf(PageMeta("p1", 2136f, 3200f, Template.Dots), PageMeta("p2", 2136f, 3021f, Template.Blank, pdfPage = 4)), pdf = "source.pdf", created = 42L)
        s.save(m)
        assertEquals(m, s.load("abc"))
    }

    @Test fun tagsAndPageColourSurviveSaveAndOldFilesLoad() {
        val s = store()
        val m = NotebookMeta("t1", "Tagged", "", listOf(PageMeta("p1", bg = PageBg.Black)), tags = listOf("exam", "math"))
        s.save(m)
        assertEquals(listOf("exam", "math"), s.load("t1")!!.tags)
        assertEquals(PageBg.Black, s.load("t1")!!.pages[0].bg)
        val old = s.dir("t1").resolve("meta.json"); old.writeText("""{"title":"Old","folder":"F","created":1,"pages":[{"id":"p","w":2136,"h":3200,"paper":"Grid","pdfPage":-1}]}""")
        val l = s.load("t1")!!
        assertEquals(emptyList<String>(), l.tags); assertEquals(PageBg.Cream, l.pages[0].bg)
    }

    @Test fun createListDelete() {
        val s = store()
        val a = s.create("A"); val b = s.create("B", "Work")
        assertEquals(setOf(a.id, b.id), s.list().map { it.id }.toSet())
        assertEquals(1, s.load(a.id)!!.pages.size)
        s.delete(a.id)
        assertEquals(listOf(b.id), s.list().map { it.id })
        assertNull(s.load(a.id))
    }

    @Test fun damagedMetaIsSkippedNotFatal() {
        val s = store()
        val ok = s.create("ok")
        s.dir("broken").mkdirs(); s.dir("broken").resolve("meta.json").writeText("{ not json")
        assertEquals(listOf(ok.id), s.list().map { it.id })
    }

    @Test fun pageFilesAreSeparatePerPageId() {
        val s = store()
        assertTrue(s.pageFile("n", "a") != s.pageFile("n", "b"))
        assertEquals("a.ink", s.pageFile("n", "a").name)
        assertEquals("a.png", s.thumbFile("n", "a").name)
    }

    @Test fun trashedPagesSurviveTheRoundTrip() {
        val s = store()
        val m = NotebookMeta("n", "T", "", listOf(PageMeta("a")), trashed = listOf(TrashedPage(PageMeta("b", paper = Template.Grid, pdfPage = 2), 1234L)))
        s.save(m)
        assertEquals(m, s.load("n"))
    }

    @Test fun notebookTrashRestoreAndPurge() {
        val s = store()
        val a = s.create("A"); val b = s.create("B")
        s.pageFile(a.id, a.pages[0].id).writeText("ink")
        s.trashNotebook(a.id)
        assertEquals(listOf(b.id), s.list().map { it.id })
        assertEquals(listOf(a.id), s.listTrash().map { it.first.id })
        s.restoreNotebook(a.id)
        assertEquals(setOf(a.id, b.id), s.list().map { it.id }.toSet())
        assertEquals("ink", s.pageFile(a.id, a.pages[0].id).readText()) // the writing came back with it
        assertTrue(s.listTrash().isEmpty())
        s.trashNotebook(b.id); s.purgeNotebook(b.id)
        assertTrue(s.listTrash().isEmpty())
    }

    @Test fun oldTrashIsPurgedButRecentIsKept() {
        val s = store()
        val old = s.create("old"); val fresh = s.create("fresh")
        s.trashNotebook(old.id); s.trashNotebook(fresh.id)
        s.trashDir(old.id).resolve("trashed_at").writeText((System.currentTimeMillis() - 31L * 24 * 3600 * 1000).toString())
        s.purgeOldTrash()
        assertEquals(listOf(fresh.id), s.listTrash().map { it.first.id })
    }

    @Test fun pageFilesMoveToTrashAndBack() {
        val s = store()
        val m = s.create("N")
        val pid = m.pages[0].id
        s.pageFile(m.id, pid).writeText("strokes")
        s.trashPageFiles(m.id, pid)
        assertTrue(!s.pageFile(m.id, pid).exists())
        s.restorePageFiles(m.id, pid)
        assertEquals("strokes", s.pageFile(m.id, pid).readText())
    }
}
