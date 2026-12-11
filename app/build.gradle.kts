import java.net.URL

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "ru.taxiassist"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.taxiassist"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "0.6.0"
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
            val source = URL("https://github.com/tesseract-ocr/tessdata_fast/raw/refs/heads/main/rus.traineddata")
            source.openStream().use { input -> file.outputStream().use { output -> input.copyTo(output) } }
            check(file.length() > 1_000_000L) { "Russian Tesseract model download is incomplete" }
        }
    }
}

tasks.named("preBuild").configure { dependsOn(downloadRussianTessdata) }
}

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
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.7.0")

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
