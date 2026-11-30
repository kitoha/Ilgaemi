package io.github.kitoha.ilgaemi.verify

enum class Grade(val code: String, val label: String) {
    NONE("none", "검증 없음"),
    VERIFIED("verified", "검증됨"),
    FAILED("failed", "실패"),
    INSUFFICIENT("insufficient", "근거 부족"),
    ;

    companion object {
        fun ofCode(code: String): Grade = entries.first { it.code == code }
    }
}
