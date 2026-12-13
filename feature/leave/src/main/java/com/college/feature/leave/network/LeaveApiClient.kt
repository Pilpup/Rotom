// Leave Client
package com.college.feature.leave.network

import com.college.core.network.NetworkClient

// API Client — lazy to defer Retrofit setup until first call
object LeaveApiClient {

    val service: LeaveApiService by lazy {
        NetworkClient.createService<LeaveApiService>()
    }
}
