package io.github.kitoha.ilgaemi.report.internal

import io.github.kitoha.ilgaemi.TaskFixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class DailyNoteMergeTest {

    @Test
    fun `a new note has every section in order`() {
        val note = DailyNoteMerge.merge(null, null, generated(waiting = listOf("- T01 하나")))

        assertThat(note).startsWith("# 2026-12-04 일지\n\n## 판정\n- 없어요\n")
        assertThat(note).contains("## 판정 대기\n- T01 하나\n").endsWith("## 남은 일\n- 없어요\n")
    }

    @Test
    fun `an untouched line that is no longer true leaves and the new one takes its place`() {
        val before = generated(waiting = listOf("- T01 하나"))
        val note = DailyNoteMerge.merge(null, null, before)

        val after = DailyNoteMerge.merge(note, before.render(), generated(waiting = listOf("- T02 둘")))

        assertThat(after).contains("## 판정 대기\n- T02 둘\n").doesNotContain("T01")
    }

    @Test
    fun `a line the director edited, annotated or deleted is left the way the director had it`() {
        val before = generated(waiting = listOf("- T01 하나", "- T02 둘", "- T03 셋"))
        val written = DailyNoteMerge.merge(null, null, before)
        val edited = written
            .replace("- T01 하나", "- T01 하나 (내일 보기)")
            .replace("- T02 둘\n", "- T02 둘\n  - 화면을 직접 확인\n")
            .replace("- T03 셋\n", "")

        val after = DailyNoteMerge.merge(edited, before.render(), generated(waiting = listOf("- T03 셋")))

        assertThat(after).contains("- T01 하나 (내일 보기)").contains("- T02 둘\n  - 화면을 직접 확인")
        assertThat(after).doesNotContain("- T03 셋")
    }

    @Test
    fun `running again with nothing new keeps the file byte for byte`() {
        val before = generated(waiting = listOf("- T01 하나"))
        val edited = DailyNoteMerge.merge(null, null, before).replace("# 2026-12-04 일지\n", "# 2026-12-04 일지\n\n메모\n")

        assertThat(DailyNoteMerge.merge(edited, before.render(), before)).isEqualTo(edited)
    }

    @Test
    fun `a file the director started keeps its text and gains the missing sections`() {
        val hand = TaskFixtures.resource("report/hand-written.md")

        val after = DailyNoteMerge.merge(hand, null, generated(waiting = listOf("- T01 하나")))

        assertThat(after).contains("아침에 적어 둔 메모.", "- 직접 적은 판정 메모", "## 내 생각\n- 내일은 알림부터")
        assertThat(after).contains("## 판정 대기\n- T01 하나").contains("## 끝난 업무\n- 없어요")
        assertThat(after.split("## 판정\n")).hasSize(2)
        assertThat(after.substringAfter("## 판정\n").substringBefore("##")).doesNotContain("없어요")
    }

    @Test
    fun `windows line endings stay`() {
        val before = generated(waiting = listOf("- T01 하나"))
        val crlf = DailyNoteMerge.merge(null, null, before).replace("\n", "\r\n")

        val after = DailyNoteMerge.merge(crlf, before.render(), generated(waiting = listOf("- T01 하나", "- T02 둘")))

        assertThat(after).contains("- T01 하나\r\n- T02 둘\r\n")
        assertThat(after.replace("\r\n", "")).doesNotContain("\n")
    }

    private fun generated(
        verdicts: List<String> = emptyList(),
        done: List<String> = emptyList(),
        waiting: List<String> = emptyList(),
        remaining: List<String> = emptyList(),
    ) = DailyNote.of("2026-12-04", verdicts, done, waiting, remaining)
}
