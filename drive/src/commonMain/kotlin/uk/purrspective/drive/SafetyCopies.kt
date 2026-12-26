package uk.purrspective.drive

import java.io.File

/**
 * What the person had before each of their last restores, newest last. "Go back" takes the newest one, so restoring
 * twice in a row still leads back to where they began.
 */
class SafetyCopies(private val folder: File, private val ending: String = "json") {
    private val pattern = Regex("before-restore(?:-(\\d{1,18}))?\\." + Regex.escape(ending))

    /** The oldest first. Early versions of Purrdo kept just one, without a time in its name. */
    fun all(): List<File> = folder.listFiles().orEmpty().mapNotNull { f -> pattern.matchEntire(f.name)?.let { f to timeOf(it) } }
        .sortedBy { it.second }.map { it.first }

    fun newest(): File? = all().lastOrNull()

    fun add(text: String, now: Long = System.currentTimeMillis()): File = add(now) { it.writeText(text) }

    /** [write] fills the file it is given. */
    fun add(now: Long = System.currentTimeMillis(), write: (File) -> Unit): File {
        folder.mkdirs()
        val last = newest()?.let { pattern.matchEntire(it.name) }?.let { timeOf(it) } ?: 0
        val file = File(folder, "before-restore-${maxOf(now, last + 1)}.$ending")
        val part = File(file.path + ".part")
        try {
            write(part)
            check(part.renameTo(file)) { "Couldn't keep ${file.name}" }
        } finally {
            part.delete()
        }
        all().dropLast(KEEP).forEach { it.delete() }
        return file
    }

    private fun timeOf(name: MatchResult) = name.groupValues[1].toLongOrNull() ?: 0

    companion object {
        const val KEEP = 5
    }
}
