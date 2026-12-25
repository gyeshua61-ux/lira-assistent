import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

val openVoiceAssetsDir =
    layout.buildDirectory.dir("generated/openvoiceAssets")

val supertonicAssetsDir =
    layout.buildDirectory.dir("generated/supertonicAssets")

val refEncoderFile = openVoiceAssetsDir.map {
    it.file("lira/voice/clone/openvoice-v2-int8/ref_encoder.onnx")
}

val converterFile = openVoiceAssetsDir.map {
    it.file("lira/voice/clone/openvoice-v2-int8/converter.onnx")
}

val supertonicModelDirectory =
    supertonicAssetsDir.map {
        it.dir("lira/voice/tts/sherpa-onnx-supertonic-3-tts-int8")
    }

val supertonicFiles = listOf(
    "duration_predictor.int8.onnx",
    "text_encoder.int8.onnx",
    "vector_estimator.int8.onnx",
    "vocoder.int8.onnx",
    "tts.json",
    "unicode_indexer.bin",
    "voice.bin"
)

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

    sourceSets {
        getByName("main") {
            assets.srcDir(openVoiceAssetsDir)
            assets.srcDir(supertonicAssetsDir)
        }
    }

    packaging {
        jniLibs {
            pickFirsts += setOf(
                "lib/arm64-v8a/libonnxruntime.so",
                "lib/armeabi-v7a/libonnxruntime.so",
                "lib/x86/libonnxruntime.so",
                "lib/x86_64/libonnxruntime.so"
            )
        }
    }
}

val downloadOpenVoiceModels = tasks.register("downloadOpenVoiceModels") {
    outputs.files(refEncoderFile, converterFile)

    doLast {
        val modelDirectory = openVoiceAssetsDir.get()
            .file("lira/voice/clone/openvoice-v2-int8")
            .asFile

        if (!modelDirectory.exists() && !modelDirectory.mkdirs()) {
            throw GradleException(
                "No se pudo crear el directorio de modelos OpenVoice."
            )
        }

        fun downloadModel(
            address: String,
            destination: File,
            minimumBytes: Long
        ) {
            if (
                destination.isFile &&
                destination.length() >= minimumBytes
            ) {
                println(
                    "OpenVoice: modelo ya disponible: ${destination.name}"
                )
                return
            }

            val temporaryFile = File(
                destination.parentFile,
                "${destination.name}.part"
            )

            temporaryFile.delete()

            println("OpenVoice: descargando ${destination.name}...")

            val connection =
                URL(address).openConnection() as HttpURLConnection

            try {
                connection.instanceFollowRedirects = true
                connection.connectTimeout = 30000
                connection.readTimeout = 180000
                connection.requestMethod = "GET"
                connection.setRequestProperty(
                    "User-Agent",
                    "LIRA-Android-Build"
                )

                val status = connection.responseCode

                if (status !in 200..299) {
                    throw GradleException(
                        "Error HTTP $status al descargar ${destination.name}"
                    )
                }

                connection.inputStream.use { input ->
                    temporaryFile.outputStream().buffered().use { output ->
                        input.copyTo(output)
                    }
                }

                if (
                    !temporaryFile.isFile ||
                    temporaryFile.length() < minimumBytes
                ) {
                    throw GradleException(
                        "El modelo ${destination.name} está incompleto."
                    )
                }

                if (
                    destination.exists() &&
                    !destination.delete()
                ) {
                    throw GradleException(
                        "No se pudo reemplazar ${destination.name}."
                    )
                }

                if (!temporaryFile.renameTo(destination)) {
                    throw GradleException(
                        "No se pudo guardar ${destination.name}."
                    )
                }

                println(
                    "OpenVoice: ${destination.name} descargado correctamente."
                )
            } finally {
                connection.disconnect()
                temporaryFile.delete()
            }
        }

        downloadModel(
            "https://huggingface.co/moonbox-dev/OpenVoiceV2-ONNX/resolve/main/int8/ref_encoder.onnx?download=true",
            refEncoderFile.get().asFile,
            500_000L
        )

        downloadModel(
            "https://huggingface.co/moonbox-dev/OpenVoiceV2-ONNX/resolve/main/int8/converter.onnx?download=true",
            converterFile.get().asFile,
            25_000_000L
        )

        println("OpenVoice: los dos modelos están preparados para el APK.")
    }
}

