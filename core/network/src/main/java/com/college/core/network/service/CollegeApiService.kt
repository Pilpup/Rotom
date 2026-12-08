package com.college.core.network.service

import com.college.core.network.model.AcademicTermDto
import com.college.core.network.model.CollegePublicDto
import com.college.core.network.model.TermArchiveResponseDto
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

interface CollegeApiService {

    @GET("api/v1/colleges/public")
    suspend fun listPublicColleges(): Response<List<CollegePublicDto>>

    @GET("api/v1/colleges/me")
    suspend fun getMyCollege(): Response<CollegePublicDto>

    @GET("api/v1/terms")
    suspend fun listTerms(): Response<List<AcademicTermDto>>

    @GET("api/v1/terms/{termId}/archive")
    suspend fun getTermArchive(
        @Path("termId") termId: String
    ): Response<TermArchiveResponseDto>

    @GET("api/v1/terms/{termId}/export")
    suspend fun exportTermArchive(
        @Path("termId") termId: String,
        @Query("format") format: String = "csv"
    ): Response<ResponseBody>
}
