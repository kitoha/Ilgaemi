package io.github.kitoha.ilgaemi.vault

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class RecordFormatTest {

    private fun document(body: String) = TaskDocument(id = TaskId.of("T47"), state = "진행 중", body = body)

    private fun check(vararg lines: String) = RecordFormat.check(document(lines.joinToString("\n")))

    @Test
    fun `a record with problem, solution and a confirmation line passes`() {
        val result = check(
            "# 기록 형식 검사",
            "",
            "## 문제",
            "- 퇴근 기록이 빠지면 흐름을 놓친다",
            "",
            "## 완료 기준",
            "- [x] 검사",
            "",
            "## 해결",
            "- 본문 절을 읽어 검사함 · 커밋 a1b2c3d",
            "- 확인: ./gradlew test --tests '*RecordFormatTest' 통과",
            "",
            "## 다음",
            "- [ ] Stop 관문에 연결",
        )

        assertThat(result.passed).isTrue()
        assertThat(result.missing).isEmpty()
        assertThat(result.reason).isNull()
    }

    @Test
    fun `a missing problem section is reported`() {
        val result = check("## 해결", "- 고침", "- 확인: 테스트 통과")

        assertThat(result.missing).containsExactly(MissingRecord.PROBLEM)
        assertThat(result.reason).contains("T47").contains("## 문제")
    }

    @Test
    fun `a missing solution section is reported together with the missing confirmation`() {
        val result = check("## 문제", "- 느리다")

        assertThat(result.missing).containsExactly(MissingRecord.SOLUTION, MissingRecord.CONFIRMATION)
        assertThat(result.reason).contains("## 해결").contains("확인:")
    }

    @Test
    fun `a solution without a confirmation line is reported`() {
        val result = check("## 문제", "- 느리다", "## 해결", "- 캐시를 넣음 · 커밋 a1b2c3d")

        assertThat(result.missing).containsExactly(MissingRecord.CONFIRMATION)
        assertThat(result.reason).contains("- 확인:")
    }

    @Test
    fun `sections holding only placeholders count as empty`() {
        val result = check("## 문제", "-", "", "## 해결", "- [ ]", "- 확인:")

        assertThat(result.missing).containsExactly(MissingRecord.PROBLEM, MissingRecord.SOLUTION, MissingRecord.CONFIRMATION)
        assertThat(result.reason).contains("비어")
    }

    @Test
    fun `a confirmation outside the solution section does not count`() {
        val result = check("## 문제", "- 느리다", "- 확인: 이건 문제 절", "## 해결", "- 캐시를 넣음", "## 다음", "- 확인: 이건 다음 절")

        assertThat(result.missing).containsExactly(MissingRecord.CONFIRMATION)
    }

    @Test
    fun `subsections stay inside their section`() {
        val result = check("## 문제", "### 배경", "- 느리다", "## 해결", "### 1차", "- 캐시", "- 확인: 3초에서 1초로")

        assertThat(result.passed).isTrue()
    }

    @Test
    fun `any solution section with a confirmation is enough`() {
        val result = check("## 문제", "- 느리다", "## 해결", "- 1차 시도", "## 해결", "- 2차 시도", "- 확인: 테스트 통과")

        assertThat(result.passed).isTrue()
    }

    @Test
    fun `headings inside code blocks are not sections`() {
        val result = check(
            "## 문제",
            "- 형식 예시를 남긴다",
            "```markdown",
            "## 해결",
            "- 확인: 예시일 뿐",
            "```",
        )

        assertThat(result.missing).containsExactly(MissingRecord.SOLUTION, MissingRecord.CONFIRMATION)
    }

    @Test
    fun `confirmation spelling variants are accepted`() {
        listOf("- 확인: 통과", "* 확인 : 통과", "- **확인**: 통과", "확인：통과", "1. 확인: 통과").forEach { line ->
            assertThat(check("## 문제", "- 느리다", "## 해결", "- 고침", line).passed).describedAs(line).isTrue()
        }
    }

    @Test
    fun `windows line endings and trailing spaces in headings are tolerated`() {
        val result = RecordFormat.check(document("## 문제  \r\n- 느리다\r\n## 해결\r\n- 고침\r\n- 확인: 통과\r\n"))

        assertThat(result.passed).isTrue()
    }

    @Test
    fun `headings that only start with the same word are other sections`() {
        val result = check("## 문제점", "- 느리다", "## 해결책", "- 고침", "- 확인: 통과")

        assertThat(result.missing).containsExactly(MissingRecord.PROBLEM, MissingRecord.SOLUTION, MissingRecord.CONFIRMATION)
    }
}
