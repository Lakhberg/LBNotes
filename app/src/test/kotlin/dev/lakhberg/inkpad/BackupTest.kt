package dev.lakhberg.inkpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupTest {
    private fun store() = NotebookStore(Files.createTempDirectory("bk").toFile().resolve("notebooks").also { it.mkdirs() })

    @Test fun backupRoundTripRestoresIntoAFreshStore() {
        val a = store()
        val nb = a.create("Maths"); a.pageFile(nb.id, nb.pages[0].id).writeText("strokes")
        a.thumbFile(nb.id, nb.pages[0].id).writeText("png") // thumbnails are not part of a backup
        val zip = ByteArrayOutputStream().also { Exporter.writeBackup(it, a, a.list()) }.toByteArray()

        val b = store()
        assertEquals(1 to 0, Exporter.readBackup(ByteArrayInputStream(zip), b))
        assertEquals("Maths", b.load(nb.id)!!.title)
        assertEquals("strokes", b.pageFile(nb.id, nb.pages[0].id).readText())
        assertFalse(b.thumbFile(nb.id, nb.pages[0].id).exists())
    }

    @Test fun existingNotebooksAreNeverOverwritten() {
        val a = store()
        val nb = a.create("Original")
        val zip = ByteArrayOutputStream().also { Exporter.writeBackup(it, a, a.list()) }.toByteArray()
        a.save(a.load(nb.id)!!.copy(title = "Edited since"))
        assertEquals(0 to 1, Exporter.readBackup(ByteArrayInputStream(zip), a))
        assertEquals("Edited since", a.load(nb.id)!!.title)
    }

    @Test fun hostileZipEntriesAreIgnored() {
        val s = store()
        val outside = s.dir("x").parentFile.parentFile.resolve("evil.txt")
        val zip = ByteArrayOutputStream().also { bo ->
            ZipOutputStream(bo).use { z ->
                for (name in listOf("../evil.txt", "abc/../../evil.txt", "/etc/evil.txt", "a/b/c/d.txt", "abc/..\\evil.txt")) { z.putNextEntry(ZipEntry(name)); z.write(1); z.closeEntry() }
            }
        }.toByteArray()
        assertEquals(0 to 0, Exporter.readBackup(ByteArrayInputStream(zip), s))
        assertFalse(outside.exists())
        assertTrue(s.list().isEmpty())
    }
}