val downloadSupertonicModel = tasks.register("downloadSupertonicModel") {
    outputs.dir(supertonicAssetsDir)

    doLast {
        val destinationDirectory =
            supertonicModelDirectory.get().asFile

        if (!destinationDirectory.exists() &&
            !destinationDirectory.mkdirs()
        ) {
            throw GradleException(
                "No se pudo crear el directorio Supertonic."
            )
        }

        val allModelsAvailable = supertonicFiles.all { name ->
            val file = File(destinationDirectory, name)
            file.isFile && file.length() > 0L
        }

        if (allModelsAvailable) {
            println(
                "Supertonic 3: los siete recursos ya están preparados."
            )
        } else {
            val archiveName =
                "sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2"

            val archive = File(
                temporaryDir,
                archiveName
            )

            val extractionDirectory = File(
                temporaryDir,
                "supertonic-extracted"
            )

            archive.parentFile.mkdirs()
            archive.deleteRecursively()
            extractionDirectory.deleteRecursively()

            if (!extractionDirectory.mkdirs()) {
                throw GradleException(
                    "No se pudo crear el directorio temporal Supertonic."
                )
            }

            val address =
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$archiveName"

            println("Supertonic 3: descargando paquete oficial INT8...")

            val connection =
                URL(address).openConnection() as HttpURLConnection

            try {
                connection.instanceFollowRedirects = true
                connection.connectTimeout = 30000
                connection.readTimeout = 300000
                connection.requestMethod = "GET"
                connection.setRequestProperty(
                    "User-Agent",
                    "LIRA-Android-Build"
                )

                val status = connection.responseCode

                if (status !in 200..299) {
                    throw GradleException(
                        "Error HTTP $status al descargar Supertonic 3."
                    )
                }

                connection.inputStream.use { input ->
                    archive.outputStream().buffered().use { output ->
                        input.copyTo(output)
                    }
                }
            } finally {
                connection.disconnect()
            }

            if (!archive.isFile || archive.length() <= 0L) {
                throw GradleException(
                    "El paquete Supertonic 3 está vacío o incompleto."
                )
            }

            println("Supertonic 3: extrayendo los recursos...")

            val process = ProcessBuilder(
                "tar",
                "-xjf",
                archive.absolutePath,
                "-C",
                extractionDirectory.absolutePath
            )
                .redirectErrorStream(true)
                .start()

            val extractionOutput =
                process.inputStream.bufferedReader().use {
                    it.readText()
                }

            val exitCode = process.waitFor()

            if (exitCode != 0) {
                throw GradleException(
                    "No se pudo extraer Supertonic 3: $extractionOutput"
                )
            }

            val extractedModelDirectory = File(
                extractionDirectory,
                "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
            )

            if (!extractedModelDirectory.isDirectory) {
                throw GradleException(
                    "El paquete no contiene el directorio Supertonic esperado."
                )
            }

            supertonicFiles.forEach { name ->
                val source = File(extractedModelDirectory, name)
                val destination = File(destinationDirectory, name)

                if (!source.isFile || source.length() <= 0L) {
                    throw GradleException(
                        "Falta el recurso Supertonic: $name"
                    )
                }

                source.copyTo(destination, overwrite = true)

                println(
                    "Supertonic preparado: $name (${destination.length()} bytes)"
                )
            }

            archive.delete()
            extractionDirectory.deleteRecursively()
        }

        supertonicFiles.forEach { name ->
            val file = File(destinationDirectory, name)

            check(file.isFile && file.length() > 0L) {
                "FALLO: recurso Supertonic ausente o vacío: $name"
            }
        }

        println(
            "Supertonic 3: los siete recursos están preparados para el APK."
        )
    }
}

tasks.matching {
    it.name == "preBuild"
}.configureEach {
    dependsOn(downloadOpenVoiceModels)
    dependsOn(downloadSupertonicModel)
}

tasks.matching {
    it.name == "assembleDebug"
}.configureEach {
    doLast {
        val apkFile = layout.buildDirectory
            .file("outputs/apk/debug/app-debug.apk")
            .get()
            .asFile

        check(apkFile.isFile) {
            "No se encontró el APK para verificar los modelos."
        }

        ZipFile(apkFile).use { apk ->
            val expectedOpenVoiceModels = listOf(
                "assets/lira/voice/clone/openvoice-v2-int8/ref_encoder.onnx" to 500_000L,
                "assets/lira/voice/clone/openvoice-v2-int8/converter.onnx" to 25_000_000L
            )

            expectedOpenVoiceModels.forEach { (entryName, minimumBytes) ->
                val entry = apk.getEntry(entryName)

                check(
                    entry != null &&
                    entry.size >= minimumBytes
                ) {
                    "FALLO: falta el modelo OpenVoice dentro del APK: $entryName"
                }

                println(
                    "VERIFICADO EN APK: $entryName (${entry.size} bytes)"
                )
            }

            supertonicFiles.forEach { name ->
                val entryName =
                    "assets/lira/voice/tts/sherpa-onnx-supertonic-3-tts-int8/$name"

                val entry = apk.getEntry(entryName)

                check(
                    entry != null &&
                    entry.size > 0L
                ) {
                    "FALLO: falta Supertonic 3 dentro del APK: $entryName"
                }

                println(
                    "VERIFICADO EN APK: $entryName (${entry.size} bytes)"
                )
            }
        }

        println(
            "LIRA: OpenVoice y los siete recursos Supertonic están dentro del APK."
        )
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

    implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v2.0.4")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")

    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("io.elevenlabs:elevenlabs-android:0.15.0")

    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("androidx.media3:media3-transformer:$media3Version")

    implementation("io.livekit:livekit-android:2.32.0")
    implementation("androidx.core:core-telecom:1.0.0")

    implementation(platform("com.google.firebase:firebase-bom:34.0.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-messaging")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
