// Leave API
package com.college.feature.leave.network

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path

// Leave Endpoints
interface LeaveApiService {

    // Submit Leave
    @POST("api/v1/leave/applications")
    suspend fun submitLeaveApplication(
        @Body body: LeaveCreateRequest
    ): Response<LeaveApplicationResponse>

    // Student History
    @GET("api/v1/leave/applications/mine")
    suspend fun getMyLeaveApplications(): Response<List<LeaveApplicationResponse>>

    // Withdraw Leave — deletes still-pending row server-side
    @POST("api/v1/leave/applications/{applicationId}/cancel")
    suspend fun cancelLeaveApplication(
        @Path("applicationId") applicationId: String
    ): Response<Unit>

    // Department Queue
    @GET("api/v1/leave/applications")
    suspend fun getDepartmentLeaveApplications(): Response<List<LeaveApplicationResponse>>

    // HOD Review
    @POST("api/v1/leave/applications/{applicationId}/review")
    suspend fun reviewLeaveApplication(
        @Path("applicationId") applicationId: String,
        @Body body: LeaveReviewRequest
    ): Response<LeaveApplicationResponse>
}
