package com.marcoslorcar.clementime.testing

import com.marcoslorcar.clementime.data.api.GitHubScheduleApiService
import com.marcoslorcar.clementime.data.importing.model.RemoteScheduleSummary
import com.marcoslorcar.clementime.data.importing.model.ScheduleCatalog
import okhttp3.ResponseBody
import retrofit2.Response

class FakeGitHubScheduleApiService(
    private val onCatalog: suspend (String) -> Response<ScheduleCatalog> = { url ->
        error("Unexpected catalog request: $url")
    },
    private val onIndex: suspend (String) -> Response<List<RemoteScheduleSummary>> = { url ->
        error("Unexpected index request: $url")
    },
    private val onRaw: suspend (String) -> Response<ResponseBody> = { url ->
        error("Unexpected raw schedule request: $url")
    },
) : GitHubScheduleApiService {
    override suspend fun getScheduleCatalog(url: String): Response<ScheduleCatalog> = onCatalog(url)

    override suspend fun getScheduleIndex(url: String): Response<List<RemoteScheduleSummary>> = onIndex(url)

    override suspend fun getRawScheduleSchema(url: String): Response<ResponseBody> = onRaw(url)
}
