plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.questionfinder.ai"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.questionfinder.ai"
        minSdk = 23
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
}
dependencies {
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
}
