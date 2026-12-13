package com.college.feature.attendance.network

import com.college.core.network.NetworkClient
import com.college.core.network.NetworkResult
import com.college.core.network.safeApiCall

// Attendance Client — Retrofit service entry point and graph-engine wrappers
object AttendanceApiClient {

    val service: AttendanceApiService by lazy {
        NetworkClient.createService<AttendanceApiService>()
    }

    // Graph Status
    suspend fun getGraphEngine(): NetworkResult<GraphEngineStatusResponse> =
        safeApiCall { service.getGraphEngine() }

    // Engine Switch
    suspend fun switchGraphEngine(version: String?): NetworkResult<GraphEngineStatusResponse> =
        safeApiCall { service.switchGraphEngine(GraphEngineSwitchRequest(version = version)) }
}
