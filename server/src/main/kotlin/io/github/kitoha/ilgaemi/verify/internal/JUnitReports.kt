package io.github.kitoha.ilgaemi.verify.internal

import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamException

object JUnitReports {

    private const val MAX_DEPTH = 10
    private val skippedDirectories = setOf(".git", "node_modules", ".gradle", ".idea")
    private val reportRoots = setOf("testsuite", "testsuites")

    private val xmlInputFactory: XMLInputFactory = XMLInputFactory.newFactory().apply {
        setProperty(XMLInputFactory.SUPPORT_DTD, false)
        setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
    }

    fun countTests(repository: Path, writtenSince: Instant): Int? {
        val notBefore = writtenSince.truncatedTo(ChronoUnit.SECONDS)
        val counts = mutableListOf<Int>()
        Files.walkFileTree(repository, emptySet(), MAX_DEPTH, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
                if (dir != repository && dir.fileName.toString() in skippedDirectories) {
                    FileVisitResult.SKIP_SUBTREE
                } else {
                    FileVisitResult.CONTINUE
                }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (isReport(file, attrs, notBefore)) testsIn(file)?.let(counts::add)
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
        })
        return if (counts.isEmpty()) null else counts.sum()
    }

    private fun isReport(file: Path, attrs: BasicFileAttributes, notBefore: Instant): Boolean {
        val name = file.fileName.toString()
        return attrs.isRegularFile &&
            name.startsWith("TEST-") &&
            name.endsWith(".xml") &&
            !attrs.lastModifiedTime().toInstant().isBefore(notBefore)
    }

    private fun testsIn(report: Path): Int? =
        try {
            Files.newInputStream(report).use { input ->
                val reader = xmlInputFactory.createXMLStreamReader(input)
                try {
                    while (reader.hasNext() && reader.next() != XMLStreamConstants.START_ELEMENT) continue
                    if (!reader.isStartElement || reader.localName !in reportRoots) return null
                    reader.getAttributeValue(null, "tests")?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
                } finally {
                    reader.close()
                }
            }
        } catch (_: XMLStreamException) {
            null
        } catch (_: IOException) {
            null
        }
}
