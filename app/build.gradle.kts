plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.doctranslator"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.example.doctranslator"
        minSdk = 28          // Android 9
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { implementation("org.jsoup:jsoup:1.18.1") }
dependencies { implementation("androidx.webkit:webkit:1.12.1") }
