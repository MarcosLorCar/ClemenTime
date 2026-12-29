package com.marcoslorcar.clementime.testing

import com.marcoslorcar.clementime.data.api.GitHubScheduleApiService
import com.marcoslorcar.clementime.data.importing.model.ExamsCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.FacultyCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.RemoteExamItem
import com.marcoslorcar.clementime.data.importing.model.RemoteScheduleSummary
import com.marcoslorcar.clementime.data.importing.model.ScheduleCatalog
import com.marcoslorcar.clementime.data.importing.model.UniversityCatalogEntry
import com.marcoslorcar.clementime.data.importing.repository.sha256
import kotlinx.serialization.json.Json
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response

val catalogExam =
    RemoteExamItem(
        id = "ord-1c:CS101",
        periodo = "1C",
        convocatoriaId = "ord-1c",
        convocatoria = "Ordinaria",
        codigo = "CS101",
        codigos = listOf("CS101", "CS101-ALT"),
        asignatura = "Programming",
        fecha = "2099-12-21",
        hora = "09:00",
        aulas = listOf("Lab 1", "Lab 2"),
    )

class ExamFeed(exams: List<RemoteExamItem> = listOf(catalogExam)) : GitHubScheduleApiService {
    var file = Json.encodeToString(exams)
    var body: String? = file
    var catalogAvailable: Boolean = true
    var includeExamsEntry: Boolean = true
    val requestedCatalogUrls = mutableListOf<String>()
    val requestedFiles = mutableListOf<String>()
    val entry: ExamsCatalogEntry
        get() = ExamsCatalogEntry("university/faculty/exams.json", file.sha256(), "2099-12-01")

    override suspend fun getScheduleCatalog(url: String): Response<ScheduleCatalog> {
        requestedCatalogUrls.add(url)
        if (!catalogAvailable) return Response.error(503, "Offline".toResponseBody())
        return Response.success(
            ScheduleCatalog(
                universities =
                    listOf(
                        UniversityCatalogEntry(
                            id = "university",
                            name = "University",
                            faculties =
                                listOf(
                                    FacultyCatalogEntry(
                                        "faculty",
                                        "Faculty",
                                        exams = if (includeExamsEntry) entry else null,
                                    )
                                ),
                        )
                    )
            )
        )
    }

    override suspend fun getScheduleIndex(url: String): Response<List<RemoteScheduleSummary>> =
        error("Unexpected legacy index request")

    override suspend fun getRawScheduleSchema(url: String): Response<ResponseBody> {
        requestedFiles.add(url)
        val payload = body ?: return Response.error(503, "Offline".toResponseBody())
        return Response.success(payload.toResponseBody())
    }
}
