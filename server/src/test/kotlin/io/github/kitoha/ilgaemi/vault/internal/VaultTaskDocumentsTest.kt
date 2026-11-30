package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.CasResult
import io.github.kitoha.ilgaemi.vault.TaskDocumentNotFoundException
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.vault.UnknownProjectException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.io.path.deleteRecursively
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

@SpringBootTest
class VaultTaskDocumentsTest {

    @Autowired
    lateinit var taskDocuments: TaskDocuments

    @Autowired
    lateinit var writtenHashes: WrittenHashes

    @Autowired
    lateinit var jdbcClient: JdbcClient

    private val id = TaskId.of("T18")

    private val original = listOf(
        "---",
        "id: T18",
        "schema: 1",
        "state: 할 일",
        "role: 백엔드",
        "deps: [T07, T44]",
        "owner: 사람이 넣은 키",
        "---",
        "",
        "# 볼트 코덱",
        "",
        "## 완료 기준",
        "- [ ] 본문은 그대로",
        "",
    ).joinToString("\n")

    @BeforeEach
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun resetVaults() {
        listOf(alphaVault, betaVault).forEach { vault ->
            vault.resolve("업무").deleteRecursively()
            Files.createDirectories(vault.resolve("업무"))
        }
        jdbcClient.sql("delete from task_deps").update()
        jdbcClient.sql("delete from tasks").update()
        listOf("alpha" to alphaVault, "beta" to betaVault).forEach { (project, vault) ->
            jdbcClient.sql("insert or replace into projects (id, root_path, vault_path) values (:id, :root, :vault)")
                .param("id", project)
                .param("root", vault.parent.toString())
                .param("vault", vault.toString())
                .update()
        }
        Files.writeString(alphaDoc, original)
    }

    @Test
    fun `read returns the document with the hash of its bytes`() {
        val stored = taskDocuments.read("alpha", id)!!

        assertThat(stored.document.state).isEqualTo("할 일")
        assertThat(stored.hash).isEqualTo(ContentHash.of(Files.readAllBytes(alphaDoc)))
        assertThat(stored.docPath).isEqualTo("업무/T18-볼트.md")
        assertThat(taskDocuments.read("alpha", TaskId.of("T99"))).isNull()
    }

    @Test
    fun `matching hash writes the change and keeps everything else`() {
        val stored = taskDocuments.read("alpha", id)!!

        val result = taskDocuments.update("alpha", id, stored.hash) { it.copy(state = "진행 중") }

        val written = Files.readString(alphaDoc)
        assertThat(written).isEqualTo(original.replace("state: 할 일", "state: 진행 중"))
        assertThat(result).isEqualTo(CasResult.Written(ContentHash.of(written.toByteArray())))
    }

    @Test
    fun `stale hash is a conflict and the file is not touched`() {
        val stored = taskDocuments.read("alpha", id)!!
        val humanEdit = original.replace("- [ ] 본문은 그대로", "- [x] 사람이 고침")
        Files.writeString(alphaDoc, humanEdit)

        val result = taskDocuments.update("alpha", id, stored.hash) { it.copy(state = "진행 중") }

        assertThat(result).isEqualTo(CasResult.Conflict(ContentHash.of(humanEdit.toByteArray())))
        assertThat(Files.readString(alphaDoc)).isEqualTo(humanEdit)
    }

    @Test
    fun `an edit that lands while the change is prepared is a conflict and survives`() {
        val stored = taskDocuments.read("alpha", id)!!
        val humanEdit = original.replace("role: 백엔드", "role: 웹")

        val result = taskDocuments.update("alpha", id, stored.hash) { document ->
            Files.writeString(alphaDoc, humanEdit)
            document.copy(state = "진행 중")
        }

        assertThat(result).isEqualTo(CasResult.Conflict(ContentHash.of(humanEdit.toByteArray())))
        assertThat(Files.readString(alphaDoc)).isEqualTo(humanEdit)
        assertThat(alphaDoc.parent.listDirectoryEntries().map { it.name }).containsExactly("T18-볼트.md")
    }

    @Test
    fun `the file is replaced by moving a hidden temp file over it`() {
        val inodeBefore = fileKey(alphaDoc)
        val stored = taskDocuments.read("alpha", id)!!

        val result = taskDocuments.update("alpha", id, stored.hash) { it.copy(state = "막힘") } as CasResult.Written

        assertThat(fileKey(alphaDoc)).isNotEqualTo(inodeBefore)
        assertThat(alphaDoc.parent.listDirectoryEntries().map { it.name }).containsExactly("T18-볼트.md")
        assertThat(writtenHashes.isOwnWrite(alphaDoc.toRealPath(), result.newHash)).isTrue()
        assertThat(writtenHashes.isOwnWrite(alphaDoc.toRealPath(), stored.hash)).isFalse()
    }

    @Test
    fun `a failing change leaves the file and no temp file behind`() {
        val stored = taskDocuments.read("alpha", id)!!

        assertThatThrownBy {
            taskDocuments.update("alpha", id, stored.hash) { error("change failed") }
        }.hasMessage("change failed")

        assertThat(Files.readString(alphaDoc)).isEqualTo(original)
        assertThat(alphaDoc.parent.listDirectoryEntries().map { it.name }).containsExactly("T18-볼트.md")
    }

