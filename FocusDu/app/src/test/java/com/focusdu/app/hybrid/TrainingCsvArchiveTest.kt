package com.focusdu.app.hybrid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream

class TrainingCsvArchiveTest {
    @Test
    fun `finds only saved training csv files and sorts newest first`() {
        val dir = Files.createTempDirectory("focusdu-training-csv").toFile()
        try {
            val older = File(dir, "training_front_standard_r2_old.csv").apply {
                writeText("older")
                setLastModified(1_000L)
            }
            val newer = File(dir, "training_left_30_r2_new.csv").apply {
                writeText("newer")
                setLastModified(2_000L)
            }
            File(dir, "other.csv").writeText("ignore")
            File(dir, "training_notes.txt").writeText("ignore")
            File(dir, "training_folder.csv").mkdirs()

            assertEquals(
                listOf(newer.name, older.name),
                TrainingCsvArchive.findCsvFiles(dir).map { it.name },
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `bundles multiple csv files into one zip with original contents`() {
        val dir = Files.createTempDirectory("focusdu-training-zip").toFile()
        try {
            val first = File(dir, "training_front_standard_r2_a.csv").apply {
                writeText("round,ts_s\n1,1.0\n")
            }
            val second = File(dir, "training_left_30_r2_b.csv").apply {
                writeText("round,ts_s\n1,2.0\n")
            }
            val output = File(dir, "bundle.zip")

            TrainingCsvArchive.zipCsvFiles(listOf(first, second), output)

            val entries = linkedMapOf<String, String>()
            ZipInputStream(output.inputStream().buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    entries[entry.name] = zip.readBytes().decodeToString()
                    entry = zip.nextEntry
                }
            }
            assertEquals(setOf(first.name, second.name), entries.keys)
            assertEquals(first.readText(), entries[first.name])
            assertEquals(second.readText(), entries[second.name])
            assertTrue(output.length() > 0L)
        } finally {
            dir.deleteRecursively()
        }
    }
}
