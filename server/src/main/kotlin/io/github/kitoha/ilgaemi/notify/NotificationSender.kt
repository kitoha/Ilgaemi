package io.github.kitoha.ilgaemi.notify

interface NotificationSender {

    fun send(notification: Notification)
}

data class Notification(
    val title: String,
    val body: String,
    val projectId: String,
    val taskId: String,
)
