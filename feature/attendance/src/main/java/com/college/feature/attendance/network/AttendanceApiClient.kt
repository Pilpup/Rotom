package com.college.feature.attendance.network

import com.college.core.network.NetworkClient
import com.college.core.network.NetworkResult
import com.college.core.network.safeApiCall

object AttendanceApiClient {

    val service: AttendanceApiService by lazy {
        NetworkClient.createService<AttendanceApiService>()
    }

    suspend fun getGraphEngine(): NetworkResult<GraphEngineStatusResponse> =
        safeApiCall { service.getGraphEngine() }

    suspend fun switchGraphEngine(version: String?): NetworkResult<GraphEngineStatusResponse> =
        safeApiCall { service.switchGraphEngine(GraphEngineSwitchRequest(version = version)) }
}
