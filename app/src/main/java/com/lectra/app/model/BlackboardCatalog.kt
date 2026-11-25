package com.lectra.app.model

data class BlackboardCourse(
    val id: String,
    val name: String,
)

enum class Availability { AVAILABLE, UNAVAILABLE, UNKNOWN }

data class BlackboardRecording(
    val id: String,
    val courseId: String,
    val courseName: String,
    val title: String,
    val date: String,
    val duration: String,
    val captions: Availability,
    val authorizedDownload: Availability,
    val sourcePath: String,
    val mediaProvider: String = "Blackboard Collaborate",
)
