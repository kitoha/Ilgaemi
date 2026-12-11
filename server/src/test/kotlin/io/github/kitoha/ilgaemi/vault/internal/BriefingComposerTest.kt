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

    private val composer get() = BriefingComposer(vault, "alpha")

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
        assertThat(BriefingComposer(vault.resolve("missing"), "alpha").compose(null, "startup")).isNull()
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

        assertThat(briefing.sections).containsExactly("개요", "맡은 업무", "근무 절차", "연결된 결정", "최근 회의록")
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
    fun `a linked task gets the work procedure right after the task, with its document path`() {
        write("00_개요.md", "개요 본문")

        val briefing = composer.compose(task("T23", "본문"), "startup")!!

        assertThat(briefing.sections).containsExactly("개요", "맡은 업무", "근무 절차")
        val text = briefing.text
        assertThat(text.indexOf("T23 T23 업무")).isLessThan(text.indexOf("## 3. 근무 절차"))
        assertThat(text).contains(
            "업무 문서: ${vault.toRealPath().resolve("업무/T23-a.md")}",
            "ilgaemi claim --task T23 --project alpha",
            "ilgaemi ask",
            "ilgaemi wait",
            "## 해결",
            "ilgaemi done --task T23 --project alpha",
        )
        assertThat(Regex("--task T23 --project alpha").findAll(text).count()).isEqualTo(4)
    }

    @Test
    fun `a project name the shell would split is quoted in the commands`() {
        val briefing = BriefingComposer(vault, "my app's").compose(task("T23", "본문"), "startup")!!

        assertThat(briefing.text).contains("ilgaemi done --task T23 --project 'my app'\\''s'")
    }

    @Test
    fun `a vault path that looks like a placeholder is delivered as it is`() {
        val oddVault = Files.createDirectories(vault.resolve("{{taskId}}/vault"))

        val briefing = BriefingComposer(oddVault, "alpha").compose(task("T23", "본문"), "startup")!!

        assertThat(briefing.text).contains("업무 문서: ${oddVault.toRealPath().resolve("업무/T23-a.md")}")
    }

    @Test
    fun `the work procedure names no build command of a particular project`() {
        val briefing = composer.compose(task("T23", "본문"), "startup")!!

        assertThat(briefing.text).doesNotContain("gradlew", "pnpm", "npm ", "pull_request_template")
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
    fun `a vault filled to every limit stays within the total limit and keeps the order`() {
        write("00_개요.md", "개요".repeat(5_000))
        (1..5).forEach { write("설계/결정/00$it-d.md", "결정$it ".repeat(2_000)) }
        (1..4).forEach { write("회의/2026-12-0$it-m.md", "회의$it ".repeat(2_000)) }
        val body = "# T23 업무\n\n" + (1..5).joinToString(" ") { "00$it-d" } + "\n" + "본문 ".repeat(5_000)

        val briefing = composer.compose(task("T23", body), "startup")!!

        assertThat(briefing.text.length).isLessThanOrEqualTo(9_000)
        assertThat(briefing.sections).containsExactly("개요", "맡은 업무", "근무 절차", "연결된 결정")
        assertThat(briefing.text).contains("개요개요", "본문 본문", "결정1 결정1")
        assertThat(briefing.text).containsPattern("연결된 결정 \\d+개는 길이 제한으로 담지 못했어요")
    }

    @Test
    fun `a long task title and body give way so the work procedure stays within the total limit`() {
        write("00_개요.md", "개".repeat(3_000))
        val long = StoredTaskDocument(
            document = TaskDocument(id = TaskId.of("T23"), state = "진행 중", body = "# " + "제".repeat(1_400) + "\n\n" + "본".repeat(5_000) + "\n"),
            hash = "h",
            docPath = "업무/T23-a.md",
        )

        val briefing = composer.compose(long, "startup")!!

        assertThat(briefing.text.length).isLessThanOrEqualTo(9_000)
        assertThat(briefing.sections).containsExactly("개요", "맡은 업무", "근무 절차")
        assertThat(briefing.text).contains("개".repeat(3_000), "ilgaemi done --task T23 --project alpha", "길어서 여기까지만 담았어요. 전체: 업무/T23-a.md")
    }

    @Test
    fun `meetings give way before decisions when the budget runs out`() {
        write("00_개요.md", "개".repeat(2_000))
        write("설계/결정/001-d.md", "결정".repeat(700))
        write("회의/2026-12-01-m.md", "회의".repeat(700))
        val body = "# T23 업무\n\n001-d\n" + "본".repeat(3_900)

        val briefing = composer.compose(task("T23", body), "startup")!!

        assertThat(briefing.text.length).isLessThanOrEqualTo(9_000)
        assertThat(briefing.sections).contains("연결된 결정")
        assertThat(briefing.text).contains("결정".repeat(700))
        assertThat(briefing.text).doesNotContain("회의".repeat(700))
    }

    @Test
    fun `decisions beyond the count limit are named in a note`() {
        (1..5).forEach { write("설계/결정/00$it-d.md", "내용$it") }

        val briefing = composer.compose(task("T23", (1..5).joinToString(" ") { "00$it-d" }), "startup")!!

        assertThat(briefing.text).contains("연결된 결정 2개는 길이 제한으로 담지 못했어요").contains("004-d", "005-d")
        assertThat(briefing.text).contains("내용1", "내용2", "내용3").doesNotContain("내용4")
    }

    @Test
    fun `the verdict memo of the task comes before its body so the next ant reads it first`() {
        val body = "## 문제\n- 문제\n\n## 판정\n- 2026-12-04 고쳐 오기: 재시도 테스트가 없어요\n\n## 해결\n- 다시 고침"

        val text = composer.compose(task("T23", body), "startup")!!.text

        assertThat(text.indexOf("## 판정")).isLessThan(text.indexOf("## 문제"))
        assertThat(text.indexOf("## 문제")).isLessThan(text.indexOf("## 해결"))
        assertThat(Regex("## 판정").findAll(text).count()).isEqualTo(1)
    }

    @Test
    fun `a long task body is cut but its verdict memos are kept, newest last`() {
        val verdicts = (1..40).joinToString("\n") { "- 2026-11-${"%02d".format(it % 28 + 1)} 고쳐 오기: 판정 메모 $it ${"가".repeat(30)}" }
        val body = "## 문제\n" + "본".repeat(6_000) + "\n\n## 판정\n" + verdicts

        val text = composer.compose(task("T23", body), "startup")!!.text

        assertThat(text).contains("판정 메모 40").contains("길어서 여기까지만 담았어요")
        assertThat(text.length).isLessThanOrEqualTo(9_000)
        assertThat(text.indexOf("판정 메모 40")).isLessThan(text.indexOf("## 문제"))
    }

    @Test
    fun `a long overview is cut but its director memos are kept`() {
        write("00_개요.md", "# 개요\n\n## 목표\n" + "목".repeat(5_000) + "\n\n## 디렉터 메모\n\n- 2026-12-04 · T20 훅 수신: 훅은 막지 않는다\n\n## 자율 범위\n- 구현")

        val text = composer.compose(null, "startup")!!.text

        assertThat(text).contains("- 2026-12-04 · T20 훅 수신: 훅은 막지 않는다").contains("길어서 여기까지만 담았어요")
        assertThat(text.length).isLessThan(5_000)
    }

    @Test
    fun `the newest verdict memo is delivered even when it alone is longer than the memo limit`() {
        val body = "## 판정\n- 2026-12-01 고쳐 오기: 옛 메모\n- 2026-12-04 고쳐 오기: 가장 새 메모 " + "가".repeat(3_000) + "\n  분류: 테스트 부족"

        val text = composer.compose(task("T23", body), "startup")!!.text

        assertThat(text).contains("- 2026-12-04 고쳐 오기: 가장 새 메모").contains("길어서 여기까지만 담았어요").doesNotContain("옛 메모")
        assertThat(text.length).isLessThan(2_500)
    }

    @Test
    fun `a memo of several lines is delivered whole or not at all`() {
        val memos = (1..12).joinToString("\n") { "- 2026-12-04 · T$it 업무: 첫 줄 $it\n  ${"나".repeat(120)}\n\n  끝 줄 $it" }
        write("00_개요.md", "# 개요\n\n" + "목".repeat(4_000) + "\n\n## 디렉터 메모\n\n" + memos)

        val text = composer.compose(null, "startup")!!.text

        val delivered = (1..12).filter { "끝 줄 $it\n" in "$text\n" }
        assertThat(delivered).isNotEmpty().doesNotContain(1).endsWith(12)
        assertThat((1..12).filter { "첫 줄 $it\n" in text }).isEqualTo(delivered)
        assertThat(Regex("나{120}").findAll(text).count()).isEqualTo(delivered.size)
        assertThat(text).contains("앞의 메모는 길어서 뺐어요")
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
