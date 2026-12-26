package com.marcoslorcar.clementime.data.importing.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class RemoteExamItem(
    val id: String,
    val periodo: String,
    @SerialName("convocatoria_id") val convocatoriaId: String,
    val convocatoria: String,
    val codigo: String,
    val codigos: List<String>,
    val asignatura: String,
    val fecha: String,
    val hora: String,
    val aulas: List<String>,
)
