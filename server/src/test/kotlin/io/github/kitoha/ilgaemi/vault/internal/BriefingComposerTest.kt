package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.StoredTaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocument
import io.github.kitoha.ilgaemi.vault.TaskId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class BriefingComposerTest {

    @TempDir
    lateinit var vault: Path

    private val composer get() = BriefingComposer(vault)

    @Test
    fun `without a linked task only the overview is delivered`() {
        write("00_개요.md", "# 개요\n목표는 관찰이에요")
        write("업무/T01-a.md", "업무 문서")

        val briefing = composer.compose(null, "startup")!!

        assertThat(briefing.sections).containsExactly("개요")
        assertThat(briefing.text).contains("목표는 관찰이에요").doesNotContain("업무 문서")
    }

    @Test
    fun `nothing is delivered when the vault has nothing to say`() {
        assertThat(composer.compose(null, "startup")).isNull()
        assertThat(BriefingComposer(vault.resolve("missing")).compose(null, "startup")).isNull()
    }

    @Test
    fun `sections come in the order overview, task, decisions, meetings`() {
        write("00_개요.md", "개요 본문")
        write("설계/결정/002-sqlite.md", "SQLite로 정했어요")
        write("설계/결정/003-other.md", "관계없는 결정")
        write("회의/2026-11-29-a.md", "옛 회의")
        write("회의/2026-11-30-b.md", "어제 회의")
        write("회의/2026-12-01-c.md", "오늘 회의")
        write("회의/2026-11-01-d.md", "아주 옛 회의")

        val briefing = composer.compose(task("T23", "내용은 002-sqlite 결정을 따라요", role = "백엔드", deps = listOf("T21")), "startup")!!

        assertThat(briefing.sections).containsExactly("개요", "맡은 업무", "연결된 결정", "최근 회의록")
        val text = briefing.text
        assertThat(text.indexOf("개요 본문")).isLessThan(text.indexOf("T23 T23 업무"))
        assertThat(text.indexOf("T23 T23 업무")).isLessThan(text.indexOf("SQLite로 정했어요"))
        assertThat(text.indexOf("SQLite로 정했어요")).isLessThan(text.indexOf("오늘 회의"))
        assertThat(text).contains("상태: 진행 중 · 역할: 백엔드 · 선행: T21")
            .doesNotContain("관계없는 결정")
            .contains("오늘 회의", "어제 회의")
            .doesNotContain("옛 회의")
    }

    @Test
    fun `a decision is also linked by its number`() {
        write("설계/결정/004-monorepo.md", "모노레포")

        val briefing = composer.compose(task("T23", "결정 004 참고"), "startup")!!

        assertThat(briefing.text).contains("모노레포")
    }

    @Test
    fun `the header tells the agent why it is receiving the briefing for each source`() {
        write("00_개요.md", "개요")

        val byKnownSource = listOf("startup", "resume", "clear", "compact").map { composer.compose(null, it)!!.text.lineSequence().drop(2).first() }
        val unknown = composer.compose(null, null)!!.text.lineSequence().drop(2).first()

        assertThat(byKnownSource).doesNotHaveDuplicates()
        assertThat(byKnownSource[3]).contains("요약")
        assertThat(unknown).contains("시작")
    }

    @Test
    fun `long documents are cut with a pointer to the full file`() {
        write("00_개요.md", "가".repeat(10_000))

        val text = composer.compose(null, "startup")!!.text

        assertThat(text.length).isLessThan(5_000)
        assertThat(text).contains("길어서 여기까지만 담았어요").contains("00_개요.md")
    }

    @Test
    fun `files outside the vault are not read through links`() {
        val outside = Files.createTempFile("secret", ".md")
        Files.writeString(outside, "비밀")
        Files.createSymbolicLink(vault.resolve("00_개요.md"), outside)

        assertThat(composer.compose(null, "startup")).isNull()
    }

    private fun write(relative: String, text: String) {
        val file = vault.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun task(id: String, body: String, role: String? = null, deps: List<String> = emptyList()) =
        StoredTaskDocument(
            document = TaskDocument(
                id = TaskId.of(id),
                state = "진행 중",
                role = role,
                deps = deps.map(TaskId::of),
                body = "# $id 업무\n\n$body\n",
            ),
            hash = "h",
            docPath = "업무/$id-a.md",
        )
}
