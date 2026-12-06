plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "bg.autorec"
    compileSdk = 34
    defaultConfig {
        applicationId = "bg.autorec"
        minSdk = 26
        targetSdk = 34
        versionCode = 7
        versionName = "1.4.1"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