    @Test
    fun `a change that leaves the text equal does not rewrite the file`() {
        val inodeBefore = fileKey(alphaDoc)
        val stored = taskDocuments.read("alpha", id)!!

        val result = taskDocuments.update("alpha", id, stored.hash) { it.copy() }

        assertThat(result).isEqualTo(CasResult.Written(stored.hash))
        assertThat(fileKey(alphaDoc)).isEqualTo(inodeBefore)
    }

    @Test
    fun `the task id cannot be changed`() {
        val stored = taskDocuments.read("alpha", id)!!

        assertThatThrownBy {
            taskDocuments.update("alpha", id, stored.hash) { it.copy(id = TaskId.of("T19")) }
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(Files.readString(alphaDoc)).isEqualTo(original)
    }

    @Test
    fun `concurrent writers with the same hash get one write and the rest conflicts`() {
        val stored = taskDocuments.read("alpha", id)!!
        val writers = 8
        val start = CountDownLatch(1)

        val results = Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            (1..writers).map { n ->
                executor.submit<CasResult> {
                    start.await()
                    taskDocuments.update("alpha", id, stored.hash) { it.copy(state = "상태 $n") }
                }
            }.also { start.countDown() }.map { it.get() }
        }

        assertThat(results.filterIsInstance<CasResult.Written>()).hasSize(1)
        assertThat(results.filterIsInstance<CasResult.Conflict>()).hasSize(writers - 1)
        val writtenHash = results.filterIsInstance<CasResult.Written>().single().newHash
        assertThat(ContentHash.of(Files.readAllBytes(alphaDoc))).isEqualTo(writtenHash)
    }

    @Test
    fun `a write refreshes the cache rows under the project key`() {
        Files.writeString(betaVault.resolve("업무/T18-다른.md"), "---\nid: T18\nstate: 완료\n---\n# 다른 프로젝트\n")
        val alpha = taskDocuments.read("alpha", id)!!
        val beta = taskDocuments.read("beta", id)!!

        val alphaResult = taskDocuments.update("alpha", id, alpha.hash) {
            it.copy(state = "리뷰 대기", deps = listOf(TaskId.of("T44")))
        } as CasResult.Written
        taskDocuments.update("beta", id, beta.hash) { it.copy(role = "웹") }

        val rows = jdbcClient.sql(
            "select project_id || '|' || id || '|' || title || '|' || state || '|' || coalesce(role, '-') || '|' || doc_path || '|' || content_hash " +
                "from tasks order by project_id",
        ).query(String::class.java).list()
        val deps = jdbcClient.sql("select project_id || '|' || task_id || '|' || depends_on from task_deps")
            .query(String::class.java).list()
        val mtime = jdbcClient.sql("select mtime from tasks where project_id = 'alpha'").query(Long::class.java).single()

        assertThat(rows).containsExactly(
            "alpha|T18|볼트 코덱|리뷰 대기|백엔드|업무/T18-볼트.md|${alphaResult.newHash}",
            "beta|T18|다른 프로젝트|완료|웹|업무/T18-다른.md|${ContentHash.of(Files.readAllBytes(betaVault.resolve("업무/T18-다른.md")))}",
        )
        assertThat(deps).containsExactly("alpha|T18|T44")
        assertThat(mtime).isEqualTo(Files.getLastModifiedTime(alphaDoc).toMillis())
    }

    @Test
    fun `scan lists the project's tasks and invalid documents`() {
        Files.writeString(alphaVault.resolve("업무/broken.md"), "---\nid: X1\nstate: 할 일\n---\n")

        val scan = taskDocuments.scan("alpha")

        assertThat(scan.tasks.map { it.document.id }).containsExactly(id)
        assertThat(scan.invalid.map { it.docPath }).containsExactly("업무/broken.md")
    }

    @Test
    fun `unknown projects and missing documents are reported`() {
        assertThatThrownBy { taskDocuments.read("nope", id) }.isInstanceOf(UnknownProjectException::class.java)
        assertThatThrownBy { taskDocuments.update("alpha", TaskId.of("T77"), "hash") { it } }
            .isInstanceOf(TaskDocumentNotFoundException::class.java)
    }

    private fun fileKey(path: Path): Any = Files.readAttributes(path, BasicFileAttributes::class.java).fileKey()

    companion object {
        private val base: Path = Files.createTempDirectory("ilgaemi-vault-test")
        private val alphaVault: Path = Files.createDirectories(base.resolve("alpha/vault"))
        private val betaVault: Path = Files.createDirectories(base.resolve("beta/vault"))
        private val alphaDoc: Path = alphaVault.resolve("업무/T18-볼트.md")

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.db") { base.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { alphaVault.parent.toString() }
            registry.add("ilgaemi.projects[0].vault") { alphaVault.toString() }
            registry.add("ilgaemi.projects[1].name") { "beta" }
            registry.add("ilgaemi.projects[1].root") { betaVault.parent.toString() }
            registry.add("ilgaemi.projects[1].vault") { betaVault.toString() }
        }
    }
}
