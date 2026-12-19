plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "ai.vexora.assistant"
    compileSdk = 35
    defaultConfig {
        applicationId = "ai.vexora.assistant"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
        // Ship only phone CPU ABIs. x86/x86_64 are desktop/emulator targets
        // and add large ONNX runtime binaries to the phone download.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    // The Android runtime uses native libraries from lib/<abi>. Keep desktop
    // JNI bundles (Windows/macOS/Linux) out of the APK to avoid unnecessary size.
    packaging {
        resources {
            excludes += "sherpa-onnx/native/**"
        }
    }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("com.github.k2-fsa:sherpa-onnx:v2.0.1") {
        exclude(group = "com.github.k2-fsa.sherpa-onnx", module = "sherpa-onnx-jvm")
    }
}
