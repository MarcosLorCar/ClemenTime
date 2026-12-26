package com.marcoslorcar.clementime.data

import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
data class AttachedFileItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val fileType: String = "File",
    val uriString: String,
    val fileSizeBytes: Long? = null,
)
