# Preserve Retrofit and network DTO models from R8 / ProGuard obfuscation and field stripping
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

-keep class com.college.feature.attendance.network.** { *; }

# Keep CameraX analyzer interfaces and callbacks intact
-keep class androidx.camera.core.** { *; }

# Keep bundled ML Kit Vision & Face Detection entrypoints and Task wrappers
-keep class com.google.mlkit.vision.face.** { *; }
-keep class com.google.mlkit.vision.common.** { *; }
-dontwarn com.google.mlkit.**
