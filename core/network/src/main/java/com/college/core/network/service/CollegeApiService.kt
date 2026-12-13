// College API
package com.college.core.network.service

import com.college.core.network.model.CollegePublicDto
import retrofit2.Response
import retrofit2.http.GET

// College Endpoints
interface CollegeApiService {

    // Public Colleges
    @GET("api/v1/colleges/public")
    suspend fun listPublicColleges(): Response<List<CollegePublicDto>>

    // Current College
    @GET("api/v1/colleges/me")
    suspend fun getMyCollege(): Response<CollegePublicDto>
}
