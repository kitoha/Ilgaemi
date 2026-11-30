package io.github.kitoha.ilgaemi.task

sealed interface Transition {
    data class To(val next: TaskState) : Transition
    data class Rejected(val why: String) : Transition
}
