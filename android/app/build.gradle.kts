plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

android {
    namespace = "com.lira.ai"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lira.ai"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildFeatures {
        compose = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.00")
    val media3Version = "1.11.1"

    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.animation:animation")

    // Reconocimiento local de voz.
    implementation("com.github.k2-fsa:sherpa-onnx:v2.0.4")

    // Fonemización local para los modelos Piper.
    implementation("com.github.csukuangfj.piper-phonemize:piper-phonemize:v1.6.1")

    // Extracción segura de archivos TAR.BZ2 del modelo local.
    implementation("org.apache.commons:commons-compress:1.27.1")

    // Se conserva durante la migración.
    implementation("io.elevenlabs:elevenlabs-android:0.15.0")

    // Media3.
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("androidx.media3:media3-transformer:$media3Version")

    // LiveKit.
    implementation("io.livekit:livekit-android:2.32.0")

    // Android Core-Telecom.
    implementation("androidx.core:core-telecom:1.0.0")

    // Firebase.
    implementation(platform("com.google.firebase:firebase-bom:34.0.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-messaging")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
