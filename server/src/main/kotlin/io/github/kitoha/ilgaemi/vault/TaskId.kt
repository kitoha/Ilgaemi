package io.github.kitoha.ilgaemi.vault

@JvmInline
value class TaskId private constructor(val value: String) {

    override fun toString(): String = value

    companion object {
        private val FORMAT = Regex("^T\\d{2,}$")

        fun of(raw: String): TaskId {
            require(isValid(raw)) { "업무 ID는 T와 숫자 두 자리 이상이어야 해요: '$raw'" }
            return TaskId(raw)
        }

        fun isValid(raw: String): Boolean = FORMAT.matches(raw)
    }
}
