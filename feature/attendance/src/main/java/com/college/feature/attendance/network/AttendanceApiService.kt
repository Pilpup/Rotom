package com.college.feature.attendance.network

import okhttp3.RequestBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

interface AttendanceApiService {

    @GET("api/v1/attendance/courses")
    suspend fun listCourses(
    ): Response<List<CourseResponse>>

    @GET("api/v1/attendance/roster")
    suspend fun getCourseRoster(
        @Query("program") program: String,
        @Query("semester") semester: Int,
        @Query("course_id") courseId: String? = null,
        @Query("attendance_date") attendanceDate: String? = null
    ): Response<List<RosterStudentItem>>

    @POST("api/v1/attendance/courses")
    suspend fun createCourse(
        @Body body: CourseCreateRequest
    ): Response<CourseResponse>

    @POST("api/v1/attendance/sessions")
    suspend fun createSession(
        @Body body: SessionCreateRequest
    ): Response<AttendanceSessionResponse>

    @POST("api/v1/attendance/sessions/manual")
    suspend fun createManualSession(
        @Body body: ManualSessionCreateRequest
    ): Response<AttendanceSessionResponse>

    @GET("api/v1/attendance/sessions/active-eligible")
    suspend fun getActiveEligibleSessions(
    ): Response<EligibleSessionCountResponse>

    @POST("api/v1/attendance/sessions/{sessionId}/join")
    suspend fun joinSession(
        @Path("sessionId") sessionId: String,
        @Body body: SessionJoinRequest
    ): Response<SessionJoinResponse>

    @POST("api/v1/attendance/sessions/{sessionId}/cancel")
    suspend fun cancelSession(
        @Path("sessionId") sessionId: String
    ): Response<AttendanceSessionResponse>

    // R8: server-side logout (chunk 7 route) — passes the bearer token
    // explicitly because the ViewModel calls this AFTER clearing the shared
    // session, so the AuthInterceptor's lazy token read would be empty.
    // Best-effort revocation; a dead token here just returns 401 harmlessly.
    @POST("api/v1/auth/logout")
    suspend fun logout(
        @Header("Authorization") authorization: String
    ): Response<Unit>

    @POST("api/v1/attendance/sessions/{sessionId}/audit-and-finalize")
    suspend fun auditAndFinalize(
        @Path("sessionId") sessionId: String,
        @Body body: MeshAuditRunRequest
    ): Response<AttendanceSessionResponse>

    @POST("api/v1/attendance/sessions/{sessionId}/submit-face")
    suspend fun submitEarlyFaceBinary(
        @Path("sessionId") sessionId: String,
        @Header("Content-Type") contentType: String = "image/jpeg",
        @Header("X-Session-Salt") sessionSalt: String?,
        @Body imageBytes: RequestBody
    ): Response<FacePrecheckResponse>

    @POST("api/v1/attendance/sessions/{sessionId}/submit-neighbors")
    suspend fun submitNeighbors(
        @Path("sessionId") sessionId: String,
        @Body body: SubmitNeighborsRequest
    ): Response<Unit>

    // Submits attendance report with raw binary JPEG payload bypassing Base64 overhead
    @POST("api/v1/attendance/sessions/{sessionId}/submit-neighbors")
    suspend fun submitNeighborsBinary(
        @Path("sessionId") sessionId: String,
        @Header("Content-Type") contentType: String = "image/jpeg",
        @Header("X-Session-Salt") sessionSalt: String?,
        @Header("X-Student-Id") studentId: String?,
        @Header("X-Neighbors") neighbors: String?,
        @Header("X-Close-Neighbors") closeNeighbors: String?,
        @Header("X-Game-Score") gameScore: Int? = null,
        @Header("X-Relayed-Reports") relayedReportsJson: String?,
        @Body imageBytes: RequestBody
    ): Response<Unit>

    @GET("api/v1/attendance/sessions/history")
    suspend fun getSessionHistory(
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): Response<List<AttendanceSessionResponse>>

    @GET("api/v1/attendance/sessions/{sessionId}")
    suspend fun getSessionDetails(
        @Path("sessionId") sessionId: String
    ): Response<AttendanceSessionResponse>

    @GET("api/v1/attendance/sessions/{sessionId}/flagged-faces")
    suspend fun getFlaggedFaces(
        @Path("sessionId") sessionId: String
    ): Response<FlaggedFacesResponse>

    @PATCH("api/v1/attendance/records/{recordId}/override")
    suspend fun overrideRecord(
        @Path("recordId") recordId: String,
        @Body body: RecordOverrideRequest
    ): Response<AttendanceRecordItem>

    @GET("api/v1/attendance/student/heatmap")
    suspend fun getStudentHeatmap(
        @Query("days") days: Int = 180,
        @Query("tz") tz: String,
        @Query("tz_offset_minutes") tzOffsetMinutes: Int
    ): Response<StudentHeatmapResponse>

    @GET("api/v1/attendance/teacher/students")
    suspend fun getTeacherClassStudents(
        @Query("program") program: String,
        @Query("semester") semester: Int,
        @Query("department") department: String? = null,
        @Query("course_id") courseId: String? = null
    ): Response<List<TeacherStudentSummaryItem>>

    @GET("api/v1/attendance/teacher/students/{studentId}/heatmap")
    suspend fun getTeacherStudentHeatmap(
        @Path("studentId") studentId: String,
        @Query("program") program: String? = null,
        @Query("department") department: String? = null,
        @Query("semester") semester: Int? = null,
        @Query("days") days: Int = 180,
        @Query("tz") tz: String,
        @Query("tz_offset_minutes") tzOffsetMinutes: Int
    ): Response<StudentHeatmapResponse>

    @GET("api/v1/attendance/graph-engine")
    suspend fun getGraphEngine(): Response<GraphEngineStatusResponse>

    @PUT("api/v1/attendance/graph-engine")
    suspend fun switchGraphEngine(
        @Body body: GraphEngineSwitchRequest
    ): Response<GraphEngineStatusResponse>
}
