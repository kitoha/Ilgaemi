package io.github.kitoha.ilgaemi.api.internal

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.text.Normalizer

class ClaudeProjectHistoryTest {

    private val scratch: Path = Files.createTempDirectory("ilgaemi-history-test").toRealPath()
    private val projects: Path = Files.createDirectories(scratch.resolve("claude/projects"))
    private val history = ClaudeProjectHistory(projects)

    private fun folder(relative: String): Path = Files.createDirectories(scratch.resolve("code").resolve(relative))

    private fun opened(folder: Path, atMillis: Long, recordedPath: String = folder.toString()) {
        val entry = Files.createDirectories(projects.resolve(recordedPath.replace(Regex("[^A-Za-z0-9]"), "-")))
        val session = Files.writeString(entry.resolve("session.jsonl"), "{}\n")
        Files.setLastModifiedTime(session, FileTime.fromMillis(atMillis))
        Files.setLastModifiedTime(entry, FileTime.fromMillis(1_000))
    }

    @Test
    fun `encoded names are turned back into the folders that exist, newest first`() {
        val dotted = folder("my.app")
        val spaced = folder("side project/일개미")
        val nested = folder("mono/web_front")
        opened(dotted, 10_000)
        opened(spaced, 30_000)
        opened(nested, 20_000)

        val found = history.openedFolders()

        assertThat(found.map { it.path }).containsExactly(spaced, nested, dotted)
        assertThat(found.first().lastOpenedAt).isEqualTo(30_000)
    }

    @Test
    fun `a korean folder is found whether its name was recorded composed or decomposed`() {
        val composed = folder("문서")
        val decomposed = folder("경력기술서")
        opened(composed, 20_000)
        val recorded = Normalizer.normalize(decomposed.toString(), Normalizer.Form.NFD)
        opened(Path.of(recorded), 10_000, recorded)

        assertThat(history.openedFolders().map { it.path.fileName.toString() }).containsExactly("문서", "경력기술서")
    }

    @Test
    fun `every existing folder an ambiguous name could mean is offered`() {
        val dashed = folder("shop-web")
        val nested = folder("shop/web")
        opened(dashed, 10_000)

        assertThat(history.openedFolders().map { it.path }).containsExactlyInAnyOrder(dashed, nested)
    }

    @Test
    fun `folders that are gone are left out`() {
        val kept = folder("kept")
        val gone = folder("gone")
        opened(kept, 10_000)
        opened(gone, 20_000)
        Files.delete(gone)

        assertThat(history.openedFolders().map { it.path }).containsExactly(kept)
    }

    @Test
    fun `a missing history folder gives no candidates`() {
        assertThat(ClaudeProjectHistory(scratch.resolve("nowhere")).openedFolders()).isEmpty()
    }
}
