package com.focusdu.app.hybrid

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** X60：查找并打包已保存的训练特征 CSV，便于错过完成弹窗后补发。 */
object TrainingCsvArchive {
    private const val TRAINING_PREFIX = "training_"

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
