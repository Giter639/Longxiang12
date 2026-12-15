package com.focusdu.app.hybrid

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** X60/X61：查找、打包并安全删除已保存的训练特征 CSV。 */
object TrainingCsvArchive {
    private const val TRAINING_PREFIX = "training_"
    private val TIMESTAMP_REGEX = Regex("""(\d{8})-(\d{6})\.csv$""", RegexOption.IGNORE_CASE)

    fun findCsvFiles(exportDir: File): List<File> =
        exportDir.listFiles()
            ?.asSequence()
            ?.filter { file ->
                file.isFile &&
                    file.name.startsWith(TRAINING_PREFIX) &&
                    file.name.endsWith(".csv", ignoreCase = true)
            }
            ?.sortedWith(
                compareByDescending<File> { it.lastModified() }
                    .thenByDescending { it.name },
            )
            ?.toList()
            .orEmpty()

    fun scenarioOf(file: File): TrainingScenario? =
        TrainingScenario.entries.firstOrNull { scenario ->
            file.name.startsWith("${TRAINING_PREFIX}${scenario.id}_") &&
                file.name.endsWith(".csv", ignoreCase = true)
        }

    fun roundsOf(file: File): Int? {
        val scenario = scenarioOf(file) ?: return null
        val prefix = "${TRAINING_PREFIX}${scenario.id}_r"
        if (!file.name.startsWith(prefix)) return null
        return file.name.removePrefix(prefix)
            .takeWhile { it.isDigit() }
            .toIntOrNull()
            ?.takeIf { it > 0 }
    }

    fun timestampLabelOf(file: File): String? {
        val match = TIMESTAMP_REGEX.find(file.name) ?: return null
        val date = match.groupValues[1]
        val time = match.groupValues[2]
        return "${date.substring(0, 4)}-${date.substring(4, 6)}-${date.substring(6, 8)} " +
            "${time.substring(0, 2)}:${time.substring(2, 4)}:${time.substring(4, 6)}"
    }

    fun latestByScenario(files: List<File>): Map<TrainingScenario, File> =
        TrainingScenario.entries.mapNotNull { scenario ->
            files.firstOrNull { scenarioOf(it) == scenario }?.let { scenario to it }
        }.toMap()

    fun deleteCsvFile(exportDir: File, target: File): Boolean {
        val safeTarget = runCatching { target.canonicalFile }.getOrNull() ?: return false
        val isAllowed = findCsvFiles(exportDir).any { candidate ->
            runCatching { candidate.canonicalFile == safeTarget }.getOrDefault(false)
        }
        return isAllowed && runCatching { safeTarget.delete() }.getOrDefault(false)
    }

    fun clearBundles(bundleDir: File) {
        bundleDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".zip", ignoreCase = true) }
            ?.forEach { it.delete() }
    }

    fun zipCsvFiles(files: List<File>, output: File): File {
        require(files.isNotEmpty()) { "At least one CSV file is required" }
        output.parentFile?.mkdirs()
        ZipOutputStream(output.outputStream().buffered()).use { zip ->
            files.forEach { file ->
                zip.putNextEntry(ZipEntry(file.name))
                file.inputStream().buffered().use { input -> input.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return output
    }
}
