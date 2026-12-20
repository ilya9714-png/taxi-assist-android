import java.net.URL
import java.net.HttpURLConnection

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "ru.taxiassist"
    compileSdk = 35

    // Use the monotonically increasing GitHub Actions run number in CI so every
    // published APK can be installed as an in-place update (never as a downgrade).
    val ciBuildNumber = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull()
    defaultConfig {
        applicationId = "ru.taxiassist"
        minSdk = 26
        targetSdk = 35
        versionCode = ciBuildNumber ?: 10
        versionName = if (ciBuildNumber != null) "0.9.$ciBuildNumber" else "0.9.10"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

val downloadRussianTessdata = tasks.register("downloadRussianTessdata") {
    val target = layout.projectDirectory.file("src/main/assets/tessdata/rus.traineddata")
    outputs.file(target)
    doLast {
        val file = target.asFile
        if (!file.exists() || file.length() < 1_000_000L) {
            file.parentFile.mkdirs()
            val sources = listOf(
                "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/rus.traineddata",
                "https://github.com/tesseract-ocr/tessdata_fast/raw/refs/heads/main/rus.traineddata"
            )
            var lastError: Exception? = null
            var downloaded = false
            for (attempt in 1..5) {
                for (url in sources) {
                    try {
                        val connection = URL(url).openConnection() as HttpURLConnection
                        connection.connectTimeout = 20_000
                        connection.readTimeout = 60_000
                        connection.setRequestProperty("User-Agent", "TaxiAssist-Android-Build")
                        connection.instanceFollowRedirects = true
                        connection.connect()
                        connection.inputStream.use { input ->
                            file.outputStream().use { output -> input.copyTo(output) }
                        }
                        connection.disconnect()
                        check(file.length() > 1_000_000L) { "Russian Tesseract model download is incomplete" }
                        downloaded = true
                        break
                    } catch (error: Exception) {
                        lastError = error
                        file.delete()
                    }
                }
                if (downloaded) break
                Thread.sleep(attempt * 3_000L)
            }
            check(downloaded) { "Could not download Russian Tesseract model after retries: $lastError" }
        }
    }
}

tasks.named("preBuild").configure { dependsOn(downloadRussianTessdata) }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.03.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")

    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test:2.1.20")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
