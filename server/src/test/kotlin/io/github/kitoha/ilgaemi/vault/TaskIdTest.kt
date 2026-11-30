package io.github.kitoha.ilgaemi.vault

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class TaskIdTest {

    @Test
    fun `accepts T followed by two or more digits`() {
        listOf("T01", "T18", "T100", "T0001").forEach { raw ->
            assertThat(TaskId.of(raw).value).isEqualTo(raw)
        }
    }

    @Test
    fun `rejects anything else`() {
        listOf("", "T", "T1", "t01", "T01a", " T01", "T01 ", "01JD7K0000", "TT01").forEach { raw ->
            assertThat(TaskId.isValid(raw)).describedAs(raw).isFalse()
            assertThatThrownBy { TaskId.of(raw) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }
}
