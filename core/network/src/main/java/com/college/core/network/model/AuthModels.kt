package com.college.core.network.model

import com.college.core.model.ProfilePalette
import com.google.gson.annotations.SerializedName

data class LoginRequest(
    val email: String,
    val password: String
)

data class LoginResponse(
    @SerializedName("requires_otp") val requiresOtp: Boolean = true,
    val email: String,
    @SerializedName("access_token") val accessToken: String? = null,
    val user: UserResponse? = null
)

data class VerifyOtpRequest(
    val email: String,
    @SerializedName("otp_code") val otpCode: String
)

data class ResendOtpRequest(
    val email: String,
    val purpose: String = "LOGIN"
)

data class OtpSentResponse(
    val message: String,
    val email: String,
    @SerializedName("requires_otp") val requiresOtp: Boolean = true
)

data class RegisterRequest(
    val name: String,
    val email: String,
    val password: String,
    val role: String? = null,
    @SerializedName("roll_number") val rollNumber: String? = null,
    val department: String? = null,
    val program: String? = null,
    val semester: Int? = null,
    val section: String? = null,
    @SerializedName("faculty_code") val facultyCode: String? = null
)

data class RegisterCompleteRequest(
    @SerializedName("registration_token") val registrationToken: String,
    val role: String,
    @SerializedName("roll_number") val rollNumber: String,
    val department: String,
    val program: String? = null,
    val semester: Int? = null,
    val section: String? = null,
    @SerializedName("faculty_code") val facultyCode: String? = null
)

data class RegisterVerifyOtpResponse(
    @SerializedName("access_token") val accessToken: String? = null,
    val user: UserResponse? = null,
    @SerializedName("requires_profile_completion") val requiresProfileCompletion: Boolean = false,
    @SerializedName("registration_token") val registrationToken: String? = null,
    val email: String? = null
)

data class UserResponse(
    val id: String,
    val name: String,
    val email: String,
    val role: String,
    @SerializedName("roll_number") val rollNumber: String? = null,
    val department: String? = null,
    val program: String? = null,
    val semester: Int? = null,
    val section: String? = null,
    @SerializedName("profile_photo_url") val profilePhotoUrl: String? = null,
    @SerializedName("profile_palette") val profilePalette: ProfilePalette? = null
)

data class ProfilePhotoUploadRequest(
    @SerializedName("image_base64") val imageBase64: String
)

data class TokenResponse(
    @SerializedName("access_token") val accessToken: String,
    val user: UserResponse
)
