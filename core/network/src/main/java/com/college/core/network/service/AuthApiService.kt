// Auth API
package com.college.core.network.service

import com.college.core.network.model.LoginRequest
import com.college.core.network.model.LoginResponse
import com.college.core.network.model.OtpSentResponse
import com.college.core.network.model.ProfilePhotoUploadRequest
import com.college.core.network.model.RegisterCompleteRequest
import com.college.core.network.model.RegisterRequest
import com.college.core.network.model.RegisterVerifyOtpResponse
import com.college.core.network.model.ResendOtpRequest
import com.college.core.network.model.TokenResponse
import com.college.core.network.model.UserResponse
import com.college.core.network.model.VerifyOtpRequest
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.POST
import retrofit2.http.PUT

// Auth Endpoints
interface AuthApiService {

    // Login
    @POST("api/v1/auth/login")
    suspend fun login(
        @Body body: LoginRequest
    ): Response<LoginResponse>

    // Login OTP
    @POST("api/v1/auth/login/verify-otp")
    suspend fun verifyLoginOtp(
        @Body body: VerifyOtpRequest
    ): Response<TokenResponse>

    // Register
    @POST("api/v1/auth/register")
    suspend fun register(
        @Body body: RegisterRequest
    ): Response<OtpSentResponse>

    // Register OTP
    @POST("api/v1/auth/register/verify-otp")
    suspend fun verifyRegisterOtp(
        @Body body: VerifyOtpRequest
    ): Response<RegisterVerifyOtpResponse>

    // Complete Registration
    @POST("api/v1/auth/register/complete")
    suspend fun completeRegistration(
        @Body body: RegisterCompleteRequest
    ): Response<TokenResponse>

    // Resend OTP
    @POST("api/v1/auth/otp/resend")
    suspend fun resendOtp(
        @Body body: ResendOtpRequest
    ): Response<OtpSentResponse>

    // Upload Photo
    @PUT("api/v1/auth/me/profile-photo")
    suspend fun uploadProfilePhoto(
        @Body body: ProfilePhotoUploadRequest
    ): Response<UserResponse>

    // Delete Photo
    @DELETE("api/v1/auth/me/profile-photo")
    suspend fun deleteProfilePhoto(): Response<UserResponse>
}
