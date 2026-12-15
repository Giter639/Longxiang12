package com.focusdu.app.hybrid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun `parses scenario rounds and timestamp from saved csv name`() {
        val file = File("training_left_30_r3_OPPO_PHONE_20261215-153012.csv")

        assertEquals(TrainingScenario.LEFT_30, TrainingCsvArchive.scenarioOf(file))
        assertEquals(3, TrainingCsvArchive.roundsOf(file))
        assertEquals("2026-12-15 15:30:12", TrainingCsvArchive.timestampLabelOf(file))
    }

    @Test
    fun `deletes only recognized training csv inside export directory`() {
        val dir = Files.createTempDirectory("focusdu-training-delete").toFile()
        try {
            val training = File(dir, "training_front_standard_r2_OPPO_PHONE_20261215-153012.csv")
                .apply { writeText("training") }
            val other = File(dir, "other.csv").apply { writeText("other") }
            val outside = File(dir.parentFile, "training_outside_r1.csv").apply { writeText("outside") }

            assertFalse(TrainingCsvArchive.deleteCsvFile(dir, other))
            assertFalse(TrainingCsvArchive.deleteCsvFile(dir, outside))
            assertTrue(TrainingCsvArchive.deleteCsvFile(dir, training))
            assertFalse(training.exists())
            assertTrue(other.exists())
            assertTrue(outside.exists())
            assertFalse(
                TrainingCsvArchive.latestByScenario(TrainingCsvArchive.findCsvFiles(dir))
                    .containsKey(TrainingScenario.FRONT),
            )
            outside.delete()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `clears cached csv zip bundles but keeps unrelated cache files`() {
        val dir = Files.createTempDirectory("focusdu-training-bundles").toFile()
        try {
            val bundle = File(dir, "FocusDu_training_csv_20261215-153012.zip").apply { writeText("zip") }
            val unrelated = File(dir, "other.txt").apply { writeText("keep") }

            TrainingCsvArchive.clearBundles(dir)

            assertFalse(bundle.exists())
            assertTrue(unrelated.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
