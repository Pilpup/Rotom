// App Module
plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.attendance.ble"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.attendance.ble"; minSdk = 24; targetSdk = 34; versionCode = 1; versionName = "1.0"
    }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.15" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-P",
            "plugin:androidx.compose.compiler.plugins.kotlin:experimentalStrongSkipping=true",
            "-P",
            "plugin:androidx.compose.compiler.plugins.kotlin:stabilityConfigurationPath=${rootProject.file("compose-stability.conf").absolutePath}"
        )
    }
    // Signing Configs
    signingConfigs {
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
        }
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH")
            if (keystorePath != null && file(keystorePath).exists()) {
                // Signing Validation — fail fast at config time instead of late build failure
                val storePass = System.getenv("KEYSTORE_PASSWORD")
                val alias = System.getenv("KEY_ALIAS")
                val keyPass = System.getenv("KEY_PASSWORD")
                require(!storePass.isNullOrBlank() && !alias.isNullOrBlank() && !keyPass.isNullOrBlank()) {
                    "Release keystore set via KEYSTORE_PATH but KEYSTORE_PASSWORD/KEY_ALIAS/KEY_PASSWORD are missing"
                }
                storeFile = file(keystorePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
                enableV1Signing = true
                enableV2Signing = true
            } else {
                // CI Signing — CI builds must fail without release keys; local builds keep debug fallback so secrets stay out of git
                val ciValue = System.getenv("CI")
                val isCi = !ciValue.isNullOrBlank() && ciValue != "false"
                if (isCi) {
                    throw org.gradle.api.GradleException(
                        "Release build on CI requires signing configuration: set KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD environment variables."
                    )
                }
                initWith(getByName("debug"))
            }
        }
    }
    splits {
        // ABI Splits — per-ABI APKs drop unused native libs (~280KB saved); universal excluded by signing policy, and Play upgrades will need unique versionCodes
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
}
dependencies {
    // App Dependencies — :app wires modules while features stay isolated from each other
    implementation(project(":core:model"))
    implementation(project(":core:network"))
    implementation(project(":core:ui"))
    implementation(project(":feature:attendance"))
    implementation(project(":feature:library"))
    implementation(project(":feature:leave"))

    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.compose.ui:ui:1.6.0")
    implementation("androidx.compose.material3:material3:1.2.0")
    implementation("androidx.compose.material:material-icons-extended:1.6.0")
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
}

