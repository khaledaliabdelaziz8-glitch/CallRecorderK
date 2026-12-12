package com.personal.callrecorder

import java.io.File

data class RecordingItem(
    val file: File,
    val displayName: String,
    val dateFormatted: String,
    val sizeFormatted: String
)
