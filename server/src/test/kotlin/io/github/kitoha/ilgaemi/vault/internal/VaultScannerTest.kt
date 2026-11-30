package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.TaskId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class VaultScannerTest {

    @TempDir
    lateinit var vault: Path

    @TempDir
    lateinit var outside: Path

    private val scanner = VaultScanner()

    @Test
    fun `reads only documents under the task folder that have an id`() {
        write("업무/T01-첫-업무.md", task("T01"))
        write("업무/README.md", "업무 폴더 안내\n")
        write("업무/메모.md", "---\ntitle: 메모\n---\n")
        write("설계/T99-설계.md", task("T99"))
        write("T98.md", task("T98"))

        val scan = scanner.scan(vault)

        assertThat(scan.tasks.map { it.document.id }).containsExactly(TaskId.of("T01"))
        assertThat(scan.tasks.single().docPath).isEqualTo("업무/T01-첫-업무.md")
        assertThat(scan.invalid).isEmpty()
    }

    @Test
    fun `reads nested folders but skips hidden files, temp files and non markdown`() {
        write("업무/2차/T40-기동.md", task("T40"))
        write("업무/.T41.md", task("T41"))
        write("업무/.T42-x.md.ilgaemi-tmp", task("T42"))
        write("업무/.보관/T43.md", task("T43"))
        write("업무/T44.txt", task("T44"))

        val scan = scanner.scan(vault)

        assertThat(scan.tasks.map { it.docPath }).containsExactly("업무/2차/T40-기동.md")
    }

    @Test
    fun `documents with a malformed task id are reported as invalid`() {
        write("업무/old.md", task("01JD7K"))
        write("업무/T05.md", task("T05"))

        val scan = scanner.scan(vault)

        assertThat(scan.tasks.map { it.document.id }).containsExactly(TaskId.of("T05"))
        assertThat(scan.invalid).singleElement().satisfies({ invalid ->
            assertThat(invalid.docPath).isEqualTo("업무/old.md")
            assertThat(invalid.reason).contains("01JD7K")
        })
    }

    @Test
    fun `a duplicated id keeps the first document by path and reports the rest`() {
        write("업무/T07-a.md", task("T07"))
        write("업무/T07-b.md", task("T07"))

        val scan = scanner.scan(vault)

        assertThat(scan.tasks.map { it.docPath }).containsExactly("업무/T07-a.md")
        assertThat(scan.invalid.map { it.docPath }).containsExactly("업무/T07-b.md")
        assertThat(scan.invalid.single().reason).contains("T07").contains("업무/T07-a.md")
    }

    @Test
    fun `links that leave the vault are not read`() {
        val target = Files.writeString(outside.resolve("T60.md"), task("T60"))
        Files.createDirectories(vault.resolve("업무"))
        Files.createSymbolicLink(vault.resolve("업무/T60.md"), target)

        assertThat(scanner.scan(vault).tasks).isEmpty()
    }

    @Test
    fun `hash is the sha-256 of the file bytes and find returns the matching task`() {
        val text = task("T08")
        write("업무/T08.md", text)

        val found = scanner.find(vault, TaskId.of("T08"))!!

        assertThat(found.hash).isEqualTo(ContentHash.of(text.toByteArray()))
        assertThat(found.hash).hasSize(64)
        assertThat(found.text).isEqualTo(text)
        assertThat(found.path).isEqualTo(vault.toRealPath().resolve("업무/T08.md"))
        assertThat(scanner.find(vault, TaskId.of("T09"))).isNull()
    }

    @Test
    fun `a vault without a task folder has no tasks`() {
        assertThat(scanner.scan(vault).tasks).isEmpty()
    }

    private fun task(id: String) = "---\nid: $id\nschema: 1\nstate: 할 일\nrole: 백엔드\ndeps: []\n---\n\n본문\n"

    private fun write(relative: String, text: String) {
        val file = vault.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    @Test
    fun `an unreadable folder or a vanished file does not fail the whole scan`() {
        val vault = Files.createTempDirectory("ilgaemi-scan-tolerant")
        val tasks = Files.createDirectories(vault.resolve("업무"))
        Files.writeString(tasks.resolve("T01-a.md"), "---\nid: T01\nstate: 할 일\n---\n")
        val locked = Files.createDirectories(tasks.resolve("locked"))
        Files.writeString(locked.resolve("T02-b.md"), "---\nid: T02\nstate: 할 일\n---\n")
        Files.setPosixFilePermissions(locked, emptySet())
        try {
            val scanner = VaultScanner()

            assertThat(scanner.scan(vault).tasks.map { it.document.id.value }).containsExactly("T01")
            assertThat(scanner.readTask(vault, tasks.resolve("T09-gone.md"))).isNull()
        } finally {
            Files.setPosixFilePermissions(locked, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"))
        }
    }
}
