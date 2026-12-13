// Auth DTOs
package com.college.core.network.model

import com.college.core.model.ProfilePalette
import com.google.gson.annotations.SerializedName

// Login Request
data class LoginRequest(
    val email: String,
    val password: String,
    @SerializedName("college_code") val collegeCode: String? = null
)

// Login Response
data class LoginResponse(
    @SerializedName("requires_otp") val requiresOtp: Boolean = true,
    val email: String,
    @SerializedName("access_token") val accessToken: String? = null,
    val user: UserResponse? = null
)

// OTP Verification
data class VerifyOtpRequest(
    val email: String,
    @SerializedName("otp_code") val otpCode: String,
    @SerializedName("college_code") val collegeCode: String? = null
)

// OTP Resend
data class ResendOtpRequest(
    val email: String,
    val purpose: String = "LOGIN",
    @SerializedName("college_code") val collegeCode: String? = null
)

// OTP Response
data class OtpSentResponse(
    val message: String,
    val email: String,
    @SerializedName("requires_otp") val requiresOtp: Boolean = true
)

// Registration Request
data class RegisterRequest(
    val name: String,
    val email: String,
    val password: String,
    @SerializedName("college_code") val collegeCode: String? = null,
    val role: String? = null,
    @SerializedName("roll_number") val rollNumber: String? = null,
    val department: String? = null,
    val program: String? = null,
    val semester: Int? = null,
    val section: String? = null,
    @SerializedName("faculty_code") val facultyCode: String? = null
)

// Profile Completion
data class RegisterCompleteRequest(
    @SerializedName("registration_token") val registrationToken: String,
    @SerializedName("college_code") val collegeCode: String? = null,
    val role: String,
    @SerializedName("roll_number") val rollNumber: String,
    val department: String,
    val program: String? = null,
    val semester: Int? = null,
    val section: String? = null,
    @SerializedName("faculty_code") val facultyCode: String? = null
)

// Registration OTP
data class RegisterVerifyOtpResponse(
    @SerializedName("access_token") val accessToken: String? = null,
    val user: UserResponse? = null,
    @SerializedName("requires_profile_completion") val requiresProfileCompletion: Boolean = false,
    @SerializedName("registration_token") val registrationToken: String? = null,
    val email: String? = null
)

// User Profile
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
    @SerializedName("college_id") val collegeId: String? = null,
    @SerializedName("college_code") val collegeCode: String? = null,
    @SerializedName("college_name") val collegeName: String? = null,
    @SerializedName("semester_status") val semesterStatus: String? = null,
    @SerializedName("active_term_id") val activeTermId: String? = null,
    @SerializedName("active_term_name") val activeTermName: String? = null,
    @SerializedName("college_config") val collegeConfig: CollegeAcademicConfigDto? = null,
    @SerializedName("profile_photo_url") val profilePhotoUrl: String? = null,
    @SerializedName("profile_palette") val profilePalette: ProfilePalette? = null
)

// Photo Upload
data class ProfilePhotoUploadRequest(
    @SerializedName("image_base64") val imageBase64: String
)

// Token Response
data class TokenResponse(
    @SerializedName("access_token") val accessToken: String,
    val user: UserResponse
)
