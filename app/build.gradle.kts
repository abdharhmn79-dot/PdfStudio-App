plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.pdfstudio"
    compileSdk = 35
    defaultConfig { applicationId = "com.pdfstudio"; minSdk = 29; targetSdk = 35; versionCode = 13; versionName = "3.3" }
    signingConfigs {
        getByName("debug") {
            val keystore = System.getenv("KEYSTORE_FILE")
            if (!keystore.isNullOrEmpty()) {
                storeFile = file(keystore)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += listOf("META-INF/versions/**", "/META-INF/{AL2.0,LGPL2.1}") }
}
dependencies {
    for (m in listOf("camera2", "lifecycle", "view")) implementation("androidx.camera:camera-$m:1.4.1")
    implementation("androidx.compose.material:material-icons-core")
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.8.0")
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
}
